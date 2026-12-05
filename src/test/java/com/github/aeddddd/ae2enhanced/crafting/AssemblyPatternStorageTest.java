package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraft.world.storage.ISaveHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AssemblyPatternStorageTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static IAEItemStack ae(ItemStack stack) {
        IAEItemStack result = AEItemStack.fromItemStack(stack);
        assertThat(result).isNotNull();
        return result;
    }

    private static AssemblyPatternRecord record(int outputCount) {
        ICraftingPatternDetails details = mock(ICraftingPatternDetails.class);
        IAEItemStack input = ae(new ItemStack(Items.REDSTONE, 2));
        IAEItemStack output = ae(new ItemStack(Items.DIAMOND, outputCount));
        when(details.getInputs()).thenReturn(new IAEItemStack[]{input});
        when(details.getOutputs()).thenReturn(new IAEItemStack[]{output});
        when(details.getCondensedInputs()).thenReturn(new IAEItemStack[]{input});
        when(details.getCondensedOutputs()).thenReturn(new IAEItemStack[]{output});
        when(details.isCraftable()).thenReturn(true);
        when(details.canSubstitute()).thenReturn(false);
        return AssemblyPatternRecord.create(new ItemStack(Items.PAPER), details, true, false);
    }

    private static World world(File directory) {
        World world = mock(World.class);
        ISaveHandler handler = mock(ISaveHandler.class);
        when(world.getSaveHandler()).thenReturn(handler);
        when(handler.getWorldDirectory()).thenReturn(directory);
        return world;
    }

    @Test
    void walReplaysAddAndRemoveAfterBase() throws Exception {
        File directory = Files.createTempDirectory("assembly-pattern-wal-test").toFile();
        World world = world(directory);
        UUID id = UUID.randomUUID();

        AssemblyPatternIndex index = new AssemblyPatternIndex(4);
        index.add(0, record(1));
        assertThat(AssemblyPatternStorageFile.save(world, id, index)).isTrue();

        AssemblyPatternStorageFile.appendAdd(world, id, 1, record(2));
        AssemblyPatternStorageFile.appendRemove(world, id, 0);

        AssemblyPatternIndex loaded = AssemblyPatternStorageFile.load(world, id);
        assertThat(loaded).isNotNull();
        assertThat(loaded.occupied()).isEqualTo(1);
        assertThat(loaded.patternAt(0).isEmpty()).isTrue();
        assertThat(loaded.patternAt(1).getItem()).isEqualTo(Items.PAPER);
    }

    @Test
    void corruptBaseIsQuarantinedAndWalStillReplays() throws Exception {
        File directory = Files.createTempDirectory("assembly-pattern-corrupt-test").toFile();
        World world = world(directory);
        UUID id = UUID.randomUUID();

        AssemblyPatternIndex index = new AssemblyPatternIndex(4);
        index.add(0, record(1));
        assertThat(AssemblyPatternStorageFile.save(world, id, index)).isTrue();
        AssemblyPatternStorageFile.appendAdd(world, id, 1, record(2));

        File base = AssemblyPatternStorageFile.fileFor(world, id);
        Files.write(base.toPath(), new byte[] { 0, 1, 2, 3 });

        AssemblyPatternIndex loaded = AssemblyPatternStorageFile.load(world, id);
        assertThat(loaded).isNotNull();
        assertThat(loaded.recordAt(1)).isNotNull();
        assertThat(new File(base.getAbsolutePath()).isFile()).isFalse();
        assertThat(base.getParentFile().listFiles((dir, name) ->
                name.startsWith(base.getName() + ".corrupt-"))).isNotEmpty();
    }

    @Test
    void crcDamageMakesStoreReadOnlyAndPreservesWal() throws Exception {
        File directory = Files.createTempDirectory("assembly-pattern-crc-test").toFile();
        World world = world(directory);
        UUID id = UUID.randomUUID();
        AssemblyPatternStorageFile.appendAdd(world, id, 0, record(1));
        File wal = AssemblyPatternStorageFile.walFor(world, id);
        try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(wal, "rw")) {
            file.seek(file.length() - 1L);
            int last = file.readByte();
            file.seek(file.length() - 1L);
            file.writeByte(last ^ 0x5A);
        }

        assertThat(AssemblyPatternStorageFile.load(world, id)).isNotNull();
        assertThat(AssemblyPatternStorageFile.isReadOnly(id)).isTrue();
        assertThat(wal).isFile();
        assertThat(AssemblyPatternStorageFile.save(world, id, new AssemblyPatternIndex(1))).isFalse();
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        AssemblyPatternStorageFile.appendAdd(world, id, 1, record(2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("read-only");
    }

    @Test
    void incompleteWalTailIsTruncatedWithoutEnteringReadOnly() throws Exception {
        File directory = Files.createTempDirectory("assembly-pattern-tail-test").toFile();
        World world = world(directory);
        UUID id = UUID.randomUUID();
        AssemblyPatternStorageFile.appendAdd(world, id, 0, record(1));
        File wal = AssemblyPatternStorageFile.walFor(world, id);
        long firstFrame = wal.length();
        AssemblyPatternStorageFile.appendAdd(world, id, 1, record(2));
        try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(wal, "rw")) {
            file.setLength(file.length() - 2L);
        }

        AssemblyPatternIndex loaded = AssemblyPatternStorageFile.load(world, id);
        assertThat(loaded.recordAt(0)).isNotNull();
        assertThat(loaded.recordAt(1)).isNull();
        assertThat(wal.length()).isEqualTo(firstFrame);
        assertThat(AssemblyPatternStorageFile.isReadOnly(id)).isFalse();
    }

    @Test
    void thresholdCheckpointWritesBaseAndTruncatesWal() throws Exception {
        File directory = Files.createTempDirectory("assembly-pattern-checkpoint-test").toFile();
        World world = world(directory);
        UUID id = UUID.randomUUID();
        int old = com.github.aeddddd.ae2enhanced.config.AE2EnhancedConfig.server.storage.walCheckpointThresholdBytes;
        com.github.aeddddd.ae2enhanced.config.AE2EnhancedConfig.server.storage.walCheckpointThresholdBytes = 1;
        try {
            AssemblyPatternIndex index = new AssemblyPatternIndex(2);
            index.add(0, record(1));
            AssemblyPatternStorageFile.appendAdd(world, id, 0, index.recordAt(0), index);

            assertThat(AssemblyPatternStorageFile.fileFor(world, id)).isFile();
            assertThat(AssemblyPatternStorageFile.walFor(world, id)).doesNotExist();
            assertThat(AssemblyPatternStorageFile.load(world, id).recordAt(0)).isNotNull();
        } finally {
            com.github.aeddddd.ae2enhanced.config.AE2EnhancedConfig.server.storage.walCheckpointThresholdBytes = old;
        }
    }

    @Test
    void snapshotRoundTripKeepsSlotsAndLazyRecords() throws Exception {
        File directory = Files.createTempDirectory("assembly-pattern-test").toFile();
        World world = world(directory);
        UUID id = UUID.randomUUID();

        AssemblyPatternIndex index = new AssemblyPatternIndex(4);
        index.add(0, record(1));
        index.add(2, record(2));

        assertThat(AssemblyPatternStorageFile.save(world, id, index)).isTrue();

        AssemblyPatternIndex loaded = AssemblyPatternStorageFile.load(world, id);
        assertThat(loaded).isNotNull();
        assertThat(loaded.capacity()).isEqualTo(4);
        assertThat(loaded.occupied()).isEqualTo(2);
        assertThat(loaded.uniqueRecords()).hasSize(2);
        assertThat(loaded.patternAt(0).getItem()).isEqualTo(Items.PAPER);
        assertThat(loaded.recordAt(0)).isNotNull();
        assertThat(loaded.recordAt(0).inputs()).hasSize(1);
    }
}
