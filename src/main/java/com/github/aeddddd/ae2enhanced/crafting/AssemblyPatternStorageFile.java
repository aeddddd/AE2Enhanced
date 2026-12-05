package com.github.aeddddd.ae2enhanced.crafting;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLCommonHandler;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * 每控制器一份的装配枢纽样板 base 快照 + WAL.
 *
 * <p>base 是自定义二进制（不是 NBT 容器）：记录表 + 稀疏槽位表；加载时不解析
 * 样板 NBT。WAL 追加 add/remove 帧；世界保存/checkpoint 时写 base 并截断 WAL。</p>
 */
public final class AssemblyPatternStorageFile {

    private static final int MAGIC = 0x41453245;
    private static final int VERSION = 1;
    private static final int WAL_VERSION = 2;
    private static final int WAL_CRC_FLAG = 1 << 31;
    private static final int WAL_LENGTH_MASK = Integer.MAX_VALUE;
    private static final Set<UUID> READ_ONLY_STORES = Collections.synchronizedSet(new HashSet<>());
    private static final int MAX_RECORDS = 1_000_000;
    private static final int MAX_SLOTS = 10_000_000;
    private static final int MAX_RECORD_BYTES = 16 * 1024 * 1024;
    private static final int MAX_WAL_FRAME = 32 * 1024 * 1024;
    private static final byte OP_ADD = 1;
    private static final byte OP_REMOVE = 2;

    private AssemblyPatternStorageFile() {
    }

