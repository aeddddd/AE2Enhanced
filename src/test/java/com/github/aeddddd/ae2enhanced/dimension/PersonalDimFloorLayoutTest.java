package com.github.aeddddd.ae2enhanced.dimension;

import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PersonalDimFloorLayoutTest {
    @Test
    void defaultsAndLayerYMatchExistingSingleFloorWorlds() {
        PersonalDimFloorLayout layout = new PersonalDimFloorLayout();
        assertEquals(1, layout.floorCount);
        assertTrue(layout.roadEnabled);
        assertEquals(5, layout.roadChunks);
        assertEquals(65, PersonalDimFloorLayout.layerY(65, 0));
        assertEquals(81, PersonalDimFloorLayout.layerY(65, 1));
    }

    @Test
    void clampsFloorCountAndRoadRange() {
        PersonalDimFloorLayout layout = new PersonalDimFloorLayout();
        layout.floorCount = 999;
        layout.roadChunks = 999;
        layout.clamp(65);
        assertEquals(12, layout.floorCount);
        assertEquals(14, layout.roadChunks);
        layout.floorCount = 0;
        layout.roadChunks = 0;
        layout.clamp(65);
        assertEquals(1, layout.floorCount);
        assertEquals(1, layout.roadChunks);
    }

    @Test
    void nbtRoundTripRetainsLayout() {
        PersonalDimFloorLayout layout = new PersonalDimFloorLayout();
        layout.floorCount = 4;
        layout.roadEnabled = false;
        layout.roadChunks = 7;
        PersonalDimFloorLayout restored = new PersonalDimFloorLayout();
        restored.readFromNBT(layout.writeToNBT());
        assertEquals(4, restored.floorCount);
        assertFalse(restored.roadEnabled);
        assertEquals(7, restored.roadChunks);
    }

    @Test
    void missingLayoutNbtKeepsDefaults() {
        PersonalDimFloorLayout restored = new PersonalDimFloorLayout();
        restored.readFromNBT(new NBTTagCompound());
        assertEquals(1, restored.floorCount);
        assertTrue(restored.roadEnabled);
        assertEquals(5, restored.roadChunks);
    }
}
