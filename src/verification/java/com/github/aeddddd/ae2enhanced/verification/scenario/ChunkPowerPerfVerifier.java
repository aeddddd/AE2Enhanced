package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.api.networking.IGrid;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.me.helpers.AENetworkProxy;
import com.github.aeddddd.ae2enhanced.tile.TileChunkPowerNode;
import com.github.aeddddd.ae2enhanced.tile.TileCompressedChunkPowerNode;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;

public final class ChunkPowerPerfVerifier extends AbstractPerfVerifier {
    public static final String NORMAL_ID = "chunk-power-node-perf";
    public static final String COMPRESSED_ID = "compressed-chunk-power-node-perf";

    private final String scenarioId;
    private final boolean compressed;
    private final NanoSamples powerTickNanos = new NanoSamples();
    private final NanoSamples refreshNanos = new NanoSamples();
    private final PerfGridConnection grid = new PerfGridConnection();
    private final List<PerfEnergyTile> targets = new ArrayList<>();
    private final List<TileChunkPowerNode> nodes = new ArrayList<>();
    private final Set<BlockPos> nodePositions = new HashSet<>();
    private java.lang.reflect.Method nodeUpdate;
    private int targetsPerChunk;
    private int nodeCount;
    private int expectedTargets;
    private int expectedTargetVisits;
    private boolean fullDensity;
    private boolean prepared;
    private int setupChunkIndex;
    private int setupPosition;
    private long scannedTileEntities;
    private long capabilityChecks;
    private long demandProbeCount;
    private long acceptedEnergy;
    private long measuredAcceptedEnergy;
    private long measuredTicks;
    private long targetVisits;
    private boolean measuring;

    public ChunkPowerPerfVerifier(String scenarioId, WorldServer world, Path workspace, String mode) {
        super(scenarioId, "core.content", world, workspace, mode);
        this.scenarioId = scenarioId;
        this.compressed = COMPRESSED_ID.equals(scenarioId);
    }

    @Override
    protected String logTag() {
        return compressed ? "COMPRESSED_CHUNK_POWER_PERF" : "CHUNK_POWER_PERF";
    }

    @Override
    protected String resultPrefix() {
        return scenarioId;
    }

    @Override
    protected void onStart() {
        fullDensity = Boolean.getBoolean("ae2e.perf.power.fullDensity");
        nodeCount = intProperty("ae2e.perf.power.nodes", fullDensity && !compressed ? 4 : 1,
                1, fullDensity ? 256 : 16384);
        if (fullDensity) {
            prepareFullDensityNodes();
        } else {
            targetsPerChunk = intProperty("ae2e.perf.power.targetsPerChunk", 64, 1, 255);
            int chunkCount = compressed ? 9 : 1;
            expectedTargets = targetsPerChunk * chunkCount;
            expectedTargetVisits = expectedTargets * nodeCount;
            for (int cx = compressed ? -1 : 0; cx <= (compressed ? 1 : 0); cx++) {
                for (int cz = compressed ? -1 : 0; cz <= (compressed ? 1 : 0); cz++) {
                    Chunk chunk = world.getChunk(cx, cz);
                    for (int i = 0; i < targetsPerChunk; i++) {
                        BlockPos pos = new BlockPos(cx * 16 + (i % 16), 64, cz * 16 + (i / 16));
                        addTarget(chunk, pos);
                    }
                }
            }
            for (int i = 0; i < nodeCount; i++) {
                addNode(new BlockPos(i % 16, 63 - i / 256, (i / 16) % 16), compressed);
            }
            prepared = true;
        }
        try {
            nodeUpdate = TileChunkPowerNode.class.getMethod("func_73660_a");
        } catch (NoSuchMethodException exception) {
            throw new IllegalStateException("could not resolve obfuscated Tile.update", exception);
        }
    }

