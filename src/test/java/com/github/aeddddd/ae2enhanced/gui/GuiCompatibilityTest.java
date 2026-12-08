package com.github.aeddddd.ae2enhanced.gui;

import com.github.aeddddd.ae2enhanced.guiapi.GuiCatalog;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 普通 GUI、Assembly 位段和 Part 位段的 M0 兼容基线。 */
class GuiCompatibilityTest {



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
        for (Field field : GuiCatalog.class.getFields()) {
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
        assertThat(GuiCatalog.GUI_OMNI_TERMINAL).isEqualTo(11);
        assertThat(GuiCatalog.GUI_SPLICED_TERMINAL).isEqualTo(15);
    }

    @Test
    void assemblyPatternUsesBaseLow4PageBits8To15AndPagesBits16To20() {
        int encoded = GuiCatalog.encodePatternId(0xA7, 0x1D);
        assertThat(encoded).isEqualTo(1 | (0xA7 << 8) | (0x1D << 16));
        assertThat(encoded & 0xF).isEqualTo(GuiCatalog.GUI_ASSEMBLY_PATTERN);
        assertThat(GuiCatalog.decodePatternPageForTest(encoded)).isEqualTo(0xA7);
        assertThat(GuiCatalog.decodePatternPagesForTest(encoded)).isEqualTo(0x1D);
        assertThat(GuiCatalog.decodePatternPageForTest(encoded | 0x20_0000)).isEqualTo(0xA7);
        assertThat(GuiCatalog.decodePatternPagesForTest(encoded | 0x20_0000)).isEqualTo(0x1D);
    }

    @Test
    void partIdsUseFullLow8AndSideAtBit8RatherThanAssemblyLow4() {
        int[] partIds = { GuiCatalog.GUI_UNIVERSAL_IMPORT_BUS, GuiCatalog.GUI_UNIVERSAL_EXPORT_BUS,
                GuiCatalog.GUI_STOCKING_BUS, GuiCatalog.GUI_ENERGY_STORAGE_BUS };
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
}
