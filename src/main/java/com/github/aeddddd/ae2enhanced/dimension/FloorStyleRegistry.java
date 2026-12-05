package com.github.aeddddd.ae2enhanced.dimension;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.api.dimension.FloorColorMappings;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 命名地板样式与可扩展配色映射；旧 presetPath 始终作为 default 样式保留。 */
public final class FloorStyleRegistry {
    private static final Map<String, FloorPreset> STYLES = new ConcurrentHashMap<>();
    private static final java.util.Set<String> WARNED_MISSING = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile boolean builtinsReady;

    private FloorStyleRegistry() {
    }

    public static void register(String styleId, FloorPreset preset) {
        if (preset == null) {
            throw new IllegalArgumentException("Floor preset must not be null");
        }
        String normalized = normalizeStyleId(styleId);
        if (FloorDefinition.DEFAULT_STYLE.equals(normalized)) {
            throw new IllegalArgumentException("default floor style is reserved for presetPath compatibility");
        }
        STYLES.put(normalized, preset);
    }

    public static FloorPreset get(String styleId) {
        ensureBuiltins();
        return STYLES.get(normalizeStyleId(styleId));
    }

    public static List<String> availableStyles() {
        ensureBuiltins();
        List<String> result = new ArrayList<>();
        result.add(FloorDefinition.DEFAULT_STYLE);
        result.addAll(STYLES.keySet());
        return result;
    }

    public static FloorPreset resolve(FloorDefinition definition, PersonalDimFloorLayout layout) {
        FloorDefinition actual = definition == null ? new FloorDefinition() : definition;
        FloorPreset base = resolve(actual);
        return (layout == null ? new PersonalDimFloorLayout() : layout).apply(base, isLayoutApplicable(actual));
    }

    public static boolean isLayoutApplicable(FloorDefinition definition) {
        return definition != null && FloorDefinition.DEFAULT_STYLE.equals(definition.getFloorStyleId())
                && PresetLoader.isDefaultPreset();
    }

    public static FloorPreset resolve(FloorDefinition definition) {
        ensureBuiltins();
        FloorDefinition actual = definition == null ? new FloorDefinition() : definition;
        FloorPreset base = FloorDefinition.DEFAULT_STYLE.equals(actual.getFloorStyleId())
                ? PresetLoader.getPreset() : STYLES.get(actual.getFloorStyleId());
        if (base == null) {
            if (WARNED_MISSING.add(actual.getFloorStyleId())) {
                AE2Enhanced.LOGGER.warn("[AE2E] 未知地板样式 {}，显式回退 default", actual.getFloorStyleId());
            }
            base = PresetLoader.getPreset();
        }
        return recolor(base, actual.getColorScheme());
    }

    public static String normalizeStyleId(String styleId) {
        if (styleId == null || styleId.trim().isEmpty()) {
            return FloorDefinition.DEFAULT_STYLE;
        }
        String normalized = styleId.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z0-9_.:-]+")) {
            throw new IllegalArgumentException("Invalid floor style id: " + styleId);
        }
        return normalized;
    }

    private static void ensureBuiltins() {
        if (builtinsReady) {
            return;
        }
        synchronized (FloorStyleRegistry.class) {
            if (builtinsReady) {
                return;
            }
            FloorPreset preset = PresetLoader.getPreset();
            STYLES.putIfAbsent("road", preset);
            STYLES.putIfAbsent("platform", crop(preset, 16, 16));
            builtinsReady = true;
        }
    }

    private static FloorPreset crop(FloorPreset base, int tileX, int tileZ) {
        int[] states = new int[256];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int sourceX = Math.min(base.width - 1, tileX * 16 + x);
                int sourceZ = Math.min(base.depth - 1, tileZ * 16 + z);
                states[z * 16 + x] = base.stateList[sourceZ * base.width + sourceX];
            }
        }
        return new FloorPreset(16, 16, base.palette, states);
    }

    private static FloorPreset recolor(FloorPreset base, int[] colors) {
        IBlockState[] palette = base.palette.clone();
        for (int i = 0; i < palette.length; i++) {
            IBlockState state = palette[i];
            if (state == null) {
                continue;
            }
            int original = state.getBlock().getMetaFromState(state);
            int replacement = original >= 0 && original < colors.length ? colors[original] : original;
            if (state.getBlock() == Blocks.CONCRETE) {
                palette[i] = Blocks.CONCRETE.getStateFromMeta(replacement);
            } else {
                Block target = FloorColorMappings.get(state.getBlock());
                if (target != null) {
                    palette[i] = target.getStateFromMeta(replacement);
                }
            }
        }
        return new FloorPreset(base.width, base.depth, palette, base.stateList.clone());
    }
}
