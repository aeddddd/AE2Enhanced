package com.github.aeddddd.ae2enhanced.gui;

import com.github.aeddddd.ae2enhanced.guiapi.GuiCatalog;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 普通 GUI、Assembly 位段和 Part 位段的 M0 兼容基线。 */
class GuiCompatibilityTest {

    private static int count(String text, String needle) {
        int count = 0;
        for (int at = 0; (at = text.indexOf(needle, at)) >= 0; at += needle.length()) {
            count++;
        }
        return count;
    }

    private static Map<String, Integer> loadGuiIds() throws IOException {
        InputStream input = GuiCompatibilityTest.class.getResourceAsStream("/architecture/gui-ids-v1.tsv");
        assertThat(input).as("缺少 gui-ids-v1.tsv").isNotNull();
        Map<String, Integer> result = new LinkedHashMap<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("name\t")) {
                    continue;
                }
                String[] columns = line.split("\\t", -1);
                assertThat(columns).as("非法 GUI ID 基线行: " + line).hasSize(2);
                assertThat(result.put(columns[0], Integer.parseInt(columns[1])))
                        .as("重复 GUI ID: " + columns[0]).isNull();
            }
        }
        return result;
    }

    @Test
    void allGuiConstantsAreFrozen() throws IOException {
        Map<String, Integer> expected = loadGuiIds();
        assertThat(expected).hasSize(25);

        Map<String, Integer> actual = new LinkedHashMap<>();
        for (Field field : GuiHandler.class.getFields()) {
            if (field.getType() == int.class && Modifier.isStatic(field.getModifiers())
                    && field.getName().startsWith("GUI_")) {
                try {
                    actual.put(field.getName(), field.getInt(null));
                } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                }
            }
        }
        assertThat(actual).isEqualTo(expected);
        assertThat(GuiHandler.GUI_OMNI_TERMINAL).isEqualTo(11);
        assertThat(GuiHandler.GUI_SPLICED_TERMINAL).isEqualTo(15);
    }

    @Test
    void assemblyPatternUsesBaseLow4PageBits8To15AndPagesBits16To20() {
        int encoded = GuiHandler.encodePatternId(0xA7, 0x1D);
        assertThat(encoded).isEqualTo(1 | (0xA7 << 8) | (0x1D << 16));
        assertThat(encoded & 0xF).isEqualTo(GuiHandler.GUI_ASSEMBLY_PATTERN);
        assertThat(GuiHandler.decodePatternPage(encoded)).isEqualTo(0xA7);
        assertThat(GuiHandler.decodePatternPages(encoded)).isEqualTo(0x1D);
        assertThat(GuiHandler.decodePatternPage(encoded | 0x20_0000)).isEqualTo(0xA7);
        assertThat(GuiHandler.decodePatternPages(encoded | 0x20_0000)).isEqualTo(0x1D);
    }

    @Test
    void partIdsUseFullLow8AndSideAtBit8RatherThanAssemblyLow4() {
        int[] partIds = { GuiHandler.GUI_UNIVERSAL_IMPORT_BUS, GuiHandler.GUI_UNIVERSAL_EXPORT_BUS,
                GuiHandler.GUI_STOCKING_BUS, GuiHandler.GUI_ENERGY_STORAGE_BUS };
        for (int base : partIds) {
            int encoded = base | (0xA5 << 8);
            assertThat(encoded & 0xFF).isEqualTo(base);
            assertThat((encoded >> 8) & 0xFF).isEqualTo(0xA5);
            assertThat(encoded & 0xF).isEqualTo(base & 0xF);
        }
        int futurePartId = 0xAB | (0xA5 << 8);
        assertThat(futurePartId & 0xFF).isEqualTo(0xAB);
        assertThat(futurePartId & 0xF).isNotEqualTo(futurePartId & 0xFF);
    }

    @Test
    void endpointsKeepAssemblyAndPartMasksSeparateAndRouteOnlyTheSplicedTerminal() throws IOException {
        Path root = Paths.get(System.getProperty("ae2e.projectDir", ""))
                .resolve("src/main/java/com/github/aeddddd/ae2enhanced");
        String server = new String(Files.readAllBytes(root.resolve("gui/GuiServerEndpoint.java")),
                StandardCharsets.UTF_8);
        String client = new String(Files.readAllBytes(root.resolve("client/gui/GuiClientEndpoint.java")),
                StandardCharsets.UTF_8);
        for (String text : new String[] { server, client }) {
            assertThat(count(text, "int baseId = assemblyBaseId(ID);")).isEqualTo(1);
            assertThat(count(text, "int baseId = partBaseId(ID);")).isEqualTo(1);
            assertThat(count(text, "AEPartLocation.fromOrdinal(partSideOrdinal(ID))")).isEqualTo(4);
            assertThat(count(text, "if (ID == GUI_SPLICED_TERMINAL)")).isEqualTo(1);
            assertThat(count(text, "OmniTerminalFinder.findExactSlot(player, x, y)")).isEqualTo(1);
            assertThat(text).doesNotContain("GuiOmniTerm").doesNotContain("ContainerOmniTerm(");
        }
        assertThat(GuiCatalog.GUI_OMNI_TERMINAL).isEqualTo(11);
        assertThat(GuiCatalog.isOmniTerminal(GuiCatalog.GUI_OMNI_TERMINAL)).isFalse();
        assertThat(GuiCatalog.isOmniTerminal(GuiCatalog.GUI_SPLICED_TERMINAL)).isTrue();
    }
}
