package com.github.aeddddd.ae2enhanced.dimension;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import com.github.aeddddd.ae2enhanced.util.ServerTickCounter;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FloorRepaintTaskTest {
    @TempDir
    Path temporaryDirectory;

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void legacyTaskWithoutFullDimensionKeepsRectangleCursorAndPendingChunks() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("taskId", "legacy-task");
        tag.setLong("revision", 4L);
        tag.setString("status", "WAITING_FOR_LOAD");
        tag.setInteger("centerChunkX", 0);
        tag.setInteger("centerChunkZ", 0);
        tag.setInteger("radiusChunks", 32);
        tag.setInteger("nextRegionX", 1);
        tag.setInteger("nextRegionZ", 1);
        tag.setLong("scanToken", 2L);
        NBTTagList pending = new NBTTagList();
        NBTTagCompound chunk = new NBTTagCompound();
        chunk.setLong("chunk", FloorRepaintTask.chunkKey(0, 0));
        pending.appendTag(chunk);
        tag.setTag("pending", pending);

        FloorRepaintTask task = FloorRepaintTask.read(tag);

        assertThat(task.getTaskId()).isEqualTo("legacy-task");
        assertThat(task.getRevision()).isEqualTo(4L);
        assertThat(task.getStatus()).isEqualTo(FloorRepaintTask.Status.WAITING_FOR_LOAD);
        assertThat(task.getScanToken()).isEqualTo(2L);
        assertThat(task.hasLayoutSnapshot()).isFalse();
        assertThat(task.regionsReady()).isTrue();
        assertThat(task.hasMoreRegions()).isTrue();
        assertThat(task.currentRegionKey()).isEqualTo(FloorRepaintTask.regionKey(1, 1));
        assertThat(task.containsChunk(0, 0)).isTrue();
    }

    @Test
    void fullTaskKeepsDistantRegionsAndSnapshotAcrossRoundTrip() {
        FloorRepaintTask task = FloorRepaintTask.create(9L, 64, 3, 10, false, 7);
        task.setRegions(Arrays.asList(FloorRepaintTask.regionKey(-2, 3),
                FloorRepaintTask.regionKey(62, 62), FloorRepaintTask.regionKey(0, 0)));
        task.advanceRegion();

        FloorRepaintTask loaded = FloorRepaintTask.read(task.writeToNBT());

        assertThat(loaded.hasLayoutSnapshot()).isTrue();
        assertThat(loaded.getFloorY()).isEqualTo(64);
        assertThat(loaded.getFloorCount()).isEqualTo(3);
        assertThat(loaded.getClearFloors()).isEqualTo(10);
        assertThat(loaded.isRoadEnabled()).isFalse();
        assertThat(loaded.getRoadChunks()).isEqualTo(7);
        assertThat(loaded.currentRegionKey()).isEqualTo(FloorRepaintTask.regionKey(62, 62));
        assertThat(loaded.hasMoreRegions()).isTrue();
        loaded.advanceRegion();
        assertThat(loaded.currentRegionKey()).isEqualTo(FloorRepaintTask.regionKey(0, 0));
    }

    @Test
    void unloadedChunksWaitUntilLoadedAndStayPersisted() {
        FloorRepaintTask task = FloorRepaintTask.create(2L, 64, 1, 12, true, 5);
        task.setRegions(java.util.Collections.emptyList());
        long distant = FloorRepaintTask.chunkKey(2000, 2000);
        task.addScannedChunk(distant, false);
        task.updateWaitingStatus();

        assertThat(task.getStatus()).isEqualTo(FloorRepaintTask.Status.WAITING_FOR_LOAD);
        assertThat(task.outstandingChunkCount()).isEqualTo(1);
        FloorRepaintTask loaded = FloorRepaintTask.read(task.writeToNBT());
        assertThat(loaded.containsChunk(2000, 2000)).isTrue();

        loaded.addLoadedChunk(distant);
        loaded.updateWaitingStatus();
        assertThat(loaded.getStatus()).isEqualTo(FloorRepaintTask.Status.RUNNING);
        assertThat(loaded.pollPendingChunk()).isEqualTo(distant);
        loaded.addWaitingChunk(distant);
        assertThat(loaded.containsChunk(2000, 2000)).isTrue();
        assertThat(loaded.outstandingChunkCount()).isEqualTo(1);
        loaded.addLoadedChunk(distant);
        assertThat(loaded.pollPendingChunk()).isEqualTo(distant);
        loaded.updateWaitingStatus();
        assertThat(loaded.getStatus()).isEqualTo(FloorRepaintTask.Status.COMPLETE);

        FloorRepaintTask duplicate = FloorRepaintTask.create(2L, 64, 1, 12, true, 5);
        duplicate.setRegions(java.util.Collections.emptyList());
        duplicate.addLoadedChunk(distant);
        duplicate.addScannedChunk(distant, false);
        assertThat(duplicate.outstandingChunkCount()).isEqualTo(1);
        assertThat(duplicate.pollPendingChunk()).isNull();
    }

    @Test
    void layoutSnapshotMatchesOnlyIdenticalRepaintRequests() {
        FloorRepaintTask task = FloorRepaintTask.create(5L, 64, 2, 12, true, 5);

        assertThat(task.matchesLayout(64, 2, 12, true, 5)).isTrue();
        assertThat(task.matchesLayout(64, 3, 12, true, 5)).isFalse();
        assertThat(task.matchesLayout(64, 2, 12, false, 5)).isFalse();

        FloorRepaintTask legacy = new FloorRepaintTask();
        assertThat(legacy.matchesLayout(64, 2, 12, true, 5)).isFalse();
    }

    @Test
    void regionDirectoryListingIncludesDistantAndSkipsInvalidNames() throws Exception {
        Files.write(temporaryDirectory.resolve("r.62.62.mca"), new byte[4096]);
        Files.write(temporaryDirectory.resolve("r.-1.2.mca"), new byte[4096]);
        Files.write(temporaryDirectory.resolve("r.bad.2.mca"), new byte[4096]);
        Files.write(temporaryDirectory.resolve("notes.txt"), new byte[4]);

        List<Long> regions = FloorRepaintManager.listRegions(temporaryDirectory);

        assertThat(regions).containsExactly(FloorRepaintTask.regionKey(-1, 2),
                FloorRepaintTask.regionKey(62, 62));
    }

    @Test
    void activeFloorNullTargetBecomesAirAndOtherStatesArePreserved() {
        assertThat(FloorRepaintManager.activeFloorState(null)).isEqualTo(Blocks.AIR.getDefaultState());
        assertThat(FloorRepaintManager.activeFloorState(Blocks.STONE.getDefaultState()))
                .isSameAs(Blocks.STONE.getDefaultState());
    }

    @Test
    void repaintCooldownBlocksRepeatedSubmissionsForTwentySeconds() {
        assertThat(FloorRepaintManager.isRepaintCoolingDown(100L, 499L)).isTrue();
        assertThat(FloorRepaintManager.isRepaintCoolingDown(100L, 500L)).isFalse();
        assertThat(FloorRepaintManager.isRepaintCoolingDown(100L, 50L)).isFalse();
        assertThat(FloorRepaintManager.isRepaintCoolingDown(ServerTickCounter.NEVER, 500L)).isFalse();
    }
}
