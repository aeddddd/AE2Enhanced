package com.github.aeddddd.ae2enhanced.tile;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.items.misc.ItemEncodedPattern;
import appeng.me.helpers.AENetworkProxy;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.crafting.AssemblyPatternStorageFile;
import com.github.aeddddd.ae2enhanced.item.ItemUpgradeCard;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.storage.ISaveHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 拆除按索引而不是 54 格窗口掉落样板，并保留样板存储目录. */
class AssemblyIndexExposureTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @TempDir
    Path worldDir;

    @Test
    void disassembleKeepsPatternsInTheWholeIndexWithoutSpilling() {
        Fixture fixture = new Fixture(worldDir);

        fixture.tile.disassemble();

        assertThat(fixture.patternMarkers()).isEmpty();
        assertThat(fixture.tile.getPatternCount()).isEqualTo(2);
        assertThat(fixture.tile.getPatternSlotStack(0).isEmpty()).isFalse();
        assertThat(fixture.tile.getPatternSlotStack(600).isEmpty()).isFalse();
        assertThat(fixture.tile.isFormed()).isFalse();
    }

    @Test
    void disassembleKeepsThePatternStorageDirectory() throws Exception {
        Fixture fixture = new Fixture(worldDir);
        File directory = AssemblyPatternStorageFile.storageDirectory(fixture.world);
        File sentinel = new File(directory, "keep-me.txt");
        Files.write(sentinel.toPath(), new byte[] { 1 });
        assertThat(directory).isDirectory();
        assertThat(sentinel).isFile();

        fixture.tile.disassemble();

        assertThat(directory).isDirectory();
        assertThat(sentinel).isFile();
        // 样板移除会写 WAL；WAL 存在同时证明拆除确实走了控制器自己的存储目录。
        assertThat(AssemblyPatternStorageFile.fileFor(fixture.world, fixture.storeId)).isFile();
    }

    private static void setProvider(World world) {
        try {
            Field field = World.class.getDeclaredField("provider");
            field.setAccessible(true);
            Field modifiers = Field.class.getDeclaredField("modifiers");
            modifiers.setAccessible(true);
            modifiers.setInt(field, field.getModifiers() & ~Modifier.FINAL);
            field.set(world, mock(net.minecraft.world.WorldProvider.class));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static ICraftingPatternDetails details() {
        return new ReusePatternBuilder(AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT))).build();
    }

    private static final class Fixture {
        final UUID storeId = UUID.randomUUID();
        final World world = mock(World.class);
        final TileAssemblyController tile = new TileAssemblyController();
        final List<ItemStack> drops = new ArrayList<>();

        Fixture(Path worldDir) {
            setProvider(world);
            when(world.provider.getDimension()).thenReturn(0);
            ISaveHandler saveHandler = mock(ISaveHandler.class);
            when(saveHandler.getWorldDirectory()).thenReturn(worldDir.toFile());
            when(world.getSaveHandler()).thenReturn(saveHandler);
            when(world.getBlockState(any())).thenReturn(Blocks.STONE.getDefaultState());
            tile.setWorld(world);
            tile.setPos(new BlockPos(1, 2, 3));
            tile.proxy = mock(AENetworkProxy.class);
            when(world.spawnEntity(any())).thenAnswer(invocation -> {
                EntityItem entity = invocation.getArgument(0);
                drops.add(entity.getItem().copy());
                return true;
            });

            tile.getItemHandler().setStackInSlot(ItemUpgradeCard.META_CAPACITY,
                    new ItemStack(new ItemUpgradeCard(), 3, ItemUpgradeCard.META_CAPACITY));
            addPattern(0, "index-0");
            addPattern(600, "index-600");
            setStoreId();
        }

        private void addPattern(int index, String marker) {
            ItemStack stack = new ItemStack(new ItemEncodedPattern());
            stack.setTagInfo("crafting", new NBTTagByte((byte) 1));
            stack.setTagInfo("marker", new NBTTagString(marker));
            assertThat(tile.addPatternRecordForTest(index, stack, details())).isTrue();
        }

        private void setStoreId() {
            try {
                Field field = TileAssemblyController.class.getDeclaredField("patternStoreId");
                field.setAccessible(true);
                field.set(tile, storeId);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }

        List<String> patternMarkers() {
            return drops.stream()
                    .filter(stack -> stack.getItem() instanceof ItemEncodedPattern)
                    .map(stack -> stack.getTagCompound() == null
                            ? ""
                            : stack.getTagCompound().getString("marker"))
                    .collect(Collectors.toList());
        }
    }
}
