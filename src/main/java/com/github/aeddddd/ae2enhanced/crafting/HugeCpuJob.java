package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.config.Actionable;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import net.minecraft.nbt.NBTTagCompound;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlan;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import com.github.aeddddd.ae2enhanced.storage.HugeStockSource;
import com.github.aeddddd.ae2enhanced.storage.PreservedNbt;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

import java.util.*;

/**
 * AE2E CPU 的 Huge 计划执行状态。
 *
 * <p>按 {@link HugeCpuPlan#steps()} 的见证顺序推进：每一步的输入在推进前必须已存在于
 * 整单库存，推进后输出记入待回收义务，回收完成后才允许进入下一步。所有计数使用
 * {@link HugeCount}，原生 long 任务表不参与本路径。</p>
 *
 * <p>该类只做状态与守恒计算，不接触世界、网格或介质；推样板、注入输出与持久化由
 * 调用方（CPU 桥接层）负责。</p>
 */
public final class HugeCpuJob {

    private final IAEItemStack rootOutput;
    private final HugeCount rootAmount;
    private final HugeCpuInventory inventory;
    private final List<HugeCpuPlan.Step> steps;
    private final HugeCount[] remaining;
    private final List<Map<ResourceKey, HugeCount>> perCraftInputs;
    private final List<Map<ResourceKey, HugeCount>> perCraftOutputs;
    private final Map<ResourceKey, HugeCount> expectedOutputs = new TreeMap<>();
    private final Map<ResourceKey, HugeCount> receivedOutputs = new TreeMap<>();
    private final Map<ResourceKey, IAEItemStack> templates = new TreeMap<>();
    private final Map<ResourceKey, HugeCount> initialExtractions;
    private final Map<ResourceKey, HugeCount> emissionObligations;
    private HugeCount deliveredRoot = HugeCount.ZERO;
    private boolean rootDeliveryInProgress;
    private int cursor;
    private NBTTagCompound preservedRoot;

    private HugeCpuJob(HugeCpuPlan plan, HugeCpuInventory inventory, HugeCount deliveredRoot) {
        this.rootOutput = plan.rootOutput().copy();
        this.rootAmount = exactAmount(this.rootOutput);
        this.deliveredRoot = deliveredRoot == null ? HugeCount.ZERO : deliveredRoot;
        this.inventory = inventory;
        this.initialExtractions = convertHugeAmounts(plan.initialExtractions());
        this.emissionObligations = convertHugeAmounts(plan.emissionObligations());
        List<HugeCpuPlan.Step> steps = plan.steps();
        this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
        this.remaining = new HugeCount[steps.size()];
        this.perCraftInputs = new ArrayList<>(steps.size());
        this.perCraftOutputs = new ArrayList<>(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            HugeCpuPlan.Step step = steps.get(i);
            this.remaining[i] = HugeCount.of(step.count());
            this.perCraftInputs.add(convertInputs(step.perCraftInputs()));
            this.perCraftOutputs.add(perCraftOutputs(step));
        }
    }

    /** 用已整单预提的库存开始执行；计划没有调度见证或资源身份不可用时拒绝。 */
    public static HugeCpuJob begin(HugeCpuPlan plan, HugeCpuInventory prefetched) {
        return begin(plan, prefetched, HugeCount.ZERO);
    }

    public static HugeCpuJob begin(HugeCpuPlan plan, HugeCpuInventory prefetched, HugeCount deliveredRoot) {
        if (plan == null) {
            throw new IllegalArgumentException("缺少 Huge 计划视图");
        }
        if (prefetched == null) {
            throw new IllegalArgumentException("Huge CPU 作业缺少整单库存");
        }
        List<HugeCpuPlan.Step> steps = plan.steps();
        if (steps == null || steps.isEmpty()) {
            throw new IllegalArgumentException("计划没有可执行的调度见证");
        }
        for (HugeCpuPlan.Step step : steps) {
            if (step.inputSlots() == null) {
                throw new IllegalArgumentException("调度步缺少槽位计划: " + step.pattern());
            }
        }
        return new HugeCpuJob(plan, prefetched, deliveredRoot);
    }

    public static HugeCpuJob resume(HugeCpuPlan plan, HugeCpuInventory inventory, HugeCount deliveredRoot) {
        return resume(plan, inventory, deliveredRoot, Collections.emptyMap(), Collections.emptyMap());
    }

