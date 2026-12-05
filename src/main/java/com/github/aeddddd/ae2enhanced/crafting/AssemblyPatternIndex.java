package com.github.aeddddd.ae2enhanced.crafting;

import net.minecraft.item.ItemStack;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.*;
import java.util.function.Consumer;

/**
 * 装配枢纽样板索引：槽位表 + 128-bit key 开放寻址表 + 唯一记录表.
 *
 * <p>不维护输出/输入反向索引。{@code provideCrafting} 遍历唯一代表记录；
 * 一键优化/压缩时才扫描槽位表。槽位可以引用同一记录（完全相同 NBT），
 * 也可以各自持有同 key 但不同 NBT 的独立记录，保证取出时物品守恒。</p>
 *
 * <p>索引是服务端主线程对象；所有方法均非线程安全。</p>
 */
public final class AssemblyPatternIndex {

    private static final int NO_RECORD = -1;

    private final List<AssemblyPatternRecord> records = new ArrayList<>();
    private final List<Integer> freeIds = new ArrayList<>();
    private final KeyTable keyTable = new KeyTable();
    private int[] slotToRecord = new int[0];
    private int slotCapacity;
    private int occupied;
    private long revision;

    public AssemblyPatternIndex(int initialCapacity) {
        setCapacity(initialCapacity);
    }

    public int capacity() {
        return slotCapacity;
    }

    public int occupied() {
        return occupied;
    }

    public long revision() {
        return revision;
    }

    /** 仅供持久化回放恢复文件中的版本号。 */
    public void setRevision(long revision) {
        this.revision = revision;
    }

    public void setCapacity(int capacity) {
        int next = Math.max(0, capacity);
        if (next > slotToRecord.length) {
            int[] grown = new int[next];
            System.arraycopy(slotToRecord, 0, grown, 0, slotToRecord.length);
            Arrays.fill(grown, slotToRecord.length, next, NO_RECORD);
            slotToRecord = grown;
        }
        this.slotCapacity = next;
        this.revision++;
    }

    @Nullable
    public AssemblyPatternRecord recordAt(int slot) {
        if (slot < 0 || slot >= slotCapacity) {
            return null;
        }
        int id = slotToRecord[slot];
        return id == NO_RECORD ? null : records.get(id);
    }

    @Nonnull
    public ItemStack patternAt(int slot) {
        AssemblyPatternRecord record = recordAt(slot);
        return record == null ? ItemStack.EMPTY : record.patternCopy();
    }

    /**
     * 在指定槽位放入样板记录.
     *
     * @return 槽位非法或容量不足时为 false
     */
    public boolean add(int slot, @Nonnull AssemblyPatternRecord record) {
        if (slot < 0 || slot >= slotCapacity) {
            return false;
        }
        if (slotToRecord[slot] != NO_RECORD) {
            remove(slot);
        }

        int existingId = keyTable.find(record.keyHigh(), record.keyLow());
        int id;
        if (existingId != NO_RECORD) {
            AssemblyPatternRecord existing = records.get(existingId);
            if (existing != null && existing.sameContent(record)) {
                existing.refCount++;
                id = existingId;
            } else {
                id = allocate(record);
                record.refCount = 1;
                if (existing == null) {
                    keyTable.put(record.keyHigh(), record.keyLow(), id);
                }
                // 否则 keyTable 保持已有代表；新记录只作为同 key 的独立 NBT 副本。
            }
        } else {
            id = allocate(record);
            record.refCount = 1;
            keyTable.put(record.keyHigh(), record.keyLow(), id);
        }

        slotToRecord[slot] = id;
        occupied++;
        revision++;
        return true;
    }

    private int allocate(@Nonnull AssemblyPatternRecord record) {
        if (!freeIds.isEmpty()) {
            int id = freeIds.remove(freeIds.size() - 1);
            records.set(id, record);
            return id;
        }
        records.add(record);
        return records.size() - 1;
    }

