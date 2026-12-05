package com.github.aeddddd.ae2enhanced.dimension;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class FloorStyleRegistryTest {
    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void namedStyleKeepsCustomPresetShapeAndSupportsBlockColorMapping() {
        IBlockState[] palette = {Blocks.STONE.getDefaultState(), Blocks.CONCRETE.getStateFromMeta(0)};
        int[] states = new int[32 * 32];
        Arrays.fill(states, 1);
        states[0] = 0;
        FloorPreset custom = new FloorPreset(32, 32, palette, states);
        String id = "test:custom_" + Long.toHexString(System.nanoTime());
        FloorStyleRegistry.register(id, custom);
        com.github.aeddddd.ae2enhanced.api.dimension.FloorColorMappings.register(Blocks.STONE, Blocks.CONCRETE);
        FloorDefinition definition = new FloorDefinition();
        int[] colors = new int[FloorDefinition.COLOR_ROLES];
        colors[0] = 7;
        definition.setStyle(id, colors);
        PersonalDimFloorLayout layout = new PersonalDimFloorLayout();
        layout.roadEnabled = false;

        FloorPreset resolved = FloorStyleRegistry.resolve(definition, layout);

        assertThat(resolved.stateList).isEqualTo(custom.stateList);
        assertThat(resolved.width).isEqualTo(32);
        assertThat(resolved.palette[0]).isEqualTo(Blocks.CONCRETE.getStateFromMeta(7));
        assertThat(FloorStyleRegistry.isLayoutApplicable(definition)).isFalse();
        assertThat(FloorStyleRegistry.availableStyles()).contains(id);
    }
}
