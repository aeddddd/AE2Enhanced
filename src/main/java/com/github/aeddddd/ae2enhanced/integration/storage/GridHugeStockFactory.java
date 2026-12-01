package com.github.aeddddd.ae2enhanced.integration.storage;

import appeng.api.AEApi;
import appeng.api.networking.IGrid;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.storage.*;
import com.github.aeddddd.ae2enhanced.tile.TileHyperdimensionalController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 主线程上把网格及超维度来源装配为统一的整单预提端口。 */
public final class GridHugeStockFactory {
    private GridHugeStockFactory() {
    }

    public static HugeStockSource fromGrid(IGrid grid) {
        IStorageGrid storage = grid.getCache(IStorageGrid.class);
        IMEMonitor<IAEItemStack> inventory = storage.getInventory(
                AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class));
        Map<ResourceKey, HugeCount> exact = new TreeMap<>();
        List<HugeStockSource> exactSources = new ArrayList<>();
        for (appeng.api.networking.IGridNode node : grid.getMachines(TileHyperdimensionalController.class)) {
            if (!(node.getMachine() instanceof TileHyperdimensionalController)) continue;
            TileHyperdimensionalController tile = (TileHyperdimensionalController) node.getMachine();
            ItemStorageAdapter adapter = tile.getItemAdapter();
            if (adapter == null) continue;
            exactSources.add(adapter);
            for (Map.Entry<ItemDescriptor, HugeCount> entry : adapter.hugeStockSnapshot().entrySet()) {
                ResourceKey key = ResourceKey.of(entry.getKey().toItemStack());
                exact.merge(key, entry.getValue(), HugeCount::add);
            }
        }
        return new AeHugeStockSource(inventory, exact, exactSources);
    }
}
