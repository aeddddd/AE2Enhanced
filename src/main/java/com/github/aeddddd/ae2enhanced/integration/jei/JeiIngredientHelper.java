package com.github.aeddddd.ae2enhanced.integration.jei;

import com.github.aeddddd.ae2enhanced.item.ItemEssentiaDrop;
import com.github.aeddddd.ae2enhanced.item.ItemRegistry;
import net.minecraft.item.ItemStack;
import thaumcraft.api.aspects.Aspect;
import thaumcraft.api.aspects.AspectList;
import thaumcraft.api.items.ItemsTC;

/**
 * JEI 成分转换工具类.
 * 将 AE2Enhanced 的假物品(流体/气体/源质 drop)转换为 JEI 可识别的实际成分,
 * 支持在终端中直接按 R/U 查询对应流体/气体/源质的配方. 设计复刻 ae2fc CoreModHooks.wrapFluidPacket.
 */
public class JeiIngredientHelper {

    public static Object wrapIngredient(Object obj) {
        if (!(obj instanceof ItemStack)) {
            return obj;
        }
        ItemStack stack = (ItemStack) obj;
        if (stack.isEmpty()) {
            return obj;
        }

        // 源质假物品 -> Thaumcraft crystal essence ItemStack
        if (ItemRegistry.ESSENTIA_DROP != null && stack.getItem() == ItemRegistry.ESSENTIA_DROP) {
            String aspectTag = ItemEssentiaDrop.getAspectTag(stack);
            if (aspectTag != null) {
                Aspect aspect = Aspect.getAspect(aspectTag);
                if (aspect != null && ItemsTC.crystalEssence != null) {
                    ItemStack crystal = new ItemStack(ItemsTC.crystalEssence);
                    ((thaumcraft.api.items.ItemGenericEssentiaContainer) ItemsTC.crystalEssence)
                            .setAspects(crystal, new AspectList().add(aspect, 1));
                    return crystal;
                }
            }
        }

        return obj;
    }
}
