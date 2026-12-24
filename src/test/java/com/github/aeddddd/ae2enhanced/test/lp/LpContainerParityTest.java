package com.github.aeddddd.ae2enhanced.test.lp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import appeng.api.storage.data.IAEItemStack;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.crafting.CraftingJob;
import appeng.util.item.AEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.im.IntegerPlan;
import com.github.aeddddd.ae2enhanced.im.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.test.support.PlanView;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/**
 * 容器物合成的 LP 批量处理（parity 对齐）,1.12.2 移植.
 * <p>原生对容器样板逐次循环并逐次回记容器（CraftingTreeProcess 容器路径）;
 * LP 批量记账（消耗 N、回记 N-1 容器,首个循环不预贷）,数学等价.
 * 1.12.2 的容器语义直接来自 {@code Item.hasContainerItem/getContainerItem},
 * 测试使用真实物品（水桶/奶桶 → 空桶）;1.20.1 的蜂蜜瓶场景以水/奶桶替代.</p>
 */
public class LpContainerParityTest {

    private static IAEItemStack item(Item i) {
        return AEItemStack.fromItemStack(new ItemStack(i));
    }

    private static IAEItemStack block(net.minecraft.block.Block b) {
        return AEItemStack.fromItemStack(new ItemStack(b));
    }

    private static IAEItemStack mult(IAEItemStack template, long multiplier) {
        IAEItemStack copy = template.copy();
        copy.setStackSize(template.getStackSize() * multiplier);
        return copy;
    }

    private static Map<IAEItemStack, Long> primaryMap(PlanView plan) {
        Map<IAEItemStack, Long> out = new HashMap<>();
        for (Map.Entry<appeng.api.networking.crafting.ICraftingPatternDetails, Long> entry : plan
                .patternTimes().entrySet()) {
            IAEItemStack primary = entry.getKey().getPrimaryOutput();
            if (primary != null) {
                out.merge(RecursiveCraftingHelper.canon(primary), entry.getValue(), Long::sum);
            }
        }
        return out;
    }

    private static void assertParity(SimulationEnv env, IAEItemStack request) {
        CraftingJob nativeJob = env.runNative(request);
        CraftingJob lpJob = env.runIm(request);
        PlanView nativePlan = PlanView.of(nativeJob);
        PlanView lpPlan = PlanView.of(lpJob);
        assertThat(primaryMap(lpPlan)).as("patternTimes").isEqualTo(primaryMap(nativePlan));
        assertThat(lpPlan.usedItems()).as("usedItems").isEqualTo(nativePlan.usedItems());
        assertThat(lpPlan.missingItems()).as("missingItems").isEqualTo(nativePlan.missingItems());
        assertThat(lpPlan.simulation()).as("simulation").isEqualTo(nativePlan.simulation());
    }

    /** 自返还催化剂:容器物即自身(原版无此物品,测试自定义,对应 1.20.1 的
     * ContainerPatternBuilder.withContainer(pattern, catalyst, catalyst)). */
    private static final Item SELF_RETURNING_CATALYST = new Item() {
        @Override
        public boolean hasContainerItem(ItemStack stack) {
            return true;
        }

        @Override
        public ItemStack getContainerItem(ItemStack stack) {
            return stack.copy();
        }
    };

