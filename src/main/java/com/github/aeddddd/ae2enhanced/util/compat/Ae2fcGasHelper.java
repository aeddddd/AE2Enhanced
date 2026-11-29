package com.github.aeddddd.ae2enhanced.util.compat;

import appeng.api.storage.data.IAEItemStack;
import net.minecraft.item.ItemStack;

import javax.annotation.Nullable;
import java.lang.reflect.Method;

/** ae2fc 气体假物品的反射入口；ae2fc 未安装时全部返回空。 */
public final class Ae2fcGasHelper {

    private static boolean initialized;
    private static Method packGas2Drops;
    private static Method isGasFakeItem;
    private static Method getAEGasStack;

    private Ae2fcGasHelper() {
    }

    private static void init() {
        if (initialized || !Ae2fcFluidHelper.isLoaded()) return;
        initialized = true;
        try {
            Class<?> fakeGases = Class.forName("com.glodblock.github.integration.mek.FakeGases");
            packGas2Drops = fakeGases.getMethod("packGas2Drops", Class.forName("mekanism.api.gas.GasStack"));
            isGasFakeItem = fakeGases.getMethod("isGasFakeItem", ItemStack.class);
            Class<?> fakeItemRegister = Class.forName("com.glodblock.github.common.item.fake.FakeItemRegister");
            getAEGasStack = fakeItemRegister.getMethod("getAEStack", IAEItemStack.class);
        } catch (Exception ignored) {
        }
    }

    @Nullable
    public static ItemStack packGas2Drops(Object gasStack) {
        init();
        if (packGas2Drops == null || gasStack == null) return null;
        try {
            ItemStack stack = (ItemStack) packGas2Drops.invoke(null, gasStack);
            return stack == null || stack.isEmpty() ? null : stack;
        } catch (Exception ignored) {
            return null;
        }
    }

    public static boolean isGasFakeItem(ItemStack stack) {
        init();
        if (isGasFakeItem == null || stack == null || stack.isEmpty()) return false;
        try {
            return Boolean.TRUE.equals(isGasFakeItem.invoke(null, stack));
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * 从 ae2fc 的气体假物品（ItemGasDrop / ItemGasPacket）解析气体栈.
     * 返回类型保持 {@code Object}，避免无条件加载的调用方常量池出现 MekanismEnergistics 类型。
     */
    @Nullable
    @SuppressWarnings("unchecked")
    public static <T> T unpackGas(Object itemStack) {
        init();
        if (getAEGasStack == null || !(itemStack instanceof IAEItemStack)) return null;
        try {
            return (T) getAEGasStack.invoke(null, itemStack);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 从手持气体容器（IGasItem）提取 GasStack 并打包为 ae2fc 假物品. */
    @Nullable
    public static ItemStack packGasFromItem(ItemStack stack) {
        init();
        if (!Ae2fcFluidHelper.isLoaded() || stack == null || stack.isEmpty()) return null;
        try {
            Class<?> gasItemClass = Class.forName("mekanism.api.gas.IGasItem");
            if (!gasItemClass.isInstance(stack.getItem())) return null;
            Object gasStack = gasItemClass.getMethod("getGas", ItemStack.class).invoke(stack.getItem(), stack);
            return gasStack == null ? null : packGas2Drops(gasStack);
        } catch (Exception ignored) {
            return null;
        }
    }
}
