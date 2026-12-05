package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.networking.crafting.CraftingItemList;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.container.ContainerNull;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuAmountCodec;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuHost;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlan;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeProjection;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import com.github.aeddddd.ae2enhanced.storage.HugeStockSource;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;

import java.math.BigInteger;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * AE2E CPU 的 Huge 作业提交、推进与退款；只处理超 long 计划，long 可投影计划继续走原生树。
 *
 * <p>提交阶段先用 {@link HugeCraftingStockPort} 整单预提，成功后才建立作业状态；
 * 预提失败不会留下半扣库存。推进阶段每个 tick 只做介质能接受的单次样板推送，
 * 输出经 {@code injectItems} 回到整单库存；根产物在输出全部回收后交付。</p>
 */
public final class HugeCpuExecutionService {

    /** 每 tick 最多交付的 long 块数；防止天文数量在单 tick 内无限循环。 */
    private static final int MAX_DELIVERY_CHUNKS_PER_TICK = 64;

    private HugeCpuExecutionService() {
    }

    public static SubmitResult submit(HugeCpuPlan plan, List<HugeStockSource> sources, IActionSource source) {
        if (plan == null) {
            return SubmitResult.rejected("缺少已解决计划", Collections.emptyMap(), Collections.emptyMap(), null);
        }
        if (plan.steps() == null || plan.steps().isEmpty()) {
            return SubmitResult.rejected("计划没有可执行的调度见证", Collections.emptyMap(), Collections.emptyMap(),
                    null);
        }
        if (sources == null || sources.isEmpty()) {
            return SubmitResult.rejected("没有可用的整单库存来源", Collections.emptyMap(), Collections.emptyMap(),
                    null);
        }
        if (!plan.materializable() || !plan.missing().isEmpty()) {
            Map<ResourceKey, HugeCount> missing = new TreeMap<>();
            for (Map.Entry<IAEItemStack, BigInteger> entry : plan.missing().entrySet()) {
                ResourceKey key = ResourceKey.from(entry.getKey());
                if (key != null) {
                    missing.merge(key, HugeCount.of(entry.getValue()), HugeCount::add);
                }
            }
            return SubmitResult.rejected("计划不可提交：缺料或状态未闭合", missing,
                    Collections.emptyMap(), null);
        }
        Map<ResourceKey, HugeCount> requirements = new TreeMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : plan.initialExtractions().entrySet()) {
            ResourceKey key = ResourceKey.from(entry.getKey());
            if (key == null) {
                return SubmitResult.rejected("初始提取缺少资源身份: " + entry.getKey(),
                        Collections.emptyMap(), Collections.emptyMap(), null);
            }
            requirements.merge(key, HugeCount.of(entry.getValue()), HugeCount::add);
        }
        try {
            validatePersistence(plan, requirements);
        } catch (IllegalArgumentException exception) {
            return SubmitResult.rejected("Huge 作业无法持久化: " + exception.getMessage(),
                    Collections.emptyMap(), Collections.emptyMap(), null);
        }
        HugeCraftingStockPort.Transaction transaction = HugeCraftingStockPort.prefetch(requirements, sources, source);
        if (!transaction.committed()) {
            return SubmitResult.rejected("整单预提未提交", transaction.missing(), transaction.rollbackRejected(),
                    transaction.inventory());
        }
        try {
            return SubmitResult.started(HugeCpuJob.begin(plan, transaction.inventory()));
        } catch (IllegalArgumentException exception) {
            try {
                Map<ResourceKey, HugeCount> refunded = refund(transaction.inventory(), sources, source);
                return SubmitResult.rejected("Huge 作业无法建立: " + exception.getMessage(),
                        Collections.emptyMap(), refunded, transaction.inventory());
            } catch (RuntimeException refundFailure) {
                return SubmitResult.rejected("Huge 作业建立与退款均失败: " + refundFailure.getMessage(),
                        Collections.emptyMap(), Collections.emptyMap(), transaction.inventory());
            }
        }
    }

    private static void validatePersistence(HugeCpuPlan plan, Map<ResourceKey, HugeCount> requirements) {
        HugeCpuAmountCodec.validateForWrite(requirements);
        Map<ResourceKey, HugeCount> emissions = new TreeMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : plan.emissionObligations().entrySet()) {
            ResourceKey key = ResourceKey.from(entry.getKey());
            if (key == null) {
                throw new IllegalArgumentException("发射义务缺少资源身份");
            }
            emissions.merge(key, HugeCount.of(entry.getValue()), HugeCount::add);
        }
        HugeCpuAmountCodec.validateForWrite(emissions);
        HugeCpuAmountCodec.validateAmountForWrite(HugeProjection.fromStack(plan.rootOutput()));
        Map<ResourceKey, HugeCount> outputs = new TreeMap<>();
        for (HugeCpuPlan.Step step : plan.steps()) {
            HugeCpuAmountCodec.validateAmountForWrite(HugeCount.of(step.count()));
            for (IAEItemStack output : step.pattern().getCondensedOutputs()) {
                if (output == null || output.getStackSize() <= 0L) {
                    continue;
                }
                ResourceKey key = ResourceKey.from(output);
                if (key == null) {
                    throw new IllegalArgumentException("步骤产物缺少资源身份");
                }
                outputs.merge(key, HugeCount.of(step.count()).multiply(output.getStackSize()), HugeCount::add);
            }
        }
        HugeCpuAmountCodec.validateForWrite(outputs);
        java.util.Set<ResourceKey> inventoryKeys = new java.util.HashSet<>(requirements.keySet());
        inventoryKeys.addAll(outputs.keySet());
        if (inventoryKeys.size() > HugeCpuAmountCodec.MAX_ENTRIES) {
            throw new IllegalArgumentException("整单库存键数超过 " + HugeCpuAmountCodec.MAX_ENTRIES);
        }
    }

    /** 推进一个 tick；返回 true 表示已交付根产物或已显式失败。 */
    public static boolean tick(HugeCpuHost host, HugeCpuJob job) {
        if (job.finished()) {
            return finish(host, job);
        }
        int budget = Math.max(1, host.operationBudget());
        while (budget-- > 0) {
            int step = job.nextStep();
            if (step < 0) {
                break;
            }
            HugeCpuJob.PushAttempt attempt = job.preparePush(host.actionSource());
            if (attempt == null) {
                break;
            }
            HugeCpuPlan.Step planned = job.step(step);
            boolean pushed = false;
            try {
                InventoryCrafting table = buildTable(planned, attempt);
                if (table == null) {
                    job.rejectPush(attempt);
                    host.rejectHuge("样板槽位无法还原: " + planned.pattern());
                    return true;
                }
                if (!host.canPush(planned.pattern())) {
                    job.rejectPush(attempt);
                    break;
                }
                double power = powerOf(table);
                if (power > 0.0
                        && (host.energy() == null
                                || host.energy().extractAEPower(power, Actionable.MODULATE, PowerMultiplier.CONFIG)
                                        < power - 0.01)) {
                    job.rejectPush(attempt);
                    break;
                }
                if (!host.push(planned.pattern(), table)) {
                    job.rejectPush(attempt);
                    break;
                }
                pushed = true;
                job.acceptPush(attempt);
                host.markCpuDirty();
            } catch (RuntimeException failure) {
                if (!pushed) {
                    try {
                        job.rejectPush(attempt);
                    } catch (RuntimeException rollbackFailure) {
                        failure.addSuppressed(rollbackFailure);
                    }
                }
                host.rejectHuge("Huge 推送异常" + (pushed ? "，介质已接受，未重复回滚: " : "，已回滚本次输入: ")
                        + failure);
                return true;
            }
        }
        return job.finished() && finish(host, job);
    }

    /**
     * 介质输出回到整单库存；无法识别身份、不是本作业产物或库存拒收的物品一律原样退回，
     * 不吞掉。CraftingGridCache 会把库存注入轮询给所有 CPU，因此这里必须按产物身份收窄。
     */
    public static IAEItemStack inject(IAEItemStack input, Actionable type, HugeCpuJob job, IActionSource source) {
        if (input == null || !HugeCpuJob.identifiable(input) || job.deliveringRoot()
                || !job.expectsOutput(input)) {
            return input;
        }
        if (type == Actionable.SIMULATE) {
            HugeCount amount = HugeProjection.fromStack(input);
            HugeCount accepted = amount.min(job.pendingOutputAmount(input));
            HugeCount left = amount.subtract(accepted);
            if (left.isZero()) {
                return null;
            }
            IAEItemStack leftover = input.copy();
            leftover.setStackSize(left.toLongSaturated());
            if (leftover instanceof HugeStackView) {
                ((HugeStackView) leftover).ae2e$setHugeCount(left);
            }
            return leftover;
        }
        HugeCount rejected = job.recordInjected(input, source);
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

    /** 把 Huge 作业状态写入 CPU 列表视图；数量超出 long 时饱和显示，精确展示归 WP6。 */
    public static void collectList(HugeCpuJob job, IItemList<IAEItemStack> list, CraftingItemList which) {
        if (job == null || list == null || which == null) {
            return;
        }
        if (which == CraftingItemList.STORAGE || which == CraftingItemList.ALL) {
            addAmounts(list, job.inventory().snapshot());
        }
        if (which == CraftingItemList.ACTIVE || which == CraftingItemList.ALL) {
            addAmounts(list, job.pendingOutputs());
        }
        if (which == CraftingItemList.PENDING || which == CraftingItemList.ALL) {
            for (Map.Entry<ICraftingPatternDetails, HugeCount> entry : job.remainingByPattern().entrySet()) {
                for (IAEItemStack output : entry.getKey().getCondensedOutputs()) {
                    if (output == null || output.getStackSize() <= 0L) {
                        continue;
                    }
                    HugeCount total = HugeCount.of(entry.getValue().toBigInteger()
                            .multiply(BigInteger.valueOf(output.getStackSize())));
                    IAEItemStack copy = output.copy();
                    copy.setStackSize(total.toLongSaturated());
                    if (copy instanceof HugeStackView) {
                        ((HugeStackView) copy).ae2e$setHugeCount(total);
                    }
                    list.add(copy);
                }
            }
        }
    }

    private static void addAmounts(IItemList<IAEItemStack> list, Map<ResourceKey, HugeCount> amounts) {
        for (Map.Entry<ResourceKey, HugeCount> entry : amounts.entrySet()) {
            IAEItemStack template = template(entry.getKey());
            IAEItemStack copy = template.copy();
            copy.setStackSize(entry.getValue().toLongSaturated());
            if (copy instanceof HugeStackView) {
                ((HugeStackView) copy).ae2e$setHugeCount(entry.getValue());
            }
            list.add(copy);
        }
    }

    /** 把整单库存退回来源；来源拒收的余量必须由调用方持久保留。 */
    public static Map<ResourceKey, HugeCount> refund(HugeCpuJob job, List<HugeStockSource> targets,
            IActionSource source) {
        return job == null ? Collections.emptyMap() : refund(job.inventory(), targets, source);
    }

    private static Map<ResourceKey, HugeCount> refund(HugeCpuInventory inventory, List<HugeStockSource> targets,
            IActionSource source) {
        if (inventory == null) {
            return Collections.emptyMap();
        }
        Map<ResourceKey, HugeCount> rejected = new TreeMap<>();
        for (Map.Entry<ResourceKey, HugeCount> entry : inventory.snapshot().entrySet()) {
            HugeCount remaining = entry.getValue();
            try {
                IAEItemStack template = template(entry.getKey());
                for (HugeStockSource target : targets) {
                    if (remaining.isZero()) {
                        break;
                    }
                    remaining = target.injectStock(template, remaining, source);
                }
                HugeCount accepted = entry.getValue().subtract(remaining);
                if (!accepted.isZero()) {
                    inventory.extractStock(template, accepted, Actionable.MODULATE, source);
                }
            } catch (RuntimeException exception) {
                // 当前项仍由 inventory 持有，保留并继续处理后续资源。
            }
            if (!remaining.isZero()) {
                rejected.merge(entry.getKey(), remaining, HugeCount::add);
            }
        }
        return Collections.unmodifiableMap(rejected);
    }

    private static boolean finish(HugeCpuHost host, HugeCpuJob job) {
        IAEItemStack root = job.rootOutput();
        HugeCount required = job.rootAmount();
        HugeCount delivered = job.deliveredRoot();
        if (delivered.compareTo(required) > 0) {
            host.rejectHuge("根产物交付记录超过需求: " + delivered + "/" + required);
            return true;
        }
        HugeCount remaining = required.subtract(delivered);
        HugeCount present = job.inventory().stock(root);
        if (present.compareTo(remaining) < 0) {
            host.rejectHuge("根产物不足: " + present + "/" + remaining);
            return true;
        }
        int budget = Math.min(Math.max(1, host.operationBudget()), MAX_DELIVERY_CHUNKS_PER_TICK);
        while (!remaining.isZero() && budget-- > 0) {
            HugeCount chunk = remaining.min(HugeCount.of(Integer.MAX_VALUE));
            HugeCount extracted = job.inventory().extractStock(root, chunk, Actionable.MODULATE,
                    host.actionSource());
            if (extracted.compareTo(chunk) < 0) {
                job.inventory().injectStock(root, extracted, host.actionSource());
                host.rejectHuge("根产物提取不足: " + extracted + "/" + chunk);
                return true;
            }
            IAEItemStack deliveredStack = root.copy();
            deliveredStack.setStackSize(extracted.toLongSaturated());
            if (deliveredStack instanceof HugeStackView) {
                ((HugeStackView) deliveredStack).ae2e$setHugeCount(extracted);
            }
            BigInteger acceptedLeft = host.deliverFinal(deliveredStack);
            if (acceptedLeft == null) {
                job.inventory().injectStock(root, extracted, host.actionSource());
                host.markCpuDirty();
                return false;
            }
            if (acceptedLeft.signum() < 0 || acceptedLeft.compareTo(extracted.toBigInteger()) > 0) {
                job.inventory().injectStock(root, extracted, host.actionSource());
                host.rejectHuge("根产物余量超过本次交付: " + acceptedLeft + "/" + extracted);
                return true;
            }
            HugeCount leftover = HugeCount.of(acceptedLeft);
            HugeCount accepted = extracted.subtract(leftover);
            if (!accepted.isZero()) {
                job.recordRootDelivered(accepted);
                remaining = remaining.subtract(accepted);
            }
            if (!leftover.isZero()) {
                job.inventory().injectStock(root, leftover, host.actionSource());
                host.markCpuDirty();
                return false;
            }
            host.markCpuDirty();
        }
        if (!remaining.isZero()) {
            return false;
        }
        // 根产物已全部交付；副产物/剩余物料退回网络，拒收部分由宿主持久保留。
        // 出站注入期间不得再被本作业的 canAccept/inject 吞回（否则 completeHuge 会丢掉它们）。
        job.beginRootDelivery();
        try {
            for (Map.Entry<ResourceKey, HugeCount> entry : job.inventory().snapshot().entrySet()) {
                IAEItemStack template = template(entry.getKey());
                host.retainHuge(template, entry.getValue().toBigInteger());
                HugeCount removed = job.inventory().extractStock(template, entry.getValue(),
                        Actionable.MODULATE, host.actionSource());
                if (removed.compareTo(entry.getValue()) < 0) {
                    throw new IllegalStateException("非根余量交付后库存扣除不完整: " + entry.getKey());
                }
            }
        } finally {
            job.endRootDelivery();
        }
        host.completeHuge();
        return true;
    }

    private static InventoryCrafting buildTable(HugeCpuPlan.Step planned, HugeCpuJob.PushAttempt attempt) {
        ICraftingPatternDetails pattern = planned.pattern();
        List<IAEItemStack> slots = planned.inputSlots();
        if (slots == null || slots.size() != pattern.getInputs().length) {
            return null;
        }
        Map<ResourceKey, Long> needed = new TreeMap<>();
        for (IAEItemStack slot : slots) {
            if (slot == null || slot.getStackSize() <= 0L) {
                continue;
            }
            ResourceKey key = ResourceKey.from(slot);
            if (key == null) {
                return null;
            }
            try {
                needed.merge(key, slot.getStackSize(), Math::addExact);
            } catch (ArithmeticException overflow) {
                return null;
            }
        }
        for (Map.Entry<ResourceKey, Long> entry : needed.entrySet()) {
            HugeCount available = attempt.inputs().getOrDefault(entry.getKey(), HugeCount.ZERO);
            if (available.compareTo(HugeCount.of(entry.getValue())) < 0) {
                return null;
            }
        }
        InventoryCrafting table = pattern.isCraftable()
                ? new InventoryCrafting(new ContainerNull(), 3, 3)
                : new InventoryCrafting(new ContainerNull(), 4, 4);
        for (int slot = 0; slot < slots.size(); slot++) {
            IAEItemStack plannedSlot = slots.get(slot);
            if (plannedSlot == null || plannedSlot.getStackSize() <= 0L) {
                continue;
            }
            if (plannedSlot.getStackSize() > Integer.MAX_VALUE) {
                return null;
            }
            ItemStack stack = plannedSlot.createItemStack();
            stack.setCount((int) plannedSlot.getStackSize());
            table.setInventorySlotContents(slot, stack);
        }
        return table;
    }

    private static double powerOf(InventoryCrafting table) {
        double sum = 0.0;
        for (int slot = 0; slot < table.getSizeInventory(); slot++) {
            ItemStack stack = table.getStackInSlot(slot);
            if (!stack.isEmpty()) {
                sum += stack.getCount();
            }
        }
        return sum;
    }

    private static IAEItemStack template(ResourceKey key) {
        IAEItemStack template = appeng.util.item.AEItemStack.fromItemStack(key.toItemStack());
        if (template == null) {
            throw new IllegalStateException("资源键无法还原为物品模板: " + key);
        }
        template.setStackSize(1L);
        return template;
    }

    /** 提交结果；只有 {@link #job} 非空时作业才开始。 */
    public static final class SubmitResult {
        private final HugeCpuJob job;
        private final String failure;
        private final Map<ResourceKey, HugeCount> missing;
        private final Map<ResourceKey, HugeCount> rejected;
        private final HugeCpuInventory recovery;

        private SubmitResult(HugeCpuJob job, String failure, Map<ResourceKey, HugeCount> missing,
                Map<ResourceKey, HugeCount> rejected, HugeCpuInventory recovery) {
            this.job = job;
            this.failure = failure;
            this.missing = Collections.unmodifiableMap(new TreeMap<>(missing));
            this.rejected = Collections.unmodifiableMap(new TreeMap<>(rejected));
            this.recovery = recovery;
        }

        static SubmitResult started(HugeCpuJob job) {
            return new SubmitResult(job, null, Collections.emptyMap(), Collections.emptyMap(), null);
        }

        static SubmitResult rejected(String failure, Map<ResourceKey, HugeCount> missing,
                Map<ResourceKey, HugeCount> rejected, HugeCpuInventory recovery) {
            return new SubmitResult(null, failure, missing, rejected, recovery);
        }

        public HugeCpuJob job() {
            return this.job;
        }

        public boolean started() {
            return this.job != null;
        }

        public String failure() {
            return this.failure;
        }

        public Map<ResourceKey, HugeCount> missing() {
            return this.missing;
        }

        public Map<ResourceKey, HugeCount> rejected() {
            return this.rejected;
        }

        /** 回滚/退款后仍无法归还的余量；必须由调用方保留。 */
        public HugeCpuInventory recovery() {
            return this.recovery;
        }
    }
}
