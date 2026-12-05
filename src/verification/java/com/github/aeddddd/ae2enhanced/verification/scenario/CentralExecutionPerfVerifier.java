package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import appeng.crafting.MECraftingInventory;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.block.BlockRegistry;
import com.github.aeddddd.ae2enhanced.centralinterface.CentralFluidBuffer;
import com.github.aeddddd.ae2enhanced.centralinterface.DualityCentralInterface;
import com.github.aeddddd.ae2enhanced.centralinterface.IRemoteHandler;
import com.github.aeddddd.ae2enhanced.centralinterface.IVirtualBatchCraftingHandler;
import com.github.aeddddd.ae2enhanced.centralinterface.PhysicalDispatcher;
import com.github.aeddddd.ae2enhanced.centralinterface.TargetBinding;
import com.github.aeddddd.ae2enhanced.centralinterface.TargetSession;
import com.github.aeddddd.ae2enhanced.centralinterface.VirtualBatchEngine;
import com.github.aeddddd.ae2enhanced.tile.TileCentralMEInterface;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class CentralExecutionPerfVerifier extends AbstractPerfVerifier {
    public static final String PHYSICAL_ID = "central-physical-perf";
    public static final String VIRTUAL_ID = "central-virtual-perf";
    public static final String FLUID_ID = "central-fluid-perf";
    private static final int FLUID_PER_BATCH = 1000;

    private final String scenarioId;
    private final NanoSamples dispatchNanos = new NanoSamples();
    private final NanoSamples collectNanos = new NanoSamples();
    private final NanoSamples tickWorkNanos = new NanoSamples();
    private final PerfGridConnection grid = new PerfGridConnection();
    private DualityCentralInterface owner;
    private PhysicalDispatcher physicalDispatcher;
    private VirtualBatchEngine virtualBatchEngine;
    private PerfPhysicalHandler physicalHandler;
    private PerfVirtualHandler virtualHandler;
    private TargetBinding target;
    private ICraftingPatternDetails pattern;
    private InventoryCrafting table;
    private MECraftingInventory itemSource;
    private CentralFluidBuffer fluidBuffer;
    private long committedPhysicalBatches;
    private long virtualBatchDispatches;
    private long virtualBatchOperations;
    private long fluidBatchDispatches;
    private long fluidMilliBuckets;
    private long measuredTicks;
    private long measuredPhysicalBatches;
    private long measuredVirtualDispatches;
    private long measuredFluidDispatches;

    public CentralExecutionPerfVerifier(String scenarioId, WorldServer world, Path workspace, String mode) {
        super(scenarioId, "core.central", world, workspace, mode);
        this.scenarioId = scenarioId;
    }

    @Override
    protected String logTag() {
        return scenarioId.toUpperCase(java.util.Locale.ROOT).replace('-', '_');
    }

    @Override
    protected String resultPrefix() {
        return scenarioId;
    }

    static boolean scaleRequested() {
        return intProperty("ae2e.perf.central.instances", 1, 1, 1024) > 1;
    }

    @Override
    protected void onStart() {
        BlockPos hostPos = new BlockPos(0, 64, 0);
        if (!world.setBlockState(hostPos, centralDefaultState())) {
            throw new IllegalStateException("could not place Central performance host");
        }
        TileEntity tile = world.getTileEntity(hostPos);
        if (!(tile instanceof TileCentralMEInterface)) {
            throw new IllegalStateException("Central performance host Tile is missing");
        }
        owner = ((TileCentralMEInterface) tile).getInterfaceDuality();
        target = new TargetBinding(new BlockPos(1, 64, 0), world.provider.getDimension(),
                "ae2enhancedscenario:perf-target");
        IAEItemStack input = stack(Items.WHEAT, 1L);
        IAEItemStack output = stack(Items.BREAD, 1L);
        pattern = new PerfPattern(new ItemStack(Items.PAPER),
                new IAEItemStack[]{input}, new IAEItemStack[]{output});
        table = new InventoryCrafting(new Container() {
            @Override
            public boolean canInteractWith(net.minecraft.entity.player.EntityPlayer player) {
                return false;
            }
        }, 3, 3);
        table.setInventorySlotContents(0, new ItemStack(Items.WHEAT));
        if (PHYSICAL_ID.equals(scenarioId)) {
            physicalDispatcher = new PhysicalDispatcher(owner);
            physicalHandler = new PerfPhysicalHandler();
            registerPhysicalHandler(target.blockId, physicalHandler);
        } else if (VIRTUAL_ID.equals(scenarioId)) {
            virtualBatchEngine = new VirtualBatchEngine(owner);
            virtualHandler = new PerfVirtualHandler();
            itemSource = new MECraftingInventory();
            itemSource.injectItems(stack(Items.WHEAT, 1_000_000L),
                    appeng.api.config.Actionable.MODULATE, null);
            owner.setVirtualItemSource(itemSource);
        } else if (FLUID_ID.equals(scenarioId)) {
            physicalDispatcher = new PhysicalDispatcher(owner);
            try {
                Field field = DualityCentralInterface.class.getDeclaredField("fluidBuffer");
                field.setAccessible(true);
                fluidBuffer = (CentralFluidBuffer) field.get(owner);
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException("Central fluid buffer is inaccessible", exception);
            }
        } else {
            throw new IllegalArgumentException("unknown Central performance track: " + scenarioId);
        }
    }

    private static void registerPhysicalHandler(String blockId, IRemoteHandler handler) {
        try {
            java.lang.reflect.Method register = com.github.aeddddd.ae2enhanced.centralinterface.HandlerRegistry.class
                    .getDeclaredMethod("register", IRemoteHandler.class, String[].class, String[].class);
            register.setAccessible(true);
            register.invoke(com.github.aeddddd.ae2enhanced.centralinterface.HandlerRegistry.instance(),
                    handler, new String[]{blockId}, new String[0]);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("could not register Central performance handler", exception);
        }
    }

    private static net.minecraft.block.state.IBlockState centralDefaultState() {
        try {
            return (net.minecraft.block.state.IBlockState) net.minecraft.block.Block.class
                    .getMethod("func_176223_P").invoke(BlockRegistry.CENTRAL_ME_INTERFACE);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("could not resolve obfuscated Block.getDefaultState", exception);
        }
    }

    @Override
    protected void warmupOnce() {
        executeOnce();
    }

    @Override
    protected void warmupFinished() {
        dispatchNanos.clear();
        collectNanos.clear();
    }

    @Override
    protected void measureSample(int index) {
        measuredTicks++;
        long tickStart = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            checkDeadline();
            executeOnce();
            if (PHYSICAL_ID.equals(scenarioId)) {
                measuredPhysicalBatches++;
            } else if (VIRTUAL_ID.equals(scenarioId)) {
                measuredVirtualDispatches++;
            } else {
                measuredFluidDispatches++;
            }
        }
        tickWorkNanos.add(System.nanoTime() - tickStart);
    }

    private void executeOnce() {
        if (PHYSICAL_ID.equals(scenarioId)) {
            executePhysical();
        } else if (VIRTUAL_ID.equals(scenarioId)) {
            executeVirtual();
        } else {
            executeFluid();
        }
    }

    private void executePhysical() {
        long start = System.nanoTime();
        boolean dispatched = physicalDispatcher.dispatch(grid, pattern, table, target, physicalHandler);
        dispatchNanos.add(System.nanoTime() - start);
        if (!dispatched) {
            throw new IllegalStateException("Central physical dispatch was rejected");
        }
        committedPhysicalBatches++;
        start = System.nanoTime();
        physicalDispatcher.tick(grid, world, 200);
        collectNanos.add(System.nanoTime() - start);
    }

    private void executeVirtual() {
        long start = System.nanoTime();
        long completed = virtualBatchEngine.execute(grid, pattern, table, target, virtualHandler, 1L);
        dispatchNanos.add(System.nanoTime() - start);
        if (completed != 1L) {
            throw new IllegalStateException("Central virtual dispatch completed=" + completed);
        }
        virtualBatchDispatches++;
        virtualBatchOperations += completed;
        start = System.nanoTime();
        virtualBatchEngine.tick(grid);
        collectNanos.add(System.nanoTime() - start);
    }

    private void executeFluid() {
        long start = System.nanoTime();
        fluidBuffer.add(new FluidStack(FluidRegistry.WATER, FLUID_PER_BATCH));
        dispatchNanos.add(System.nanoTime() - start);
        fluidBatchDispatches++;
        fluidMilliBuckets += FLUID_PER_BATCH;
        start = System.nanoTime();
        physicalDispatcher.retryBufferedFluids(grid);
        collectNanos.add(System.nanoTime() - start);
    }

    @Override
    protected void finishMeasurements() {
        NBTTagCompound state = new NBTTagCompound();
        owner.writeToNBT(state);
        int inflight = state.getTagList("inflightSessions", 10).tagCount();
        int pendingProducts = state.getTagList("pendingVirtualProducts", 10).tagCount();
        int bufferedFluids = state.getTagList("centralFluidBuffer", 10).tagCount();
        boolean integrity;
        String expected;
        String actual;
        long expectedMeasured = measuredTicks * (long) iterations;
        if (PHYSICAL_ID.equals(scenarioId)) {
            integrity = inflight == 0 && grid.acceptedItems() == committedPhysicalBatches
                    && measuredPhysicalBatches == expectedMeasured;
            expected = "inflight=0 acceptedItems=" + committedPhysicalBatches
                    + " measuredBatches=" + expectedMeasured;
            actual = "inflight=" + inflight + " acceptedItems=" + grid.acceptedItems()
                    + " measuredBatches=" + measuredPhysicalBatches;
        } else if (VIRTUAL_ID.equals(scenarioId)) {
            integrity = pendingProducts == 0 && grid.acceptedItems() == virtualBatchOperations
                    && measuredVirtualDispatches == expectedMeasured;
            expected = "pendingProducts=0 acceptedItems=" + virtualBatchOperations
                    + " measuredDispatches=" + expectedMeasured;
            actual = "pendingProducts=" + pendingProducts + " acceptedItems=" + grid.acceptedItems()
                    + " measuredDispatches=" + measuredVirtualDispatches;
        } else {
            integrity = bufferedFluids == 0 && grid.acceptedFluidUnits() == fluidMilliBuckets
                    && measuredFluidDispatches == expectedMeasured;
            expected = "bufferedFluids=0 acceptedmB=" + fluidMilliBuckets
                    + " measuredDispatches=" + expectedMeasured;
            actual = "bufferedFluids=" + bufferedFluids + " acceptedmB=" + grid.acceptedFluidUnits()
                    + " measuredDispatches=" + measuredFluidDispatches;
        }
        assertions.add(integrity
                ? AssertionResult.pass(OP, "perf." + scenarioId + ".integrity", expected, actual)
                : AssertionResult.fail(OP, "perf." + scenarioId + ".integrity", expected, actual));

        List<Map<String, Object>> resultAssertions = new ArrayList<>();
        addRecordedAssertion(resultAssertions, "perf." + scenarioId + ".tickWork.p95Us",
                tickWorkNanos.percentileUs(0.95));
        addRecordedAssertion(resultAssertions, "perf." + scenarioId + ".tickWork.p50Us",
                tickWorkNanos.percentileUs(0.50));
        addRecordedAssertion(resultAssertions, "perf." + scenarioId + ".dispatch.p95Us",
                dispatchNanos.percentileUs(0.95));
        addRecordedAssertion(resultAssertions, "perf." + scenarioId + ".collect.p95Us",
                collectNanos.percentileUs(0.95));
        addAllocAssertion(resultAssertions);

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("p50Ms", dispatchNanos.percentileUs(0.50) / 1000.0);
        metrics.put("p95Ms", dispatchNanos.percentileUs(0.95) / 1000.0);
        metrics.put("p99Ms", dispatchNanos.percentileUs(0.99) / 1000.0);
        metrics.put("maxMs", dispatchNanos.percentileUs(1.0) / 1000.0);
        metrics.put("allocBytes", allocBytes);
        metrics.put("throughputPerSec", dispatchNanos.throughputPerSec());
        metrics.put("committedPhysicalBatches", committedPhysicalBatches);
        metrics.put("virtualBatchDispatches", virtualBatchDispatches);
        metrics.put("virtualBatchOperations", virtualBatchOperations);
        metrics.put("fluidBatchDispatches", fluidBatchDispatches);
        metrics.put("fluidMilliBuckets", fluidMilliBuckets);
        metrics.put("measuredTicks", measuredTicks);
        metrics.put("measuredCommittedPhysicalBatches", measuredPhysicalBatches);
        metrics.put("measuredVirtualBatchDispatches", measuredVirtualDispatches);
        metrics.put("measuredFluidBatchDispatches", measuredFluidDispatches);
        metrics.put("committedPhysicalBatchesPerTick", measuredTicks == 0L
                ? 0.0 : (double) measuredPhysicalBatches / measuredTicks);
        metrics.put("virtualBatchDispatchesPerTick", measuredTicks == 0L
                ? 0.0 : (double) measuredVirtualDispatches / measuredTicks);
        metrics.put("fluidBatchDispatchesPerTick", measuredTicks == 0L
                ? 0.0 : (double) measuredFluidDispatches / measuredTicks);
        metrics.put("centralCount", 1);
        metrics.put("targetBindings", 1);
        metrics.put("maxInflightPerTarget", 1);
        metrics.put("handlerSet", PHYSICAL_ID.equals(scenarioId) || FLUID_ID.equals(scenarioId)
                ? "PerfPhysicalHandler" : "PerfVirtualHandler");
        metrics.put("skipCooldownOnSingleBatch", VIRTUAL_ID.equals(scenarioId));
        metrics.put("acceptedItems", grid.acceptedItems());
        metrics.put("acceptedFluidUnits", grid.acceptedFluidUnits());
        metrics.put("inflightSessions", inflight);
        metrics.put("pendingVirtualProducts", pendingProducts);
        metrics.put("centralFluidBufferEntries", bufferedFluids);
        metrics.put("networkInjectCalls", grid.networkInjectCalls());

        Map<String, Object> operations = new LinkedHashMap<>();
        operations.put("tickWork", tickWorkNanos.operation());
        operations.put("dispatch", dispatchNanos.operation());
        operations.put("collect", collectNanos.operation());
        Map<String, Object> perf = basePerf();
        perf.put("verifierImpl", getClass().getSimpleName());
        perf.put("metrics", metrics);
        perf.put("operations", operations);
        perf.put("budget", Collections.emptyMap());
        perf.put("assertions", resultAssertions);
        publishPerf(perf);
    }

    private static IAEItemStack stack(net.minecraft.item.Item item, long count) {
        IAEItemStack stack = AEItemStack.fromItemStack(new ItemStack(item));
        if (stack == null) {
            throw new IllegalStateException("could not create AE performance stack");
        }
        stack.setStackSize(count);
        return stack;
    }

    static final class PerfPhysicalHandler implements IRemoteHandler {
        @Override
        public java.util.EnumSet<com.github.aeddddd.ae2enhanced.centralinterface.HandlerCapabilities> getCapabilities() {
            return com.github.aeddddd.ae2enhanced.centralinterface.HandlerCapabilities.all();
        }

        @Override
        public boolean canHandle(String blockId) {
            return true;
        }

        @Override
        public boolean isValidTarget(World world, BlockPos pos) {
            return true;
        }

        @Override
        public boolean canStart(World world, BlockPos pos, InventoryCrafting ingredients, TargetSession session) {
            return true;
        }

        @Override
        public boolean pushMaterials(World world, BlockPos pos, InventoryCrafting ingredients,
                IActionSource source, TargetSession session) {
            for (int i = 0; i < ingredients.getSizeInventory(); i++) {
                ingredients.setInventorySlotContents(i, ItemStack.EMPTY);
            }
            return true;
        }

        @Override
        public boolean startProcess(World world, BlockPos pos, IActionSource source, TargetSession session) {
            return true;
        }

        @Override
        public List<ItemStack> collectProducts(World world, BlockPos pos, IAEItemStack[] expectedOutputs,
                List<ItemStack> inputs, IActionSource source, TargetSession session) {
            List<ItemStack> result = new ArrayList<>();
            for (IAEItemStack output : expectedOutputs) {
                if (output != null && output.getStackSize() > 0L) {
                    result.add(output.createItemStack());
                }
            }
            return result;
        }

        @Override
        public boolean isIdle(World world, BlockPos pos, List<ItemStack> inputs, TargetSession session) {
            return true;
        }
    }

    static final class PerfVirtualHandler implements IVirtualBatchCraftingHandler {
        @Override
        public java.util.EnumSet<com.github.aeddddd.ae2enhanced.centralinterface.HandlerCapabilities> getCapabilities() {
            return com.github.aeddddd.ae2enhanced.centralinterface.HandlerCapabilities.all();
        }

        @Override
        public boolean canHandle(String blockId) {
            return true;
        }

        @Override
        public boolean isValidTarget(World world, BlockPos pos) {
            return true;
        }

        @Override
        public boolean canStart(World world, BlockPos pos, InventoryCrafting ingredients, TargetSession session) {
            return true;
        }

        @Override
        public boolean pushMaterials(World world, BlockPos pos, InventoryCrafting ingredients,
                IActionSource source, TargetSession session) {
            return false;
        }

        @Override
        public boolean startProcess(World world, BlockPos pos, IActionSource source, TargetSession session) {
            return false;
        }

        @Override
        public List<ItemStack> collectProducts(World world, BlockPos pos, IAEItemStack[] expectedOutputs,
                List<ItemStack> inputs, IActionSource source, TargetSession session) {
            return Collections.emptyList();
        }

        @Override
        public boolean isIdle(World world, BlockPos pos, List<ItemStack> inputs, TargetSession session) {
            return true;
        }

        @Override
        public boolean canCraftVirtually(World world, BlockPos pos, InventoryCrafting ingredients,
                IAEItemStack[] outputs) {
            return true;
        }

        @Override
        public List<appeng.api.storage.data.IAEStack> getVirtualCost(World world, BlockPos pos,
                InventoryCrafting ingredients, IAEItemStack[] outputs, long count) {
            return Collections.singletonList(stack(Items.WHEAT, count));
        }

        @Override
        public List<ItemStack> virtualCraftBatch(World world, BlockPos pos, InventoryCrafting ingredients,
                IAEItemStack[] outputs, long count, IActionSource source) {
            return Collections.singletonList(new ItemStack(Items.BREAD, (int) count));
        }

        @Override
        public List<EnumParticleTypes> getVirtualCraftingParticles(World world, BlockPos pos) {
            return Collections.emptyList();
        }

        @Override
        public boolean skipCooldownOnSingleBatch() {
            return true;
        }
    }
}
