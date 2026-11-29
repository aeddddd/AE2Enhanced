package com.github.aeddddd.ae2enhanced.config;

import net.minecraftforge.common.config.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigMigrationTest {

    @BeforeAll
    static void boot() throws Exception {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
        Class<?> injection = Class.forName("net.minecraftforge.fml.relauncher.FMLInjectionData");
        setStatic(injection, "minecraftHome", new File(".").getAbsoluteFile());
        setStatic(injection, "major", "14");
        setStatic(injection, "minor", "23");
        setStatic(injection, "rev", "5");
        setStatic(injection, "build", "2768");
        setStatic(injection, "mccversion", "1.12.2");
        setStatic(injection, "mcpversion", "9.42");
        Class<?> configuration = Class.forName("net.minecraftforge.common.config.Configuration");
        setStatic(configuration, "PARENT", null);
    }

    private static void setStatic(Class<?> type, String name, Object value) throws Exception {
        java.lang.reflect.Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    @Test
    void rewritesFlatLayoutAndKeepsRecognizedValues(@TempDir Path tempDir) throws Exception {
        File file = tempDir.resolve("ae2enhanced.cfg").toFile();
        Files.write(file.toPath(), (
                "# Configuration file\n\n"
                        + "general {\n"
                        + "    crafting {\n"
                        + "        B:specialCrafting=true\n"
                        + "        S:dagPlannerMode=OFF\n"
                        + "        I:dagMaxNodes=300000\n"
                        + "    }\n"
                        + "    integrations {\n"
                        + "        B:mekanism=false\n"
                        + "        B:astralSorcery=false\n"
                        + "    }\n"
                        + "    storage {\n"
                        + "        I:flushIntervalSeconds=17\n"
                        + "    }\n"
                        + "    displaywall {\n"
                        + "        D:powerPerBlock=3.5\n"
                        + "        I:renderDistance=96\n"
                        + "    }\n"
                        + "    centralinterface {\n"
                        + "        I:virtualCooldownTargetTicks=7\n"
                        + "        I:virtualCooldownGlobalTicks=11\n"
                        + "    }\n"
                        + "    render {\n"
                        + "        B:enableBlackHoleShader=true\n"
                        + "        B:forceCompatibilityMode=true\n"
                        + "    }\n"
                        + "    energy {\n"
                        + "        B:creativeRfSourceBoostEnabled=false\n"
                        + "        S:creativeRfSourceBoostAmount=1.0E12\n"
                        + "    }\n"
                        + "    terminal {\n"
                        + "        I:maxRepoColumns=18\n"
                        + "        B:splicedTerminalTestHarness=true\n"
                        + "    }\n"
                        + "}\n").getBytes(StandardCharsets.UTF_8));

        Configuration before = new Configuration(file);
        before.load();
        assertThat(before.getCategory("general.crafting").get("dagPlannerMode").getString()).isEqualTo("OFF");

        int migrated = ConfigMigration.rewrite(file);
        assertThat(migrated).isEqualTo(91);

        Configuration config = new Configuration(file);
        config.load();

        assertThat(config.getCategory("general.server.storage").get("flushIntervalSeconds").getInt()).isEqualTo(17);
        assertThat(config.getCategory("general.server.crafting").get("specialCrafting").getBoolean(true)).isFalse();
        assertThat(config.getCategory("general.compatibility.integrations").get("mekanism").getBoolean(true)).isFalse();
        assertThat(config.getCategory("general.server.displaywall").get("powerPerBlock").getDouble()).isEqualTo(3.5);
        assertThat(config.getCategory("general.client.displaywall").get("renderDistance").getInt()).isEqualTo(96);
        assertThat(config.getCategory("general.client.terminal").get("maxRepoColumns").getInt()).isEqualTo(18);
        assertThat(config.getCategory("general.server.centralinterface").get("virtualCooldownTicks").getInt()).isEqualTo(7);
        assertThat(config.getCategory("general.client.render").get("enableBlackHoleShader").getBoolean(true)).isFalse();
        assertThat(config.getCategory("general.server.energy").get("creativeRfSourceBoostAmount").getDouble()).isEqualTo(0.0D);

        assertThat(config.hasCategory("general.storage")).isFalse();
        assertThat(config.hasCategory("general.crafting")).isFalse();
        assertThat(config.getCategory("general.server.crafting").containsKey("dagMaxNodes")).isFalse();
        assertThat(config.getCategory("general.server.terminal").containsKey("splicedTerminalTestHarness")).isFalse();
        assertThat(config.getCategory("general.compatibility.integrations").containsKey("astralSorcery")).isFalse();
    }
}
