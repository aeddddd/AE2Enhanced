package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeProjection;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

/** Central 虚拟卡读取 Huge CPU 库存的 AE2 适配器。 */
public final class HugeCpuInventoryAEAdapter implements IMEInventory<IAEItemStack> {
    private final HugeCpuInventory inventory;

    public HugeCpuInventoryAEAdapter(HugeCpuInventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public IAEItemStack injectItems(IAEItemStack input, Actionable type, IActionSource source) {
        if (input == null || input.getStackSize() <= 0L) {
            return null;
        }
        HugeCount amount = HugeProjection.fromStack(input);
        HugeCount rejected = type == Actionable.SIMULATE ? HugeCount.ZERO : inventory.injectStock(input, amount, source);
        return leftover(input, rejected);
    }

    @Override
    public IAEItemStack extractItems(IAEItemStack request, Actionable type, IActionSource source) {
        if (request == null || request.getStackSize() <= 0L) {
            return null;
        }
        HugeCount extracted = inventory.extractStock(request, HugeProjection.fromStack(request), type, source);
        if (extracted.isZero()) {
            return null;
        }
        IAEItemStack result = request.copy();
        result.setStackSize(extracted.toLongSaturated());
        if (result instanceof HugeStackView) {
            ((HugeStackView) result).ae2e$setHugeCount(extracted);
        }
        return result;
    }

    @Override
    public IItemList<IAEItemStack> getAvailableItems(IItemList<IAEItemStack> out) {
        for (java.util.Map.Entry<ResourceKey, HugeCount> entry : inventory.snapshot().entrySet()) {
            IAEItemStack stack = appeng.util.item.AEItemStack.fromItemStack(entry.getKey().toItemStack());
            if (stack == null) {
                continue;
            }
            stack.setStackSize(entry.getValue().toLongSaturated());
            if (stack instanceof HugeStackView) {
                ((HugeStackView) stack).ae2e$setHugeCount(entry.getValue());
            }
            out.add(stack);
        }
        return out;
    }

    @Override
    public IItemStorageChannel getChannel() {
        return AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
    }

    private static IAEItemStack leftover(IAEItemStack input, HugeCount rejected) {
        if (rejected.isZero()) {
            return null;
        }
        IAEItemStack leftover = input.copy();
        leftover.setStackSize(rejected.toLongSaturated());
        if (leftover instanceof HugeStackView) {
            ((HugeStackView) leftover).ae2e$setHugeCount(rejected);
        }
        return leftover;
    }
}