    private void prepareFullDensityNodes() {
        for (int i = 0; i < nodeCount; i++) {
            addNode(new BlockPos(i % 16, 0, i / 16), compressed);
        }
        targetsPerChunk = 65536;
        expectedTargets = 65536 * (compressed ? 9 : 1) - nodeCount;
        expectedTargetVisits = expectedTargets * nodeCount;
        prepared = false;
    }

    private void addTarget(Chunk chunk, BlockPos pos) {
        PerfEnergyTile tile = new PerfEnergyTile(this);
        ObfTile.place(tile, world, pos);
        chunk.getTileEntityMap().put(pos, tile);
        targets.add(tile);
    }

    private void addNode(BlockPos pos, boolean compressedNode) {
        TileChunkPowerNode node = compressedNode ? new PerfCompressedNode(this) : new PerfNormalNode(this);
        ObfTile.place(node, world, pos);
        world.getChunk(pos).getTileEntityMap().put(pos, node);
        nodes.add(node);
        nodePositions.add(pos);
    }

    @Override
    public synchronized void tick() {
        if (fullDensity && !prepared) {
            prepareBatch();
            return;
        }
        super.tick();
    }

    private void prepareBatch() {
        checkDeadline();
        int chunkCount = compressed ? 9 : 1;
        int budget = 4096;
        while (budget-- > 0 && setupChunkIndex < chunkCount) {
            int cx = compressed ? setupChunkIndex % 3 - 1 : 0;
            int cz = compressed ? setupChunkIndex / 3 - 1 : 0;
            int index = setupPosition++;
            BlockPos pos = new BlockPos(cx * 16 + index % 16, index / 256,
                    cz * 16 + (index / 16) % 16);
            if (!nodePositions.contains(pos)) {
                addTarget(world.getChunk(cx, cz), pos);
            }
            if (setupPosition >= 65536) {
                setupPosition = 0;
                setupChunkIndex++;
            }
        }
        checkDeadline();
        if (setupChunkIndex >= chunkCount) {
            if (targets.size() != expectedTargets) {
                throw new IllegalStateException("full-density power fixture target count=" + targets.size()
                        + " expected=" + expectedTargets);
            }
            prepared = true;
        }
    }

    @Override
    protected void warmupOnce() {
        updateNode();
    }

    @Override
    protected void warmupFinished() {
        powerTickNanos.clear();
        refreshNanos.clear();
        scannedTileEntities = 0L;
        measuring = true;
    }

    @Override
    protected void measureSample(int index) {
        measuredTicks++;
        updateNode();
    }

    private void updateNode() {
        long start = System.nanoTime();
        try {
            for (TileChunkPowerNode node : nodes) {
                nodeUpdate.invoke(node);
            }
        } catch (java.lang.reflect.InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new IllegalStateException("power node update failed", cause);
        } catch (IllegalAccessException exception) {
            throw new IllegalStateException("power node update is inaccessible", exception);
        }
        powerTickNanos.add(System.nanoTime() - start);
    }

    private int loadedChunkCount() {
        ChunkProviderServer provider = world.getChunkProvider() instanceof ChunkProviderServer
                ? (ChunkProviderServer) world.getChunkProvider() : null;
        if (provider == null) {
            return 0;
        }
        int count = 0;
        int radius = compressed ? 1 : 0;
        for (int cx = -radius; cx <= radius; cx++) {
            for (int cz = -radius; cz <= radius; cz++) {
                if (provider.getLoadedChunk(cx, cz) != null) {
                    count++;
                }
            }
        }
        return count;
    }

    private void refreshStarted() {
        refreshStart = System.nanoTime();
    }

    private long refreshStart;

    private void refreshFinished() {
        refreshNanos.add(System.nanoTime() - refreshStart);
        refreshStart = 0L;
        int chunkRadius = compressed ? 1 : 0;
        for (int cx = -chunkRadius; cx <= chunkRadius; cx++) {
            for (int cz = -chunkRadius; cz <= chunkRadius; cz++) {
                Chunk chunk = world.getChunk(cx, cz);
                scannedTileEntities += chunk.getTileEntityMap().size();
            }
        }
    }

