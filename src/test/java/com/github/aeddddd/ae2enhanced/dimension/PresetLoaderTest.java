package com.github.aeddddd.ae2enhanced.dimension;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;

/** {@link PresetLoader} 未知方块与回退调色板都不得引入基岩。 */
class PresetLoaderTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void unknownPaletteBlockFallsBackToAir() throws IOException {
        Path directory = Files.createTempDirectory("ae2e-preset");
        Path presetFile = directory.resolve("preset.json");
        Files.write(presetFile, ("{\"blockstatemap\":[{\"Name\":\"ae2enhanced:missing_preset_block\"}],"
                + "\"startpos\":{\"X\":0,\"Z\":0},\"endpos\":{\"X\":0,\"Z\":0},"
                + "\"statelist\":[0]}").getBytes(StandardCharsets.UTF_8));
        try {
            FloorPreset preset = PresetLoader.load(presetFile.toString());

            assertThat(preset.width).isEqualTo(1);
            assertThat(preset.depth).isEqualTo(1);
            assertThat(preset.palette[0]).isEqualTo(Blocks.AIR.getDefaultState());
            assertThat(preset.palette[0]).isNotEqualTo(Blocks.BEDROCK.getDefaultState());
        } finally {
            Files.deleteIfExists(presetFile);
            Files.deleteIfExists(directory);
        }
    }

    @Test
    void fallbackPaletteUsesAirWhenCautionBlockIsMissing() {
        FloorPreset preset = PresetLoader.load("");

        assertThat(preset.width).isEqualTo(96);
        assertThat(preset.depth).isEqualTo(96);
        assertThat(preset.palette[0]).isEqualTo(Blocks.AIR.getDefaultState());
        assertThat(preset.palette[0]).isNotEqualTo(Blocks.BEDROCK.getDefaultState());
    }
}
