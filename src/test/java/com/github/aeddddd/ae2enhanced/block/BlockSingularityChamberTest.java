package com.github.aeddddd.ae2enhanced.block;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import com.github.aeddddd.ae2enhanced.tile.TileSingularityChamber;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.annotation.Nullable;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BlockSingularityChamberTest {

    private static final String TEST_TILE_ID = "ae2enhanced:test_singularity_chamber";

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
        TileEntity.register(TEST_TILE_ID, TileSingularityChamber.class);
    }

    @Test
    void ordinaryBreakCarriesEnergyAndPendingJobInBlockEntityTag() {
        BlockSingularityChamber block = new BlockSingularityChamber();
        BlockPos pos = new BlockPos(1, 64, 1);
        TileSingularityChamber tile = chamber(4321L);
        IBlockAccess world = mock(IBlockAccess.class);
        when(world.getTileEntity(pos)).thenReturn(tile);
        NonNullList<ItemStack> drops = NonNullList.create();

        block.getDrops(drops, world, pos, block.getDefaultState(), 0);

        assertThat(drops).hasSize(1);
        NBTTagCompound tag = drops.get(0).getTagCompound();
        assertThat(tag).isNotNull();
        NBTTagCompound tileTag = tag.getCompoundTag("BlockEntityTag");
        assertThat(tileTag.getLong("Energy")).isEqualTo(4321L);
        assertThat(tileTag.hasKey("x")).isFalse();
        assertThat(tileTag.hasKey("y")).isFalse();
        assertThat(tileTag.hasKey("z")).isFalse();
        NBTTagList jobs = tileTag.getTagList("Jobs", 10);
        assertThat(jobs.tagCount()).isEqualTo(1);
        assertThat(jobs.getCompoundTagAt(0).getString("Id")).isEqualTo("test:recipe");
        assertThat(jobs.getCompoundTagAt(0).getLong("Batches")).isEqualTo(2L);
    }

    @Test
    void harvestUsesTileEntityCapturedBeforeRemoval() {
        CapturingChamber block = new CapturingChamber();
        BlockPos pos = new BlockPos(2, 65, 2);
        TileSingularityChamber tile = chamber(77L);
        World world = mock(World.class);
        when(world.getTileEntity(pos)).thenReturn(null);
        EntityPlayer player = mock(EntityPlayer.class);

        block.harvestBlock(world, player, pos, block.getDefaultState(), tile,
                new ItemStack(Items.DIAMOND_PICKAXE));

        assertThat(block.capturedTile).isSameAs(tile);
        assertThat(block.createDropCalls).isEqualTo(1);
        assertThat(block.harvested).hasSize(1);
        NBTTagCompound tag = block.harvested.get(0).getTagCompound();
        assertThat(tag).isNotNull();
        assertThat(tag.getCompoundTag("BlockEntityTag").getLong("Energy")).isEqualTo(77L);
    }

    @Test
    void breakWithoutTileEntityStillDropsExactlyOnce() {
        BlockSingularityChamber block = new BlockSingularityChamber();
        BlockPos pos = new BlockPos(3, 66, 3);
        IBlockAccess world = mock(IBlockAccess.class);
        when(world.getTileEntity(pos)).thenReturn(null);
        NonNullList<ItemStack> drops = NonNullList.create();

        block.getDrops(drops, world, pos, block.getDefaultState(), 0);

        assertThat(drops).hasSize(1);
        assertThat(drops.get(0).getTagCompound()).isNull();
    }

    private static TileSingularityChamber chamber(long energy) {
        TileSingularityChamber tile = new TileSingularityChamber();
        NBTTagCompound tag = new NBTTagCompound();
        tag.setLong("Energy", energy);
        NBTTagList jobs = new NBTTagList();
        NBTTagCompound job = new NBTTagCompound();
        job.setString("Id", "test:recipe");
        job.setLong("Batches", 2L);
        job.setLong("Progress", 1L);
        job.setLong("Required", 5L);
        job.setLong("Cost", 100L);
        job.setLong("Paid", 50L);
        jobs.appendTag(job);
        tag.setTag("Jobs", jobs);
        tile.readFromNBT(tag);
        return tile;
    }

    private static final class CapturingChamber extends BlockSingularityChamber {
        private TileEntity capturedTile;
        private int createDropCalls;
        private List<ItemStack> harvested;

        @Override
        ItemStack createDrop(@Nullable TileEntity te) {
            capturedTile = te;
            createDropCalls++;
            return super.createDrop(te);
        }

        @Override
        public void dropBlockAsItemWithChance(World world, BlockPos pos, IBlockState state,
                                              float chance, int fortune) {
            harvested = getDrops(world, pos, state, fortune);
        }
    }
}
