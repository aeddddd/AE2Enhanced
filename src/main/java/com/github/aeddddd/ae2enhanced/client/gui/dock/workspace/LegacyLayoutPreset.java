/*
 * Ported from MEST (ME Spliced Terminal)
 * https://github.com/lhy512103/MEST
 * Copyright (c) 2026 lhy512103
 * Licensed under the MIT License. See licenses/MEST-LICENSE.txt.
 */
package com.github.aeddddd.ae2enhanced.client.gui.dock.workspace;

import com.github.aeddddd.ae2enhanced.dock.workspace.DockLayoutCodec;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.logging.log4j.LogManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** 仅在终端 NBT 和本机布局均不可用时读取旧活动槽。旧文件不参与保存或隔离。 */
final class LegacyLayoutPreset {
    private static final int SLOT_COUNT = 3;

    private LegacyLayoutPreset() {
    }

    static Optional<DockLayoutCodec.DecodedLayout> load(Path file, DockLayoutCodec codec) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            String json = AtomicFileDockLayoutStore.readUtf8(file);
            JsonObject document = new JsonParser().parse(json).getAsJsonObject();
            if (document.has("presets")) {
                int index = document.has("active") ? document.get("active").getAsBigDecimal().intValueExact() : 0;
                JsonArray slots = document.getAsJsonArray("presets");
                if (index < 0 || index >= SLOT_COUNT || index >= slots.size() || !slots.get(index).isJsonObject()) {
                    return Optional.empty();
                }
                JsonElement layout = slots.get(index).getAsJsonObject().get("layout");
                if (layout == null || !layout.isJsonObject() || !layout.getAsJsonObject().has("roots")) {
                    return Optional.empty();
                }
                json = layout.toString();
            } else if (!document.has("roots")) {
                return Optional.empty();
            }
            return Optional.of(codec.decode(json));
        } catch (IOException | RuntimeException e) {
            LogManager.getLogger(LegacyLayoutPreset.class).warn("无法读取旧终端布局预设：{}", file, e);
            return Optional.empty();
        }
    }
}
