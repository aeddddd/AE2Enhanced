package com.github.aeddddd.ae2enhanced.crafting;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AssemblyHubEnergy} 测试。
 *
 * <p>覆盖：能量优化模块的每级减半与满级归零、单 tick 额定上限（2.1G）截断、
 * 以及 0 份/0 单价/0 额度的边界。</p>
 */
public class AssemblyHubEnergyTest {

    private static final long BASE = 16384L;

    // ------------------------------------------------------------------
    // 单价：每级减半，满级归零
    // ------------------------------------------------------------------

    /** 未安装模块时为配置基础单价。 */
    @Test
    public void testBaseCostWithoutModules() {
        assertThat(AssemblyHubEnergy.perCraftCost(BASE, 0)).isEqualTo(BASE);
    }

    /** 每级减半：1~4 张分别为 1/2、1/4、1/8、1/16。 */
    @Test
    public void testCostHalvesPerModule() {
        assertThat(AssemblyHubEnergy.perCraftCost(BASE, 1)).isEqualTo(BASE / 2);
        assertThat(AssemblyHubEnergy.perCraftCost(BASE, 2)).isEqualTo(BASE / 4);
        assertThat(AssemblyHubEnergy.perCraftCost(BASE, 3)).isEqualTo(BASE / 8);
        assertThat(AssemblyHubEnergy.perCraftCost(BASE, 4)).isEqualTo(BASE / 16);
    }

    /** 满级（5 张）完全不耗能，超过满级同样为 0。 */
    @Test
    public void testFullModulesAreFree() {
        assertThat(AssemblyHubEnergy.perCraftCost(BASE, AssemblyHubEnergy.FREE_MODULE_COUNT)).isZero();
        assertThat(AssemblyHubEnergy.perCraftCost(BASE, 99)).isZero();
    }

    /** 减半不产生 0 单价（除满级外），下限 1 FE；基础单价为 0 时恒为 0。 */
    @Test
    public void testCostFloorAndZeroBase() {
        assertThat(AssemblyHubEnergy.perCraftCost(1L, 1)).isEqualTo(1L);
        assertThat(AssemblyHubEnergy.perCraftCost(3L, 1)).isEqualTo(1L);
        assertThat(AssemblyHubEnergy.perCraftCost(0L, 0)).isZero();
        assertThat(AssemblyHubEnergy.perCraftCost(-5L, 0)).isZero();
    }

    // ------------------------------------------------------------------
    // 计费需求：单 tick 额定上限
    // ------------------------------------------------------------------

    /** 未触及上限时需求 = 份数 × 单价。 */
    @Test
    public void testDemandIsOpsTimesPrice() {
        assertThat(AssemblyHubEnergy.demandForTest(64L, BASE, AssemblyHubEnergy.RATED_CAP_PER_TICK))
                .isEqualTo(64L * BASE);
    }

    /** 超过本 tick 剩余额度时按额度截断（额定最大功耗语义）。 */
    @Test
    public void testDemandCappedByTickRoom() {
        long room = 1000L;
        assertThat(AssemblyHubEnergy.demandForTest(64L, BASE, room)).isEqualTo(room);
    }

    /** 免费（单价 0）、无份数、额度耗尽时均不计费。 */
    @Test
    public void testDemandZeroCases() {
        assertThat(AssemblyHubEnergy.demandForTest(10L, 0L, 1000L)).isZero();
        assertThat(AssemblyHubEnergy.demandForTest(0L, BASE, 1000L)).isZero();
        assertThat(AssemblyHubEnergy.demandForTest(10L, BASE, 0L)).isZero();
        assertThat(AssemblyHubEnergy.demandForTest(10L, BASE, -1L)).isZero();
    }

    @Test
    public void testBatchTotalHalvesAndCarriesFraction() {
        AssemblyHubEnergy.Bill first = AssemblyHubEnergy.bill(1L, 1L, 1, Long.MAX_VALUE, 0L);
        assertThat(first.demand).isZero();
        assertThat(first.carry).isEqualTo(AssemblyHubEnergy.SCALE / 2);

        AssemblyHubEnergy.Bill second = AssemblyHubEnergy.bill(1L, 1L, 1, Long.MAX_VALUE, first.carry);
        assertThat(second.demand).isEqualTo(1L);
        assertThat(second.carry).isZero();

        AssemblyHubEnergy.Bill full = AssemblyHubEnergy.bill(100L, 1L, 5, Long.MAX_VALUE, first.carry);
        assertThat(full.demand).isZero();
        assertThat(full.carry).isZero();
    }

    /** 乘法溢出时饱和到 Long.MAX_VALUE，再由额度截断。 */
    @Test
    public void testDemandSaturatesOnOverflow() {
        assertThat(AssemblyHubEnergy.demandForTest(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE))
                .isEqualTo(Long.MAX_VALUE);
        assertThat(AssemblyHubEnergy.demandForTest(Long.MAX_VALUE, Long.MAX_VALUE, 1000L)).isEqualTo(1000L);
    }

}
