package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.api.config.Actionable;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.crafting.MECraftingInventory;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.block.BlockRegistry;
import com.github.aeddddd.ae2enhanced.centralinterface.CentralFluidBuffer;
import com.github.aeddddd.ae2enhanced.centralinterface.DualityCentralInterface;
import com.github.aeddddd.ae2enhanced.centralinterface.HandlerRegistry;
import com.github.aeddddd.ae2enhanced.centralinterface.IRemoteHandler;
import com.github.aeddddd.ae2enhanced.centralinterface.PhysicalDispatcher;
import com.github.aeddddd.ae2enhanced.centralinterface.TargetBinding;
import com.github.aeddddd.ae2enhanced.centralinterface.VirtualBatchEngine;
import com.github.aeddddd.ae2enhanced.tile.TileCentralMEInterface;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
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

public final class CentralScalePerfVerifier extends AbstractPerfVerifier {
    private final String scenarioId;
    private final PerfGridConnection grid = new PerfGridConnection();
    private final NanoSamples dispatchNanos = new NanoSamples();
    private final NanoSamples collectNanos = new NanoSamples();
    private final NanoSamples tickWorkNanos = new NanoSamples();
    private final List<Runtime> runtimes = new ArrayList<>();
    private ICraftingPatternDetails pattern;
    private InventoryCrafting table;
    private int centralInstances;
    private int targetsPerCentral;
    private long committedPhysicalBatches;
    private long virtualBatchDispatches;
    private long virtualBatchOperations;
    private long fluidBatchDispatches;
    private long fluidMilliBuckets;
    private long measuredTicks;
    private long measuredPhysicalBatches;
    private long measuredVirtualDispatches;
    private long measuredVirtualBatchOperations;
    private long measuredFluidDispatches;
    private boolean measuring;

    public CentralScalePerfVerifier(String scenarioId, WorldServer world, Path workspace, String mode) {
        super(scenarioId, "core.central", world, workspace, mode);
        this.scenarioId = scenarioId;
    }

    @Override
    protected String logTag() {
        return scenarioId.toUpperCase(java.util.Locale.ROOT).replace('-', '_') + "_SCALE";
    }

    @Override
    protected String resultPrefix() {
        return scenarioId;
    }

    @Override
    protected void onStart() {
        centralInstances = intProperty("ae2e.perf.central.instances", 32, 1, 1024);
        targetsPerCentral = intProperty("ae2e.perf.central.targetsPerCentral", 256, 1, 256);
        if (centralInstances * (long) targetsPerCentral > 1_000_000L) {
            throw new IllegalArgumentException("Central scale fixture exceeds one million targets");
        }
        pattern = new PerfPattern(new ItemStack(Items.PAPER),
                new IAEItemStack[]{stack(Items.WHEAT, 1L)}, new IAEItemStack[]{stack(Items.BREAD, 1L)});
        table = new InventoryCrafting(new Container() {
            @Override
            public boolean canInteractWith(net.minecraft.entity.player.EntityPlayer player) {
                return false;
            }
        }, 3, 3);
        table.setInventorySlotContents(0, new ItemStack(Items.WHEAT));
        if (CentralExecutionPerfVerifier.PHYSICAL_ID.equals(scenarioId)) {
            registerPhysicalHandler(new CentralExecutionPerfVerifier.PerfPhysicalHandler());
        }
        for (int i = 0; i < centralInstances; i++) {
            runtimes.add(createRuntime(i));
        }
    }

    private Runtime createRuntime(int index) {
        BlockPos hostPos = new BlockPos(index * 16, 64, 0);
        world.getChunk(hostPos);
        if (!world.setBlockState(hostPos, centralDefaultState())) {
            throw new IllegalStateException("could not place Central scale host " + index);
        }
        TileEntity tile = world.getTileEntity(hostPos);
        if (!(tile instanceof TileCentralMEInterface)) {
            throw new IllegalStateException("Central scale host Tile is missing at " + hostPos);
        }
        Runtime runtime = new Runtime();
        runtime.owner = ((TileCentralMEInterface) tile).getInterfaceDuality();
        for (int targetIndex = 0; targetIndex < targetsPerCentral; targetIndex++) {
            BlockPos targetPos = new BlockPos(index * 16 + targetIndex % 16, 65,
                    targetIndex / 16);
            runtime.targets.add(new TargetBinding(targetPos, world.provider.getDimension(),
                    "ae2enhancedscenario:perf-scale-target"));
        }
        if (CentralExecutionPerfVerifier.PHYSICAL_ID.equals(scenarioId)) {
            runtime.physicalDispatcher = new PhysicalDispatcher(runtime.owner);
            runtime.physicalHandler = new CentralExecutionPerfVerifier.PerfPhysicalHandler();
        } else if (CentralExecutionPerfVerifier.VIRTUAL_ID.equals(scenarioId)) {
            runtime.virtualBatchEngine = new VirtualBatchEngine(runtime.owner);
            runtime.virtualHandler = new CentralExecutionPerfVerifier.PerfVirtualHandler();
            runtime.itemSource = new MECraftingInventory();
            runtime.itemSource.injectItems(stack(Items.WHEAT, 1L << 60), Actionable.MODULATE, null);
            runtime.owner.setVirtualItemSource(runtime.itemSource);
        } else if (CentralExecutionPerfVerifier.FLUID_ID.equals(scenarioId)) {
            runtime.physicalDispatcher = new PhysicalDispatcher(runtime.owner);
            try {
                Field field = DualityCentralInterface.class.getDeclaredField("fluidBuffer");
                field.setAccessible(true);
                runtime.fluidBuffer = (CentralFluidBuffer) field.get(runtime.owner);
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException("Central scale fluid buffer is inaccessible", exception);
            }
        } else {
            throw new IllegalArgumentException("unknown Central scale track: " + scenarioId);
        }
        return runtime;
    }