    @Test
    public void processingOnlyCreditsDeclaredOutputsAndCraftingFallsBackBySlot() {
        IAEItemStack water = item(Items.WATER_BUCKET);
        IAEItemStack bucket = item(Items.BUCKET);
        IAEItemStack product = block(Blocks.SLIME_BLOCK);
        for (boolean explicit : new boolean[]{false, true}) {
            SimulationEnv env = new SimulationEnv();
            ProcessingPatternBuilder process = explicit ? new ProcessingPatternBuilder(product, bucket)
                    : new ProcessingPatternBuilder(product);
            ICraftingPatternDetails details = env.addPattern(process.addPreciseInput(1, water).build());
            assertThat(RecipeMathematics.returnsPerCraft(details)).isEmpty();
            env.addStoredItem(mult(water, 8));
            IntegerPlan plan = ((ImCraftingJob) env.runIm(mult(product, 8))).integerPlanForTest();
            assertThat(plan.witness.finalStock.getOrDefault(bucket, BigInteger.ZERO))
                    .isEqualTo(BigInteger.valueOf(explicit ? 8 : 0));
        }
        ICraftingPatternDetails table = mock(ICraftingPatternDetails.class);
        when(table.isCraftable()).thenReturn(true);
        when(table.getInputs()).thenReturn(new IAEItemStack[]{water, null, water});
        assertThat(RecipeMathematics.returnsPerCraft(table)).containsEntry(bucket, 2L);
    }

    /** C1:消耗 4 水桶的处理样板，无显式空桶产物。 */
    @Test
    public void testWaterBucketBulkParity() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack waterBucket = item(Items.WATER_BUCKET);
        IAEItemStack block = block(Blocks.SLIME_BLOCK);
        env.addPattern(new ProcessingPatternBuilder(block).addPreciseInput(4, waterBucket).build());
        env.addStoredItem(mult(waterBucket, 64));

