package com.github.aeddddd.ae2enhanced.terminal;

import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 资源终端动作包的线格式键与额外 NBT 复制语义. */
class ResourceTerminalActionsTest {

    @Test
    void payloadCarriesResourceActionAndAmount() {
        NBTTagCompound payload = ResourceTerminalActions.buildPayload(
                "energy", ResourceTerminalActions.ACTION_EXTRACT, 1_000_000L, null);

        assertEquals("energy", payload.getString("Resource"));
        assertEquals("extract", payload.getString("Action"));
        assertEquals(1_000_000L, payload.getLong("Amount"));
    }

    @Test
    void extraNbtIsCopiedWithoutMutatingCaller() {
        NBTTagCompound extra = new NBTTagCompound();
        extra.setBoolean("TargetEnergy", true);

        NBTTagCompound payload = ResourceTerminalActions.buildPayload(
                "energy", ResourceTerminalActions.ACTION_WORK, 0L, extra);

        assertTrue(payload.getBoolean("TargetEnergy"));
        assertFalse(extra.hasKey("Resource"));
        assertFalse(extra.hasKey("Action"));
        assertFalse(extra.hasKey("Amount"));
    }
}
