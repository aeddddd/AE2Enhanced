package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStockSource;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

import java.util.*;

/** 多来源整单预提事务；短取和回滚失败都保留可持久化的实物余量。 */
public final class HugeCraftingStockPort {
    private HugeCraftingStockPort() {
    }

    public static Transaction prefetch(Map<ResourceKey, HugeCount> requirements,
            List<HugeStockSource> sources, IActionSource actionSource) {
        Map<ResourceKey, HugeCount> missing = new TreeMap<>();
        Map<ResourceKey, List<Allocation>> allocations = new TreeMap<>();
        for (Map.Entry<ResourceKey, HugeCount> required : requirements.entrySet()) {
            HugeCount remaining = required.getValue();
            IAEItemStack template = appeng.util.item.AEItemStack.fromItemStack(required.getKey().toItemStack());
            if (template == null) {
                missing.put(required.getKey(), remaining);
                continue;
            }
            List<Allocation> selected = new ArrayList<>();
            for (HugeStockSource source : sources) {
                HugeCount allocation = source.stock(template).min(remaining);
                if (allocation.isZero()) continue;
                selected.add(new Allocation(source, template, allocation));
                remaining = remaining.subtract(allocation);
                if (remaining.isZero()) break;
            }
            if (!remaining.isZero()) missing.put(required.getKey(), remaining);
            allocations.put(required.getKey(), selected);
        }
        if (!missing.isEmpty()) {
            return new Transaction(false, new HugeCpuInventory(), missing, Collections.emptyMap());
        }

        HugeCpuInventory recovery = new HugeCpuInventory();
        List<Allocation> extracted = new ArrayList<>();
        for (List<Allocation> selected : allocations.values()) {
            for (Allocation allocation : selected) {
                HugeCount actual;
                try {
                    actual = allocation.source.extractStock(allocation.template, allocation.amount,
                            Actionable.MODULATE, actionSource);
                } catch (RuntimeException exception) {
                    Map<ResourceKey, HugeCount> rejected = rollback(extracted, recovery, actionSource);
                    return new Transaction(false, recovery,
                            Collections.singletonMap(allocation.key(), allocation.amount), rejected);
                }
                if (actual.compareTo(allocation.amount) > 0) {
                    extracted.add(new Allocation(allocation.source, allocation.template, actual));
                    Map<ResourceKey, HugeCount> rejected = rollback(extracted, recovery, actionSource);
                    return new Transaction(false, recovery,
                            Collections.singletonMap(allocation.key(), allocation.amount), rejected);
                }
                if (actual.equals(allocation.amount)) {
                    extracted.add(new Allocation(allocation.source, allocation.template, actual));
                    continue;
                }
                if (!actual.isZero()) {
                    extracted.add(new Allocation(allocation.source, allocation.template, actual));
                }
                Map<ResourceKey, HugeCount> rejected = rollback(extracted, recovery, actionSource);
                return new Transaction(false, recovery,
                        Collections.singletonMap(allocation.key(), allocation.amount.subtract(actual)), rejected);
            }
        }

        HugeCpuInventory inventory = new HugeCpuInventory();
        for (Allocation allocation : extracted) {
            HugeCount rejected = inventory.injectStock(allocation.template, allocation.amount, actionSource);
            if (!rejected.isZero()) {
                throw new IllegalStateException("CPU 库存拒绝已经实提的物品");
            }
        }
        return new Transaction(true, inventory, Collections.emptyMap(), Collections.emptyMap());
    }

    private static Map<ResourceKey, HugeCount> rollback(List<Allocation> extracted,
            HugeCpuInventory recovery, IActionSource source) {
        Map<ResourceKey, HugeCount> rejected = new TreeMap<>();
        Collections.reverse(extracted);
        for (Allocation allocation : extracted) {
            HugeCount remainder = allocation.source.injectStock(allocation.template, allocation.amount, source);
            if (remainder.isZero()) continue;
            ResourceKey key = allocation.key();
            rejected.merge(key, remainder, HugeCount::add);
            HugeCount unrecoverable = recovery.injectStock(allocation.template, remainder, source);
            if (!unrecoverable.isZero()) throw new IllegalStateException("无法保存回滚拒收余量");
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(rejected));
    }

    public static final class Transaction {
        private final boolean committed;
        private final HugeCpuInventory inventory;
        private final Map<ResourceKey, HugeCount> missing;
        private final Map<ResourceKey, HugeCount> rollbackRejected;

        private Transaction(boolean committed, HugeCpuInventory inventory, Map<ResourceKey, HugeCount> missing,
                Map<ResourceKey, HugeCount> rollbackRejected) {
            this.committed = committed;
            this.inventory = inventory;
            this.missing = Collections.unmodifiableMap(new TreeMap<>(missing));
            this.rollbackRejected = rollbackRejected;
        }

        public boolean committed() {
            return committed;
        }

        /** 成功是整单库存；失败时是必须持久保留的回滚拒收余量。 */
        public HugeCpuInventory inventory() {
            return inventory;
        }

        public Map<ResourceKey, HugeCount> missing() {
            return missing;
        }

        public Map<ResourceKey, HugeCount> rollbackRejected() {
            return rollbackRejected;
        }
    }

    private static final class Allocation {
        private final HugeStockSource source;
        private final IAEItemStack template;
        private final HugeCount amount;

        private Allocation(HugeStockSource source, IAEItemStack template, HugeCount amount) {
            this.source = source;
            this.template = template;
            this.amount = amount;
        }

        private ResourceKey key() {
            ResourceKey key = ResourceKey.from(template);
            if (key == null) throw new IllegalStateException("库存模板缺少资源身份");
            return key;
        }
    }
}
