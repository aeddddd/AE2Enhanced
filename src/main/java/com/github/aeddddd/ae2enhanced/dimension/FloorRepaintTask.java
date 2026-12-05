package com.github.aeddddd.ae2enhanced.dimension;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** 可恢复的地板重铺游标；只保存中性数据，不保存 World 或 Chunk 引用。 */
public final class FloorRepaintTask {
    private final Set<Long> pendingChunks = new LinkedHashSet<>();
    private final Set<Long> waitingChunks = new LinkedHashSet<>();
    private final List<Long> regions = new ArrayList<>();
    private String taskId = UUID.randomUUID().toString();
    private long revision;
    private Status status = Status.SCANNING;
    private int centerChunkX;
    private int centerChunkZ;
    private int radiusChunks;
    private int nextRegionX;
    private int nextRegionZ;
    private long scanToken;
    private int regionIndex;
    private boolean fullDimension;
    private boolean regionsReady;
    private boolean snapshot;
    private int floorY;
    private int floorCount;
    private int clearFloors;
    private boolean roadEnabled;
    private int roadChunks;

    public static FloorRepaintTask create(long revision, int floorY, int floorCount, int clearFloors,
            boolean roadEnabled, int roadChunks) {
        FloorRepaintTask task = new FloorRepaintTask();
        task.revision = revision;
        task.floorY = floorY;
        task.floorCount = Math.max(1, floorCount);
        task.clearFloors = Math.max(task.floorCount, clearFloors);
        task.roadEnabled = roadEnabled;
        task.roadChunks = roadChunks;
        task.snapshot = true;
        task.fullDimension = true;
        return task;
    }

