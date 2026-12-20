package com.github.aeddddd.ae2enhanced.integration.nae2;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** NAE2 合成请求的 NBT 必须与 AE2 {@code PacketJEIRecipe} + NAE2 的 {@code nae2} 子标签一致。 */
class Nae2CraftIntegrationTest {

    @Test
    void recipeTagUsesAe2WireFormatAndNae2Switches() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
        Map<Integer, List<ItemStack>> inputs = new LinkedHashMap<>();
        inputs.put(0, Arrays.asList(new ItemStack(net.minecraft.init.Items.IRON_INGOT, 2),
                new ItemStack(net.minecraft.init.Items.GOLD_INGOT, 2)));
        inputs.put(4, Collections.singletonList(new ItemStack(net.minecraft.init.Items.DIAMOND, 1)));
        Map<Integer, ItemStack> outputs = new LinkedHashMap<Integer, ItemStack>();
        outputs.put(0, new ItemStack(net.minecraft.init.Blocks.GOLD_BLOCK, 1));

        NBTTagCompound tag = Nae2CraftIntegration.buildRecipeTag(inputs, outputs, true);

        for (int slot = 0; slot < 9; slot++) {
            assertTrue(tag.hasKey("#" + slot), "missing recipe slot #" + slot);
        }
        assertTrue(tag.hasKey("outputs"));
        assertEquals(2, tag.getTagList("#0", 10).tagCount());
        assertEquals(0, tag.getTagList("#1", 10).tagCount());
        assertTrue(Nae2CraftIntegration.hasCraftTagForTest(tag));
        assertTrue(tag.getCompoundTag("nae2").getBoolean("autoStart"));

        NBTTagCompound noAuto = Nae2CraftIntegration.buildRecipeTag(inputs, outputs, false);
        assertFalse(noAuto.getCompoundTag("nae2").getBoolean("autoStart"));
        assertTrue(Nae2CraftIntegration.hasCraftTagForTest(noAuto));
    }

    @Test
    void absentNae2DoesNotClaimAvailability() {
        // 当前测试环境没有 NAE2 jar：路径必须明确报告不可用，而不是伪造成功。
        assertFalse(Nae2CraftIntegration.isAvailable());
        assertFalse(Nae2CraftIntegration.sendCraftRequest(
                new LinkedHashMap<>(), new LinkedHashMap<>(), false));
    }
}