    @Override
    protected void finishMeasurements() {
        measuring = false;
        int cachedTargets = 0;
        boolean everyNodeCoversTargets = true;
        Set<BlockPos> uniquePositions = new HashSet<>();
        for (TileChunkPowerNode node : nodes) {
            List<BlockPos> nodeTargets = node.getCachedTargets();
            cachedTargets += nodeTargets.size();
            everyNodeCoversTargets &= nodeTargets.size() == expectedTargets;
            uniquePositions.addAll(nodeTargets);
        }
        int uniqueTargets = uniquePositions.size();
        int loadedChunks = loadedChunkCount();
        long extracted = grid.extractedEnergy();
        long returned = grid.returnedEnergy();
        long remainder = extracted - acceptedEnergy - returned;
        long expectedMeasuredVisits = measuredTicks * (long) expectedTargetVisits;
        long expectedMeasuredEnergy = targetVisits * PerfEnergyStorage.RATE;
        boolean integrity = cachedTargets == expectedTargetVisits && everyNodeCoversTargets
                && uniqueTargets == expectedTargets && loadedChunks == (compressed ? 9 : 1)
                && targetVisits == expectedMeasuredVisits && measuredAcceptedEnergy == expectedMeasuredEnergy
                && acceptedEnergy > 0L && remainder == 0L;
        String expected = "cachedTargets=" + expectedTargetVisits + " everyNodeCoversTargets=true"
                + " uniqueTargets=" + expectedTargets + " loadedChunks=" + (compressed ? 9 : 1)
                + " measuredTargetVisits=" + expectedMeasuredVisits
                + " measuredAcceptedEnergy=" + expectedMeasuredEnergy + " remainder=0";
        String actual = "cachedTargets=" + cachedTargets + " everyNodeCoversTargets=" + everyNodeCoversTargets
                + " uniqueTargets=" + uniqueTargets + " loadedChunks=" + loadedChunks
                + " measuredTargetVisits=" + targetVisits + " measuredAcceptedEnergy=" + measuredAcceptedEnergy
                + " extracted=" + extracted + " accepted=" + acceptedEnergy
                + " returned=" + returned + " remainder=" + remainder;
        assertions.add(integrity
                ? AssertionResult.pass(OP, "perf." + scenarioId + ".integrity", expected, actual)
                : AssertionResult.fail(OP, "perf." + scenarioId + ".integrity", expected, actual));
        List<Map<String, Object>> resultAssertions = new ArrayList<>();
        addRecordedAssertion(resultAssertions, "perf." + scenarioId + ".tick.p95Us",
                powerTickNanos.percentileUs(0.95));
        addRecordedAssertion(resultAssertions, "perf." + scenarioId + ".refresh.p95Us",
                refreshNanos.percentileUs(0.95));
        addAllocAssertion(resultAssertions);
        Map<String, Object> perf = basePerf();
        double wallSeconds = ((Number) perf.get("wallTimeSeconds")).doubleValue();
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("p50Ms", powerTickNanos.percentileUs(0.50) / 1000.0);
        metrics.put("p95Ms", powerTickNanos.percentileUs(0.95) / 1000.0);
        metrics.put("p99Ms", powerTickNanos.percentileUs(0.99) / 1000.0);
        metrics.put("maxMs", powerTickNanos.percentileUs(1.0) / 1000.0);
        metrics.put("allocBytes", allocBytes);
        double sampleSeconds = powerTickNanos.meanUs() * powerTickNanos.count() / 1_000_000.0;
        double throughputSeconds = wallSeconds > 0.0 ? wallSeconds : sampleSeconds;
        double visitsPerSecond = throughputSeconds <= 0.0 ? 0.0 : targetVisits / throughputSeconds;
        metrics.put("throughputPerSec", visitsPerSecond);
        metrics.put("targetVisitsPerSec", visitsPerSecond);
        metrics.put("powerNodes", nodes.size());
        metrics.put("loadedChunks", loadedChunks);
        metrics.put("targetsPerChunk", targetsPerChunk);
        metrics.put("centerChunkTargets", fullDensity ? 65536 - nodeCount : targetsPerChunk);
        metrics.put("otherChunkTargets", fullDensity ? 65536 : targetsPerChunk);
        metrics.put("scannedTileEntities", scannedTileEntities);
        metrics.put("cachedTargets", cachedTargets);
        metrics.put("activeTargets", uniqueTargets);
        metrics.put("uniqueTargets", uniqueTargets);
        metrics.put("expectedUniqueTargets", expectedTargets);
        metrics.put("measuredTicks", measuredTicks);
        metrics.put("targetVisits", targetVisits);
        metrics.put("targetVisitsPerTick", measuredTicks == 0L ? 0.0 : (double) targetVisits / measuredTicks);
        metrics.put("nodeLayout", compressed ? "same-chunk-identical-3x3-overlap" : "same-chunk");
        metrics.put("targetDemandPerVisit", PerfEnergyStorage.RATE);
        metrics.put("targetAdapter", "ForgeEnergy");
        metrics.put("cacheRefreshCount", refreshNanos.count());
        metrics.put("cacheRefreshDurationP95Ms", refreshNanos.percentileUs(0.95) / 1000.0);
        metrics.put("capabilityChecks", capabilityChecks);
        metrics.put("demandProbeCount", demandProbeCount);
        metrics.put("networkExtractCalls", grid.networkExtractCalls());
        metrics.put("networkReturnCalls", grid.networkInjectCalls());
        metrics.put("requestedEnergy", extracted);
        metrics.put("extractedEnergy", extracted);
        metrics.put("acceptedEnergy", acceptedEnergy);
        metrics.put("measuredAcceptedEnergy", measuredAcceptedEnergy);
        metrics.put("returnedEnergy", returned);
        metrics.put("unexplainedRemainder", remainder);
        metrics.put("energyPerSecond", throughputSeconds <= 0.0 ? 0.0 : measuredAcceptedEnergy / throughputSeconds);
        metrics.put("usPerNodeTick", nodes.isEmpty() ? 0.0 : powerTickNanos.meanUs() / nodes.size());
        metrics.put("usPerTargetTick", targetVisits == 0L
                ? 0.0 : powerTickNanos.meanUs() * measuredTicks / targetVisits);
        Map<String, Object> operations = new LinkedHashMap<>();
        operations.put("powerTick", powerTickNanos.operation());
        operations.put("cacheRefresh", refreshNanos.operation());
        perf.put("metrics", metrics);
        perf.put("operations", operations);
        perf.put("budget", Collections.emptyMap());
        perf.put("assertions", resultAssertions);
        publishPerf(perf);
    }

