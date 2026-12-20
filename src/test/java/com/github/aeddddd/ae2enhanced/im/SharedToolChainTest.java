package com.github.aeddddd.ae2enhanced.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialCraftingPortImpl;
import com.github.aeddddd.ae2enhanced.test.support.ExecutionHarness;
import com.github.aeddddd.ae2enhanced.test.support.PlanView;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import org.junit.jupiter.api.Test;

import java.util.*;

import static com.github.aeddddd.ae2enhanced.test.support.SimulationEnv.*;
import static java.math.BigInteger.*;
import static org.junit.jupiter.api.Assertions.*;

/** #48：ProjectE 三次 4:1 升级，每步借用并返还同一把工具。 */
class SharedToolChainTest {
    @Test
    void oneToolCoversAllThreeTiers() {
        for (boolean crafting : new boolean[] {true, false}) {
            for (int quantity : new int[] {1, 64}) {
                checkChain(crafting, quantity);
            }
        }
    }

    private void checkChain(boolean crafting, int quantity) {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack tool = item(Items.STICK);
        IAEItemStack[] tiers = {item(Items.COAL), block(Blocks.STONE), block(Blocks.SAND), block(Blocks.GLASS)};
        List<ICraftingPatternDetails> patterns = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            patterns.add(env.addPattern(crafting
                    ? new ReusePatternBuilder(tiers[i]).addPreciseInput(1, tool)
                            .addPreciseInput(4, tiers[i - 1]).reused(tool).build()
                    : new ProcessingPatternBuilder(tiers[i], tool).addPreciseInput(1, tool)
                            .addPreciseInput(4, tiers[i - 1]).build()));
        }
        long coal = 64L * quantity;
        env.addStoredItem(mult(tiers[0], coal));
        IAEItemStack goal = mult(tiers[3], quantity);
        ImCraftingJob missing = (ImCraftingJob) env.runIm(goal);
        assertTrue(missing.isSimulation());
        assertEquals(Collections.singletonMap(tool, ONE), missing.integerPlanForTest().missing);
        env.addStoredItem(tool);
        ImCraftingJob job = (ImCraftingJob) env.runIm(goal);
        IntegerPlan plan = job.integerPlanForTest();
        assertFalse(job.isSimulation(), plan.reason);
        assertTrue(new SpecialCraftingPortImpl().validateSubmission(job));
        assertEquals(ONE, plan.initialExtractions.get(tool));
        assertEquals(valueOf(coal), plan.initialExtractions.get(tiers[0]));
        assertEquals(ONE, plan.witness.finalStock.get(tool));
        assertEquals(valueOf(quantity), plan.witness.finalStock.get(tiers[3]));
        // 此工装只回流显式输出；工作台 remaining 已由上面的调度见证验证。
        if (!crafting) {
            Map<IAEItemStack, Long> stock = new HashMap<>();
            stock.put(tiers[0], coal);
            stock.put(tool, 1L);
            for (List<ICraftingPatternDetails> order : ExecutionHarness.pushOrders(patterns)) {
                ExecutionHarness.Result result = ExecutionHarness.execute(PlanView.of(job), stock,
                        ExecutionHarness.Options.gameDefaults(), order);
                assertTrue(result.completed);
                assertEquals(quantity, result.delivered);
                assertEquals(1L, result.network.get(tool).longValue());
            }
        }
    }
}
