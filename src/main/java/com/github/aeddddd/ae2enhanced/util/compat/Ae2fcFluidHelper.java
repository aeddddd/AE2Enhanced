package com.github.aeddddd.ae2enhanced.util.compat;

import appeng.api.storage.data.IAEItemStack;
import appeng.fluids.util.AEFluidStack;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.Loader;

import javax.annotation.Nullable;
import java.lang.reflect.Method;

/**
 * ae2fc (AE2 Fluid Crafting) 反射辅助类.
 *
 * <p>由于 ae2fc 是 compileOnly 依赖,所有硬引用必须通过反射,
 * 以避免运行时未安装 ae2fc 时触发 {@link NoClassDefFoundError}.</p>
 */
public class Ae2fcFluidHelper {

    private static final String MODID = "ae2fc";
    private static boolean checked = false;
    private static boolean loaded = false;

    // com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidHelper.packFluid2Drops(FluidStack) -> ItemStack
    private static Method packFluid2DropsMethod;
    // com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidHelper.packFluid2AEDrops(FluidStack) -> IAEItemStack
    private static Method packFluid2AEDropsMethod;

    public static boolean isLoaded() {
        if (!checked) {
            loaded = Loader.isModLoaded(MODID);
            checked = true;
        }
        return loaded;
    }

    private static void initReflection() {
        if (!isLoaded() || packFluid2DropsMethod != null) return;
        try {
            Class<?> fakeFluidsClass = Class.forName("com.glodblock.github.common.item.fake.FakeFluids");
            packFluid2DropsMethod = fakeFluidsClass.getMethod("packFluid2Drops", net.minecraftforge.fluids.FluidStack.class);
            packFluid2AEDropsMethod = fakeFluidsClass.getMethod("packFluid2AEDrops", net.minecraftforge.fluids.FluidStack.class);
        } catch (Exception e) {
            AE2Enhanced.LOGGER.error("[AE2E] Failed to initialize ae2fc reflection.", e);
        }
    }

    /** 是否为 ae2fc 的流体假物品（ItemFluidDrop / ItemFluidPacket）。 */
    public static boolean isFluidDrop(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !isLoaded()) return false;
        String name = stack.getItem().getClass().getName();
        return "com.glodblock.github.common.item.ItemFluidDrop".equals(name)
                || "com.glodblock.github.common.item.ItemFluidPacket".equals(name);
    }

    /** 从 ae2fc 的 ItemFluidDrop / ItemFluidPacket 解析 FluidStack。 */
    @Nullable
    public static FluidStack unpackFluid(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.hasTagCompound()) return null;
        NBTTagCompound tag = stack.getTagCompound();
        if (tag.hasKey("FluidStack", 10)) {
            return FluidStack.loadFluidStackFromNBT(tag.getCompoundTag("FluidStack"));
        }
        if (tag.hasKey("Fluid", 8)) {
            net.minecraftforge.fluids.Fluid fluid = FluidRegistry.getFluid(tag.getString("Fluid"));
            if (fluid == null) return null;
            FluidStack result = new FluidStack(fluid, stack.getCount());
            if (tag.hasKey("FluidTag", 10)) {
                result.tag = tag.getCompoundTag("FluidTag");
            }
            return result;
        }
        return null;
    }

    /** IAEItemStack 版本的 ae2fc 流体解析，保持原 stack size。 */
    @Nullable
    public static appeng.api.storage.data.IAEFluidStack unpackAe2fcFluid(IAEItemStack itemStack) {
        if (itemStack == null) return null;
        FluidStack fluid = unpackFluid(itemStack.createItemStack());
        if (fluid == null) return null;
        AEFluidStack result = AEFluidStack.fromFluidStack(fluid);
        if (result != null) result.setStackSize(itemStack.getStackSize());
        return result;
    }

    /** ae2fc 流体栈本身已是规范形式，原样返回给过滤路径。 */
    public static appeng.api.storage.data.IAEFluidStack canonicalizeFluidStack(
            appeng.api.storage.data.IAEFluidStack stack) {
        return stack;
    }

    public static FluidStack canonicalizeFluidStack(FluidStack stack) {
        return stack;
    }

    @Nullable
    public static ItemStack packFluid2Drops(net.minecraftforge.fluids.FluidStack fluid) {
        initReflection();
        if (packFluid2DropsMethod == null || fluid == null) return null;
        try {
            return (ItemStack) packFluid2DropsMethod.invoke(null, fluid);
        } catch (Exception e) {
            AE2Enhanced.LOGGER.error("[AE2E] Failed to pack fluid to drops.", e);
            return null;
        }
    }

    @Nullable
    public static IAEItemStack packFluid2AEDrops(net.minecraftforge.fluids.FluidStack fluid) {
        initReflection();
        if (packFluid2AEDropsMethod == null || fluid == null) return null;
        try {
            return (IAEItemStack) packFluid2AEDropsMethod.invoke(null, fluid);
        } catch (Exception e) {
            AE2Enhanced.LOGGER.error("[AE2E] Failed to pack fluid to AE drops.", e);
            return null;
        }
    }
}