    public static FloorRepaintTask read(NBTTagCompound tag) {
        FloorRepaintTask task = new FloorRepaintTask();
        if (tag.hasKey("taskId", 8)) {
            task.taskId = tag.getString("taskId");
        }
        task.revision = tag.getLong("revision");
        try {
            task.status = Status.valueOf(tag.getString("status").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            task.status = Status.CANCELLED;
        }
        task.centerChunkX = tag.getInteger("centerChunkX");
        task.centerChunkZ = tag.getInteger("centerChunkZ");
        task.radiusChunks = Math.max(0, tag.getInteger("radiusChunks"));
        task.nextRegionX = tag.getInteger("nextRegionX");
        task.nextRegionZ = tag.getInteger("nextRegionZ");
        task.scanToken = tag.getLong("scanToken");
        task.regionIndex = Math.max(0, tag.getInteger("regionIndex"));
        task.fullDimension = tag.getBoolean("fullDimension");
        if (tag.hasKey("floorY", 3)) {
            task.snapshot = true;
            task.floorY = tag.getInteger("floorY");
            task.floorCount = Math.max(1, tag.getInteger("floorCount"));
            task.clearFloors = Math.max(task.floorCount, tag.getInteger("clearFloors"));
            task.roadEnabled = !tag.hasKey("roadEnabled") || tag.getBoolean("roadEnabled");
            task.roadChunks = tag.hasKey("roadChunks", 3) ? tag.getInteger("roadChunks")
                    : PersonalDimFloorLayout.DEFAULT_ROAD_CHUNKS;
        }
        NBTTagList pending = tag.getTagList("pending", 10);
        for (int i = 0; i < pending.tagCount(); i++) {
            task.pendingChunks.add(pending.getCompoundTagAt(i).getLong("chunk"));
        }
        NBTTagList waiting = tag.getTagList("waiting", 10);
        for (int i = 0; i < waiting.tagCount(); i++) {
            task.waitingChunks.add(waiting.getCompoundTagAt(i).getLong("chunk"));
        }
        if (task.fullDimension) {
            if (tag.getBoolean("regionsReady")) {
                NBTTagList regionList = tag.getTagList("regions", 10);
                for (int i = 0; i < regionList.tagCount(); i++) {
                    NBTTagCompound region = regionList.getCompoundTagAt(i);
                    task.regions.add(regionKey(region.getInteger("x"), region.getInteger("z")));
                }
                task.regionsReady = true;
                task.regionIndex = Math.min(task.regionIndex, task.regions.size());
            }
        } else {
            task.readLegacyRegions(tag);
        }
        return task;
    }

    private void readLegacyRegions(NBTTagCompound tag) {
        int minX = floorRegion(centerChunkX - radiusChunks);
        int maxX = floorRegion(centerChunkX + radiusChunks);
        int minZ = floorRegion(centerChunkZ - radiusChunks);
        int maxZ = floorRegion(centerChunkZ + radiusChunks);
        for (int regionZ = minZ; regionZ <= maxZ; regionZ++) {
            for (int regionX = minX; regionX <= maxX; regionX++) {
                regions.add(regionKey(regionX, regionZ));
            }
        }
        regionsReady = true;
        if (!tag.hasKey("nextRegionX", 3) || !tag.hasKey("nextRegionZ", 3)) {
            regionIndex = 0;
            return;
        }
        if (nextRegionZ > maxZ || nextRegionZ < minZ || nextRegionX > maxX || nextRegionX < minX) {
            regionIndex = regions.size();
            return;
        }
        regionIndex = (nextRegionZ - minZ) * (maxX - minX + 1) + (nextRegionX - minX);
        regionIndex = Math.min(regionIndex, regions.size());
    }

    public static long chunkKey(int x, int z) {
        return ((long) x << 32) | z & 0xffffffffL;
    }

    public static int chunkX(long key) {
        return (int) (key >> 32);
    }

    public static int chunkZ(long key) {
        return (int) key;
    }

    public static long regionKey(int x, int z) {
        return ((long) x << 32) | z & 0xffffffffL;
    }

    public static int regionX(long key) {
        return (int) (key >> 32);
    }

    public static int regionZ(long key) {
        return (int) key;
    }

    private static int floorRegion(int chunk) {
        return Math.floorDiv(chunk, 32);
    }

    public String getTaskId() {
        return taskId;
    }

    public long getRevision() {
        return revision;
    }

    public Status getStatus() {
        return status;
    }

    public long getScanToken() {
        return scanToken;
    }

    public long nextScanToken() {
        return ++scanToken;
    }

    public boolean hasLayoutSnapshot() {
        return snapshot;
    }

    public int getFloorY() {
        return floorY;
    }

    public int getFloorCount() {
        return floorCount;
    }

    public int getClearFloors() {
        return clearFloors;
    }

    public boolean isRoadEnabled() {
        return roadEnabled;
    }

    public int getRoadChunks() {
        return roadChunks;
    }

    public boolean matchesLayout(int floorY, int floorCount, int clearFloors, boolean roadEnabled,
            int roadChunks) {
        return snapshot && this.floorY == floorY && this.floorCount == floorCount
                && this.clearFloors == clearFloors && this.roadEnabled == roadEnabled
                && this.roadChunks == roadChunks;
    }

    public int scanMinChunkX() {
        return fullDimension ? Integer.MIN_VALUE : centerChunkX - radiusChunks;
    }

    public int scanMaxChunkX() {
        return fullDimension ? Integer.MAX_VALUE : centerChunkX + radiusChunks;
    }

    public int scanMinChunkZ() {
        return fullDimension ? Integer.MIN_VALUE : centerChunkZ - radiusChunks;
    }

    public int scanMaxChunkZ() {
        return fullDimension ? Integer.MAX_VALUE : centerChunkZ + radiusChunks;
    }

    public void setRegions(Collection<Long> discovered) {
        regions.clear();
        Set<Long> unique = new LinkedHashSet<>(discovered);
        regions.addAll(unique);
        regionIndex = 0;
        regionsReady = true;
        syncLegacyCursor();
    }

    public boolean regionsReady() {
        return regionsReady;
    }

    public boolean hasMoreRegions() {
        return regionIndex < regions.size();
    }

    public long currentRegionKey() {
        return regionIndex < regions.size() ? regions.get(regionIndex) : 0L;
    }

    public boolean needsScan() {
        return status != Status.CANCELLED && status != Status.COMPLETE
                && (!regionsReady || hasMoreRegions());
    }

    public void advanceRegion() {
        if (regionIndex < regions.size()) {
            regionIndex++;
        }
        syncLegacyCursor();
    }

    private void syncLegacyCursor() {
        if (regionIndex < regions.size()) {
            long region = regions.get(regionIndex);
            nextRegionX = regionX(region);
            nextRegionZ = regionZ(region);
        }
    }

    public int outstandingChunkCount() {
        return pendingChunks.size() + waitingChunks.size();
    }

    public boolean containsChunk(int chunkX, int chunkZ) {
        long key = chunkKey(chunkX, chunkZ);
        return pendingChunks.contains(key) || waitingChunks.contains(key);
    }

    public void addLoadedChunk(long key) {
        waitingChunks.remove(key);
        pendingChunks.add(key);
    }

    public void addWaitingChunk(long key) {
        pendingChunks.remove(key);
        waitingChunks.add(key);
    }

    public void addScannedChunk(long key, boolean loaded) {
        if (loaded) {
            addLoadedChunk(key);
        } else {
            addWaitingChunk(key);
        }
    }

    /** 主线程按预算取出下一个已加载待处理区块；队列为空时返回 {@code null}。 */
    public Long pollPendingChunk() {
        Iterator<Long> iterator = pendingChunks.iterator();
        if (!iterator.hasNext()) {
            return null;
        }
        Long key = iterator.next();
        iterator.remove();
        return key;
    }

    public void updateWaitingStatus() {
        if (status == Status.CANCELLED) {
            return;
        }
        if (!regionsReady || hasMoreRegions()) {
            status = Status.SCANNING;
            return;
        }
        if (!pendingChunks.isEmpty()) {
            status = Status.RUNNING;
        } else if (!waitingChunks.isEmpty()) {
            status = Status.WAITING_FOR_LOAD;
        } else {
            status = Status.COMPLETE;
        }
    }

    public void cancel() {
        status = Status.CANCELLED;
        pendingChunks.clear();
        waitingChunks.clear();
        scanToken++;
    }

    public NBTTagCompound writeToNBT() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("taskId", taskId);
        tag.setLong("revision", revision);
        tag.setString("status", status.name());
        tag.setInteger("centerChunkX", centerChunkX);
        tag.setInteger("centerChunkZ", centerChunkZ);
        tag.setInteger("radiusChunks", radiusChunks);
        tag.setInteger("nextRegionX", nextRegionX);
        tag.setInteger("nextRegionZ", nextRegionZ);
        tag.setLong("scanToken", scanToken);
        tag.setBoolean("fullDimension", fullDimension);
        tag.setBoolean("regionsReady", regionsReady);
        tag.setInteger("regionIndex", regionIndex);
        NBTTagList regionList = new NBTTagList();
        for (long region : regions) {
            NBTTagCompound entry = new NBTTagCompound();
            entry.setInteger("x", regionX(region));
            entry.setInteger("z", regionZ(region));
            regionList.appendTag(entry);
        }
        tag.setTag("regions", regionList);
        if (snapshot) {
            tag.setInteger("floorY", floorY);
            tag.setInteger("floorCount", floorCount);
            tag.setInteger("clearFloors", clearFloors);
            tag.setBoolean("roadEnabled", roadEnabled);
            tag.setInteger("roadChunks", roadChunks);
        }
        tag.setTag("pending", writeChunks(pendingChunks));
        tag.setTag("waiting", writeChunks(waitingChunks));
        return tag;
    }

    private static NBTTagList writeChunks(Set<Long> chunks) {
        NBTTagList list = new NBTTagList();
        for (long chunk : chunks) {
            NBTTagCompound entry = new NBTTagCompound();
            entry.setLong("chunk", chunk);
            list.appendTag(entry);
        }
        return list;
    }

    public enum Status {
        SCANNING,
        RUNNING,
        WAITING_FOR_LOAD,
        COMPLETE,
        CANCELLED
    }
}
