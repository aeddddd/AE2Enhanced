package com.github.aeddddd.ae2enhanced.tile;

import com.github.aeddddd.ae2enhanced.collector.TileAdvancedMECollector;
import com.github.aeddddd.ae2enhanced.recycler.TileMENetworkRecycler;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClientUpdateTagRoundTripTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
        register(TileMENetworkRecycler.class, "ae2enhanced:me_network_recycler");
        register(TileAdvancedMECollector.class, "ae2enhanced:advanced_me_collector");
        register(TileChunkPowerNode.class, "ae2enhanced:chunk_power_node");
        register(TileChunkManaNode.class, "ae2enhanced:chunk_mana_node");
        register(TileWirelessChannelTransmitter.class, "ae2enhanced:wireless_channel_transmitter");
    }

    @Test
    void recyclerClientFlagsSurviveTheDataPacketRoundTrip() {
        TileMENetworkRecycler source = new TileMENetworkRecycler();
        NBTTagCompound seed = new NBTTagCompound();
        seed.setInteger("ClientFlags", 7);
        source.onDataPacket(null, new SPacketUpdateTileEntity(BlockPos.ORIGIN, 0, seed));

        NBTTagCompound tag = source.getUpdateTag();
        assertThat(tag.getInteger("ClientFlags")).isEqualTo(7);

        TileMENetworkRecycler target = new TileMENetworkRecycler();
        target.onDataPacket(null, new SPacketUpdateTileEntity(BlockPos.ORIGIN, 0, tag));

        assertThat(target.getUpdateTag().getInteger("ClientFlags")).isEqualTo(7);
    }

    @Test
    void recyclerClientFlagsSurviveChunkLoadHandleUpdateTag() {
        TileMENetworkRecycler source = new TileMENetworkRecycler();
        NBTTagCompound seed = new NBTTagCompound();
        seed.setInteger("ClientFlags", 9);
        source.handleUpdateTag(seed);
        NBTTagCompound tag = source.getUpdateTag();
        assertThat(tag.getInteger("ClientFlags")).isEqualTo(9);
        TileMENetworkRecycler target = new TileMENetworkRecycler();
        target.handleUpdateTag(tag);
        try {
            java.lang.reflect.Field field = TileAENetworkBase.class.getDeclaredField("clientFlags");
            field.setAccessible(true);
            assertThat(field.getInt(target)).isEqualTo(9);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }

        assertThat(target.getUpdateTag().getInteger("ClientFlags")).isEqualTo(9);
    }

    @Test
    void collectorRegionAndClientFlagsSurviveTheUpdateTagRoundTrip() {
        NBTTagCompound seed = new NBTTagCompound();
        seed.setInteger("clientFlags", 5);
        seed.setInteger("centerOffsetX", 1);
        seed.setInteger("centerOffsetY", -2);
        seed.setInteger("centerOffsetZ", 3);
        seed.setInteger("rangeMinX", -4);
        seed.setInteger("rangeMinY", -5);
        seed.setInteger("rangeMinZ", -6);
        seed.setInteger("rangeMaxX", 7);
        seed.setInteger("rangeMaxY", 6);
        seed.setInteger("rangeMaxZ", 5);
        seed.setBoolean("showBounds", true);

        TileAdvancedMECollector source = new TileAdvancedMECollector();
        source.handleUpdateTag(seed);
        NBTTagCompound tag = source.getUpdateTag();

        TileAdvancedMECollector target = new TileAdvancedMECollector();
        target.handleUpdateTag(tag);

        assertThat(target.getCenterOffsetX()).isEqualTo(1);
        assertThat(target.getCenterOffsetY()).isEqualTo(-2);
        assertThat(target.getCenterOffsetZ()).isEqualTo(3);
        assertThat(target.getRangeMinX()).isEqualTo(-4);
        assertThat(target.getRangeMinY()).isEqualTo(-5);
        assertThat(target.getRangeMinZ()).isEqualTo(-6);
        assertThat(target.getRangeMaxX()).isEqualTo(7);
        assertThat(target.getRangeMaxY()).isEqualTo(6);
        assertThat(target.getRangeMaxZ()).isEqualTo(5);
        assertThat(target.getUpdateTag().getInteger("clientFlags")).isEqualTo(5);
        assertThat(target.getUpdateTag().getBoolean("showBounds")).isTrue();
    }

    @Test
    void powerNodeForwardAndClientFlagsSurviveTheUpdateTagRoundTrip() {
        assertForwardAndFlagsRoundTrip(
                new TileChunkPowerNode(), new TileChunkPowerNode(), EnumFacing.UP, 3);
    }

    @Test
    void manaNodeForwardAndClientFlagsSurviveTheUpdateTagRoundTrip() {
        assertForwardAndFlagsRoundTrip(
                new TileChunkManaNode(), new TileChunkManaNode(), EnumFacing.WEST, 2);
    }

    @Test
    void wirelessTransmitterForwardAndClientFlagsSurviveTheUpdateTagRoundTrip() {
        assertForwardAndFlagsRoundTrip(
                new TileWirelessChannelTransmitter(),
                new TileWirelessChannelTransmitter(),
                EnumFacing.DOWN,
                1);
    }

    private static void assertForwardAndFlagsRoundTrip(
            TileEntity source, TileEntity target, EnumFacing forward, int flags) {
        NBTTagCompound seed = new NBTTagCompound();
        seed.setInteger("forward", forward.getIndex());
        seed.setInteger("clientFlags", flags);
        source.handleUpdateTag(seed);

        NBTTagCompound tag = source.getUpdateTag();
        assertThat(tag.getInteger("forward")).isEqualTo(forward.getIndex());
        assertThat(tag.getInteger("clientFlags")).isEqualTo(flags);

        target.handleUpdateTag(tag);
        NBTTagCompound echoed = target.getUpdateTag();
        assertThat(echoed.getInteger("forward")).isEqualTo(forward.getIndex());
        assertThat(echoed.getInteger("clientFlags")).isEqualTo(flags);
    }

    private static void register(Class<? extends TileEntity> type, String id) {
        if (TileEntity.getKey(type) == null) {
            TileEntity.register(id, type);
        }
    }
}
