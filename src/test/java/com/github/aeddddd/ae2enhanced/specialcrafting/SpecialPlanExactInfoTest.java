package com.github.aeddddd.ae2enhanced.specialcrafting;

import appeng.api.storage.data.IAEItemStack;
import appeng.crafting.CraftingJob;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.Collections;

import static com.github.aeddddd.ae2enhanced.test.support.SimulationEnv.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/** IM 精确计划快照：普通数量与超 long 数量的分类、汇总和传输判定。 */
public class SpecialPlanExactInfoTest {

    @BeforeAll
    static void bootstrap() {
        AE2TestBootstrap.boot();
    }

    @Test
    public void computeMirrorsDisplayCategoriesForLongPlan() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack stone = block(Blocks.STONE);
        IAEItemStack stick = item(Items.STICK);
        env.addPattern(new ProcessingPatternBuilder(mult(stick, 4)).addPreciseInput(2, stone).build());
        env.addStoredItem(mult(stone, 64));

        CraftingJob job = env.runIm(mult(stick, 8));
        assertThat(job.getByteTotal()).isEqualTo(20L);
        SpecialPlanExactInfo exact = SpecialPlanExactInfo.compute(job);

        IAEItemStack stoneKey = RecursiveCraftingHelper.canon(stone);
        IAEItemStack stickKey = RecursiveCraftingHelper.canon(stick);
        assertThat(exact.requiresTransfer()).isFalse();
        assertThat(exact.bytesAvailable).isTrue();
        assertThat(exact.amountFor(stoneKey, SpecialPlanExactInfo.Kind.STORED))
                .isEqualTo(HugeCount.of(4));
        assertThat(exact.amountFor(stickKey, SpecialPlanExactInfo.Kind.PENDING))
                .isEqualTo(HugeCount.of(8));
        assertThat(exact.missing).isEmpty();
        assertThat(exact.callCountOf(stickKey)).isEqualTo(HugeCount.of(2));
        assertThat(exact.storedTotal).isEqualTo(HugeCount.of(4));
        assertThat(exact.pendingTotal).isEqualTo(HugeCount.of(8));
    }

    @Test
    public void hugeDemandSurvivesNativeOutputCopyAndChargesFullSimulation() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack stone = block(Blocks.STONE);
        IAEItemStack stick = item(Items.STICK);
        env.addPattern(new ProcessingPatternBuilder(stick).addPreciseInput(1, stone).build());
        env.addStoredItem(mult(stone, 3L));
        BigInteger demand = BigInteger.TEN.pow(30).add(BigInteger.ONE);
        IAEItemStack request = mock(IAEItemStack.class, withSettings().extraInterfaces(HugeStackView.class));
        when(request.getStackSize()).thenReturn(Long.MAX_VALUE);
        when(request.copy()).thenAnswer(invocation -> mult(stick, Long.MAX_VALUE));
        when(((HugeStackView) request).ae2e$hugeCount()).thenReturn(HugeCount.of(demand));
        ImCraftingJob job = (ImCraftingJob) env.runIm(request);
        assertThat(job.requested()).isEqualTo(HugeCount.of(demand));
        SpecialPlanExactInfo info = SpecialPlanExactInfo.compute(job);
        assertThat(info.pendingTotal.toBigInteger()).isEqualTo(demand);
        assertThat(info.missingTotal.toBigInteger()).isEqualTo(demand.subtract(BigInteger.valueOf(3L)));
        assertThat(job.resolvedPlan().byteTotal().toBigInteger()).isEqualTo(demand.shiftLeft(3).add(BigInteger.valueOf(3L)));
        assertThat(job.isSimulation()).isTrue();
        assertThat(job.validateSubmission()).isFalse();
    }

    @Test
    public void extractionBeyondIntStillChargesFullAmount() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack stone = block(Blocks.STONE);
        IAEItemStack stick = item(Items.STICK);
        env.addPattern(new ProcessingPatternBuilder(stick).addPreciseInput(1, stone).build());
        long count = 1L << 32;
        env.addStoredItem(mult(stone, count));
        ImCraftingJob job = (ImCraftingJob) env.runIm(mult(stick, count));
        assertThat(job.getByteTotal()).isEqualTo(count * 9L);
        assertThat(job.validateSubmission()).isTrue();
    }

    @Test
    public void callsAndExtractionFitSeparatelyButTotalOverflowIsSimulationOnly() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack stone = block(Blocks.STONE);
        IAEItemStack stick = item(Items.STICK);
        env.addPattern(new ProcessingPatternBuilder(stick).addPreciseInput(1, stone).build());
        long count = Long.MAX_VALUE / 9L + 1L;
        env.addStoredItem(mult(stone, count));
        ImCraftingJob job = (ImCraftingJob) env.runIm(mult(stick, count));
        assertThat(job.resolvedPlan().byteTotal().toBigInteger()).isEqualTo(BigInteger.valueOf(count).multiply(BigInteger.valueOf(9)));
        assertThat(job.getByteTotal()).isEqualTo(Long.MAX_VALUE);
        assertThat(job.isSimulation()).isTrue();
        assertThat(job.validateSubmission()).isFalse();
    }

    @Test
    public void superLongAmountsRequireTransferAndDisableNativeBytes() {
        IAEItemStack stone = RecursiveCraftingHelper.canon(block(Blocks.STONE));
        HugeCount huge = HugeCount.of(BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE));
        SpecialPlanExactInfo exact = new SpecialPlanExactInfo(
                Collections.singletonMap(stone, huge),
                Collections.emptyMap(),
                Collections.emptyMap(),
                Collections.singletonMap(stone, huge),
                false, false);

        assertThat(exact.bytesAvailable).isFalse();
        assertThat(exact.requiresTransfer()).isTrue();
        assertThat(exact.storedTotal).isEqualTo(huge);
        assertThat(exact.amountFor(stone, SpecialPlanExactInfo.Kind.STORED)).isEqualTo(huge);
        assertThat(exact.callCountOf(stone)).isEqualTo(huge);
    }
}