    /**
     * 删除后把末尾记录搬到空槽，保持槽位连续；稀疏索引或空操作返回 false.
     *
     * <p>调用前提：删除前槽位连续（0..n-1）。删掉一个后仍然占用 0..n-1 中除空洞外的位置，
     * 因此末尾记录在 {@code occupied}（删除后的数量）处.</p>
     */
    public boolean fillGap(int slot) {
        int last = occupied;
        if (slot < 0 || slot >= last || last >= slotCapacity) {
            return false;
        }
        int lastId = slotToRecord[last];
        if (lastId == NO_RECORD) {
            return false;
        }
        slotToRecord[slot] = lastId;
        slotToRecord[last] = NO_RECORD;
        revision++;
        return true;
    }


    @Nonnull
    public ItemStack remove(int slot) {
        if (slot < 0 || slot >= slotCapacity) {
            return ItemStack.EMPTY;
        }
        int id = slotToRecord[slot];
        if (id == NO_RECORD) {
            return ItemStack.EMPTY;
        }
        AssemblyPatternRecord record = records.get(id);
        if (record == null) {
            slotToRecord[slot] = NO_RECORD;
            return ItemStack.EMPTY;
        }
        ItemStack result = record.patternCopy();
        slotToRecord[slot] = NO_RECORD;
        occupied--;
        revision++;
        record.refCount--;
        if (record.refCount <= 0) {
            records.set(id, null);
            freeIds.add(id);
            if (keyTable.find(record.keyHigh(), record.keyLow()) == id) {
                int replacement = findRecordWithKey(record.keyHigh(), record.keyLow());
                if (replacement == NO_RECORD) {
                    keyTable.remove(record.keyHigh(), record.keyLow());
                } else {
                    keyTable.setValue(record.keyHigh(), record.keyLow(), replacement);
                }
            }
        }
        return result;
    }

    private int findRecordWithKey(long high, long low) {
        for (int i = 0; i < records.size(); i++) {
            AssemblyPatternRecord record = records.get(i);
            if (record != null && record.keyHigh() == high && record.keyLow() == low) {
                return i;
            }
        }
        return NO_RECORD;
    }

    @Nonnull
    public List<AssemblyPatternRecord> uniqueRecords() {
        List<AssemblyPatternRecord> result = new ArrayList<>();
        forEachUnique(result::add);
        return result;
    }

    public void forEachUnique(@Nonnull Consumer<AssemblyPatternRecord> consumer) {
        for (int i = 0; i < records.size(); i++) {
            AssemblyPatternRecord record = records.get(i);
            if (record != null && keyTable.find(record.keyHigh(), record.keyLow()) == i) {
                consumer.accept(record);
            }
        }
    }

    /**
     * 一键优化：同一 key 仅保留最低槽位，移除多余槽位并返还对应样板。
     *
     * @return 移除的槽位数
     */
    public int optimize(@Nonnull Consumer<ItemStack> removedReceiver) {
        Set<AssemblyPatternKey> seen = new HashSet<>();
        int removed = 0;
        for (int slot = 0; slot < slotCapacity; slot++) {
            AssemblyPatternRecord record = recordAt(slot);
            if (record == null) {
                continue;
            }
            AssemblyPatternKey key = AssemblyPatternKey.fromRaw(record.keyHigh(), record.keyLow());
            if (seen.add(key)) {
                continue;
            }
            ItemStack item = remove(slot);
            if (!item.isEmpty()) {
                removedReceiver.accept(item);
            }
            removed++;
        }
        if (removed > 0) {
            compact();
        }
        return removed;
    }

    /** 将非空槽位压缩到最低编号，返回移动后的占用量。 */
    public int compact() {
        int[] compacted = new int[slotCapacity];
        Arrays.fill(compacted, NO_RECORD);
        int write = 0;
        for (int read = 0; read < slotCapacity; read++) {
            int id = slotToRecord[read];
            if (id != NO_RECORD) {
                compacted[write++] = id;
            }
        }
        slotToRecord = compacted;
        revision++;
        return write;
    }

