package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class AssemblyBatchSupport {

    private AssemblyBatchSupport() {
    }

    public static long checkedAmount(long perOperation, long operations) {
        if (perOperation <= 0 || operations <= 0) {
            throw new ArithmeticException("Batch operands must be positive");
        }
        return Math.multiplyExact(perOperation, operations);
    }

    /** 批次总量按 Huge 计算；任一操作数非正时拒绝，不做饱和掩盖。 */
    public static HugeCount checkedAmountHuge(long perOperation, HugeCount operations) {
        if (perOperation <= 0L) {
            throw new ArithmeticException("Batch operands must be positive");
        }
        return checkedAmountHuge(HugeCount.of(perOperation), operations);
    }

    public static HugeCount checkedAmountHuge(HugeCount perOperation, HugeCount operations) {
        if (perOperation == null || perOperation.isZero() || operations == null || operations.isZero()) {
            throw new ArithmeticException("Batch operands must be positive");
        }
        return perOperation.multiply(operations);
    }

    /** 按 Huge 批次缩放；超出 long 的部分保留在载体上，不参与 long 计算。 */
    public static IAEItemStack scaledCopyHugeForTest(IAEItemStack template, HugeCount operations) {
        HugeCount carrier = template instanceof HugeStackView
                ? ((HugeStackView) template).ae2e$hugeCount() : null;
        HugeCount base = carrier != null && (!carrier.isZero() || template.getStackSize() == 0L)
                ? carrier : HugeCount.of(template.getStackSize());
        HugeCount amount = checkedAmountHuge(base, operations);
        IAEItemStack result = template.copy();
        result.setStackSize(amount.toLongSaturated());
        if (result instanceof HugeStackView) {
            ((HugeStackView) result).ae2e$setHugeCount(amount);
        }
        return result;
    }

    /** 把请求按资源身份汇集成 Huge 总量；缺少资源身份的条目会被拒绝。 */
    public static Map<ResourceKey, HugeCount> aggregateHugeForTest(Iterable<IAEItemStack> requests) {
        Map<ResourceKey, HugeCount> aggregated = new TreeMap<>();
        for (IAEItemStack request : requests) {
            if (request == null) {
                continue;
            }
            HugeCount exact = request instanceof HugeStackView
                    ? ((HugeStackView) request).ae2e$hugeCount() : null;
            HugeCount amount = exact != null && (!exact.isZero() || request.getStackSize() == 0L)
                    ? exact : HugeCount.of(request.getStackSize());
            if (amount.isZero()) {
                continue;
            }
            ResourceKey key = ResourceKey.from(request);
            if (key == null) {
                throw new IllegalArgumentException("Batch request lacks resource identity: " + request);
            }
            aggregated.merge(key, amount, HugeCount::add);
        }
        return aggregated;
    }

    public static IAEItemStack scaledCopy(IAEItemStack template, long operations) {
        IAEItemStack result = template.copy();
        result.setStackSize(checkedAmount(template.getStackSize(), operations));
        return result;
    }

    public static List<IAEItemStack> aggregate(Iterable<IAEItemStack> requests) {
        IItemList<IAEItemStack> aggregated = AEApi.instance().storage()
                .getStorageChannel(IItemStorageChannel.class).createList();
        for (IAEItemStack request : requests) {
            if (request == null || request.getStackSize() <= 0) continue;
            IAEItemStack existing = aggregated.findPrecise(request);
            if (existing == null) {
                aggregated.add(request.copy());
            } else {
                existing.setStackSize(Math.addExact(existing.getStackSize(), request.getStackSize()));
            }
        }
        List<IAEItemStack> result = new ArrayList<>();
        for (IAEItemStack request : aggregated) {
            result.add(request.copy());
        }
        return result;
    }

    public static List<IAEItemStack> extractExact(IMEInventory<IAEItemStack> inventory,
                                                   Iterable<IAEItemStack> requests,
                                                   IActionSource source) {
        List<IAEItemStack> aggregated = aggregate(requests);
        for (IAEItemStack request : aggregated) {
            IAEItemStack simulated = inventory.extractItems(request.copy(), Actionable.SIMULATE, source);
            if (simulated == null || simulated.getStackSize() != request.getStackSize()) {
                return null;
            }
        }

        List<IAEItemStack> extracted = new ArrayList<>();
        for (IAEItemStack request : aggregated) {
            IAEItemStack actual = inventory.extractItems(request.copy(), Actionable.MODULATE, source);
            long actualCount = actual == null ? 0 : actual.getStackSize();
            if (actualCount > 0) {
                extracted.add(actual.copy());
            }
            if (actualCount != request.getStackSize()) {
                rollbackExtracted(inventory, extracted, source);
                return null;
            }
        }
        return extracted;
    }

    public static void rollbackExtracted(IMEInventory<IAEItemStack> inventory, List<IAEItemStack> extracted,
                                         IActionSource source) {
        for (int i = extracted.size() - 1; i >= 0; i--) {
            IAEItemStack remainder = inventory.injectItems(extracted.get(i).copy(), Actionable.MODULATE, source);
            if (remainder != null && remainder.getStackSize() > 0) {
                throw new IllegalStateException("CPU inventory rejected crafting rollback: " + remainder.getStackSize());
            }
        }
    }
}
