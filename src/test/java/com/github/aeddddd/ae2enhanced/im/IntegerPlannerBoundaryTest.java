package com.github.aeddddd.ae2enhanced.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialCraftingPortImpl;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import net.minecraft.init.Blocks;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.Collections;
import java.util.Map;

import static com.github.aeddddd.ae2enhanced.test.support.SimulationEnv.block;
import static com.github.aeddddd.ae2enhanced.test.support.SimulationEnv.mult;
import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;
import static java.math.BigInteger.valueOf;
import static org.junit.jupiter.api.Assertions.*;

/** 从首批投入和可执行顺序独立核对副产物、部分返还与增产环。 */
public class IntegerPlannerBoundaryTest {
    private final SimulationEnv env = new SimulationEnv();
    private final IAEItemStack a = block(Blocks.STONE);
    private final IAEItemStack b = block(Blocks.DIRT);
    private final IAEItemStack x = block(Blocks.SAND);
    private final IAEItemStack y = block(Blocks.GRAVEL);
    private final IAEItemStack t = block(Blocks.GLASS);

    private IntegerPlan solve(SimulationEnv net, int q, IAEItemStack raw, int count) throws InterruptedException {
        Map<IAEItemStack, BigInteger> stock = count == 0 ? Collections.emptyMap()
                : Collections.singletonMap(raw, valueOf(count));
        return IntegerCraftingPlanner.solve(NetworkPatternIndex.of(net.craftingGrid()), t, valueOf(q), stock,
                new SearchBudget(20000, 100000, 1000000, Long.MAX_VALUE));
    }

    private IntegerPlan order(int q, boolean deliverable) {
        ImCraftingJob job = (ImCraftingJob) env.runIm(mult(t, q));
        IntegerPlan plan = job.integerPlanForTest();
        assertNotNull(plan, job.unresolvedReasonForTest());
        assertEquals(deliverable, plan.materializable(), plan.status + " " + plan.missing + " " + plan.reason);
        assertEquals(!deliverable, job.isSimulation());
        assertEquals(deliverable, new SpecialCraftingPortImpl().validateSubmission(job));
        if (deliverable) assertTrue(plan.witness.finalStock.getOrDefault(t, ZERO).compareTo(valueOf(q)) >= 0);
        return plan;
    }

    private ICraftingPatternDetails assembly() {
        return new ProcessingPatternBuilder(t).addPreciseInput(1, x).addPreciseInput(1, y).build();
    }

    @Test
    public void onlyActualCoproductsSupplySiblingInputs() {
        env.addPattern(new ProcessingPatternBuilder(x, b).addPreciseInput(1, a).build());
        ICraftingPatternDetails makeY = env.addPattern(new ProcessingPatternBuilder(y).addPreciseInput(1, b).build());
        ICraftingPatternDetails finish = env.addPattern(assembly());
        assertEquals(Collections.singletonMap(a, ONE), order(1, false).missing);
        env.addStoredItem(a);
        assertEquals(Collections.singletonMap(a, ONE), order(1, true).initialExtractions);
        // 有库存 X 时不能凭空得到原本随 X 生产的 B。
        env.addStoredItem(x);
        assertEquals(Collections.singletonMap(b, ONE), order(1, false).missing);
        env.addStoredItem(b);
        IntegerPlan stocked = order(1, true);
        assertEquals(2, stocked.initialExtractions.size());
        assertEquals(ONE, stocked.initialExtractions.get(x));
        assertEquals(ONE, stocked.initialExtractions.get(b));
        assertEquals(2, stocked.witness.steps.size());
        assertSame(makeY, stocked.witness.steps.get(0).execution.pattern);
        assertSame(finish, stocked.witness.steps.get(1).execution.pattern);
    }

