package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.centralinterface.HandlerRegistry;
import com.github.aeddddd.ae2enhanced.centralinterface.IRemoteHandler;
import com.github.aeddddd.ae2enhanced.centralinterface.machine.ISlotCatalog;
import com.github.aeddddd.ae2enhanced.centralinterface.machine.ProductFilter;
import com.github.aeddddd.ae2enhanced.centralinterface.machine.SlotRef;
import com.github.aeddddd.ae2enhanced.centralinterface.machine.SlotRole;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.WorldServer;
import net.minecraftforge.items.IItemHandler;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * T5 core.central 机器视图扫描基准：在服务器线程上用合成机器视图反复执行
 * {@code PhysicalDispatcher} 每 tick 对每个绑定目标所做的工作。
 *
 * <p><b>测量入口</b>：</p>
 * <ul>
 *   <li>{@code dispatch}：{@link HandlerRegistry#findHandler(String)}，即
 *       {@code PhysicalDispatcher} 对每个目标调用的同一静态入口（server scope 服务查找 +
 *       精确索引 + 前缀 + 线性回退）。</li>
 *   <li>{@code scan}：{@link ISlotCatalog#builder()} 构造目录、{@link ISlotCatalog#pushTargets()}
 *       与 {@link ISlotCatalog#outputSlots()} 角色筛选、{@link SlotRef#peek()} 读取产物槽，
 *       以及 {@link ProductFilter#accepts(ItemStack, SlotRole)} 决定是否收进网络。这些正是
 *       {@code CatalogBuilder.facesOf} / {@code DefaultSingleBatchHandler} 与收集路径使用的
 *       同一组生产类，只是把 TileEntity capability 换成了合成 {@link IItemHandler}。</li>
 * </ul>
 *
 * <p>工作负载固定：{@value #MACHINES} 台合成机器，每台 {@value #SLOTS} 个槽位
 * （{@value #INPUT_SLOTS} 输入 + 1 燃料 + {@value #OUTPUT_SLOTS} 产物 + 1 容器 + 1 升级），
 * 产物槽预置同一个固定物品。integrity 要求每轮扫描恰好访问每台机器一次、每个产物槽一次，
 * 计数与预期完全相等，而不是只检查"没有抛异常"。</p>
 */
public final class CentralPerfVerifier extends AbstractPerfVerifier {
    public static final String VERIFIER_ID = "central-perf";

    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedperf");
    private static final int MACHINES = 256;
    private static final int SLOTS = 9;
    private static final int INPUT_SLOTS = 3;
    private static final int OUTPUT_SLOTS = 3;
    private static final int PUSH_TARGETS = INPUT_SLOTS + 1;
    private static final SlotRole[] ROLES = {
            SlotRole.INPUT, SlotRole.INPUT, SlotRole.INPUT, SlotRole.FUEL,
            SlotRole.OUTPUT, SlotRole.OUTPUT, SlotRole.OUTPUT,
            SlotRole.CONTAINER, SlotRole.UPGRADE
    };
    private static final String[] BLOCK_IDS = {
            "minecraft:furnace",
            "minecraft:chest",
            "minecraft:hopper",
            "appliedenergistics2:interface",
            "appliedenergistics2:crafting_unit",
            "botania:pool",
            "thermalexpansion:furnace",
            "enderio:block_sag_mill"
    };

    private final Machine[] machines = new Machine[MACHINES];
    private final Set<IRemoteHandler> resolvedHandlers =
            Collections.newSetFromMap(new IdentityHashMap<>());
    private ProductFilter filter;

    private long[] dispatchNanos = new long[0];
    private long[] scanNanos = new long[0];
    private int dispatchCount;
    private int scanCount;
    private long cycles;
    private long lookups;
    private long machineVisits;
    private long slotRefs;
    private long slotPeeks;
    private long acceptedProducts;
    private long pushTargets;

    public CentralPerfVerifier(String mode, WorldServer world, Path workspace) {
        super(VERIFIER_ID, "core.central", world, workspace, mode);
    }

    @Override
    protected String logTag() {
        return "CENTRAL_PERF";
    }

    @Override
    protected String resultPrefix() {
        return "central";
    }

    @Override
    protected void onStart() {
        int measured = samples * iterations * MACHINES;
        dispatchNanos = new long[measured];
        scanNanos = new long[measured];

        ItemStack product = productStack();
        IAEItemStack expected = AEItemStack.fromItemStack(product.copy());
        if (expected == null) {
            throw new IllegalStateException("could not build the expected central product");
        }
        expected.setStackSize(1L);
        filter = ProductFilter.of(new IAEItemStack[] {expected}, Collections.<ItemStack>emptyList(), true);
        for (int i = 0; i < MACHINES; i++) {
            machines[i] = new Machine(BLOCK_IDS[i % BLOCK_IDS.length], new CountingHandler(product));
        }
        HandlerRegistry.findHandler(BLOCK_IDS[0]);
        LOGGER.info("CENTRAL_PERF_FIXTURE machines={} slots={} outputSlots={} blockIds={}",
                MACHINES, SLOTS, OUTPUT_SLOTS, BLOCK_IDS.length);
    }

    @Override
    protected void warmupOnce() {
        cycle(false);
    }

    @Override
    protected void measureSample(int index) {
        for (int i = 0; i < iterations; i++) {
            checkDeadline();
            cycle(true);
            cycles++;
        }
    }

    private void cycle(boolean record) {
        for (Machine machine : machines) {
            checkDeadline();
            long dispatchStart = System.nanoTime();
            IRemoteHandler handler = HandlerRegistry.findHandler(machine.blockId);
            long dispatchNanosValue = System.nanoTime() - dispatchStart;
            if (handler == null) {
                throw new IllegalStateException("handler registry returned null for " + machine.blockId);
            }
            resolvedHandlers.add(handler);

            CountingHandler counting = machine.handler;
            counting.resetCounters();
            long scanStart = System.nanoTime();
            ISlotCatalog catalog = ISlotCatalog.builder()
                    .addAll(counting, EnumFacing.NORTH, ROLES)
                    .build();
            List<SlotRef> targets = catalog.pushTargets();
            List<SlotRef> outputs = catalog.outputSlots();
            int accepted = 0;
            for (SlotRef slot : outputs) {
                ItemStack stack = slot.peek();
                if (!stack.isEmpty() && filter.accepts(stack, slot.role())) {
                    accepted++;
                }
            }
            long scanNanosValue = System.nanoTime() - scanStart;
            if (record) {
                dispatchNanos[dispatchCount++] = dispatchNanosValue;
                scanNanos[scanCount++] = scanNanosValue;
                lookups++;
                machineVisits++;
                slotRefs += catalog.slots().size();
                pushTargets += targets.size();
                slotPeeks += outputs.size();
                acceptedProducts += accepted;
            }

            verifyMachine(counting, catalog, targets, outputs, accepted);
        }
    }

    private static void verifyMachine(CountingHandler handler, ISlotCatalog catalog, List<SlotRef> targets,
                                      List<SlotRef> outputs, int accepted) {
        // CatalogBuilder 在每个 addAll 迭代与 add() 的边界检查里都会查询 getSlots；
        // 只要求生产代码确实访问过这台机器的 handler，不把循环次数写死成实现细节。
        if (handler.getSlotsCalls < SLOTS) {
            throw new IllegalStateException("catalog builder queried getSlots only " + handler.getSlotsCalls
                    + " times for one machine, expected at least " + SLOTS);
        }
        if (catalog.slots().size() != SLOTS) {
            throw new IllegalStateException("catalog has " + catalog.slots().size()
                    + " slots, expected " + SLOTS);
        }
        if (targets.size() != PUSH_TARGETS) {
            throw new IllegalStateException("push targets " + targets.size() + " != " + PUSH_TARGETS);
        }
        if (outputs.size() != OUTPUT_SLOTS) {
            throw new IllegalStateException("output slots " + outputs.size() + " != " + OUTPUT_SLOTS);
        }
        if (accepted != OUTPUT_SLOTS) {
            throw new IllegalStateException("accepted products " + accepted + " != " + OUTPUT_SLOTS);
        }
        for (int slot = 0; slot < SLOTS; slot++) {
            int expected = slot >= INPUT_SLOTS + 1 && slot < INPUT_SLOTS + 1 + OUTPUT_SLOTS ? 1 : 0;
            if (handler.slotReads[slot] != expected) {
                throw new IllegalStateException("slot " + slot + " was read " + handler.slotReads[slot]
                        + " times, expected " + expected);
            }
        }
    }

    @Override
    protected void finishMeasurements() {
        double dispatchP50 = percentileUs(dispatchNanos, dispatchCount, 0.50);
        double dispatchP95 = percentileUs(dispatchNanos, dispatchCount, 0.95);
        double dispatchP99 = percentileUs(dispatchNanos, dispatchCount, 0.99);
        double dispatchMax = percentileUs(dispatchNanos, dispatchCount, 1.0);
        double scanP50 = percentileUs(scanNanos, scanCount, 0.50);
        double scanP95 = percentileUs(scanNanos, scanCount, 0.95);
        double scanP99 = percentileUs(scanNanos, scanCount, 0.99);
        double scanMax = percentileUs(scanNanos, scanCount, 1.0);

        List<Map<String, Object>> perfAssertions = new ArrayList<>();
        addBudgetedAssertion(perfAssertions, "perf.central.dispatch.p95Us", dispatchP95);
        addBudgetedAssertion(perfAssertions, "perf.central.scan.p95Us", scanP95);
        addRecordedAssertion(perfAssertions, "perf.central.dispatch.p99Us", dispatchP99);
        addRecordedAssertion(perfAssertions, "perf.central.scan.p99Us", scanP99);
        addAllocAssertion(perfAssertions);
        addIntegrityAssertion(perfAssertions);

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("p50Ms", scanP50 / 1000.0);
        metrics.put("p95Ms", scanP95 / 1000.0);
        metrics.put("p99Ms", scanP99 / 1000.0);
        metrics.put("maxMs", scanMax / 1000.0);
        metrics.put("allocBytes", allocBytes);
        metrics.put("dispatch.p50Us", dispatchP50);
        metrics.put("dispatch.p95Us", dispatchP95);
        metrics.put("dispatch.p99Us", dispatchP99);
        metrics.put("dispatch.maxUs", dispatchMax);
        metrics.put("dispatch.count", dispatchCount);
        metrics.put("scan.p50Us", scanP50);
        metrics.put("scan.p95Us", scanP95);
        metrics.put("scan.p99Us", scanP99);
        metrics.put("scan.maxUs", scanMax);
        metrics.put("scan.count", scanCount);
        metrics.put("throughputPerSec", throughput(scanNanos, scanCount));
        metrics.put("machines", MACHINES);
        metrics.put("slotsPerMachine", SLOTS);
        metrics.put("inputSlotsPerMachine", INPUT_SLOTS);
        metrics.put("outputSlotsPerMachine", OUTPUT_SLOTS);
        metrics.put("pushTargetsPerMachine", PUSH_TARGETS);
        metrics.put("handlers", resolvedHandlers.size());
        metrics.put("blockIds", BLOCK_IDS.length);
        metrics.put("cycles", cycles);
        metrics.put("lookups", lookups);
        metrics.put("slotRefs", slotRefs);
        metrics.put("slotPeeks", slotPeeks);
        metrics.put("acceptedProducts", acceptedProducts);

        Map<String, Object> operations = new LinkedHashMap<>();
        operations.put("dispatch", operation(dispatchP50, dispatchP95, dispatchP99, dispatchMax, dispatchCount));
        operations.put("scan", operation(scanP50, scanP95, scanP99, scanMax, scanCount));

        Map<String, Object> budget = new LinkedHashMap<>();
        if (budgetP95Us > 0.0) {
            budget.put("p95Ms", budgetP95Us / 1000.0);
        }

        Map<String, Object> perf = basePerf();
        perf.put("metrics", metrics);
        perf.put("operations", operations);
        perf.put("budget", budget);
        perf.put("assertions", perfAssertions);
        publishPerf(perf);

        LOGGER.info("CENTRAL_PERF_DONE dispatchP95Us={} scanP95Us={} allocBytes={} passed={}",
                dispatchP95, scanP95, allocBytes, isPassed());
    }

    private void addIntegrityAssertion(List<Map<String, Object>> perfAssertions) {
        long expectedLookups = (long) MACHINES * cycles;
        long expectedRefs = expectedLookups * SLOTS;
        long expectedPeeks = expectedLookups * OUTPUT_SLOTS;
        long expectedPushTargets = expectedLookups * PUSH_TARGETS;
        boolean ok = cycles > 0L
                && lookups == expectedLookups
                && machineVisits == expectedLookups
                && slotRefs == expectedRefs
                && slotPeeks == expectedPeeks
                && acceptedProducts == expectedPeeks
                && pushTargets == expectedPushTargets;
        String expectedText = "lookups=" + expectedLookups + " machines=" + expectedLookups
                + " slots=" + expectedRefs + " peeks=" + expectedPeeks
                + " accepted=" + expectedPeeks + " pushTargets=" + expectedPushTargets;
        String actualText = "lookups=" + lookups + " machines=" + machineVisits
                + " slots=" + slotRefs + " peeks=" + slotPeeks
                + " accepted=" + acceptedProducts + " pushTargets=" + pushTargets;
        assertions.add(ok
                ? AssertionResult.pass(OP,
                        "perf.central.integrity: every machine and output slot visited exactly once per cycle",
                        expectedText, actualText)
                : AssertionResult.fail(OP,
                        "perf.central.integrity: machine view scan counts diverged from the fixed workload",
                        expectedText, actualText));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", "perf.central.integrity");
        entry.put("status", ok ? ScenarioStatus.PASS.name() : ScenarioStatus.FAIL.name());
        entry.put("value", actualText);
        entry.put("expected", expectedText);
        perfAssertions.add(entry);
    }

    private static ItemStack productStack() {
        ItemStack stack = new ItemStack(Items.PAPER);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("ae2ePerfProduct", "central-scan");
        stack.setTagCompound(tag);
        return stack;
    }

    private static final class Machine {
        private final String blockId;
        private final CountingHandler handler;

        private Machine(String blockId, CountingHandler handler) {
            this.blockId = blockId;
            this.handler = handler;
        }
    }

    /** 合成机器库存：固定内容，记录生产代码对本 handler 的真实调用次数。 */
    private static final class CountingHandler implements IItemHandler {
        private final ItemStack[] contents = new ItemStack[SLOTS];
        private final int[] slotReads = new int[SLOTS];
        private int getSlotsCalls;

        private CountingHandler(ItemStack product) {
            Arrays.fill(contents, ItemStack.EMPTY);
            for (int slot = INPUT_SLOTS + 1; slot < INPUT_SLOTS + 1 + OUTPUT_SLOTS; slot++) {
                contents[slot] = product;
            }
        }

        private void resetCounters() {
            getSlotsCalls = 0;
            Arrays.fill(slotReads, 0);
        }

        @Override
        public int getSlots() {
            getSlotsCalls++;
            return contents.length;
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            slotReads[slot]++;
            return contents[slot];
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            return stack;
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            return ItemStack.EMPTY;
        }

        @Override
        public int getSlotLimit(int slot) {
            return 64;
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return true;
        }
    }
}
