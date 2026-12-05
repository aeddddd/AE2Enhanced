package com.github.aeddddd.ae2enhanced.tile;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.items.misc.ItemEncodedPattern;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 可见样板行数：至少一屏，覆盖最高占用行，删除后按 revision 重新计算. */
class AssemblyVisibleRowsTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static TileAssemblyController serverTile() {
        World world = mock(World.class);
        when(world.getBlockState(any())).thenReturn(Blocks.STONE.getDefaultState());
        TileAssemblyController tile = new TileAssemblyController();
        tile.setWorld(world);
        tile.setPos(new BlockPos(0, 0, 0));
        return tile;
    }

    private static ItemStack pattern() {
        ItemStack stack = new ItemStack(new ItemEncodedPattern());
        stack.setTagInfo("crafting", new NBTTagByte((byte) 1));
        return stack;
    }

    private static ICraftingPatternDetails details() {
        return new ReusePatternBuilder(AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT))).build();
    }

    private static void put(TileAssemblyController tile, int index) {
        assertThat(tile.addPatternRecordForTest(index, pattern(), details())).isTrue();
    }

    @Test
    void emptyLibraryShowsOneScreen() {
        assertThat(serverTile().getUnlockedPatternRows()).isEqualTo(6);
    }

    @Test
    void patternsInsideTheFirstScreenKeepSixRows() {
        TileAssemblyController tile = serverTile();
        put(tile, 0);
        put(tile, 27); // 第 3 行（0-based）

        assertThat(tile.getUnlockedPatternRows()).isEqualTo(6);
    }

    @Test
    void highestOccupiedRowDeterminesVisibleRows() {
        TileAssemblyController tile = serverTile();
        put(tile, 0);
        put(tile, 200); // 200 / 9 = 22，可见行覆盖到第 23 行

        assertThat(tile.getUnlockedPatternRows()).isEqualTo(23);
    }

    @Test
    void removingTheHighestPatternFallsBackToSixRows() {
        TileAssemblyController tile = serverTile();
        put(tile, 200);
        assertThat(tile.getUnlockedPatternRows()).isEqualTo(23);

        assertThat(tile.setPatternSlotStack(200, ItemStack.EMPTY)).isTrue();

        assertThat(tile.getUnlockedPatternRows()).isEqualTo(6);
    }
}
