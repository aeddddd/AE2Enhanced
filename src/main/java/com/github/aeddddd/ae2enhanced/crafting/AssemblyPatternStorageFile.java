package com.github.aeddddd.ae2enhanced.crafting;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLCommonHandler;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.*;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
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
            replayWal(wal, index);
        }
        return index;
    }

    public static void appendAdd(@Nullable World world, @Nonnull UUID storeId,
                                 int slot, @Nonnull AssemblyPatternRecord record) {
        append(world, storeId, OP_ADD, slot, record);
    }

    public static void appendRemove(@Nullable World world, @Nonnull UUID storeId, int slot) {
        append(world, storeId, OP_REMOVE, slot, null);
    }

    private static void append(@Nullable World world, @Nonnull UUID storeId,
                               byte op, int slot, @Nullable AssemblyPatternRecord record) {
        try {
            ByteArrayOutputStream payloadBytes = new ByteArrayOutputStream(256);
            DataOutputStream payload = new DataOutputStream(payloadBytes);
            payload.writeInt(VERSION);
            payload.writeByte(op);
            payload.writeInt(slot);
            if (op == OP_ADD && record != null) {
                writeRecord(payload, record);
            }
            payload.flush();
            byte[] frame = payloadBytes.toByteArray();

            File wal = walFor(world, storeId);
            try (DataOutputStream out = new DataOutputStream(new FileOutputStream(wal, true))) {
                out.writeInt(frame.length);
                out.write(frame);
            }
        } catch (IOException e) {
            AE2Enhanced.LOGGER.error("[AE2E] Failed to append assembly WAL for {}: {}",
                    storeId, e.toString());
        }
    }

    public static boolean save(@Nullable World world, @Nonnull UUID storeId,
                               @Nonnull AssemblyPatternIndex index) {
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
                int used = index.occupied();
                out.writeInt(used);
                int written = 0;
                for (int slot = 0; slot < index.capacity() && written < used; slot++) {
                    int recordId = index.recordIdAt(slot);
                    if (recordId < 0) {
                        continue;
                    }
                    out.writeInt(slot);
                    out.writeInt(recordId);
                    written++;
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

    public static boolean delete(@Nullable World world, @Nonnull UUID storeId) {
        File file = fileFor(world, storeId);
        boolean ok = true;
        if (file.exists() && !file.delete()) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to delete assembly pattern store {}", file);
            ok = false;
        }
        deleteWal(walFor(world, storeId));
        return ok;
    }

    private static void replayWal(File wal, AssemblyPatternIndex index) {
        try (DataInputStream in = new DataInputStream(new FileInputStream(wal))) {
            while (true) {
                int length;
                try {
                    length = in.readInt();
                } catch (EOFException end) {
                    return;
                }
                if (length <= 0 || length > MAX_WAL_FRAME) {
                    AE2Enhanced.LOGGER.warn("[AE2E] Corrupt assembly WAL frame length {}; stopping replay", length);
                    return;
                }
                byte[] frame = new byte[length];
                in.readFully(frame);
                DataInputStream entry = new DataInputStream(new ByteArrayInputStream(frame));
                int version = entry.readInt();
                if (version != VERSION) {
                    AE2Enhanced.LOGGER.warn("[AE2E] Unsupported assembly WAL version {}; stopping replay", version);
                    return;
                }
                byte op = entry.readByte();
                int slot = entry.readInt();
                if (op == OP_ADD) {
                    AssemblyPatternRecord record = readRecord(entry);
                    if (slot < 0) continue;
                    if (slot >= index.capacity()) {
                        index.setCapacity(slot + 1);
                    }
                    index.add(slot, record);
                } else if (op == OP_REMOVE) {
                    index.remove(slot);
                }
            }
        } catch (IOException e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to replay assembly WAL {}: {}",
                    wal.getAbsolutePath(), e.toString());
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