    @Test
    public void coproductBalanceIsIndependentOfRegistrationOrderAndUnrelatedConsumers() throws Exception {
        int cases = 0;
        for (int produced = 1; produced <= 3; produced++) {
            for (int consumed = 1; consumed <= produced; consumed++) {
                for (boolean reverse : new boolean[] { false, true }) {
                    SimulationEnv net = new SimulationEnv();
                    ICraftingPatternDetails first = new ProcessingPatternBuilder(x, mult(b, produced))
                            .addPreciseInput(1, a).build();
                    ICraftingPatternDetails last = assembly();
                    net.addPattern(reverse ? last : first);
                    net.addPattern(new ProcessingPatternBuilder(y).addPreciseInput(consumed, b).build());
                    net.addPattern(reverse ? first : last);
                    for (boolean extra : new boolean[] { false, true }) {
                        if (extra) net.addPattern(new ProcessingPatternBuilder(block(Blocks.PLANKS))
                                .addPreciseInput(1, b).build());
                        for (int q = 1; q <= 4; q++) {
                            for (int have = 0; have <= q; have++) {
                                cases++;
                                IntegerPlan plan = solve(net, q, a, have);
                                String input = "B output=" + produced + " consumed=" + consumed + " q=" + q
                                        + " A=" + have + " reverse=" + reverse + " extra=" + extra;
                                assertEquals(have == q, plan.materializable(), input);
                                if (have < q) {
                                    assertEquals(Collections.singletonMap(a, valueOf(q - have)), plan.missing, input);
                                    assertNull(plan.witness, input);
                                } else {
                                    assertEquals(Collections.singletonMap(a, valueOf(q)), plan.initialExtractions, input);
                                    assertEquals(valueOf(q), plan.witness.finalStock.get(t), input);
                                    assertEquals(valueOf(q * (produced - consumed)),
                                            plan.witness.finalStock.getOrDefault(b, ZERO), input);
                                }
                            }
                        }
                    }
                }
            }
        }
        assertEquals(336, cases);
    }

    @Test
    public void partialReturnsAreAvailableOnlyAfterTheBatch() {
        env.addPattern(new ProcessingPatternBuilder(x, a).addPreciseInput(2, a).build());
        env.addPattern(new ProcessingPatternBuilder(y, a).addPreciseInput(2, a).build());
        env.addPattern(assembly());
        env.addStoredItem(a);
        assertEquals(Collections.singletonMap(a, valueOf(2)), order(1, false).missing);
        env.addStoredItem(a);
        assertEquals(Collections.singletonMap(a, ONE), order(1, false).missing);
        env.addStoredItem(a);
        assertEquals(ONE, order(1, true).witness.finalStock.get(a));
    }

    // 枚举 X 和 Y 的全部交错顺序。每步先检查毛投入，完成后才返还。
    private static boolean canFinish(int left, int nx, int ny, int u, int r, int v, int s) {
        if (nx == 0 && ny == 0) return true;
        if (nx > 0 && left >= u && canFinish(left - u + r, nx - 1, ny, u, r, v, s)) return true;
        return ny > 0 && left >= v && canFinish(left - v + s, nx, ny - 1, u, r, v, s);
    }