    public static HugeCpuJob resume(HugeCpuPlan plan, HugeCpuInventory inventory, HugeCount deliveredRoot,
            Map<ResourceKey, HugeCount> expected, Map<ResourceKey, HugeCount> received) {
        if (plan == null || inventory == null || plan.steps() == null || expected == null || received == null) {
            throw new IllegalArgumentException("Huge 恢复数据不完整");
        }
        for (HugeCpuPlan.Step step : plan.steps()) {
            if (step.inputSlots() == null) {
                throw new IllegalArgumentException("恢复步缺少槽位计划: " + step.pattern());
            }
        }
        HugeCpuJob job = new HugeCpuJob(plan, inventory, deliveredRoot);
        for (Map.Entry<ResourceKey, HugeCount> entry : expected.entrySet()) {
            if (entry.getValue().isZero() || received.getOrDefault(entry.getKey(), HugeCount.ZERO)
                    .compareTo(entry.getValue()) > 0) {
                throw new IllegalArgumentException("Huge 输出义务恢复不一致: " + entry.getKey());
            }
        }
        for (Map.Entry<ResourceKey, HugeCount> entry : received.entrySet()) {
            if (entry.getValue().isZero() || !expected.containsKey(entry.getKey())) {
                throw new IllegalArgumentException("Huge 已回收输出没有对应义务: " + entry.getKey());
            }
        }
        job.expectedOutputs.putAll(expected);
        job.receivedOutputs.putAll(received);
        return job;
    }

    private static HugeCount exactAmount(IAEItemStack stack) {
        HugeCount huge = stack instanceof HugeStackView
                ? ((HugeStackView) stack).ae2e$hugeCount() : null;
        if (huge != null && (!huge.isZero() || stack.getStackSize() == 0L)) {
            return huge;
        }
        return HugeCount.of(stack.getStackSize());
    }