    public void clear() {
        records.clear();
        freeIds.clear();
        keyTable.clear();
        Arrays.fill(slotToRecord, NO_RECORD);
        occupied = 0;
        revision++;
    }

    /** 供持久化/调试使用：按槽位返回记录 id，空槽为 -1。 */
    public int recordIdAt(int slot) {
        if (slot < 0 || slot >= slotCapacity) {
            return NO_RECORD;
        }
        return slotToRecord[slot];
    }

    public int recordCount() {
        return records.size();
    }

    @Nullable
    public AssemblyPatternRecord recordById(int id) {
        if (id < 0 || id >= records.size()) {
            return null;
        }
        return records.get(id);
    }

    private static final class KeyTable {
        private static final byte EMPTY = 0;
        private static final byte USED = 1;
        private static final byte TOMB = 2;

        private long[] high = new long[16];
        private long[] low = new long[16];
        private int[] value = new int[16];
        private byte[] state = new byte[16];
        private int mask = 15;
        private int used;
        private int tombstones;

        private static int mix(long h, long l) {
            long z = h * 0x9E3779B97F4A7C15L ^ l;
            z ^= z >>> 33;
            z *= 0xFF51AFD7ED558CCDL;
            z ^= z >>> 33;
            return (int) z;
        }

        int find(long h, long l) {
            int index = mix(h, l) & mask;
            while (state[index] != EMPTY) {
                if (state[index] == USED && high[index] == h && low[index] == l) {
                    return value[index];
                }
                index = (index + 1) & mask;
            }
            return NO_RECORD;
        }

        void put(long h, long l, int id) {
            if ((used + tombstones + 1) * 3 >= (mask + 1) * 2) {
                rehash((mask + 1) * 2);
            }
            insert(h, l, id);
        }

        void setValue(long h, long l, int id) {
            int index = mix(h, l) & mask;
            while (state[index] != EMPTY) {
                if (state[index] == USED && high[index] == h && low[index] == l) {
                    value[index] = id;
                    return;
                }
                index = (index + 1) & mask;
            }
            put(h, l, id);
        }

        void remove(long h, long l) {
            int index = mix(h, l) & mask;
            while (state[index] != EMPTY) {
                if (state[index] == USED && high[index] == h && low[index] == l) {
                    state[index] = TOMB;
                    used--;
                    tombstones++;
                    if (used > 0 && tombstones > used) {
                        rehash(mask + 1);
                    }
                    return;
                }
                index = (index + 1) & mask;
            }
        }

        void clear() {
            high = new long[16];
            low = new long[16];
            value = new int[16];
            state = new byte[16];
            mask = 15;
            used = 0;
            tombstones = 0;
        }

        private void insert(long h, long l, int id) {
            int index = mix(h, l) & mask;
            int firstTomb = -1;
            while (state[index] != EMPTY) {
                if (state[index] == USED && high[index] == h && low[index] == l) {
                    value[index] = id;
                    return;
                }
                if (state[index] == TOMB && firstTomb == -1) {
                    firstTomb = index;
                }
                index = (index + 1) & mask;
            }
            int target = firstTomb == -1 ? index : firstTomb;
            if (state[target] == TOMB) {
                tombstones--;
            }
            state[target] = USED;
            high[target] = h;
            low[target] = l;
            value[target] = id;
            used++;
        }

        private void rehash(int newSize) {
            int size = 16;
            while (size < newSize) {
                size <<= 1;
            }
            long[] oldHigh = high;
            long[] oldLow = low;
            int[] oldValue = value;
            byte[] oldState = state;
            high = new long[size];
            low = new long[size];
            value = new int[size];
            state = new byte[size];
            mask = size - 1;
            used = 0;
            tombstones = 0;
            for (int i = 0; i < oldState.length; i++) {
                if (oldState[i] == USED) {
                    insert(oldHigh[i], oldLow[i], oldValue[i]);
                }
            }
        }
    }


    }
