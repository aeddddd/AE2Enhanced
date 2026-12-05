package com.github.aeddddd.ae2enhanced.verification;

import appeng.api.config.Actionable;
import appeng.api.storage.IMEInventoryHandler;
import com.github.aeddddd.ae2enhanced.config.BootConfig;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HyperdimensionalStorageFile;
import com.github.aeddddd.ae2enhanced.storage.HyperdimensionalStorageManager;
import com.github.aeddddd.ae2enhanced.storage.IStorageAdapter;
import com.github.aeddddd.ae2enhanced.storage.energy.AEEnergyStack;
import com.github.aeddddd.ae2enhanced.storage.energy.IAEEnergyStack;
import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.LogManager;

import java.io.File;
import java.util.UUID;

/** A1 写入、B 禁用、A2 重启用的真实能源通道持久化验收。 */
public final class StorageChannelVerifier {
    public static final UUID NEXUS_ID = UUID.fromString("12345678-1234-1234-1234-123456789abc");
    public static final long EXPECTED_ENERGY = 123456L;

    private StorageChannelVerifier() {
    }

    public static void verify(WorldServer world, String phase) {
        if ("B".equals(phase)) {
            require(!channelEnabled("energy"), "Energy channel was not frozen disabled");
            require(!energyAdapterPresent(world), "Disabled energy channel created an adapter");
            File base = storageFile(world, "energy.bin");
            File wal = storageFile(world, "energy.wal");
            require(base.isFile() || wal.isFile(), "Disabled channel deleted both base and WAL");
            LogManager.getLogger("ae2enhancedsmoke").info(
                    "STORAGE_CHANNEL_PASS phase=B adapter=null base={} wal={}", base.isFile(), wal.isFile());
            return;
        }
        require(channelEnabled("energy"), "Energy channel was not enabled");
        if ("A1".equals(phase)) {
            long remaining = injectEnergy(world, EXPECTED_ENERGY);
            require(remaining == 0L, "Energy injection was not fully accepted");
            require(energyTotal(world).equals(HugeCount.of(EXPECTED_ENERGY)),
                    "Energy count after injection mismatch");
        } else if ("A2".equals(phase)) {
            require(energyTotal(world).equals(HugeCount.of(EXPECTED_ENERGY)),
                    "Re-enabled energy channel did not restore persisted count");
        } else {
            throw new IllegalArgumentException("Unknown storage verification phase " + phase);
        }
        LogManager.getLogger("ae2enhancedsmoke").info("STORAGE_CHANNEL_PASS phase={} count={}",
                phase, energyTotal(world));
    }

    public static boolean channelEnabled(String channel) {
        return BootConfig.current().channelEnabled(channel);
    }

    public static boolean energyAdapterPresent(WorldServer world) {
        HyperdimensionalStorageManager.NexusSession session = HyperdimensionalStorageManager.acquire(world, NEXUS_ID);
        try {
            session.getFile().awaitLoaded();
            return session.getEnergyAdapter() != null;
        } finally {
            HyperdimensionalStorageManager.release(session);
        }
    }

    public static HugeCount energyTotal(WorldServer world) {
        HyperdimensionalStorageManager.NexusSession session = HyperdimensionalStorageManager.acquire(world, NEXUS_ID);
        try {
            session.getFile().awaitLoaded();
            require(channelEnabled("energy"), "Energy channel was not enabled");
            IStorageAdapter adapter = session.getEnergyAdapter();
            require(adapter != null, "Enabled energy channel has no adapter");
            return adapter.getTotalCount();
        } finally {
            HyperdimensionalStorageManager.release(session);
        }
    }

    @SuppressWarnings("unchecked")
    public static long injectEnergy(WorldServer world, long amount) {
        HyperdimensionalStorageManager.NexusSession session = HyperdimensionalStorageManager.acquire(world, NEXUS_ID);
        try {
            session.getFile().awaitLoaded();
            require(channelEnabled("energy"), "Energy channel was not enabled");
            IStorageAdapter adapter = session.getEnergyAdapter();
            require(adapter != null, "Enabled energy channel has no adapter");
            IAEEnergyStack remainder = ((IMEInventoryHandler<IAEEnergyStack>) adapter).injectItems(
                    AEEnergyStack.create(amount), Actionable.MODULATE, null);
            return remainder == null ? 0L : remainder.getStackSize();
        } finally {
            HyperdimensionalStorageManager.release(session);
        }
    }

    @SuppressWarnings("unchecked")
    public static long extractEnergy(WorldServer world, long amount) {
        HyperdimensionalStorageManager.NexusSession session = HyperdimensionalStorageManager.acquire(world, NEXUS_ID);
        try {
            session.getFile().awaitLoaded();
            require(channelEnabled("energy"), "Energy channel was not enabled");
            IStorageAdapter adapter = session.getEnergyAdapter();
            require(adapter != null, "Enabled energy channel has no adapter");
            IAEEnergyStack extracted = ((IMEInventoryHandler<IAEEnergyStack>) adapter).extractItems(
                    AEEnergyStack.create(amount), Actionable.MODULATE, null);
            return extracted == null ? 0L : extracted.getStackSize();
        } finally {
            HyperdimensionalStorageManager.release(session);
        }
    }

    public static File flushEnergy(WorldServer world) {
        return flushEnergyMeasured(world).base;
    }

    public static StorageFlushResult flushEnergyMeasured(WorldServer world) {
        HyperdimensionalStorageManager.NexusSession session = HyperdimensionalStorageManager.acquire(world, NEXUS_ID);
        try {
            session.getFile().awaitLoaded();
            require(channelEnabled("energy"), "Energy channel was not enabled");
            HyperdimensionalStorageFile.IoCycleTimings timings = session.getFile().flushNowForTest();
            return new StorageFlushResult(storageFile(world, "energy.bin"), timings);
        } finally {
            HyperdimensionalStorageManager.release(session);
        }
    }

    public static final class StorageFlushResult {
        public final File base;
        public final HyperdimensionalStorageFile.IoCycleTimings timings;

        private StorageFlushResult(File base, HyperdimensionalStorageFile.IoCycleTimings timings) {
            this.base = base;
            this.timings = timings;
        }
    }

    public static File storageFile(WorldServer world, String name) {
        return new File(world.getSaveHandler().getWorldDirectory(),
                "ae2enhanced/storage/" + NEXUS_ID + "/" + name);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }
}