    private static Map<ResourceKey, HugeCount> convertInputs(Map<IAEItemStack, Long> source) {
        Map<ResourceKey, HugeCount> result = new TreeMap<>();
        for (Map.Entry<IAEItemStack, Long> entry : source.entrySet()) {
            ResourceKey key = resourceKey(entry.getKey(), "输入");
            if (entry.getValue() <= 0L) {
                throw new IllegalArgumentException("配方输入数量必须为正: " + key);
            }
            result.merge(key, HugeCount.of(entry.getValue()), HugeCount::add);
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<ResourceKey, HugeCount> convertHugeAmounts(Map<IAEItemStack, java.math.BigInteger> source) {
        Map<ResourceKey, HugeCount> result = new TreeMap<>();
        for (Map.Entry<IAEItemStack, java.math.BigInteger> entry : source.entrySet()) {
            ResourceKey key = resourceKey(entry.getKey(), "数量");
            if (entry.getValue() == null || entry.getValue().signum() < 0) {
                throw new IllegalArgumentException("Huge 数量不能为负: " + key);
            }
            if (entry.getValue().signum() > 0) {
                result.merge(key, HugeCount.of(entry.getValue()), HugeCount::add);
            }
        }
        return result;
    }

    private static Map<ResourceKey, HugeCount> perCraftOutputs(HugeCpuPlan.Step step) {
        Map<ResourceKey, HugeCount> result = new TreeMap<>();
        for (IAEItemStack output : step.pattern().getCondensedOutputs()) {
            if (output == null || output.getStackSize() <= 0L) {
                continue;
            }
            result.merge(resourceKey(output, "输出"), HugeCount.of(output.getStackSize()), HugeCount::add);
        }
        // 配方返还物也要登记为回收义务，否则介质返还时 inject 会拒绝并卡死下一步。
        for (Map.Entry<IAEItemStack, Long> returned : step.perCraftReturns().entrySet()) {
            if (returned.getKey() == null || returned.getValue() == null || returned.getValue() <= 0L) {
                continue;
            }
            result.merge(resourceKey(returned.getKey(), "返还"),
                    HugeCount.of(returned.getValue()), HugeCount::add);
        }
        return Collections.unmodifiableMap(result);
    }

    private static ResourceKey resourceKey(IAEItemStack stack, String role) {
        ResourceKey key = ResourceKey.from(stack);
        if (key == null) {
            throw new IllegalArgumentException("配方" + role + "缺少资源身份: " + stack);
        }
        return key;
    }

    /** 输出是否具备可守恒的资源身份；不可识别时不得由本作业吞下。 */
    public static boolean identifiable(IAEItemStack stack) {
        return stack != null && stack.getStackSize() > 0L && ResourceKey.from(stack) != null;
    }

    private IAEItemStack template(ResourceKey key) {
        IAEItemStack cached = this.templates.get(key);
        if (cached == null) {
            cached = AEItemStack.fromItemStack(key.toItemStack());
            if (cached == null) {
                throw new IllegalStateException("资源键无法还原为物品模板: " + key);
            }
            cached.setStackSize(1L);
            this.templates.put(key, cached);
        }
        return cached;
    }

    public IAEItemStack rootOutput() {
        return this.rootOutput.copy();
    }

    /** 根产物的 Huge 权威数量；不依赖 IAEItemStack 的 long 投影。 */
    public HugeCount rootAmount() {
        return this.rootAmount;
    }

    public HugeCount deliveredRoot() {
        return this.deliveredRoot;
    }

    public void recordRootDelivered(HugeCount amount) {
        if (amount != null && !amount.isZero()) {
            this.deliveredRoot = this.deliveredRoot.add(amount);
        }
    }

    /**
     * 根产物正回落到网络（requester 未接收时的兜底）；此期间本作业不得再把它当成
     * 待回收产物吸收，否则交付回落会被自己吞回库存并被误记为已交付。
     */
    public boolean deliveringRoot() {
        return this.rootDeliveryInProgress;
    }

    public void beginRootDelivery() {
        this.rootDeliveryInProgress = true;
    }

    public void endRootDelivery() {
        this.rootDeliveryInProgress = false;
    }

    public HugeCpuInventory inventory() {
        return this.inventory;
    }

    public Map<ResourceKey, HugeCount> initialExtractions() {
        return Collections.unmodifiableMap(new TreeMap<>(this.initialExtractions));
    }

    public Map<ResourceKey, HugeCount> emissionObligations() {
        return Collections.unmodifiableMap(new TreeMap<>(this.emissionObligations));
    }

    public int stepCount() {
        return this.steps.size();
    }

    /** 当前待推进的见证步下标；全部推进完返回 -1。 */
    public int nextStep() {
        return this.cursor < this.steps.size() ? this.cursor : -1;
    }

    public HugeCount remaining(int step) {
        return this.remaining[step];
    }

    public HugeCpuPlan.Step step(int step) {
        return this.steps.get(step);
    }

    public ICraftingPatternDetails pattern(int step) {
        return this.steps.get(step).pattern();
    }

    /** 按样板汇总的剩余执行次数；仅用于状态展示，不作为执行权威。 */
    public Map<ICraftingPatternDetails, HugeCount> remainingByPattern() {
        Map<ICraftingPatternDetails, HugeCount> result = new LinkedHashMap<>();
        for (int i = 0; i < this.steps.size(); i++) {
            if (this.remaining[i].isZero()) {
                continue;
            }
            result.merge(this.steps.get(i).pattern(), this.remaining[i], HugeCount::add);
        }
        return Collections.unmodifiableMap(result);
    }

    Map<ResourceKey, HugeCount> expectedOutputs() {
        return Collections.unmodifiableMap(this.expectedOutputs);
    }

    Map<ResourceKey, HugeCount> receivedOutputs() {
        return Collections.unmodifiableMap(this.receivedOutputs);
    }

    public void preserveUnknownRoot(NBTTagCompound root) {
        this.preservedRoot = root == null ? null : root.copy();
    }

    NBTTagCompound mergePreservedRoot(NBTTagCompound written) {
        return PreservedNbt.mergeRoot(written, this.preservedRoot, new java.util.HashSet<>(java.util.Arrays.asList(
                "V", "Root", "DeliveredRoot", "Inventory", "Initial", "Emissions", "Steps",
                "ExpectedOutputs", "ReceivedOutputs")));
    }

    /** 待回收的合成输出；未回收前不得视为完成。 */
    public Map<ResourceKey, HugeCount> pendingOutputs() {
        Map<ResourceKey, HugeCount> pending = new TreeMap<>();
        for (Map.Entry<ResourceKey, HugeCount> entry : this.expectedOutputs.entrySet()) {
            HugeCount received = this.receivedOutputs.getOrDefault(entry.getKey(), HugeCount.ZERO);
            if (received.compareTo(entry.getValue()) < 0) {
                pending.put(entry.getKey(), entry.getValue().subtract(received));
            }
        }
        return Collections.unmodifiableMap(pending);
    }

    /**
     * 为下一步准备一次原生样板推送；输入不足返回 {@code null}。
     * 成功返回已从整单库存扣下的输入，调用方必须随后 {@link #acceptPush} 或 {@link #rejectPush}。
     */
    public PushAttempt preparePush(IActionSource source) {
        int step = nextStep();
        if (step < 0 || !pendingOutputs().isEmpty()) {
            return null;
        }
        Map<ResourceKey, HugeCount> required = this.perCraftInputs.get(step);
        for (Map.Entry<ResourceKey, HugeCount> entry : required.entrySet()) {
            HugeCount emitted = this.emissionObligations.getOrDefault(entry.getKey(), HugeCount.ZERO);
            HugeCount available = this.inventory.stock(template(entry.getKey())).add(emitted);
            if (available.compareTo(entry.getValue()) < 0) {
                return null;
            }
        }
        Map<ResourceKey, HugeCount> extracted = new TreeMap<>();
        Map<ResourceKey, HugeCount> emitted = new TreeMap<>();
        try {
            for (Map.Entry<ResourceKey, HugeCount> entry : required.entrySet()) {
                HugeCount stock = this.inventory.stock(template(entry.getKey()));
                HugeCount fromStock = stock.min(entry.getValue());
                HugeCount actual = this.inventory.extractStock(template(entry.getKey()), fromStock,
                        Actionable.MODULATE, source);
                if (!actual.equals(fromStock)) {
                    this.inventory.injectStock(template(entry.getKey()), actual, source);
                    throw new IllegalStateException("Huge CPU 库存取料不一致: " + entry.getKey());
                }
                if (!actual.isZero()) {
                    extracted.put(entry.getKey(), actual);
                }
                HugeCount fromEmission = entry.getValue().subtract(actual);
                if (!fromEmission.isZero()) {
                    emitted.put(entry.getKey(), fromEmission);
                }
            }
        } catch (RuntimeException failure) {
            for (Map.Entry<ResourceKey, HugeCount> entry : extracted.entrySet()) {
                this.inventory.injectStock(template(entry.getKey()), entry.getValue(), source);
            }
            throw failure;
        }
        return new PushAttempt(step, extracted, emitted);
    }

    /** 介质已接受样板：记入推进与输出义务。 */
    public void acceptPush(PushAttempt attempt) {
        if (attempt.step != nextStep()) {
            throw new IllegalStateException("Huge CPU 推进顺序错位: 期望 " + nextStep() + ", 实际 " + attempt.step);
        }
        this.remaining[attempt.step] = this.remaining[attempt.step].subtract(1);
        for (Map.Entry<ResourceKey, HugeCount> entry : attempt.emittedInputs.entrySet()) {
            HugeCount remaining = this.emissionObligations.getOrDefault(entry.getKey(), HugeCount.ZERO)
                    .subtract(entry.getValue());
            if (remaining.isZero()) this.emissionObligations.remove(entry.getKey());
            else this.emissionObligations.put(entry.getKey(), remaining);
        }
        for (Map.Entry<ResourceKey, HugeCount> entry : this.perCraftOutputs.get(attempt.step).entrySet()) {
            this.expectedOutputs.merge(entry.getKey(), entry.getValue(), HugeCount::add);
        }
        while (this.cursor < this.steps.size() && this.remaining[this.cursor].isZero()) {
            this.cursor++;
        }
    }

    /** 介质拒绝样板：把已扣输入原样放回整单库存。 */
    public void rejectPush(PushAttempt attempt) {
        for (Map.Entry<ResourceKey, HugeCount> entry : attempt.extractedInputs.entrySet()) {
            HugeCount rejected = this.inventory.injectStock(template(entry.getKey()), entry.getValue(), null);
            if (!rejected.isZero()) {
                throw new IllegalStateException("Huge CPU 库存无法放回被拒样板输入: " + entry.getKey());
            }
        }
    }

    /** 该物品是否是当前作业已经推送、尚未回收的产物。 */
    public boolean expectsOutput(IAEItemStack stack) {
        return pendingOutputAmount(stack).signum() > 0;
    }

    public HugeCount pendingOutputAmount(IAEItemStack stack) {
        ResourceKey key = stack == null ? null : ResourceKey.from(stack);
        if (key == null) {
            return HugeCount.ZERO;
        }
        HugeCount expected = this.expectedOutputs.getOrDefault(key, HugeCount.ZERO);
        HugeCount received = this.receivedOutputs.getOrDefault(key, HugeCount.ZERO);
        return expected.compareTo(received) > 0 ? expected.subtract(received) : HugeCount.ZERO;
    }

    /**
     * 合成输出回到整单库存，并抵消对应的待回收义务。
     *
     * <p>只接受本作业已登记的产物；其他物品与库存拒收的余量都原样返回给调用方，
     * 由调用方退回网络或保留，不得在此吞掉。</p>
     *
     * @return 未被本作业库存接受的余量；零表示已全部接收
     */
    public HugeCount recordInjected(IAEItemStack stack, IActionSource source) {
        if (stack == null || stack.getStackSize() <= 0L) {
            return HugeCount.ZERO;
        }
        ResourceKey key = resourceKey(stack, "回收");
        HugeCount amount = exactAmount(stack);
        HugeCount expected = this.expectedOutputs.getOrDefault(key, HugeCount.ZERO);
        HugeCount received = this.receivedOutputs.getOrDefault(key, HugeCount.ZERO);
        HugeCount pending = expected.subtract(received);
        if (pending.isZero()) {
            return amount;
        }
        HugeCount acceptedWanted = amount.min(pending);
        HugeCount rejected = this.inventory.injectStock(stack, acceptedWanted, source);
        HugeCount accepted = acceptedWanted.subtract(rejected);
        if (!accepted.isZero()) {
            this.receivedOutputs.merge(key, accepted, HugeCount::add);
        }
        return amount.subtract(accepted);
    }

    /** 所有见证步已推进且输出全部回收。 */
    public boolean finished() {
        return nextStep() < 0 && pendingOutputs().isEmpty();
    }

    /** 把整单库存退回目标来源；返回来源无法接受的余量，必须由调用方保留。 */
    public Map<ResourceKey, HugeCount> refund(HugeStockSource target, IActionSource source) {
        Map<ResourceKey, HugeCount> rejected = new TreeMap<>();
        for (Map.Entry<ResourceKey, HugeCount> entry : this.inventory.snapshot().entrySet()) {
            HugeCount left = target.injectStock(template(entry.getKey()), entry.getValue(), source);
            if (!left.isZero()) {
                rejected.merge(entry.getKey(), left, HugeCount::add);
            }
        }
        return Collections.unmodifiableMap(rejected);
    }

    /** 一次原生样板推送的已扣输入；只允许交给对应的 accept/reject。 */
    public static final class PushAttempt {
        private final int step;
        private final Map<ResourceKey, HugeCount> inputs;
        private final Map<ResourceKey, HugeCount> extractedInputs;
        private final Map<ResourceKey, HugeCount> emittedInputs;

        private PushAttempt(int step, Map<ResourceKey, HugeCount> extractedInputs,
                Map<ResourceKey, HugeCount> emittedInputs) {
            this.step = step;
            this.extractedInputs = Collections.unmodifiableMap(new TreeMap<>(extractedInputs));
            this.emittedInputs = Collections.unmodifiableMap(new TreeMap<>(emittedInputs));
            Map<ResourceKey, HugeCount> combined = new TreeMap<>(extractedInputs);
            for (Map.Entry<ResourceKey, HugeCount> entry : emittedInputs.entrySet()) {
                combined.merge(entry.getKey(), entry.getValue(), HugeCount::add);
            }
            this.inputs = Collections.unmodifiableMap(combined);
        }

        public int step() {
            return this.step;
        }

        public Map<ResourceKey, HugeCount> inputs() {
            return this.inputs;
        }
    }
}