        assertParity(env, mult(block, 16));
    }

    /** C2:处理机明确返回空桶，可循环灌装。 */
    @Test
    public void testContainerReusedDownstreamParity() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack milkBucket = item(Items.MILK_BUCKET);
        IAEItemStack bucket = item(Items.BUCKET);
        IAEItemStack milk = block(Blocks.DIRT); // 以泥土代牛奶(测试物品)
        IAEItemStack cake = item(Items.CAKE);
        // 1 奶桶 → 1 蛋糕,返还 1 空桶;1 空桶 + 1 奶 → 1 奶桶
        env.addPattern(new ProcessingPatternBuilder(cake, bucket).addPreciseInput(1, milkBucket).build());
        env.addPattern(new ProcessingPatternBuilder(milkBucket)
                .addPreciseInput(1, bucket)
                .addPreciseInput(1, milk)
                .build());
        env.addStoredItem(mult(milkBucket, 8));
        env.addStoredItem(mult(milk, 64));

        PlanView plan = PlanView.of(env.runIm(mult(cake, 10)));
        assertThat(plan.simulation()).isFalse();
        assertThat(plan.missingItems()).isEmpty();
        assertThat(plan.usedItems().getOrDefault(RecursiveCraftingHelper.canon(bucket), 0L)).isZero();
        assertThat(plan.usedItems().getOrDefault(RecursiveCraftingHelper.canon(milkBucket), 0L))
                .isEqualTo(8L);
        assertThat(plan.usedItems().getOrDefault(RecursiveCraftingHelper.canon(milk), 0L)).isEqualTo(2L);
    }

    /** C3:深层容器——容器样板嵌在更大订单中间层,不回落、与原生一致. */
    @Test
    public void testDeepContainerInLargerOrderParity() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack waterBucket = item(Items.WATER_BUCKET);
        IAEItemStack block = block(Blocks.SLIME_BLOCK);
        IAEItemStack target = block(Blocks.CHEST);
        env.addPattern(new ProcessingPatternBuilder(target).addPreciseInput(2, block).build());
        env.addPattern(new ProcessingPatternBuilder(block).addPreciseInput(4, waterBucket).build());
        env.addStoredItem(mult(waterBucket, 128));

        assertParity(env, mult(target, 8));
    }

    /** C5:催化剂链(4 低 + 催化 → 1 高,催化自返还)——种子必须计入初始提取.
     * 回归(对应 1.20.1 的 testCatalystChainSeedExtraction):全额预贷会把
     * usedItems(催化)抹成 0,CPU 不提取种子,执行卡死.
     * 处理样板将催化剂列为产物，物品自身的容器属性不可再贡献一次。 */
    @Test
    public void testCatalystChainSeedExtraction() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack low = block(Blocks.STONE);
        IAEItemStack high = block(Blocks.COBBLESTONE);
        IAEItemStack catalyst = item(SELF_RETURNING_CATALYST);
        // 4 低 + 1 催化 → 1 高,催化剂以容器物自返还
        env.addPattern(new ProcessingPatternBuilder(high, catalyst)
                .addPreciseInput(4, low)
                .addPreciseInput(1, catalyst)
                .build());
        env.addStoredItem(mult(low, 64));
        env.addStoredItem(catalyst); // 种子 1

        PlanView lpPlan = PlanView.of(env.runIm(mult(high, 8)));

        assertThat(lpPlan.simulation()).as("LP 计划可提交").isFalse();
        assertThat(lpPlan.missingItems()).as("LP 无缺料").isEmpty();
        // 种子必须出现在初始提取中(1.20.1 原生逐次循环高水位同为 1)
        assertThat(lpPlan.usedItems().get(RecursiveCraftingHelper.canon(catalyst)))
                .as("usedItems 含催化种子").isEqualTo(1L);
        assertThat(((ImCraftingJob) lpPlan.job()).integerPlanForTest().witness.finalStock.get(catalyst))
                .isEqualTo(BigInteger.ONE);
    }

    /** 催化剂没有种子时必须判不可提交，而不是计划可行、执行首步卡住. */
    @Test
    public void testCatalystWithoutSeedIsNotFeasible() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack low = block(Blocks.STONE);
        IAEItemStack high = block(Blocks.COBBLESTONE);
        IAEItemStack catalyst = item(SELF_RETURNING_CATALYST);
        env.addPattern(new ProcessingPatternBuilder(high, catalyst)
                .addPreciseInput(4, low)
                .addPreciseInput(1, catalyst)
                .build());
        env.addStoredItem(mult(low, 64));

        PlanView plan = PlanView.of(env.runIm(mult(high, 8)));

        assertThat(plan.simulation()).as("无催化种子不可提交").isTrue();
        ImCraftingJob job = (ImCraftingJob) plan.job();
        assertThat(job.integerPlanForTest()).isNotNull();
        assertThat(job.integerPlanForTest().status).isEqualTo(IntegerPlan.Status.INFEASIBLE);
        assertThat(job.integerPlanForTest().missing)
                .containsKey(RecursiveCraftingHelper.canon(catalyst));
        assertThat(primaryMap(plan)).containsEntry(RecursiveCraftingHelper.canon(high), 8L);
        assertThat(plan.missingItems()).containsEntry(RecursiveCraftingHelper.canon(catalyst), 1L);
        assertThat(plan.usedItems()).containsEntry(RecursiveCraftingHelper.canon(low), 32L);
        assertThat(job.integerPlanForTest().materializable()).isFalse();
    }

    /**
     * C4:库存不足时判为不可提交且有缺料记录.
     * <p>已知分歧（同 1.20.1,仅不可提交计划）:原生在首个失败迭代即停,调用次数与
     * 缺料量只记一轮;LP 按需求全额上报——不可提交计划的数字无执行语义,
     * 故只断言不可提交判定与缺料非空.</p>
     */
    @Test
    public void testContainerMissingParity() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack waterBucket = item(Items.WATER_BUCKET);
        IAEItemStack block = block(Blocks.SLIME_BLOCK);
        env.addPattern(new ProcessingPatternBuilder(block).addPreciseInput(4, waterBucket).build());
        env.addStoredItem(mult(waterBucket, 4));

        PlanView nativePlan = PlanView.of(env.runNative(mult(block, 8)));
        PlanView lpPlan = PlanView.of(env.runIm(mult(block, 8)));

        assertThat(lpPlan.simulation()).as("LP 判为不可提交").isTrue();
        assertThat(nativePlan.simulation()).as("原生判为不可提交").isTrue();
        assertThat(lpPlan.missingItems()).as("LP 有缺料记录").isNotEmpty();
    }
}
