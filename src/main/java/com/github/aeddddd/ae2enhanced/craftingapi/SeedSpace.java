package com.github.aeddddd.ae2enhanced.craftingapi;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import appeng.api.config.Actionable;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.data.IAEItemStack;

/** CPU 作用域的样板催化种子库存；首次完整提取后，后续执行可约化自输入。 */
public final class SeedSpace {
    private final Map<SeedKey, IAEItemStack> seeds = new HashMap<>();
    private boolean rollbackFailed;

    private static Map<IAEItemStack, Long> requiredSeeds(ICraftingPatternDetails pattern,
            Map<IAEItemStack, Long> variant, Map<IAEItemStack, Long> inputs, Map<IAEItemStack, Long> outputs,
            Map<IAEItemStack, Long> returns) {
        Map<IAEItemStack, Long> net = new HashMap<>();
        for (Map.Entry<IAEItemStack, Long> entry : outputs.entrySet()) {
            net.merge(canon(entry.getKey()), entry.getValue(), Long::sum);
        }
        for (Map.Entry<IAEItemStack, Long> entry : returns.entrySet()) {
            net.merge(canon(entry.getKey()), entry.getValue(), Long::sum);
        }
        for (Map.Entry<IAEItemStack, Long> entry : inputs.entrySet()) {
            net.merge(canon(entry.getKey()), -entry.getValue(), Long::sum);
        }
        Map<IAEItemStack, Long> required = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, Long> entry : inputs.entrySet()) {
            IAEItemStack key = canon(entry.getKey());
            if (net.getOrDefault(key, 0L) > 0) {
                required.put(key, entry.getValue());
            }
        }
        return required;
    }

    private static IAEItemStack canon(IAEItemStack stack) {
        IAEItemStack copy = stack.copy();
        copy.reset();
        return copy;
    }

    public boolean ensureSeeds(IMEInventory<IAEItemStack> inventory, IActionSource source,
            ICraftingPatternDetails pattern, Map<IAEItemStack, Long> variant, Map<IAEItemStack, Long> inputs,
            Map<IAEItemStack, Long> outputs, Map<IAEItemStack, Long> returns) {
        if (this.rollbackFailed) {
            throw new IllegalStateException("种子空间此前回滚失败，禁止继续使用");
        }
        Map<IAEItemStack, Long> required = requiredSeeds(pattern, variant, inputs, outputs, returns);
        if (required.isEmpty() || hasAll(pattern, variant, required)) {
            return !required.isEmpty();
        }
        Map<SeedKey, IAEItemStack> previous = new HashMap<>();
        Map<SeedKey, IAEItemStack> extracted = new LinkedHashMap<>();
        try {
            for (Map.Entry<IAEItemStack, Long> entry : required.entrySet()) {
                SeedKey key = new SeedKey(pattern, variant, entry.getKey());
                IAEItemStack existing = this.seeds.get(key);
                long owned = existing == null ? 0L : existing.getStackSize();
                if (owned >= entry.getValue()) {
                    continue;
                }
                previous.put(key, existing == null ? null : existing.copy());
                IAEItemStack request = entry.getKey().copy();
                request.setStackSize(entry.getValue() - owned);
                IAEItemStack got = inventory.extractItems(request, Actionable.MODULATE, source);
                long amount = got == null ? 0L : got.getStackSize();
                if (amount > 0) {
                    extracted.put(key, got.copy());
                }
                if (amount < request.getStackSize()) {
                    rollback(inventory, source, previous, extracted);
                    return false;
                }
                if (existing == null) {
                    this.seeds.put(key, got.copy());
                } else {
                    existing.incStackSize(amount);
                }
            }
            return true;
        } catch (RuntimeException e) {
            if (!this.rollbackFailed) {
                rollback(inventory, source, previous, extracted);
            }
            throw e;
        }
    }

    public Map<IAEItemStack, Long> reducedInputs(ICraftingPatternDetails pattern, Map<IAEItemStack, Long> variant,
            Map<IAEItemStack, Long> inputs, Map<IAEItemStack, Long> outputs, Map<IAEItemStack, Long> returns) {
        if (this.rollbackFailed) {
            throw new IllegalStateException("种子空间此前回滚失败，禁止继续约化");
        }
        Map<IAEItemStack, Long> required = requiredSeeds(pattern, variant, inputs, outputs, returns);
        if (required.isEmpty() || !hasAll(pattern, variant, required)) {
            return Collections.unmodifiableMap(new LinkedHashMap<>(inputs));
        }
        Map<IAEItemStack, Long> reduced = new LinkedHashMap<>(inputs);
        for (Map.Entry<IAEItemStack, Long> entry : required.entrySet()) {
            IAEItemStack key = entry.getKey();
            long remaining = reduced.getOrDefault(key, 0L) - entry.getValue();
            if (remaining == 0) {
                reduced.remove(key);
            } else if (remaining > 0) {
                reduced.put(key, remaining);
            } else {
                throw new IllegalStateException("种子约化后的输入为负");
            }
        }
        return Collections.unmodifiableMap(reduced);
    }

    public boolean contains(ICraftingPatternDetails pattern, Map<IAEItemStack, Long> variant, IAEItemStack key,
            long amount) {
        if (this.rollbackFailed) {
            throw new IllegalStateException("种子空间此前回滚失败，禁止查询");
        }
        IAEItemStack seed = this.seeds.get(new SeedKey(pattern, variant, key));
        return seed != null && seed.getStackSize() >= amount;
    }

    public boolean isFailed() {
        return this.rollbackFailed;
    }

    public Map<SeedKey, IAEItemStack> snapshot() {
        Map<SeedKey, IAEItemStack> result = new LinkedHashMap<>();
        for (Map.Entry<SeedKey, IAEItemStack> entry : this.seeds.entrySet()) {
            result.put(entry.getKey(), entry.getValue().copy());
        }
        return Collections.unmodifiableMap(result);
    }

    private boolean hasAll(ICraftingPatternDetails pattern, Map<IAEItemStack, Long> variant,
            Map<IAEItemStack, Long> required) {
        for (Map.Entry<IAEItemStack, Long> entry : required.entrySet()) {
            SeedKey key = new SeedKey(pattern, variant, entry.getKey());
            IAEItemStack seed = this.seeds.get(key);
            if (seed == null || seed.getStackSize() < entry.getValue()) {
                return false;
            }
        }
        return true;
    }

    private void rollback(IMEInventory<IAEItemStack> inventory, IActionSource source,
            Map<SeedKey, IAEItemStack> previous, Map<SeedKey, IAEItemStack> extracted) {
        for (IAEItemStack value : extracted.values()) {
            IAEItemStack leftover = inventory.injectItems(value, Actionable.MODULATE, source);
            if (leftover != null && leftover.getStackSize() > 0) {
                this.rollbackFailed = true;
            }
        }
        for (Map.Entry<SeedKey, IAEItemStack> entry : previous.entrySet()) {
            if (entry.getValue() == null) {
                this.seeds.remove(entry.getKey());
            } else {
                this.seeds.put(entry.getKey(), entry.getValue());
            }
        }
        if (this.rollbackFailed) {
            throw new IllegalStateException("种子回滚被库存拒绝，空间已锁死");
        }
    }

    public static final class SeedKey {
        private final ICraftingPatternDetails pattern;
        private final Map<IAEItemStack, Long> variant;
        private final IAEItemStack resource;

        SeedKey(ICraftingPatternDetails pattern, Map<IAEItemStack, Long> variant, IAEItemStack resource) {
            this.pattern = pattern;
            this.variant = Collections.unmodifiableMap(new LinkedHashMap<>(variant));
            this.resource = canon(resource);
        }

        public ICraftingPatternDetails pattern() {
            return this.pattern;
        }

        public Map<IAEItemStack, Long> variant() {
            return this.variant;
        }

        public IAEItemStack resource() {
            return this.resource.copy();
        }

        @Override
        public int hashCode() {
            return 31 * (31 * System.identityHashCode(this.pattern) + this.variant.hashCode()) + this.resource.hashCode();
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof SeedKey)) {
                return false;
            }
            SeedKey that = (SeedKey) other;
            return this.pattern == that.pattern && this.variant.equals(that.variant) && this.resource.equals(that.resource);
        }
    }
}