    @Override
    protected void warmupOnce() {
        executeRuntimes();
    }

    @Override
    protected void warmupFinished() {
        dispatchNanos.clear();
        collectNanos.clear();
        tickWorkNanos.clear();
        measuring = true;
    }

    @Override
    protected void measureSample(int index) {
        measuredTicks++;
        executeRuntimes();
    }

    private void executeRuntimes() {
        long tickStart = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            for (Runtime runtime : runtimes) {
                if (CentralExecutionPerfVerifier.PHYSICAL_ID.equals(scenarioId)) {
                    executePhysical(runtime);
                } else if (CentralExecutionPerfVerifier.VIRTUAL_ID.equals(scenarioId)) {
                    executeVirtual(runtime);
                } else {
                    executeFluid(runtime);
                }
            }
        }
        tickWorkNanos.add(System.nanoTime() - tickStart);
    }

    private void executePhysical(Runtime runtime) {
        long start = System.nanoTime();
        for (TargetBinding target : runtime.targets) {
            if (!runtime.physicalDispatcher.dispatch(grid, pattern, table, target, runtime.physicalHandler)) {
                throw new IllegalStateException("Central scale physical dispatch failed at " + target.pos);
            }
            committedPhysicalBatches++;
            if (measuring) {
                measuredPhysicalBatches++;
            }
        }
        dispatchNanos.add(System.nanoTime() - start);
        start = System.nanoTime();
        runtime.physicalDispatcher.tick(grid, world, 200);
        collectNanos.add(System.nanoTime() - start);
    }

    private void executeVirtual(Runtime runtime) {
        long start = System.nanoTime();
        for (TargetBinding target : runtime.targets) {
            long completed = runtime.virtualBatchEngine.execute(grid, pattern, table, target,
                    runtime.virtualHandler, 1L);
            if (completed != 1L) {
                throw new IllegalStateException("Central scale virtual dispatch failed at " + target.pos);
            }
            virtualBatchDispatches++;
            virtualBatchOperations += completed;
            if (measuring) {
                measuredVirtualDispatches++;
                measuredVirtualBatchOperations += completed;
            }
        }
        dispatchNanos.add(System.nanoTime() - start);
        start = System.nanoTime();
        runtime.virtualBatchEngine.tick(grid);
        collectNanos.add(System.nanoTime() - start);
    }

    private void executeFluid(Runtime runtime) {
        long start = System.nanoTime();
        for (int i = 0; i < runtime.targets.size(); i++) {
            FluidStack fluid = new FluidStack(FluidRegistry.WATER, 1000);
            fluid.tag = new NBTTagCompound();
            fluid.tag.setInteger("kind", i % 32);
            runtime.fluidBuffer.add(fluid);
            fluidBatchDispatches++;
            fluidMilliBuckets += 1000L;
            if (measuring) {
                measuredFluidDispatches++;
            }
        }
        dispatchNanos.add(System.nanoTime() - start);
        start = System.nanoTime();
        runtime.physicalDispatcher.retryBufferedFluids(grid);
        collectNanos.add(System.nanoTime() - start);
    }

    @Override
    protected void finishMeasurements() {
        measuring = false;
        int inflight = 0;
        int pendingProducts = 0;
        int bufferedFluids = 0;
        for (Runtime runtime : runtimes) {
            NBTTagCompound state = new NBTTagCompound();
            runtime.owner.writeToNBT(state);
            inflight += state.getTagList("inflightSessions", 10).tagCount();
            pendingProducts += state.getTagList("pendingVirtualProducts", 10).tagCount();
            bufferedFluids += state.getTagList("centralFluidBuffer", 10).tagCount();
        }
        long batches = committedPhysicalBatches + virtualBatchDispatches + fluidBatchDispatches;
        long expectedMeasured = measuredTicks * (long) iterations * centralInstances * targetsPerCentral;
        boolean integrity;
        if (CentralExecutionPerfVerifier.PHYSICAL_ID.equals(scenarioId)) {
            integrity = inflight == 0 && grid.acceptedItems() == committedPhysicalBatches
                    && measuredPhysicalBatches == expectedMeasured;
        } else if (CentralExecutionPerfVerifier.VIRTUAL_ID.equals(scenarioId)) {
            integrity = pendingProducts == 0 && grid.acceptedItems() == virtualBatchOperations
                    && measuredVirtualDispatches == expectedMeasured;
        } else {
            integrity = bufferedFluids == 0 && grid.acceptedFluidUnits() == fluidMilliBuckets
                    && measuredFluidDispatches == expectedMeasured;
        }
        long measuredBatches = measuredPhysicalBatches + measuredVirtualDispatches + measuredFluidDispatches;
        String actual = "batches=" + batches + " measuredBatches=" + measuredBatches
                + " expectedMeasuredBatches=" + expectedMeasured
                + " acceptedItems=" + grid.acceptedItems()
                + " acceptedmB=" + grid.acceptedFluidUnits() + " inflight=" + inflight
                + " pendingProducts=" + pendingProducts + " bufferedFluids=" + bufferedFluids;
        assertions.add(integrity
                ? AssertionResult.pass(OP, "perf." + scenarioId + ".integrity", "all resources accounted", actual)
                : AssertionResult.fail(OP, "perf." + scenarioId + ".integrity", "all resources accounted", actual));
        List<Map<String, Object>> resultAssertions = new ArrayList<>();
        addRecordedAssertion(resultAssertions, "perf." + scenarioId + ".tickWork.p95Us",
                tickWorkNanos.percentileUs(0.95));
        addRecordedAssertion(resultAssertions, "perf." + scenarioId + ".tickWork.p50Us",
                tickWorkNanos.percentileUs(0.50));
        addAllocAssertion(resultAssertions);
        Map<String, Object> perf = basePerf();
        double wallSeconds = ((Number) perf.get("wallTimeSeconds")).doubleValue();
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("p50Ms", tickWorkNanos.percentileUs(0.50) / 1000.0);
        metrics.put("p95Ms", tickWorkNanos.percentileUs(0.95) / 1000.0);
        metrics.put("p99Ms", tickWorkNanos.percentileUs(0.99) / 1000.0);
        metrics.put("maxMs", tickWorkNanos.percentileUs(1.0) / 1000.0);
        metrics.put("allocBytes", allocBytes);
        metrics.put("throughputPerSec", wallSeconds <= 0.0 ? 0.0 : measuredBatches / wallSeconds);
        metrics.put("centralInstances", centralInstances);
        metrics.put("targetsPerCentral", targetsPerCentral);
        metrics.put("targetBindings", centralInstances * targetsPerCentral);
        metrics.put("committedPhysicalBatches", committedPhysicalBatches);
        metrics.put("virtualBatchDispatches", virtualBatchDispatches);
        metrics.put("virtualBatchOperations", virtualBatchOperations);
        metrics.put("measuredVirtualBatchOperations", measuredVirtualBatchOperations);
        metrics.put("actualParallelism", measuredVirtualDispatches == 0L
                ? 0.0 : (double) measuredVirtualBatchOperations / measuredVirtualDispatches);
        if (CentralExecutionPerfVerifier.VIRTUAL_ID.equals(scenarioId)) {
            metrics.put("skipCooldownOnSingleBatch", true);
        }
        metrics.put("fluidBatchDispatches", fluidBatchDispatches);
        metrics.put("fluidMilliBuckets", fluidMilliBuckets);
        if (CentralExecutionPerfVerifier.FLUID_ID.equals(scenarioId)) {
            metrics.put("fluidKinds", 1);
            metrics.put("fluidNbtVariants", 32);
        }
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
        metrics.put("maxInflightPerTarget", 1);
        metrics.put("acceptedItems", grid.acceptedItems());
        metrics.put("acceptedFluidUnits", grid.acceptedFluidUnits());
        metrics.put("inflightSessions", inflight);
        metrics.put("pendingVirtualProducts", pendingProducts);
        metrics.put("centralFluidBufferEntries", bufferedFluids);
        metrics.put("dispatchUsPerCentralPass", dispatchNanos.meanUs());
        metrics.put("collectUsPerCentralPass", collectNanos.meanUs());
        Map<String, Object> operations = new LinkedHashMap<>();
        operations.put("tickWork", tickWorkNanos.operation());
        operations.put("centralDispatchPass", dispatchNanos.operation());
        operations.put("centralCollectPass", collectNanos.operation());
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
            throw new IllegalStateException("could not create Central scale AE stack");
        }
        stack.setStackSize(count);
        return stack;
    }

    private static void registerPhysicalHandler(IRemoteHandler handler) {
        try {
            java.lang.reflect.Method register = HandlerRegistry.class.getDeclaredMethod("register",
                    IRemoteHandler.class, String[].class, String[].class);
            register.setAccessible(true);
            register.invoke(HandlerRegistry.instance(), handler,
                    new String[]{"ae2enhancedscenario:perf-scale-target"}, new String[0]);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("could not register Central scale handler", exception);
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

    private static final class Runtime {
        private DualityCentralInterface owner;
        private final List<TargetBinding> targets = new ArrayList<>();
        private PhysicalDispatcher physicalDispatcher;
        private IRemoteHandler physicalHandler;
        private VirtualBatchEngine virtualBatchEngine;
        private CentralExecutionPerfVerifier.PerfVirtualHandler virtualHandler;
        private MECraftingInventory itemSource;
        private CentralFluidBuffer fluidBuffer;
    }
}
