package com.github.aeddddd.ae2enhanced.client.gui.util;

import net.minecraft.util.ResourceLocation;

/**
 * GUI 纹理资源缓存.
 * <p>
 * 避免在 drawBG 等每帧调用中重复创建 {@link ResourceLocation} 对象.
 * 常用纹理在此以 static final 常量形式缓存.
 */
public final class GuiResourceCache {

    private GuiResourceCache() {}

    // 合成高亮纹理
    public static final ResourceLocation CRAFTING_HIGHLIGHT = new ResourceLocation("ae2enhanced", "textures/gui/crafting.png");
}