    private static final class PerfNodeAccess {
        private final ChunkPowerPerfVerifier verifier;
        private AENetworkProxy proxy;

        private PerfNodeAccess(ChunkPowerPerfVerifier verifier) {
            this.verifier = verifier;
        }

        private AENetworkProxy proxy(TileChunkPowerNode node) {
            if (proxy == null) {
                proxy = new PerfNetworkProxy(node, verifier.grid);
            }
            return proxy;
        }

        private void refreshStarted() {
            verifier.refreshStarted();
        }

        private void refreshFinished() {
            verifier.refreshFinished();
        }
    }

    private static final class PerfNormalNode extends TileChunkPowerNode {
        private final PerfNodeAccess access;

        private PerfNormalNode(ChunkPowerPerfVerifier verifier) {
            access = new PerfNodeAccess(verifier);
        }

        @Override
        public AENetworkProxy getProxy() {
            return access.proxy(this);
        }

        @Override
        public boolean isActive() {
            return true;
        }

        @Override
        protected void refreshTargetCache() {
            access.refreshStarted();
            super.refreshTargetCache();
            access.refreshFinished();
        }
    }

    private static final class PerfCompressedNode extends TileCompressedChunkPowerNode {
        private final PerfNodeAccess access;

        private PerfCompressedNode(ChunkPowerPerfVerifier verifier) {
            access = new PerfNodeAccess(verifier);
        }

