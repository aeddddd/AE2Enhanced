package com.github.aeddddd.ae2enhanced.block;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BlockDirectionalNodeTest {
    @Test
    void placementAndMetadataPreserveAllSixFaces() {
        Bootstrap.register();
        for (BlockDirectionalNode node : new BlockDirectionalNode[]{new BlockChunkManaNode(),
                new BlockChunkPowerNode(), new BlockWirelessChannelTransmitter()}) {
            for (EnumFacing face : EnumFacing.values()) {
                IBlockState state = node.getStateForPlacement(null, BlockPos.ORIGIN, face, 0, 0, 0, 0, null);
                assertThat(node.getMetaFromState(state)).isEqualTo(face.getIndex());
                assertThat(node.getStateFromMeta(face.getIndex())).isSameAs(state);
                assertThat(node.getCollisionBoundingBox(state, null, BlockPos.ORIGIN))
                        .isEqualTo(node.getBoundingBox(state, null, BlockPos.ORIGIN));
            }
        }
    }
}
