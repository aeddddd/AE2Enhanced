package com.github.aeddddd.ae2enhanced.dimension;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import com.github.aeddddd.ae2enhanced.util.ServerTickCounter;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.network.play.server.SPacketChunkData;
import net.minecraft.server.management.PlayerChunkMapEntry;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 每服务器生命周期的异步扫描与主线程分批重铺编排。 */
@Mod.EventBusSubscriber(modid = AE2Enhanced.MOD_ID)
public final class FloorRepaintManager implements AutoCloseable {
    private static final long REPAINT_COOLDOWN_TICKS = 20L * 20L;

    private final ExecutorService scanner = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "AE2E-Floor-Region-Scanner");
        thread.setDaemon(true);
        return thread;
    });
    private final Map<String, ScanRequest> scans = new HashMap<>();
    private final Map<Integer, PresetCache> presetCache = new HashMap<>();
    private final Map<String, Long> repaintCooldown = new HashMap<>();

    public static boolean updateFloor(EntityPlayerMP player, String styleId, int[] colors) {
        WorldServer overworld = DimensionManager.getWorld(0);
        if (overworld == null) {
            return false;
        }
        PersonalDimensionData data = PersonalDimensionData.get(overworld);
        DimensionOwner owner = PersonalDimensionManager.resolveManagerOwner(player, data);
        if (!PrivateDimensionPermissions.canModifyRules(player, data, owner)) {
            return false;
        }
        owner.floor.setStyle(styleId, colors);
        data.markDirty();
        PersonalDimensionManager.sendInfoToPlayersInDimension(owner.dimensionId);
        return true;
    }

    public static boolean startRepaint(EntityPlayerMP player) {
        WorldServer overworld = DimensionManager.getWorld(0);
        if (overworld == null) {
            return false;
        }
        PersonalDimensionData data = PersonalDimensionData.get(overworld);
        DimensionOwner owner = PersonalDimensionManager.resolveManagerOwner(player, data);
        if (!PrivateDimensionPermissions.canModifyRules(player, data, owner)) {
            return false;
        }
        int dimensionId = PersonalDimensionManager.ensureManagerDimension(player, data, owner);
        if (dimensionId == Integer.MIN_VALUE) {
            return false;
        }
        owner = data.getOwnerByDimensionId(dimensionId);
        FloorRepaintTask previous = readTask(owner);
        int floorY = ServerConfig.current().personalDimension.floorY;
        int floorCount = owner.floorLayout.clampedFloorCount(floorY);
        int clearFloors = PersonalDimFloorLayout.maxFloorCount(floorY);
        if (previous != null && previous.getRevision() == owner.floor.getRevision()
                && previous.getStatus() != FloorRepaintTask.Status.COMPLETE
                && previous.getStatus() != FloorRepaintTask.Status.CANCELLED
                && previous.matchesLayout(floorY, floorCount, clearFloors,
                        owner.floorLayout.roadEnabled, owner.floorLayout.roadChunks)) {
            return false;
        }
        FloorRepaintManager manager = instance();
        long now = ServerTickCounter.now(overworld.getMinecraftServer());
        if (manager.isCoolingDown(owner, now)) {
            return false;
        }
        FloorRepaintTask task = FloorRepaintTask.create(owner.floor.getRevision(), floorY,
                floorCount, clearFloors, owner.floorLayout.roadEnabled, owner.floorLayout.roadChunks);
        writeTask(data, owner, task);
        manager.repaintCooldown.put(cooldownKey(owner), now);
        PersonalDimensionManager.sendInfoToPlayersInDimension(owner.dimensionId);
        return true;
    }

    static boolean isRepaintCoolingDown(long lastStart, long now) {
        return ServerTickCounter.isCoolingDown(lastStart, now, (int) REPAINT_COOLDOWN_TICKS);
    }

    private static String cooldownKey(DimensionOwner owner) {
        return owner.scope.name() + ':' + owner.ownerId;
    }

    private boolean isCoolingDown(DimensionOwner owner, long now) {
        Long lastStart = repaintCooldown.get(cooldownKey(owner));
        return lastStart != null && isRepaintCoolingDown(lastStart, now);
    }

    public static int getRepaintPending(DimensionOwner owner) {
        FloorRepaintTask task = readTask(owner);
        if (task == null || task.getRevision() != owner.floor.getRevision()
                || task.getStatus() == FloorRepaintTask.Status.COMPLETE
                || task.getStatus() == FloorRepaintTask.Status.CANCELLED) {
            return -1;
        }
        return task.outstandingChunkCount();
    }

    public static void cancel(int dimensionId) {
        WorldServer overworld = DimensionManager.getWorld(0);
        if (overworld == null) {
            return;
        }
        PersonalDimensionData data = PersonalDimensionData.get(overworld);
        DimensionOwner owner = data.getOwnerByDimensionId(dimensionId);
        if (owner == null) {
            return;
        }
        if (RuntimeScopes.currentServerOrNull() != null) {
            instance().repaintCooldown.remove(cooldownKey(owner));
        }
        FloorRepaintTask task = readTask(owner);
        if (task != null) {
            task.cancel();
            writeTask(data, owner, task);
        }
    }

    private static FloorRepaintManager instance() {
        return RuntimeScopes.requireServer().service(FloorRepaintManager.class, FloorRepaintManager::new);
    }

    @SubscribeEvent
    public static void onWorldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.world.isRemote
                || event.world.provider.getDimension() != 0 || !RuntimeScopes.currentServer().isPresent()
                || !RuntimeScopes.currentServer().get().acceptingWork()) {
            return;
        }
        instance().tick(PersonalDimensionData.get(event.world), event.world.getTotalWorldTime());
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getWorld().isRemote || !PersonalDimensionManager.isPersonalDimension(
                event.getWorld().provider.getDimension())) {
            return;
        }
        PersonalDimensionData data = PersonalDimensionData.get(event.getWorld());
        DimensionOwner owner = data.getOwnerByDimensionId(event.getWorld().provider.getDimension());
        FloorRepaintTask task = readTask(owner);
        if (task == null || task.getRevision() != owner.floor.getRevision()
                || task.getStatus() == FloorRepaintTask.Status.CANCELLED
                || task.getStatus() == FloorRepaintTask.Status.COMPLETE
                || !task.containsChunk(event.getChunk().x, event.getChunk().z)) {
            return;
        }
        task.addLoadedChunk(FloorRepaintTask.chunkKey(event.getChunk().x, event.getChunk().z));
        task.updateWaitingStatus();
        writeTask(data, owner, task);
    }

    private static List<TaskState> allTasks(PersonalDimensionData data) {
        List<TaskState> result = new ArrayList<>();
        for (PlayerDimEntry entry : data.getAllEntries()) {
            if (entry.dimensionId == Integer.MIN_VALUE || !entry.floorTask.hasKey("taskId", 8)) {
                continue;
            }
            FloorRepaintTask task = FloorRepaintTask.read(entry.floorTask);
            result.add(new TaskState(DimensionOwner.personal(entry), task, () -> {
                entry.floorTask = task.writeToNBT();
                data.markDirty();
            }));
        }
        for (TeamDimEntry entry : data.getAllTeamEntries()) {
            if (entry.dimensionId == Integer.MIN_VALUE || !entry.floorTask.hasKey("taskId", 8)) {
                continue;
            }
            FloorRepaintTask task = FloorRepaintTask.read(entry.floorTask);
            result.add(new TaskState(DimensionOwner.team(entry), task, () -> {
                entry.floorTask = task.writeToNBT();
                data.markDirty();
            }));
        }
        return result;
    }

    private static TaskState findTask(PersonalDimensionData data, int dimensionId, String taskId) {
        for (TaskState state : allTasks(data)) {
            if (state.owner.dimensionId == dimensionId && state.task.getTaskId().equals(taskId)) {
                return state;
            }
        }
        return null;
    }

    private static FloorRepaintTask readTask(DimensionOwner owner) {
        if (owner == null) {
            return null;
        }
        WorldServer overworld = DimensionManager.getWorld(0);
        if (overworld == null) {
            return null;
        }
        PersonalDimensionData data = PersonalDimensionData.get(overworld);
        if (owner.isTeam()) {
            TeamDimEntry entry = data.peekTeamEntry(owner.ownerId);
            return entry == null || !entry.floorTask.hasKey("taskId", 8)
                    ? null : FloorRepaintTask.read(entry.floorTask);
        }
        try {
            PlayerDimEntry entry = data.peekEntry(java.util.UUID.fromString(owner.ownerId));
            return entry == null || !entry.floorTask.hasKey("taskId", 8)
                    ? null : FloorRepaintTask.read(entry.floorTask);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static void writeTask(PersonalDimensionData data, DimensionOwner owner, FloorRepaintTask task) {
        net.minecraft.nbt.NBTTagCompound tag = task == null ? new net.minecraft.nbt.NBTTagCompound() : task.writeToNBT();
        if (owner.isTeam()) {
            TeamDimEntry entry = data.peekTeamEntry(owner.ownerId);
            if (entry != null) {
                entry.floorTask = tag;
            }
        } else {
            try {
                PlayerDimEntry entry = data.peekEntry(java.util.UUID.fromString(owner.ownerId));
                if (entry != null) {
                    entry.floorTask = tag;
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        data.markDirty();
    }

    /** 按任务快照解析预设；运行中的配置或布局变化不会进入已排队 revision。 */
    private static FloorPreset presetFor(DimensionOwner owner, FloorRepaintTask task) {
        FloorRepaintManager manager = instance();
        long revision = owner.floor.getRevision();
        int floorCount = task.hasLayoutSnapshot() ? task.getFloorCount() : owner.floorLayout.floorCount;
        boolean roadEnabled = task.hasLayoutSnapshot() ? task.isRoadEnabled() : owner.floorLayout.roadEnabled;
        int roadChunks = task.hasLayoutSnapshot() ? task.getRoadChunks() : owner.floorLayout.roadChunks;
        PresetCache cached = manager.presetCache.get(owner.dimensionId);
        if (cached != null && cached.taskId.equals(task.getTaskId()) && cached.revision == revision
                && cached.floorCount == floorCount && cached.roadEnabled == roadEnabled
                && cached.roadChunks == roadChunks) {
            return cached.preset;
        }
        PersonalDimFloorLayout layout = new PersonalDimFloorLayout();
        layout.floorCount = floorCount;
        layout.roadEnabled = roadEnabled;
        layout.roadChunks = roadChunks;
        FloorPreset preset = FloorStyleRegistry.resolve(owner.floor, layout);
        manager.presetCache.put(owner.dimensionId, new PresetCache(task.getTaskId(), revision,
                floorCount, roadEnabled, roadChunks, preset));
        return preset;
    }

    private static int floorYFor(FloorRepaintTask task) {
        return task.hasLayoutSnapshot() ? task.getFloorY()
                : ServerConfig.current().personalDimension.floorY;
    }

    private static int floorCountFor(DimensionOwner owner, FloorRepaintTask task) {
        int floorY = floorYFor(task);
        return task.hasLayoutSnapshot() ? task.getFloorCount()
                : owner.floorLayout.clampedFloorCount(floorY);
    }

    private static int clearFloorsFor(FloorRepaintTask task) {
        return task.hasLayoutSnapshot() ? task.getClearFloors()
                : PersonalDimFloorLayout.maxFloorCount(floorYFor(task));
    }

    /** 未定义的活跃地板格子按空气处理；非活跃层不参与目标替换。 */
    static IBlockState activeFloorState(IBlockState target) {
        return target == null ? Blocks.AIR.getDefaultState() : target;
    }

    private static boolean repaintChunk(WorldServer world, FloorPreset preset, int floorY,
            int floors, int clearFloors, int chunkX, int chunkZ) {
        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;
        Chunk chunk = world.getChunk(chunkX, chunkZ);
        boolean changed = false;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int x = baseX + lx;
                int z = baseZ + lz;
                IBlockState rawTarget = preset.getState(x, z);
                IBlockState activeTarget = activeFloorState(rawTarget);
                for (int layer = 0; layer < clearFloors; layer++) {
                    BlockPos floorPos = new BlockPos(x, PersonalDimFloorLayout.layerY(floorY, layer), z);
                    IBlockState previous = world.getBlockState(floorPos);
                    if (layer < floors) {
                        if (previous != activeTarget) {
                            world.setBlockState(floorPos, activeTarget, 1);
                            world.checkLight(floorPos);
                            changed = true;
                        }
                    } else if (rawTarget != null && previous == rawTarget) {
                        world.setBlockState(floorPos, Blocks.AIR.getDefaultState(), 1);
                        world.checkLight(floorPos);
                        changed = true;
                    }
                }
                for (int depth = 1; depth <= 2 && floorY - depth >= 0; depth++) {
                    BlockPos below = new BlockPos(x, floorY - depth, z);
                    if (world.getBlockState(below).getBlock() == Blocks.BEDROCK) {
                        world.setBlockState(below, Blocks.AIR.getDefaultState(), 1);
                        world.checkLight(below);
                        changed = true;
                    }
                }
            }
        }
        if (changed) {
            chunk.markDirty();
            sendChunkData(world, chunk, chunkX, chunkZ);
        }
        return changed;
    }

    private static void sendChunkData(WorldServer world, Chunk chunk, int chunkX, int chunkZ) {
        if (world.playerEntities.isEmpty()) {
            return;
        }
        PlayerChunkMapEntry entry = world.getPlayerChunkMap().getEntry(chunkX, chunkZ);
        if (entry != null) {
            entry.sendPacket(new SPacketChunkData(chunk, 65535));
        }
    }

    private void tick(PersonalDimensionData data, long worldTime) {
        collectFinishedScans(data);
        for (TaskState state : allTasks(data)) {
            FloorRepaintTask task = state.task;
            if (task.getRevision() != state.owner.floor.getRevision()
                    || task.getStatus() == FloorRepaintTask.Status.CANCELLED) {
                continue;
            }
            WorldServer world = DimensionManager.getWorld(state.owner.dimensionId);
            if (world != null && task.needsScan()) {
                scheduleScan(state, world);
            }
            if (world == null || task.getStatus() == FloorRepaintTask.Status.COMPLETE) {
                continue;
            }
            int budget = ServerConfig.current().personalDimension.repaintChunksPerTick;
            FloorPreset preset = presetFor(state.owner, task);
            int floorY = floorYFor(task);
            int floors = floorCountFor(state.owner, task);
            int clearFloors = clearFloorsFor(task);
            boolean changed = false;
            Long pending;
            while (budget > 0 && (pending = task.pollPendingChunk()) != null) {
                long key = pending;
                int x = FloorRepaintTask.chunkX(key);
                int z = FloorRepaintTask.chunkZ(key);
                if (!world.getChunkProvider().chunkExists(x, z)) {
                    task.addWaitingChunk(key);
                    changed = true;
                    continue;
                }
                repaintChunk(world, preset, floorY, floors, clearFloors, x, z);
                budget--;
                changed = true;
            }
            FloorRepaintTask.Status before = task.getStatus();
            task.updateWaitingStatus();
            if (changed || task.getStatus() != before) {
                state.save.run();
            }
        }
        if (worldTime % 20L == 0L) {
            for (TaskState state : allTasks(data)) {
                if (state.task.getStatus() != FloorRepaintTask.Status.COMPLETE
                        && state.task.getStatus() != FloorRepaintTask.Status.CANCELLED) {
                    PersonalDimensionManager.sendInfoToPlayersInDimension(state.owner.dimensionId);
                }
            }
        }
    }

    private void scheduleScan(TaskState state, WorldServer world) {
        FloorRepaintTask task = state.task;
        String key = task.getTaskId();
        if (scans.containsKey(key)) {
            return;
        }
        long token = task.nextScanToken();
        state.save.run();
        Path regionDirectory = world.getChunkSaveLocation().toPath().resolve("region");
        if (!task.regionsReady()) {
            CompletableFuture<List<Long>> future = CompletableFuture.supplyAsync(() -> {
                try {
                    return listRegions(regionDirectory);
                } catch (IOException exception) {
                    throw new RuntimeException(exception);
                }
            }, scanner);
            scans.put(key, new ScanRequest(state.owner.dimensionId, task.getTaskId(), token,
                    task.getRevision(), future, true));
            return;
        }
        if (!task.hasMoreRegions()) {
            task.updateWaitingStatus();
            return;
        }
        long region = task.currentRegionKey();
        int regionX = FloorRepaintTask.regionX(region);
        int regionZ = FloorRepaintTask.regionZ(region);
        int minX = task.scanMinChunkX();
        int maxX = task.scanMaxChunkX();
        int minZ = task.scanMinChunkZ();
        int maxZ = task.scanMaxChunkZ();
        CompletableFuture<List<Long>> future = CompletableFuture.supplyAsync(() -> {
            try {
                return FloorRegionScanner.scan(regionDirectory, regionX, regionZ, minX, maxX, minZ, maxZ);
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }, scanner);
        scans.put(key, new ScanRequest(state.owner.dimensionId, task.getTaskId(), token,
                task.getRevision(), future, false));
    }

    /** 后台只读 region 目录；结果按 region 坐标排序，保证重启后续作顺序确定。 */
    static List<Long> listRegions(Path regionDirectory) throws IOException {
        List<Long> regions = new ArrayList<>();
        if (!Files.isDirectory(regionDirectory)) {
            return regions;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(regionDirectory, "r.*.mca")) {
            for (Path file : stream) {
                String[] parts = file.getFileName().toString().split("\\.");
                if (parts.length != 4 || !"r".equals(parts[0]) || !"mca".equals(parts[3])) {
                    continue;
                }
                try {
                    regions.add(FloorRepaintTask.regionKey(Integer.parseInt(parts[1]),
                            Integer.parseInt(parts[2])));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        regions.sort(Comparator.comparingInt(FloorRepaintTask::regionX)
                .thenComparingInt(FloorRepaintTask::regionZ));
        return regions;
    }

    private void collectFinishedScans(PersonalDimensionData data) {
        Iterator<ScanRequest> iterator = scans.values().iterator();
        while (iterator.hasNext()) {
            ScanRequest request = iterator.next();
            if (!request.future.isDone()) {
                continue;
            }
            iterator.remove();
            TaskState state = findTask(data, request.dimensionId, request.taskId);
            if (state == null || state.task.getScanToken() != request.token
                    || state.task.getRevision() != request.revision
                    || state.task.getStatus() == FloorRepaintTask.Status.CANCELLED
                    || state.task.getStatus() == FloorRepaintTask.Status.COMPLETE) {
                continue;
            }
            List<Long> scanned;
            try {
                scanned = request.future.join();
            } catch (Exception exception) {
                AE2Enhanced.LOGGER.warn("[AE2E] Floor region scan failed for dimension {} revision {}; region will be retried",
                        request.dimensionId, request.revision, exception);
                continue;
            }
            WorldServer world = DimensionManager.getWorld(request.dimensionId);
            if (request.discovery) {
                state.task.setRegions(scanned);
                if (world != null) {
                    for (Chunk chunk : world.getChunkProvider().getLoadedChunks()) {
                        state.task.addLoadedChunk(FloorRepaintTask.chunkKey(chunk.x, chunk.z));
                    }
                }
            } else {
                for (long chunkKey : scanned) {
                    int x = FloorRepaintTask.chunkX(chunkKey);
                    int z = FloorRepaintTask.chunkZ(chunkKey);
                    state.task.addScannedChunk(chunkKey,
                            world != null && world.getChunkProvider().chunkExists(x, z));
                }
                state.task.advanceRegion();
            }
            state.task.updateWaitingStatus();
            state.save.run();
        }
    }

    @Override
    public void close() {
        for (ScanRequest request : scans.values()) {
            request.future.cancel(true);
        }
        scans.clear();
        repaintCooldown.clear();
        presetCache.clear();
        scanner.shutdownNow();
    }

    private static final class TaskState {
        private final DimensionOwner owner;
        private final FloorRepaintTask task;
        private final Runnable save;

        private TaskState(DimensionOwner owner, FloorRepaintTask task, Runnable save) {
            this.owner = owner;
            this.task = task;
            this.save = save;
        }
    }

    private static final class PresetCache {
        private final String taskId;
        private final long revision;
        private final int floorCount;
        private final boolean roadEnabled;
        private final int roadChunks;
        private final FloorPreset preset;

        private PresetCache(String taskId, long revision, int floorCount, boolean roadEnabled,
                int roadChunks, FloorPreset preset) {
            this.taskId = taskId;
            this.revision = revision;
            this.floorCount = floorCount;
            this.roadEnabled = roadEnabled;
            this.roadChunks = roadChunks;
            this.preset = preset;
        }
    }

    private static final class ScanRequest {
        private final int dimensionId;
        private final String taskId;
        private final long token;
        private final long revision;
        private final CompletableFuture<List<Long>> future;
        private final boolean discovery;

        private ScanRequest(int dimensionId, String taskId, long token, long revision,
                CompletableFuture<List<Long>> future, boolean discovery) {
            this.dimensionId = dimensionId;
            this.taskId = taskId;
            this.token = token;
            this.revision = revision;
            this.future = future;
            this.discovery = discovery;
        }
    }
}
