package com.github.aeddddd.ae2enhanced.verification;

import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartedEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppedEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Paths;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 旧 integrationTest 入口：仍由 ae2e.integration.mode 选择 write/verify，
 * 保留 INTEGRATION_* marker 与 TSV/properties；状态机在 {@link CraftingIntegrationVerifier}。
 */
@Mod(
        modid = IntegrationMod.MOD_ID,
        name = "AE2Enhanced Real Grid Integration Verification",
        version = "1.0",
        dependencies = "required-after:ae2enhanced",
        acceptableRemoteVersions = "*"
)
public final class IntegrationMod {
    public static final String MOD_ID = "ae2enhancedintegration";

    private static final Logger LOGGER = LogManager.getLogger(MOD_ID);
    private static final AtomicBoolean CHECKS_PASSED = new AtomicBoolean();
    private static final AtomicBoolean SHUTDOWN_REQUESTED = new AtomicBoolean();
    private static final AtomicBoolean STOPPING_OBSERVED = new AtomicBoolean();
    private static final AtomicBoolean FINISHED = new AtomicBoolean();

    private String mode;
    private CraftingIntegrationVerifier verifier;
    private ScheduledExecutorService watchdog;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        mode = System.getProperty("ae2e.integration.mode", "");
        if (!mode.equals("write") && !mode.equals("verify")) {
            return;
        }
        CraftingIntegrationVerifier.registerRecipes();
        MinecraftForge.EVENT_BUS.register(this);
        long timeout = Long.getLong("ae2e.integration.watchdogSeconds", 300L);
        watchdog = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "AE2E integration watchdog");
            thread.setDaemon(true);
            return thread;
        });
        watchdog.schedule(() -> {
            if (FINISHED.compareAndSet(false, true)) {
                String stage = verifier == null ? "unknown" : verifier.stageName();
                LOGGER.error("INTEGRATION_FAIL: watchdog timed out after {} seconds in stage {}", timeout, stage);
                FMLCommonHandler.instance().exitJava(2, true);
            }
        }, timeout, TimeUnit.SECONDS);
    }

    @Mod.EventHandler
    public void serverStarted(FMLServerStartedEvent event) {
        if (mode == null || mode.isEmpty()) {
            return;
        }
        WorldServer world = FMLCommonHandler.instance().getMinecraftServerInstance().worlds[0];
        try {
            verifier = new CraftingIntegrationVerifier(CraftingIntegrationVerifier.Mode.from(mode), world,
                    Paths.get("").toAbsolutePath());
            verifier.start();
        } catch (Throwable throwable) {
            LOGGER.error("INTEGRATION_FAIL: verifier start failed", throwable);
            FMLCommonHandler.instance().exitJava(2, true);
        }
    }

    @Mod.EventHandler
    public void serverStopping(FMLServerStoppingEvent event) {
        if (mode != null && !mode.isEmpty()) {
            STOPPING_OBSERVED.set(true);
        }
        if (verifier != null) {
            verifier.logStoppingSnapshot();
        }
    }

    @Mod.EventHandler
    public void serverStopped(FMLServerStoppedEvent event) {
        if (mode == null || mode.isEmpty() || !FINISHED.compareAndSet(false, true)) {
            return;
        }
        if (watchdog != null) {
            watchdog.shutdownNow();
        }
        boolean knownDefect = verifier != null && verifier.isKnownDefect();
        if (CHECKS_PASSED.get() && SHUTDOWN_REQUESTED.get() && STOPPING_OBSERVED.get()) {
            LOGGER.info(mode.equals("verify") ? "INTEGRATION_PASS" : "INTEGRATION_WRITE_PASS");
        } else if (!knownDefect) {
            LOGGER.error("INTEGRATION_FAIL: server stopped without successful {} stages", mode);
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || verifier == null || verifier.isDone() || FINISHED.get()) {
            return;
        }
        verifier.tick();
        if (verifier.isDone()) {
            CHECKS_PASSED.set(verifier.isPassed());
            SHUTDOWN_REQUESTED.set(true);
            requestShutdown();
        }
    }

    private static void requestShutdown() {
        net.minecraft.server.MinecraftServer server = FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server != null) {
            server.addScheduledTask(server::initiateShutdown);
        }
    }
}