    @Test
    public void partialReturnShortageMatchesExhaustiveInterleavings() throws Exception {
        int cases = 0;
        for (int u = 2; u <= 4; u++) for (int r = 1; r < u; r++) {
            for (int v = 2; v <= 4; v++) for (int s = 1; s < v; s++) {
                SimulationEnv net = new SimulationEnv();
                net.addPattern(new ProcessingPatternBuilder(x, mult(a, r)).addPreciseInput(u, a).build());
                net.addPattern(new ProcessingPatternBuilder(y, mult(a, s)).addPreciseInput(v, a).build());
                net.addPattern(assembly());
                for (int q = 1; q <= 3; q++) {
                    int required = 0;
                    while (!canFinish(required, q, q, u, r, v, s)) required++;
                    for (int have : new int[] { 0, required - 2, required - 1, required }) {
                        cases++;
                        String input = u + "->" + r + ", " + v + "->" + s + ", q=" + q + ", A=" + have;
                        IntegerPlan plan = solve(net, q, a, have);
                        if (have < required) {
                            assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, input);
                            assertFalse(plan.approximate, input);
                            assertFalse(plan.materializable(), input);
                            assertEquals(Collections.singletonMap(a, valueOf(required - have)), plan.missing, input);
                            plan = solve(net, q, a, have + plan.missing.get(a).intValueExact());
                        }
                        assertTrue(plan.materializable(), input);
                        assertEquals(valueOf(q), plan.witness.finalStock.get(t), input);
                        assertEquals(valueOf(required - q * (u - r + v - s)), plan.witness.finalStock.get(a), input);
                    }
                }
            }
        }
        assertEquals(432, cases);
    }

    @Test
    public void partialReturnCanAlsoCoverASeparateDelivery() {
        env.addPattern(new ProcessingPatternBuilder(x, mult(a, 3)).addPreciseInput(4, a).build());
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, x).addPreciseInput(1, a).build());
        env.addStoredItem(mult(a, 3));
        assertEquals(Collections.singletonMap(a, ONE), order(1, false).missing);
        env.addStoredItem(a);
        assertEquals(valueOf(2), order(1, true).witness.finalStock.get(a));
    }

    @Test
    public void partialSeedStockCannotDisableTheIndependentStarter() {
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 2)).addPreciseInput(1, t).build());
        env.addPattern(new ProcessingPatternBuilder(mult(t, 5)).addPreciseInput(2, a).build());
        env.addStoredItem(b);
        order(4, true);
        env.addStoredItem(a);
        assertEquals(ONE, order(4, true).initialExtractions.get(b));
        env.addStoredItem(a);
        assertEquals(Collections.singletonMap(a, valueOf(2)), order(4, true).initialExtractions);
    }

    @Test
    public void alternativeWithSmallerThresholdCannotMaskTheRequiredStarterQuantity() {
        env.addPattern(new ProcessingPatternBuilder(t).withPriority(10).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(2, t).build());
        env.addPattern(new ProcessingPatternBuilder(mult(t, 5)).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(y).addPreciseInput(1, x).build());
        // 另一条路线只需 1Y，但缺少木板。生产 1T 不能抵扣这条路线的 Y 门槛。
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, y)
                .addPreciseInput(1, block(Blocks.PLANKS)).build());
        env.addStoredItem(mult(b, 2));
        env.addStoredItem(x);
        IntegerPlan plan = order(4, true);
        assertEquals(Collections.singletonMap(b, valueOf(2)), plan.initialExtractions);
        assertEquals(valueOf(5), plan.witness.finalStock.get(t));
    }

    @Test
    public void roundingCannotTurnTwoStarterCallsIntoThree() {
        env.addPattern(new ProcessingPatternBuilder(t).withPriority(10).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(3, t).build());
        env.addPattern(new ProcessingPatternBuilder(mult(t, 6)).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(y).addPreciseInput(1, x).build());
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(4, y)
                .addPreciseInput(1, block(Blocks.PLANKS)).build());
        env.addStoredItem(mult(b, 3));
        env.addStoredItem(mult(x, 4));
        IntegerPlan plan = order(5, true);
        assertEquals(Collections.singletonMap(b, valueOf(3)), plan.initialExtractions);
        assertEquals(valueOf(6), plan.witness.finalStock.get(t));
    }

    @Test
    public void aShortageOnTheFirstStartupBranchDoesNotHideAnotherRoute() {
        env.addPattern(new ProcessingPatternBuilder(t).withPriority(10).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(2, t).build());
        env.addPattern(new ProcessingPatternBuilder(mult(t, 5)).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(y).addPreciseInput(1, x).build());
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(4, y).build());
        env.addPattern(new ProcessingPatternBuilder(x).addPreciseInput(1, t).build());
        env.addStoredItem(b);
        env.addStoredItem(mult(x, 4));
        // 第一条分支要求 2B。第二条分支用 4X 做出另一个 T，凑齐首批的 2T。
        IntegerPlan plan = order(4, true);
        assertEquals(ONE, plan.initialExtractions.get(b));
        assertEquals(valueOf(4), plan.initialExtractions.get(x));
        assertEquals(valueOf(5), plan.witness.finalStock.get(t));
    }

    @Test
    public void convertingTheSoleSeedCannotLeaveItAvailableForAnotherRoute() {
        env.addPattern(new ProcessingPatternBuilder(t, a).addPreciseInput(2, b).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 4)).addPreciseInput(2, t).build());
        env.addPattern(new ProcessingPatternBuilder(mult(t, 2)).addPreciseInput(2, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(b, 2)).addPreciseInput(1, a).build());
        env.addStoredItem(a);
        IntegerPlan plan = order(3, true);
        assertEquals(Collections.singletonMap(a, ONE), plan.initialExtractions);
        assertTrue(plan.witness.finalStock.get(t).compareTo(valueOf(3)) >= 0);
    }

    @Test
    public void exhaustedQuantityRetryKeepsTheBlockedPlan() throws Exception {
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(2, t).build());
        env.addPattern(new ProcessingPatternBuilder(mult(t, 5)).addPreciseInput(1, a).build());
        env.addStoredItem(mult(b, 2));
        IntegerPlan full = order(4, true);
        assertEquals(IntegerPlan.Status.FEASIBLE, full.status);
        assertEquals(valueOf(2), full.initialExtractions.get(b));
        assertEquals(valueOf(5), order(5, true).witness.finalStock.get(t));
        IntegerPlan limited = IntegerCraftingPlanner.solve(NetworkPatternIndex.of(env.craftingGrid()), t,
                valueOf(4), Collections.singletonMap(b, valueOf(2)),
                new SearchBudget(full.nodes - 1, 100000, 1000000, Long.MAX_VALUE));
        assertEquals(IntegerPlan.Status.UNRESOLVED, limited.status);
        assertTrue(limited.reason.contains("缺少可启动调度"), limited.reason);
        assertFalse(limited.executions.isEmpty());
        assertNull(limited.witness);
        assertFalse(limited.materializable());
    }

    @Test
    public void gainCycleNeedsEnoughStarterCallsToRunItsFirstBatch() throws Exception {
        int cases = 0;
        for (int k = 1; k <= 4; k++) {
            SimulationEnv net = new SimulationEnv();
            ICraftingPatternDetails start = net.addPattern(new ProcessingPatternBuilder(t)
                    .addPreciseInput(1, b).build());
            ICraftingPatternDetails convert = net.addPattern(new ProcessingPatternBuilder(a)
                    .addPreciseInput(k, t).build());
            ICraftingPatternDetails grow = net.addPattern(new ProcessingPatternBuilder(mult(t, k + 3))
                    .addPreciseInput(1, a).build());
            for (int have = 0; have <= 5; have++) {
                for (int q = 1; q <= 9; q++) {
                    cases++;
                    String input = "k=" + k + " B=" + have + " q=" + q;
                    IntegerPlan plan = solve(net, q, b, have);
                    // 直接交付或做出第一批 k 个 T，此后每圈净增 3。
                    boolean possible = have >= Math.min(q, k);
                    assertEquals(possible, plan.materializable(), input);
                    if (!possible) {
                        assertNull(plan.witness, input);
                        continue;
                    }
                    int minCalls = Integer.MAX_VALUE;
                    for (int direct = Math.min(q, k); direct <= have; direct++) {
                        int cycles = (Math.max(0, q - direct) + 2) / 3;
                        minCalls = Math.min(minCalls, direct + 2 * cycles);
                    }
                    assertEquals(valueOf(minCalls), plan.executions.stream().map(e -> e.count)
                            .reduce(ZERO, BigInteger::add), input);
                    int left = have, made = 0, intermediate = 0;
                    for (ScheduleWitness.Step step : plan.witness.steps) {
                        int calls = step.count.intValueExact();
                        assertTrue(calls > 0, input);
                        if (step.execution.pattern == start) {
                            left -= calls;
                            made += calls;
                        } else if (step.execution.pattern == convert) {
                            made -= k * calls;
                            intermediate += calls;
                        } else {
                            assertSame(grow, step.execution.pattern, input);
                            intermediate -= calls;
                            made += (k + 3) * calls;
                        }
                        assertTrue(left >= 0 && intermediate >= 0 && made >= 0, input);
                    }
                    assertTrue(made >= q, input);
                    assertEquals(valueOf(made), plan.witness.finalStock.get(t), input);
                    assertEquals(valueOf(have - left), plan.initialExtractions.get(b), input);
                }
            }
        }
        assertEquals(216, cases);
    }
}
