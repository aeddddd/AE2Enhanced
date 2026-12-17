package com.github.aeddddd.ae2enhanced.tile;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.items.misc.ItemEncodedPattern;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.item.ItemUpgradeCard;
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

/** 扩容卡张数到样板容量/行数/可收缩性的曲线. */
class AssemblyCapacityCurveTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static void setCards(TileAssemblyController tile, int count) {
        ItemStack cards = count <= 0
                ? ItemStack.EMPTY
                : new ItemStack(new ItemUpgradeCard(), count, ItemUpgradeCard.META_CAPACITY);
        tile.getItemHandler().setStackInSlot(ItemUpgradeCard.META_CAPACITY, cards);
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

    @Test
    void capacityGrowsBy256PerCardUntilTenCardsBecomeInfinite() {
        TileAssemblyController tile = new TileAssemblyController();

        for (int cards = 0; cards <= 10; cards++) {
            setCards(tile, cards);
            int expected = cards >= 10
                    ? TileAssemblyController.PATTERN_SLOTS_INFINITE
                    : TileAssemblyController.PATTERN_SLOTS_BASE
                            + cards * TileAssemblyController.PATTERN_SLOTS_PER_CAPACITY_CARD;

            assertThat(tile.getPatternSlotCount()).as("capacity with %d cards", cards).isEqualTo(expected);
            assertThat(tile.isPatternCapacityInfinite()).as("infinite with %d cards", cards)
                    .isEqualTo(cards >= 10);
        }

        setCards(tile, 10);
        assertThat(tile.getPatternSlotCount()).isEqualTo(100_000);
    }

    @Test
    void rowsIncludeTheLastPartialWindowRow() {
        TileAssemblyController tile = new TileAssemblyController();
        setCards(tile, 0);
        assertThat(tile.getPatternRowCount()).isEqualTo(57); // 510 槽，最后一行 6 槽
        setCards(tile, 10);
        assertThat(tile.getPatternRowCount()).isEqualTo(11_112); // 100000 槽，最后一行 1 槽
    }

    @Test
    void shrinkingIsRejectedWhileOccupiedSlotsWouldLeaveTheCapacity() {
        TileAssemblyController tile = serverTile();
        setCards(tile, 10);
        assertThat(tile.addPatternRecordForTest(90_000, pattern(), details())).isTrue();

        assertThat(tile.canReduceCapacity(9)).isFalse();
        assertThat(tile.canReduceCapacity(10)).isTrue();
    }

    @Test
    void capacityCardStackCannotBeDroppedWhileHighSlotsOccupied() {
        TileAssemblyController tile = serverTile();
        setCards(tile, 10);
        assertThat(tile.addPatternRecordForTest(90_000, pattern(), details())).isTrue();

        // 外部直接 setStackInSlot/数字键交换都不能绕过收缩守卫
        tile.getItemHandler().setStackInSlot(ItemUpgradeCard.META_CAPACITY, ItemStack.EMPTY);
        assertThat(tile.getItemHandler().getStackInSlot(ItemUpgradeCard.META_CAPACITY).getCount())
                .isEqualTo(10);
        assertThat(tile.getPatternSlotCount()).isEqualTo(100_000);
    }

    @Test
    void emptyLibraryAllowsShrinkingToZeroCards() {
        TileAssemblyController tile = serverTile();
        setCards(tile, 2);

        assertThat(tile.getPatternSlotCount()).isEqualTo(1022);
        assertThat(tile.canReduceCapacity(0)).isTrue();
    }
}
