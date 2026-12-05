package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.config.Actionable;
import appeng.api.networking.crafting.ICraftingMedium;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.CraftingGridAccess;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuAmountCodec;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuHost;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlan;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlanBuilder;
import com.github.aeddddd.ae2enhanced.specialcrafting.HugeCpuPlanCodec;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import com.github.aeddddd.ae2enhanced.storage.HugeStockSource;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;
import static org.mockito.Mockito.when;

class HugeCpuJobTest {

    private static final BigInteger OVER_LONG = BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.valueOf(5L));

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static Fixture fixture(HugeCount count) {
        IAEItemStack iron = stack(Items.IRON_INGOT, 1L);
        IAEItemStack gold = stack(Items.GOLD_INGOT, 1L);
        ICraftingPatternDetails pattern = mock(ICraftingPatternDetails.class);
        when(pattern.getInputs()).thenReturn(new IAEItemStack[] {iron});
        when(pattern.getCondensedOutputs()).thenReturn(new IAEItemStack[] {gold});
        when(pattern.getPattern()).thenReturn(new ItemStack(Items.PAPER));
        Map<IAEItemStack, Long> perCraft = new LinkedHashMap<>();
        perCraft.put(iron, 1L);
        List<IAEItemStack> slots = new ArrayList<>();
        slots.add(iron);
        HugeCpuPlan plan = HugeCpuPlanBuilder.of(gold.copy(), Collections.emptyMap(),
                Collections.singletonList(HugeCpuPlanBuilder.step(pattern, count.toBigInteger(), perCraft, slots)));
        return new Fixture(plan, pattern, iron, gold, new HugeCpuInventory());
    }

    private static CraftingGridAccess access(ICraftingPatternDetails pattern, IAEItemStack output) {
        Map<IAEItemStack, List<ICraftingPatternDetails>> snapshot = new LinkedHashMap<>();
        snapshot.put(output.copy(), Collections.singletonList(pattern));
        return new CraftingGridAccess() {
            @Override
            public Set<IAEItemStack> ae2enhanced$craftableKeys() {
                return Collections.emptySet();
            }

            @Override
            public Map<IAEItemStack, List<ICraftingPatternDetails>> ae2enhanced$craftableSnapshot() {
                return snapshot;
            }

            @Override
            public boolean ae2enhanced$canEmit(IAEItemStack canonKey) {
                return false;
            }

            @Override
            public Object ae2enhanced$patternIndex() {
                return null;
            }

            @Override
            public boolean ae2enhanced$hasAssemblyHub() {
                return false;
            }

            @Override
            public List<ICraftingMedium> ae2enhanced$getMediumsMemo(ICraftingPatternDetails details) {
                return Collections.emptyList();
            }
        };
    }

    private static IAEItemStack stack(net.minecraft.item.Item item, long count) {
        IAEItemStack stack = AEItemStack.fromItemStack(new ItemStack(item));
        stack.setStackSize(count);
        return stack;
    }

    @Test
    void overLongRemainingSurvivesPushAndReject() {
        Fixture fixture = fixture(HugeCount.of(OVER_LONG));
        fixture.inventory.injectStock(fixture.iron, HugeCount.of(100L), null);
        HugeCpuJob job = HugeCpuJob.begin(fixture.plan, fixture.inventory);

        HugeCpuJob.PushAttempt attempt = job.preparePush(null);
        assertThat(attempt).isNotNull();
        job.acceptPush(attempt);

        assertThat(job.remaining(0)).isEqualTo(HugeCount.of(OVER_LONG.subtract(BigInteger.ONE)));
        assertThat(job.inventory().stock(fixture.iron)).isEqualTo(HugeCount.of(99L));
        assertThat(job.pendingOutputs())
                .containsEntry(ResourceKey.of(new ItemStack(Items.GOLD_INGOT)), HugeCount.of(1L));
        job.recordInjected(fixture.gold.copy(), null);
        assertThat(job.pendingOutputs()).isEmpty();
        assertThat(job.finished()).isFalse();

        HugeCpuJob.PushAttempt rejected = job.preparePush(null);
        assertThat(rejected).isNotNull();
        job.rejectPush(rejected);
        assertThat(job.inventory().stock(fixture.iron)).isEqualTo(HugeCount.of(99L));
    }

    @Test
    void refundMovesWholeInventoryAndReportsRejectedRemainder() {
        Fixture fixture = fixture(HugeCount.of(2L));
        fixture.inventory.injectStock(fixture.iron, HugeCount.of(2L), null);
        HugeCpuJob job = HugeCpuJob.begin(fixture.plan, fixture.inventory);
        FakeSource source = new FakeSource();

        Map<ResourceKey, HugeCount> rejected = HugeCpuExecutionService.refund(job,
                Collections.singletonList(source), null);

        assertThat(rejected).isEmpty();
        assertThat(job.inventory().snapshot()).isEmpty();
        assertThat(source.stock(fixture.iron)).isEqualTo(HugeCount.of(2L));
    }

    @Test
    void serviceSubmitTickInjectFinishEndToEnd() {
        Fixture fixture = fixture(HugeCount.of(1L));
        FakeSource source = new FakeSource();
        source.injectStock(fixture.iron, HugeCount.of(1L), null);
        HugeCpuPlan plan = HugeCpuPlanBuilder.of(fixture.gold.copy(),
                Collections.singletonMap(fixture.iron.copy(), BigInteger.ONE),
                fixture.plan.steps());

        HugeCpuExecutionService.SubmitResult submitted = HugeCpuExecutionService.submit(plan,
                Collections.singletonList(source), null);
        assertThat(submitted.started()).isTrue();
        HugeCpuJob job = submitted.job();
        assertThat(job.inventory().stock(fixture.iron)).isEqualTo(HugeCount.of(1L));

        FakeHost host = new FakeHost();
        assertThat(HugeCpuExecutionService.tick(host, job)).isFalse();
        assertThat(host.pushed).isEqualTo(1);

        assertThat(HugeCpuExecutionService.inject(fixture.gold.copy(), Actionable.MODULATE, job, null)).isNull();
        assertThat(HugeCpuExecutionService.tick(host, job)).isTrue();
        assertThat(host.delivered).isNotNull();
        assertThat(host.delivered.getStackSize()).isEqualTo(1L);
        assertThat(job.inventory().snapshot()).isEmpty();
    }

    @Test
    void rootAmountAndDeliveredCounterUseHugeCarrier() {
        Fixture fixture = fixture(HugeCount.of(1L));
        IAEItemStack root = hugeRoot();
        HugeCpuPlan plan = HugeCpuPlanBuilder.of(root, Collections.emptyMap(), fixture.plan.steps());

        HugeCpuJob job = HugeCpuJob.begin(plan, new HugeCpuInventory());
        assertThat(job.rootAmount()).isEqualTo(HugeCount.of(OVER_LONG));

        job.recordRootDelivered(HugeCount.of(3L));
        NBTTagCompound tag = HugeCpuJobCodec.write(job);
        assertThat(HugeCpuJobCodec.readDeliveredRoot(tag)).isEqualTo(HugeCount.of(3L));
        assertThat(tag.getCompoundTag("Root").getByteArray("HugeAmount")).isNotEmpty();
    }

    @Test
    void finishDeliversRootInIntChunksAcrossTicks() throws Exception {
        Fixture fixture = fixture(HugeCount.of(1L));
        BigInteger amount = BigInteger.valueOf(Integer.MAX_VALUE).multiply(BigInteger.valueOf(65L));
        IAEItemStack root = hugeRoot(amount);
        HugeCpuPlan plan = HugeCpuPlanBuilder.of(root, Collections.emptyMap(), fixture.plan.steps());
        HugeCpuInventory inventory = new HugeCpuInventory();
        inventory.injectStock(root, HugeCount.of(amount), null);
        HugeCpuJob job = HugeCpuJob.begin(plan, inventory, HugeCount.ZERO);

        java.lang.reflect.Field cursor = HugeCpuJob.class.getDeclaredField("cursor");
        cursor.setAccessible(true);
        cursor.setInt(job, job.stepCount());

        FakeHost host = new FakeHost();
        assertThat(HugeCpuExecutionService.tick(host, job)).isFalse();
        assertThat(job.deliveredRoot()).isEqualTo(HugeCount.of(
                BigInteger.valueOf(Integer.MAX_VALUE).multiply(BigInteger.valueOf(4L))));
        for (int tick = 0; tick < 20 && !host.completed; tick++) {
            HugeCpuExecutionService.tick(host, job);
        }
        assertThat(host.completed).isTrue();
        assertThat(job.deliveredRoot()).isEqualTo(HugeCount.of(amount));
    }

    private static IAEItemStack hugeRoot() {
        return hugeRoot(OVER_LONG);
    }

    private static IAEItemStack hugeRoot(BigInteger amount) {
        IAEItemStack root = mock(IAEItemStack.class, withSettings().extraInterfaces(HugeStackView.class));
        when(root.copy()).thenReturn(root);
        when(root.getStackSize()).thenReturn(5L);
        when(root.getDefinition()).thenReturn(new ItemStack(Items.GOLD_INGOT));
        when(((HugeStackView) root).ae2e$hugeCount()).thenReturn(HugeCount.of(amount));
        return root;
    }

    @Test
    void serviceSubmitPrefetchesOverLongExtraction() {
        Fixture fixture = fixture(HugeCount.of(1L));
        BigInteger required = OVER_LONG;
        FakeSource source = new FakeSource();
        source.injectStock(fixture.iron, HugeCount.of(required), null);
        HugeCpuPlan plan = HugeCpuPlanBuilder.of(fixture.gold.copy(),
                Collections.singletonMap(fixture.iron.copy(), required), fixture.plan.steps());

        HugeCpuExecutionService.SubmitResult submitted = HugeCpuExecutionService.submit(plan,
                Collections.singletonList(source), null);
        assertThat(submitted.started()).isTrue();
        assertThat(submitted.job().inventory().stock(fixture.iron)).isEqualTo(HugeCount.of(required));
        assertThat(source.stock(fixture.iron)).isEqualTo(HugeCount.ZERO);
    }

    @Test
    void codecRoundTripRestoresRemainingStepsAndInventory() {
        Fixture fixture = fixture(HugeCount.of(OVER_LONG));
        fixture.inventory.injectStock(fixture.iron, HugeCount.of(7L), null);
        HugeCpuJob job = HugeCpuJob.begin(fixture.plan, fixture.inventory);
        HugeCpuJob.PushAttempt attempt = job.preparePush(null);
        job.acceptPush(attempt);

        NBTTagCompound data = HugeCpuJobCodec.write(job);
        assertThat(HugeCpuJobCodec.present(data)).isTrue();
        HugeCpuInventory inventory = HugeCpuJobCodec.readInventory(data);
        assertThat(inventory).isNotNull();
        HugeCpuPlan restored = HugeCpuPlanCodec.read(data, access(fixture.pattern, fixture.gold));
        assertThat(restored).isNotNull();

        HugeCpuJob resumed = HugeCpuJob.begin(restored, inventory);
        assertThat(resumed.remaining(0)).isEqualTo(HugeCount.of(OVER_LONG.subtract(BigInteger.ONE)));
        assertThat(resumed.inventory().stock(fixture.iron)).isEqualTo(HugeCount.of(6L));
        assertThat(resumed.nextStep()).isZero();
    }

    @Test
    void returnedCatalystIsRegisteredAsExpectedOutput() {
        IAEItemStack iron = stack(Items.IRON_INGOT, 1L);
        IAEItemStack gold = stack(Items.GOLD_INGOT, 1L);
        IAEItemStack catalyst = stack(Items.DIAMOND, 1L);
        ICraftingPatternDetails pattern = mock(ICraftingPatternDetails.class);
        when(pattern.getInputs()).thenReturn(new IAEItemStack[] {iron});
        when(pattern.getCondensedOutputs()).thenReturn(new IAEItemStack[] {gold});
        when(pattern.getPattern()).thenReturn(new ItemStack(Items.PAPER));
        Map<IAEItemStack, Long> perCraft = new LinkedHashMap<>();
        perCraft.put(iron, 1L);
        Map<IAEItemStack, Long> returns = new LinkedHashMap<>();
        returns.put(catalyst, 1L);
        HugeCpuPlan plan = HugeCpuPlanBuilder.of(gold.copy(), Collections.emptyMap(),
                Collections.singletonList(HugeCpuPlanBuilder.step(pattern, BigInteger.ONE, perCraft,
                        Collections.singletonList(iron), returns)));
        HugeCpuInventory inventory = new HugeCpuInventory();
        assertThat(inventory.injectStock(iron.copy(), HugeCount.of(1L), null).isZero()).isTrue();
        HugeCpuJob job = HugeCpuJob.begin(plan, inventory);

        HugeCpuJob.PushAttempt attempt = job.preparePush(null);
        assertThat(attempt).isNotNull();
        job.acceptPush(attempt);

        assertThat(job.expectedOutputs()).containsKey(ResourceKey.from(catalyst));
    }

    @Test
    void pendingOutputsSurviveCodecAndCanResumeNextStep() {
        Fixture fixture = fixture(HugeCount.of(2L));
        fixture.inventory.injectStock(fixture.iron, HugeCount.of(2L), null);
        HugeCpuJob job = HugeCpuJob.begin(fixture.plan, fixture.inventory);
        job.acceptPush(job.preparePush(null));
        NBTTagCompound data = HugeCpuJobCodec.write(job);
        HugeCpuPlan restored = HugeCpuPlanCodec.read(data, access(fixture.pattern, fixture.gold));
        HugeCpuInventory inventory = HugeCpuJobCodec.readInventory(data);

        HugeCpuJob resumed = HugeCpuJob.resume(restored, inventory, HugeCpuJobCodec.readDeliveredRoot(data),
                HugeCpuJobCodec.readExpectedOutputs(data), HugeCpuJobCodec.readReceivedOutputs(data));

        assertThat(resumed.pendingOutputs()).containsEntry(ResourceKey.from(fixture.gold), HugeCount.of(1L));
        assertThat(resumed.expectsOutput(fixture.gold)).isTrue();
        assertThat(resumed.recordInjected(fixture.gold.copy(), null)).isEqualTo(HugeCount.ZERO);
        assertThat(resumed.pendingOutputs()).isEmpty();
        assertThat(resumed.preparePush(null)).isNotNull();
    }

    @Test
    void unknownRootAndVersionGateAreExplicit() {
        Fixture fixture = fixture(HugeCount.of(1L));
        HugeCpuJob job = HugeCpuJob.begin(fixture.plan, fixture.inventory);
        NBTTagCompound original = HugeCpuJobCodec.write(job);
        original.setString("futureKey", "preserved");
        job.preserveUnknownRoot(original);

        NBTTagCompound written = HugeCpuJobCodec.write(job);
        assertThat(written.getString("futureKey")).isEqualTo("preserved");
        written.setInteger("V", 2);
        assertThat(HugeCpuJobCodec.present(written)).isFalse();
    }

    @Test
    void amountCodecRejectsUnrecoverableValuesBeforeWriting() {
        assertThatThrownBy(() -> HugeCpuAmountCodec.validateAmountForWrite(
                HugeCount.of(BigInteger.ONE.shiftLeft(2048)))).isInstanceOf(IllegalArgumentException.class);
        Map<ResourceKey, HugeCount> amounts = new TreeMap<>();
        for (int index = 0; index <= HugeCpuAmountCodec.MAX_ENTRIES; index++) {
            ItemStack stack = new ItemStack(Items.IRON_INGOT);
            stack.setTagInfo("variant", new net.minecraft.nbt.NBTTagInt(index));
            amounts.put(ResourceKey.of(stack), HugeCount.of(1L));
        }
        assertThatThrownBy(() -> HugeCpuAmountCodec.validateForWrite(amounts))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void submitRejectsOutputKeyOverflowBeforePrefetch() {
        List<HugeCpuPlan.Step> steps = new ArrayList<>();
        for (int index = 0; index <= HugeCpuAmountCodec.MAX_ENTRIES; index++) {
            ItemStack output = new ItemStack(Items.GOLD_INGOT);
            output.setTagInfo("variant", new net.minecraft.nbt.NBTTagInt(index));
            ICraftingPatternDetails pattern = mock(ICraftingPatternDetails.class);
            when(pattern.getCondensedOutputs()).thenReturn(new IAEItemStack[] {AEItemStack.fromItemStack(output)});
            steps.add(HugeCpuPlanBuilder.step(pattern, BigInteger.ONE, Collections.emptyMap(),
                    Collections.emptyList()));
        }
        HugeCpuPlan plan = HugeCpuPlanBuilder.of(stack(Items.GOLD_INGOT, 1L), Collections.emptyMap(), steps);

        HugeCpuExecutionService.SubmitResult result = HugeCpuExecutionService.submit(plan,
                Collections.singletonList(new FakeSource()), null);

        assertThat(result.started()).isFalse();
        assertThat(result.failure()).contains("数量条目数不可持久化");
    }

    @Test
    void emissionIsConsumedOnlyAfterAcceptedPush() {
        Fixture fixture = fixture(HugeCount.of(1L));
        HugeCpuPlan plan = HugeCpuPlanBuilder.of(fixture.gold.copy(), Collections.emptyMap(),
                fixture.plan.steps(), true, Collections.emptyMap(),
                Collections.singletonMap(fixture.iron.copy(), BigInteger.ONE));
        HugeCpuJob job = HugeCpuJob.begin(plan, fixture.inventory);

        HugeCpuJob.PushAttempt rejected = job.preparePush(null);
        assertThat(rejected.inputs()).containsEntry(ResourceKey.from(fixture.iron), HugeCount.of(1L));
        job.rejectPush(rejected);
        assertThat(job.emissionObligations()).containsEntry(ResourceKey.from(fixture.iron), HugeCount.of(1L));
        assertThat(fixture.inventory.snapshot()).isEmpty();

        HugeCpuJob.PushAttempt accepted = job.preparePush(null);
        job.acceptPush(accepted);
        assertThat(job.emissionObligations()).isEmpty();
        assertThat(job.recordInjected(fixture.gold.copy(), null)).isEqualTo(HugeCount.ZERO);
        assertThat(job.finished()).isTrue();
    }

    @Test
    void outputBeyondPendingIsReturnedToNetwork() {
        Fixture fixture = fixture(HugeCount.of(1L));
        fixture.inventory.injectStock(fixture.iron, HugeCount.of(1L), null);
        HugeCpuJob job = HugeCpuJob.begin(fixture.plan, fixture.inventory);
        job.acceptPush(job.preparePush(null));
        IAEItemStack two = fixture.gold.copy();
        two.setStackSize(2L);

        assertThat(job.recordInjected(two, null)).isEqualTo(HugeCount.of(1L));
        assertThat(job.pendingOutputs()).isEmpty();
        assertThat(job.inventory().stock(fixture.gold)).isEqualTo(HugeCount.of(1L));
        assertThat(job.expectsOutput(fixture.gold)).isFalse();
    }

    @Test
    void deliveryPhaseWithNoRemainingStepsCanResume() {
        Fixture fixture = fixture(HugeCount.of(1L));
        fixture.inventory.injectStock(fixture.iron, HugeCount.of(1L), null);
        HugeCpuJob job = HugeCpuJob.begin(fixture.plan, fixture.inventory);
        job.acceptPush(job.preparePush(null));
        job.recordInjected(fixture.gold.copy(), null);
        NBTTagCompound data = HugeCpuJobCodec.write(job);

        assertThat(data.getTagList("Steps", 10)).isEmpty();
        HugeCpuPlan restored = HugeCpuPlanCodec.read(data, access(fixture.pattern, fixture.gold));
        HugeCpuInventory inventory = HugeCpuJobCodec.readInventory(data);
        HugeCpuJob resumed = HugeCpuJob.resume(restored, inventory, HugeCpuJobCodec.readDeliveredRoot(data));
        assertThat(resumed.finished()).isTrue();
        assertThat(resumed.inventory().stock(fixture.gold)).isEqualTo(HugeCount.of(1L));
    }

    @Test
    void duplicateInventoryKeysAreRejected() {
        HugeCpuInventory inventory = new HugeCpuInventory();
        inventory.injectStock(stack(Items.IRON_INGOT, 1L), HugeCount.of(1L), null);
        NBTTagCompound data = inventory.writeNbt();
        data.getTagList("HugeInventory", 10).appendTag(
                data.getTagList("HugeInventory", 10).getCompoundTagAt(0).copy());
        HugeCpuInventory corrupted = new HugeCpuInventory();

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> corrupted.readNbt(data))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("重复资源键");
    }

    @Test
    void pushExceptionRestoresInputsAndBusyMediumDoesNotConsumePower() {
        Fixture fixture = fixture(HugeCount.of(1L));
        fixture.inventory.injectStock(fixture.iron, HugeCount.of(1L), null);
        HugeCpuJob job = HugeCpuJob.begin(fixture.plan, fixture.inventory);
        FakeHost host = new FakeHost();
        host.throwOnPush = true;

        assertThat(HugeCpuExecutionService.tick(host, job)).isTrue();
        assertThat(job.inventory().stock(fixture.iron)).isEqualTo(HugeCount.of(1L));
        assertThat(host.failure).contains("已回滚本次输入");

        HugeCpuJob waiting = HugeCpuJob.begin(fixture.plan, fixture.inventory);
        FakeHost busy = new FakeHost();
        busy.canPush = false;
        assertThat(HugeCpuExecutionService.tick(busy, waiting)).isFalse();
        assertThat(waiting.inventory().stock(fixture.iron)).isEqualTo(HugeCount.of(1L));
        org.mockito.Mockito.verify(busy.energy, org.mockito.Mockito.never()).extractAEPower(
                org.mockito.ArgumentMatchers.anyDouble(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void partialRootDeliveryIsCreditedAndRetriedWithoutAbort() throws Exception {
        Fixture fixture = fixture(HugeCount.of(1L));
        BigInteger amount = BigInteger.valueOf(Integer.MAX_VALUE).add(BigInteger.valueOf(2L));
        IAEItemStack root = hugeRoot(amount);
        HugeCpuPlan plan = HugeCpuPlanBuilder.of(root, Collections.emptyMap(), fixture.plan.steps());
        HugeCpuInventory inventory = new HugeCpuInventory();
        inventory.injectStock(root, HugeCount.of(amount), null);
        HugeCpuJob job = HugeCpuJob.begin(plan, inventory, HugeCount.ZERO);
        java.lang.reflect.Field cursor = HugeCpuJob.class.getDeclaredField("cursor");
        cursor.setAccessible(true);
        cursor.setInt(job, job.stepCount());
        FakeHost host = new FakeHost();
        host.deliveryLeftover = BigInteger.ONE;

        assertThat(HugeCpuExecutionService.tick(host, job)).isFalse();
        assertThat(job.deliveredRoot()).isEqualTo(HugeCount.of((long) Integer.MAX_VALUE - 1L));
        assertThat(job.inventory().stock(root)).isEqualTo(HugeCount.of(3L));
        assertThat(host.completed).isFalse();

        host.deliveryLeftover = BigInteger.ZERO;
        assertThat(HugeCpuExecutionService.tick(host, job)).isTrue();
        assertThat(job.deliveredRoot()).isEqualTo(HugeCount.of(amount));
        assertThat(host.completed).isTrue();
    }

    @Test
    void refundKeepsFailedKeyAndContinuesRemainingKeys() {
        Fixture fixture = fixture(HugeCount.of(1L));
        fixture.inventory.injectStock(fixture.iron, HugeCount.of(2L), null);
        fixture.inventory.injectStock(fixture.gold, HugeCount.of(3L), null);
        HugeCpuJob job = HugeCpuJob.begin(fixture.plan, fixture.inventory);
        HugeStockSource failing = new HugeStockSource() {
            @Override
            public HugeCount stock(IAEItemStack template) {
                return HugeCount.ZERO;
            }

            @Override
            public HugeCount extractStock(IAEItemStack template, HugeCount amount, Actionable mode,
                    IActionSource source) {
                return HugeCount.ZERO;
            }

            @Override
            public HugeCount injectStock(IAEItemStack template, HugeCount amount, IActionSource source) {
                if (ResourceKey.from(template).equals(ResourceKey.from(fixture.gold))) {
                    throw new IllegalStateException("injected failure");
                }
                return HugeCount.ZERO;
            }
        };

        Map<ResourceKey, HugeCount> rejected = HugeCpuExecutionService.refund(job,
                Collections.singletonList(failing), null);

        assertThat(rejected).containsEntry(ResourceKey.from(fixture.gold), HugeCount.of(3L));
        assertThat(job.inventory().stock(fixture.iron)).isEqualTo(HugeCount.ZERO);
        assertThat(job.inventory().stock(fixture.gold)).isEqualTo(HugeCount.of(3L));
    }

    @Test
    void midflightWithoutOutputObligationsIsRejectedButDeliveryPhaseRemainsCompatible() {
        Fixture fixture = fixture(HugeCount.of(2L));
        fixture.inventory.injectStock(fixture.iron, HugeCount.of(2L), null);
        HugeCpuJob job = HugeCpuJob.begin(fixture.plan, fixture.inventory);
        job.acceptPush(job.preparePush(null));
        NBTTagCompound midflight = HugeCpuJobCodec.write(job);
        midflight.removeTag("ExpectedOutputs");
        midflight.removeTag("ReceivedOutputs");
        assertThat(HugeCpuJobCodec.readExpectedOutputs(midflight)).isNull();
        assertThat(HugeCpuJobCodec.readReceivedOutputs(midflight)).isNull();

        job.recordInjected(fixture.gold.copy(), null);
        job.acceptPush(job.preparePush(null));
        job.recordInjected(fixture.gold.copy(), null);
        NBTTagCompound delivery = HugeCpuJobCodec.write(job);
        delivery.removeTag("ExpectedOutputs");
        delivery.removeTag("ReceivedOutputs");
        assertThat(delivery.getTagList("Steps", 10)).isEmpty();
        assertThat(HugeCpuJobCodec.readExpectedOutputs(delivery)).isEmpty();
        assertThat(HugeCpuJobCodec.readReceivedOutputs(delivery)).isEmpty();
    }

    private static final class Fixture {
        private final HugeCpuPlan plan;
        private final ICraftingPatternDetails pattern;
        private final IAEItemStack iron;
        private final IAEItemStack gold;
        private final HugeCpuInventory inventory;

        private Fixture(HugeCpuPlan plan, ICraftingPatternDetails pattern, IAEItemStack iron, IAEItemStack gold,
                HugeCpuInventory inventory) {
            this.plan = plan;
            this.pattern = pattern;
            this.iron = iron;
            this.gold = gold;
            this.inventory = inventory;
        }
    }

    private static final class FakeHost implements HugeCpuHost {
        private final List<net.minecraft.inventory.InventoryCrafting> tables = new ArrayList<>();
        private final IEnergyGrid energy = mock(IEnergyGrid.class);
        private int pushed;
        private boolean canPush = true;
        private boolean throwOnPush;
        private IAEItemStack delivered;
        private BigInteger deliveryLeftover = BigInteger.ZERO;
        private boolean completed;
        private final List<IAEItemStack> retained = new ArrayList<>();
        private String failure;

        private FakeHost() {
            when(this.energy.extractAEPower(org.mockito.ArgumentMatchers.anyDouble(),
                    org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(1.0d);
        }

        @Override
        public IActionSource actionSource() {
            return null;
        }

        @Override
        public int operationBudget() {
            return 4;
        }

        @Override
        public IEnergyGrid energy() {
            return this.energy;
        }

        @Override
        public boolean canPush(ICraftingPatternDetails details) {
            return this.canPush;
        }

        @Override
        public boolean push(ICraftingPatternDetails details, net.minecraft.inventory.InventoryCrafting table) {
            if (this.throwOnPush) {
                throw new IllegalStateException("medium failed");
            }
            this.tables.add(table);
            this.pushed++;
            return true;
        }

        @Override
        public void markCpuDirty() {
        }

        @Override
        public BigInteger deliverFinal(IAEItemStack stack) {
            this.delivered = stack;
            return this.deliveryLeftover;
        }

        @Override
        public void retainHuge(IAEItemStack template, BigInteger amount) {
            IAEItemStack copy = template.copy();
            copy.setStackSize(amount.min(BigInteger.valueOf(Long.MAX_VALUE)).longValue());
            this.retained.add(copy);
        }

        @Override
        public void completeHuge() {
            this.completed = true;
        }

        @Override
        public void rejectHuge(String reason) {
            this.failure = reason;
        }
    }

    private static final class FakeSource implements HugeStockSource {
        private final Map<ResourceKey, HugeCount> contents = new TreeMap<>();

        @Override
        public HugeCount stock(IAEItemStack template) {
            ResourceKey key = ResourceKey.from(template);
            return key == null ? HugeCount.ZERO : this.contents.getOrDefault(key, HugeCount.ZERO);
        }

        @Override
        public HugeCount extractStock(IAEItemStack template, HugeCount amount,
                appeng.api.config.Actionable mode, appeng.api.networking.security.IActionSource source) {
            ResourceKey key = ResourceKey.from(template);
            if (key == null) {
                return HugeCount.ZERO;
            }
            HugeCount current = this.contents.getOrDefault(key, HugeCount.ZERO);
            HugeCount extracted = current.min(amount);
            HugeCount left = current.subtract(extracted);
            if (left.isZero()) {
                this.contents.remove(key);
            } else {
                this.contents.put(key, left);
            }
            return extracted;
        }

        @Override
        public HugeCount injectStock(IAEItemStack template, HugeCount amount,
                appeng.api.networking.security.IActionSource source) {
            ResourceKey key = ResourceKey.from(template);
            if (key != null && amount != null && !amount.isZero()) {
                this.contents.merge(key, amount, HugeCount::add);
            }
            return HugeCount.ZERO;
        }
    }
}