        @Override
        public AENetworkProxy getProxy() {
            return access.proxy(this);
        }

        @Override
        public boolean isActive() {
            return true;
        }

        @Override
        protected void refreshTargetCache() {
            access.refreshStarted();
            super.refreshTargetCache();
            access.refreshFinished();
        }
    }

    private static final class PerfNetworkProxy extends AENetworkProxy {
        private final IGrid gridView;
        private final IEnergyGrid energyGrid;

        private PerfNetworkProxy(TileChunkPowerNode node, PerfGridConnection grid) {
            super(node, "chunk-power-perf", new ItemStack(Items.PAPER), true);
            this.gridView = ProxyFactory.grid(grid.storage());
            this.energyGrid = ProxyFactory.energyGrid();
        }

        @Override
        public IGrid getGrid() {
            return gridView;
        }

        @Override
        public IEnergyGrid getEnergy() {
            return energyGrid;
        }

        @Override
        public boolean isActive() {
            return true;
        }
    }

    private static final class ProxyFactory {
        private static IEnergyGrid energyGrid() {
            return (IEnergyGrid) java.lang.reflect.Proxy.newProxyInstance(IEnergyGrid.class.getClassLoader(),
                    new Class<?>[]{IEnergyGrid.class}, (proxy, method, args) -> {
                        if (method.getName().equals("isNetworkPowered")) {
                            return true;
                        }
                        if (method.getName().equals("toString")) {
                            return "ChunkPowerPerfEnergyGrid";
                        }
                        return null;
                    });
        }

        private static IGrid grid(Object storage) {
            return (IGrid) java.lang.reflect.Proxy.newProxyInstance(IGrid.class.getClassLoader(),
                    new Class<?>[]{IGrid.class}, (proxy, method, args) -> {
                        if (method.getName().equals("getCache")) {
                            return storage;
                        }
                        if (method.getName().equals("toString")) {
                            return "ChunkPowerPerfGrid";
                        }
                        return null;
                    });
        }
    }

    private static final class PerfEnergyTile extends TileEntity {
        private final PerfEnergyStorage storage;

        private PerfEnergyTile(ChunkPowerPerfVerifier verifier) {
            storage = new PerfEnergyStorage(verifier);
        }

        @Override
        public boolean hasCapability(net.minecraftforge.common.capabilities.Capability<?> capability,
                EnumFacing facing) {
            storage.verifier.capabilityChecks++;
            return capability == CapabilityEnergy.ENERGY;
        }

        @Override
        public <T> T getCapability(net.minecraftforge.common.capabilities.Capability<T> capability,
                EnumFacing facing) {
            storage.verifier.capabilityChecks++;
            return capability == CapabilityEnergy.ENERGY ? CapabilityEnergy.ENERGY.cast(storage) : null;
        }
    }

    private static final class PerfEnergyStorage implements IEnergyStorage {
        private static final int RATE = 1_000_000;
        private final ChunkPowerPerfVerifier verifier;

        private PerfEnergyStorage(ChunkPowerPerfVerifier verifier) {
            this.verifier = verifier;
        }

        @Override
        public int receiveEnergy(int maxReceive, boolean simulate) {
            int accepted = Math.min(RATE, Math.max(0, maxReceive));
            if (simulate) {
                verifier.demandProbeCount++;
                if (verifier.measuring) {
                    verifier.targetVisits++;
                }
            } else {
                verifier.acceptedEnergy += accepted;
                if (verifier.measuring) {
                    verifier.measuredAcceptedEnergy += accepted;
                }
            }
            return accepted;
        }

        @Override
        public int extractEnergy(int maxExtract, boolean simulate) {
            return 0;
        }

        @Override
        public int getEnergyStored() {
            return 0;
        }

        @Override
        public int getMaxEnergyStored() {
            return RATE;
        }

        @Override
        public boolean canExtract() {
            return false;
        }

        @Override
        public boolean canReceive() {
            return true;
        }
    }
}
