package com.github.aeddddd.ae2enhanced.integration.nae2;

import appeng.core.sync.network.NetworkHandler;
import appeng.core.sync.packets.PacketJEIRecipe;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.Loader;

import java.util.List;
import java.util.Map;

/**
 * NAE2 的"Ctrl 点击 JEI [+] 发起合成"通道。
 *
 * <p>NAE2 的现成接口是 AE2 自己的 {@code PacketJEIRecipe}：它在 NBT 里读 {@code nae2} 子标签
 * （{@code craft}/{@code autoStart}），服务端校验配方、缺失材料是否可合成，再决定是否打开合成确认。
 * 本类只负责<b>按该真实 wire format 组装并发送</b>，不复制 NAE2 的判定逻辑，也不直接开 GUI。</p>
 *
 * <p>NAE2 是可选 mod：{@link #isAvailable()} 只做 {@code Loader.isModLoaded} 判断；
 * 未安装时调用方继续走本终端自己的 mode 2（从网络填合成栏）。</p>
 */
public final class Nae2CraftIntegration {
    public static final String MOD_ID = "nae2";

    private Nae2CraftIntegration() {
    }

    public static boolean isAvailable() {
        try {
            return Loader.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 组装 {@code PacketJEIRecipe} 的 NBT：{@code #0..#8} 是合成格候选、{@code outputs} 是产物、
     * {@code nae2} 是 NAE2 的合成开关。
     */
    public static NBTTagCompound buildRecipeTag(Map<Integer, List<ItemStack>> inputs,
            Map<Integer, ItemStack> outputs, boolean autoStart) {
        NBTTagCompound compound = new NBTTagCompound();
        for (int slot = 0; slot < 9; slot++) {
            NBTTagList list = new NBTTagList();
            List<ItemStack> candidates = inputs.get(slot);
            if (candidates != null) {
                for (ItemStack stack : candidates) {
                    if (stack != null && !stack.isEmpty()) list.appendTag(stack.serializeNBT());
                }
            }
            compound.setTag("#" + slot, list);
        }
        NBTTagList outputList = new NBTTagList();
        if (outputs != null) {
            for (ItemStack stack : outputs.values()) {
                if (stack != null && !stack.isEmpty()) {
                    outputList.appendTag(stack.writeToNBT(new NBTTagCompound()));
                }
            }
        }
        compound.setTag("outputs", outputList);
        NBTTagCompound nae2 = new NBTTagCompound();
        nae2.setBoolean("craft", true);
        nae2.setBoolean("autoStart", autoStart);
        compound.setTag("nae2", nae2);
        return compound;
    }

    /** 发送真实合成请求；NAE2 未安装或组装失败时返回 false（调用方回退到本终端路径）。 */
    public static boolean sendCraftRequest(Map<Integer, List<ItemStack>> inputs,
            Map<Integer, ItemStack> outputs, boolean autoStart) {
        if (!isAvailable()) {
            return false;
        }
        try {
            NetworkHandler.instance().sendToServer(
                    new PacketJEIRecipe(buildRecipeTag(inputs, outputs, autoStart)));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 供单测/诊断：确认 NBT 里带了 NAE2 的合成开关。 */
    public static boolean hasCraftTagForTest(NBTTagCompound tag) {
        return tag != null && tag.hasKey("nae2", Constants.NBT.TAG_COMPOUND)
                && tag.getCompoundTag("nae2").getBoolean("craft");
    }
}
