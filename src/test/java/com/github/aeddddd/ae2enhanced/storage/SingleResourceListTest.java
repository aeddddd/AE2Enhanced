package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.storage.data.IItemList;
import com.github.aeddddd.ae2enhanced.storage.energy.AEEnergyStack;
import com.github.aeddddd.ae2enhanced.storage.energy.EnergyStorageChannel;
import com.github.aeddddd.ae2enhanced.storage.energy.IAEEnergyStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SingleResourceListTest {
    @Test
    void repeatedNetworkScansReplaceAmountsAndRemoveDisconnectedStorage() {
        IItemList<IAEEnergyStack> list = new EnergyStorageChannel().createList();
        list.addStorage(AEEnergyStack.create(300));
        list.resetStatus();
        list.addStorage(AEEnergyStack.create(70));
        list.addStorage(AEEnergyStack.create(30));
        assertEquals(100L, list.getFirstItem().getStackSize());
        list.resetStatus();
        assertTrue(list.isEmpty());
    }
}
