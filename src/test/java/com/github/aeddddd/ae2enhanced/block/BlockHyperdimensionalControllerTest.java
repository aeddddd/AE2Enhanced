package com.github.aeddddd.ae2enhanced.block;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import com.github.aeddddd.ae2enhanced.tile.TileHyperdimensionalController;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BlockHyperdimensionalControllerTest {

    private static final UUID NEXUS_ID = UUID.fromString("12345678-1234-5678-90ab-1234567890ab");

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static TileHyperdimensionalController place(BlockHyperdimensionalController block, ItemStack stack,
                                                         BlockPos pos) {
        World world = mock(World.class);
        TileHyperdimensionalController placed = new TileHyperdimensionalController();
        when(world.getTileEntity(pos)).thenReturn(placed);
        block.onBlockPlacedBy(world, pos, block.getDefaultState(), null, stack);
        return placed;
    }

    @Test
    void ordinaryDropRestoresRootNexusId() {
        BlockHyperdimensionalController block = new BlockHyperdimensionalController();
        BlockPos pos = new BlockPos(4, 5, 6);
        TileHyperdimensionalController tile = new TileHyperdimensionalController();
        tile.setNexusId(NEXUS_ID);
        IBlockAccess world = mock(IBlockAccess.class);
        when(world.getTileEntity(pos)).thenReturn(tile);
        NonNullList<ItemStack> drops = NonNullList.create();

        block.getDrops(drops, world, pos, block.getDefaultState(), 0);

        assertThat(drops).hasSize(1);
        ItemStack drop = drops.get(0);
        assertThat(drop.getTagCompound().getUniqueId("nexusId")).isEqualTo(NEXUS_ID);
        TileHyperdimensionalController placed = place(block, drop, pos);
        assertThat(placed.getNexusId()).isEqualTo(NEXUS_ID);
    }

    @Test
    void harvestUsesCapturedTileEntityAfterWorldTileWasRemoved() {
        CapturingHyperdimensionalController block = new CapturingHyperdimensionalController();
        BlockPos pos = new BlockPos(4, 64, 6);
        TileHyperdimensionalController tile = new TileHyperdimensionalController();
        tile.setNexusId(NEXUS_ID);
        World world = mock(World.class);
        when(world.getTileEntity(pos)).thenReturn(null);
        when(world.getBlockState(pos)).thenReturn(block.getDefaultState());
        try {
            Field provider = World.class.getDeclaredField("provider");
            provider.setAccessible(true);
            Field modifiers = Field.class.getDeclaredField("modifiers");
            modifiers.setAccessible(true);
            modifiers.setInt(provider, provider.getModifiers() & ~java.lang.reflect.Modifier.FINAL);
            provider.set(world, mock(net.minecraft.world.WorldProvider.class));
            Field rand = World.class.getDeclaredField("rand");
            rand.setAccessible(true);
            modifiers.setInt(rand, rand.getModifiers() & ~java.lang.reflect.Modifier.FINAL);
            rand.set(world, new java.util.Random(1L));
            when(world.provider.getDimension()).thenReturn(0);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        net.minecraft.world.GameRules rules = mock(net.minecraft.world.GameRules.class);
        when(rules.getBoolean("doTileDrops")).thenReturn(true);
        when(world.getGameRules()).thenReturn(rules);

        block.harvestBlock(world, mock(EntityPlayer.class), pos, block.getDefaultState(), tile,
                new ItemStack(Items.DIAMOND_PICKAXE));

        assertThat(block.harvested).hasSize(1);
        assertThat(BlockHyperdimensionalController.readNexusId(block.harvested.get(0))).isEqualTo(NEXUS_ID);
    }

    private static final class CapturingHyperdimensionalController extends BlockHyperdimensionalController {
        private final java.util.List<ItemStack> harvested = new java.util.ArrayList<>();

        @Override
        public void getDrops(NonNullList<ItemStack> drops, IBlockAccess world, BlockPos pos,
                             net.minecraft.block.state.IBlockState state, int fortune) {
            super.getDrops(drops, world, pos, state, fortune);
            this.harvested.addAll(drops);
        }
    }

    @Test
    void placementAlsoAcceptsBlockEntityTagCompatibilityPath() {
        BlockHyperdimensionalController block = new BlockHyperdimensionalController();
        ItemStack stack = new ItemStack(block);
        NBTTagCompound tileTag = new NBTTagCompound();
        tileTag.setUniqueId("nexusId", NEXUS_ID);
        stack.setTagInfo("BlockEntityTag", tileTag);

        TileHyperdimensionalController placed = place(block, stack, BlockPos.ORIGIN);
        assertThat(placed.getNexusId()).isEqualTo(NEXUS_ID);
    }
}