    @Nonnull
    public static File storageDirectory(@Nullable World world) {
        World resolved = world;
        if (resolved == null) {
            if (FMLCommonHandler.instance().getMinecraftServerInstance() == null) {
                throw new IllegalStateException("Cannot resolve assembly storage without a world");
            }
            WorldServer overworld = FMLCommonHandler.instance().getMinecraftServerInstance().getWorld(0);
            if (overworld == null) {
                throw new IllegalStateException("Cannot resolve overworld for assembly storage");
            }
            resolved = overworld;
        }
        File dir = new File(resolved.getSaveHandler().getWorldDirectory(), "ae2enhanced/storage/assembly");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("Failed to create assembly storage directory " + dir);
        }
        return dir;
    }

    @Nonnull
    public static File fileFor(@Nullable World world, @Nonnull UUID storeId) {
        return new File(storageDirectory(world), storeId.toString() + ".bin");
    }

    @Nonnull
    public static File walFor(@Nullable World world, @Nonnull UUID storeId) {
        return new File(storageDirectory(world), storeId.toString() + ".wal");
    }

    @Nullable
    public static AssemblyPatternIndex load(@Nullable World world, @Nonnull UUID storeId) {
        File file = fileFor(world, storeId);
        AssemblyPatternIndex index = null;
        if (file.isFile()) {
            try (DataInputStream in = new DataInputStream(new InflaterInputStream(new FileInputStream(file)))) {
                if (in.readInt() != MAGIC) {
                    throw new IOException("Bad assembly pattern magic");
                }
                int version = in.readInt();
                if (version > VERSION) {
                    throw new IOException("Unsupported assembly pattern version " + version);
                }
                long revision = in.readLong();
                int capacity = in.readInt();
                int recordCount = in.readInt();
                if (capacity < 0 || capacity > MAX_SLOTS || recordCount < 0 || recordCount > MAX_RECORDS) {
                    throw new IOException("Invalid assembly pattern header");
                }
                Map<Integer, AssemblyPatternRecord> records = new HashMap<>();
                for (int i = 0; i < recordCount; i++) {
                    int id = in.readInt();
                    records.put(id, readRecord(in));
                }
                index = new AssemblyPatternIndex(capacity);
                int used = in.readInt();
                if (used < 0 || used > capacity) {
                    throw new IOException("Invalid assembly slot count " + used);
                }
                for (int i = 0; i < used; i++) {
                    int slot = in.readInt();
                    int recordId = in.readInt();
                    if (slot < 0 || slot >= capacity) {
                        throw new IOException("Invalid assembly slot " + slot);
                    }
                    AssemblyPatternRecord record = records.get(recordId);
                    if (record != null) {
                        index.add(slot, record);
                    }
                }
                index.setRevision(revision);
            } catch (IOException | RuntimeException e) {
                AE2Enhanced.LOGGER.error("[AE2E] Failed to read assembly pattern store {}: {}",
                        file.getAbsolutePath(), e.toString());
                quarantine(file);
                // base 损坏时保留原文件，并继续尝试用 WAL 恢复已确认的槽位。
                index = new AssemblyPatternIndex(0);
            }
        }
        File wal = walFor(world, storeId);
        if (wal.isFile()) {
            if (index == null) {
                index = new AssemblyPatternIndex(0);
            }
            replayWal(wal, index, storeId);
        }
        return index;
    }

    public static boolean isReadOnly(@Nonnull UUID storeId) {
        return READ_ONLY_STORES.contains(storeId);
    }

    public static void appendAdd(@Nullable World world, @Nonnull UUID storeId,
                                 int slot, @Nonnull AssemblyPatternRecord record) {
        append(world, storeId, OP_ADD, slot, record);
    }

    public static void appendAdd(@Nullable World world, @Nonnull UUID storeId,
                                 int slot, @Nonnull AssemblyPatternRecord record, AssemblyPatternIndex index) {
        append(world, storeId, OP_ADD, slot, record);
        checkpointIfNeeded(world, storeId, index);
    }

    public static void appendRemove(@Nullable World world, @Nonnull UUID storeId, int slot) {
        append(world, storeId, OP_REMOVE, slot, null);
    }

    public static void appendRemove(@Nullable World world, @Nonnull UUID storeId, int slot,
                                    AssemblyPatternIndex index) {
        append(world, storeId, OP_REMOVE, slot, null);
        checkpointIfNeeded(world, storeId, index);
    }

    private static void checkpointIfNeeded(@Nullable World world, @Nonnull UUID storeId,
                                           AssemblyPatternIndex index) {
        File wal = walFor(world, storeId);
        if (wal.isFile() && wal.length() > ServerConfig.current().storage.walCheckpointThresholdBytes) {
            save(world, storeId, index);
        }
    }

    private static void append(@Nullable World world, @Nonnull UUID storeId,
                               byte op, int slot, @Nullable AssemblyPatternRecord record) {
        if (isReadOnly(storeId)) {
            throw new IllegalStateException("Assembly pattern store is read-only: " + storeId);
        }
        try {
            ByteArrayOutputStream payloadBytes = new ByteArrayOutputStream(256);
            DataOutputStream payload = new DataOutputStream(payloadBytes);
            payload.writeInt(WAL_VERSION);
            payload.writeInt(1);
            payload.writeByte(op);
            payload.writeInt(slot);
            if (op == OP_ADD && record != null) {
                writeRecord(payload, record);
            }
            payload.flush();
            byte[] frame = payloadBytes.toByteArray();
            CRC32 crc = new CRC32();
            crc.update(frame);

            File wal = walFor(world, storeId);
            try (DataOutputStream out = new DataOutputStream(new FileOutputStream(wal, true))) {
                out.writeInt(frame.length | WAL_CRC_FLAG);
                out.writeInt((int) crc.getValue());
                out.write(frame);
                out.flush();
            }
        } catch (IOException e) {
            AE2Enhanced.LOGGER.error("[AE2E] Failed to append assembly WAL for {}: {}",
                    storeId, e.toString());
        }
    }

    public static boolean save(@Nullable World world, @Nonnull UUID storeId,
                               @Nonnull AssemblyPatternIndex index) {
        if (isReadOnly(storeId)) {
            AE2Enhanced.LOGGER.error("[AE2E] 只读装配样板库拒绝 checkpoint: {}", storeId);
            return false;
        }
        File file = fileFor(world, storeId);
        File tmp = new File(file.getAbsolutePath() + ".tmp");
        try {
            Files.createDirectories(file.toPath().getParent());
            try (DataOutputStream out = new DataOutputStream(
                    new DeflaterOutputStream(new FileOutputStream(tmp)))) {
                out.writeInt(MAGIC);
                out.writeInt(VERSION);
                out.writeLong(index.revision());
                out.writeInt(index.capacity());
                int recordCount = 0;
                for (int id = 0; id < index.recordCount(); id++) {
                    if (index.recordById(id) != null) {
                        recordCount++;
                    }
                }
                out.writeInt(recordCount);
                for (int id = 0; id < index.recordCount(); id++) {
                    AssemblyPatternRecord record = index.recordById(id);
                    if (record == null) {
                        continue;
                    }
                    out.writeInt(id);
                    writeRecord(out, record);
                }
                int used = 0;
                for (int slot = 0; slot < index.capacity(); slot++) {
                    if (index.recordIdAt(slot) >= 0) {
                        used++;
                    }
                }
                out.writeInt(used);
                for (int slot = 0; slot < index.capacity(); slot++) {
                    int recordId = index.recordIdAt(slot);
                    if (recordId < 0) {
                        continue;
                    }
                    out.writeInt(slot);
                    out.writeInt(recordId);
                }
            }
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            deleteWal(walFor(world, storeId));
            return true;
        } catch (IOException e) {
            AE2Enhanced.LOGGER.error("[AE2E] Failed to write assembly pattern store {}: {}",
                    file.getAbsolutePath(), e.toString());
            return false;
        }
    }

    private static void replayWal(File wal, AssemblyPatternIndex index, UUID storeId) {
        long validLength = 0L;
        try (DataInputStream in = new DataInputStream(new FileInputStream(wal))) {
            while (true) {
                int header;
                try {
                    header = in.readInt();
                } catch (EOFException end) {
                    long remaining = wal.length() - validLength;
                    if (remaining > 0) {
                        truncateWalTail(wal, validLength);
                    }
                    return;
                }
                boolean hasCrc = (header & WAL_CRC_FLAG) != 0;
                int length = header & WAL_LENGTH_MASK;
                if (length <= 0 || length > MAX_WAL_FRAME) {
                    markReadOnly(storeId, "非法 WAL 帧长度 " + length);
                    return;
                }
                int expectedCrc = 0;
                byte[] frame = new byte[length];
                try {
                    if (hasCrc) {
                        expectedCrc = in.readInt();
                    }
                    in.readFully(frame);
                } catch (EOFException incomplete) {
                    truncateWalTail(wal, validLength);
                    return;
                }
                if (hasCrc) {
                    CRC32 crc = new CRC32();
                    crc.update(frame);
                    if ((int) crc.getValue() != expectedCrc) {
                        markReadOnly(storeId, "WAL CRC32 不匹配");
                        return;
                    }
                }
                try {
                    DataInputStream entry = new DataInputStream(new ByteArrayInputStream(frame));
                    int version = entry.readInt();
                    if (version != VERSION && version != WAL_VERSION) {
                        markReadOnly(storeId, "不支持的 WAL 版本 " + version);
                        return;
                    }
                    if (version == WAL_VERSION && entry.readInt() != 1) {
                        markReadOnly(storeId, "WAL 批量计数与帧内容不符");
                        return;
                    }
                    byte op = entry.readByte();
                    int slot = entry.readInt();
                    if (op == OP_ADD) {
                        AssemblyPatternRecord record = readRecord(entry);
                        if (slot < 0) {
                            markReadOnly(storeId, "WAL 槽位为负");
                            return;
                        }
                        if (slot >= index.capacity()) {
                            index.setCapacity(slot + 1);
                        }
                        index.add(slot, record);
                    } else if (op == OP_REMOVE) {
                        index.remove(slot);
                    } else {
                        markReadOnly(storeId, "未知 WAL 操作 " + op);
                        return;
                    }
                    if (entry.available() != 0) {
                        markReadOnly(storeId, "WAL 帧存在尾随字节");
                        return;
                    }
                    validLength = wal.length() - in.available();
                } catch (IOException | RuntimeException malformed) {
                    markReadOnly(storeId, "WAL 帧解析失败: " + malformed);
                    return;
                }
            }
        } catch (IOException e) {
            markReadOnly(storeId, "WAL 读取失败: " + e);
        }
    }

    private static void markReadOnly(UUID storeId, String reason) {
        READ_ONLY_STORES.add(storeId);
        AE2Enhanced.LOGGER.error("[AE2E] Assembly store {} 已进入只读安全模式: {}", storeId, reason);
    }

    private static void truncateWalTail(File wal, long validLength) {
        try (FileChannel channel = new FileOutputStream(wal, true).getChannel()) {
            if (channel.size() > validLength) {
                channel.truncate(validLength);
                channel.force(true);
                AE2Enhanced.LOGGER.warn("[AE2E] 已截断装配 WAL 未确认尾部 @{}: {}", validLength, wal);
            }
        } catch (IOException e) {
            AE2Enhanced.LOGGER.error("[AE2E] 无法截断装配 WAL 尾部: {}", wal, e);
        }
    }

    private static void deleteWal(File wal) {
        if (wal.exists() && !wal.delete()) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to delete assembly WAL {}", wal);
        }
    }

    private static void quarantine(File file) {
        if (!file.isFile()) {
            return;
        }
        File target = new File(file.getAbsolutePath() + ".corrupt-" + System.currentTimeMillis());
        try {
            Files.move(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            AE2Enhanced.LOGGER.warn("[AE2E] Quarantined corrupt assembly store {}", target.getAbsolutePath());
        } catch (IOException e) {
            AE2Enhanced.LOGGER.error("[AE2E] Failed to quarantine assembly store {}: {}",
                    file.getAbsolutePath(), e.toString());
        }
    }

    private static void writeRecord(DataOutputStream out, AssemblyPatternRecord record) throws IOException {
        out.writeLong(record.keyHigh());
        out.writeLong(record.keyLow());
        int flags = (record.isCraftable() ? 1 : 0)
                | (record.canSubstitute() ? 2 : 0)
                | (record.isVirtual() ? 4 : 0)
                | (record.isFluid() ? 8 : 0);
        out.writeByte(flags);
        writeBytes(out, record.patternBytes());
        writeBytes(out, record.arraysBytes());
    }

    @Nonnull
    private static AssemblyPatternRecord readRecord(DataInputStream in) throws IOException {
        long high = in.readLong();
        long low = in.readLong();
        int flags = in.readByte();
        byte[] patternBytes = readBytes(in);
        byte[] arraysBytes = readBytes(in);
        return AssemblyPatternRecord.createStored(high, low,
                (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0, (flags & 8) != 0,
                patternBytes, arraysBytes);
    }

    @Nonnull
    private static byte[] readBytes(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > MAX_RECORD_BYTES) {
            throw new IOException("Invalid assembly record length " + length);
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return bytes;
    }

    private static void writeBytes(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
    }
}
