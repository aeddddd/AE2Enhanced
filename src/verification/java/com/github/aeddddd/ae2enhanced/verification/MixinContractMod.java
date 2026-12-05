package com.github.aeddddd.ae2enhanced.verification;

import com.github.aeddddd.ae2enhanced.verification.scenario.MixinContractVerifier;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartedEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppedEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppingEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 旧入口 {@code runMixinContract} / {@code runClientMixinContract} 的薄壳：
 * 生命周期、watchdog、marker 和结果 TSV 保持原样，契约检查委托给
 * {@link MixinContractVerifier}。
 */
@Mod(
        modid = MixinContractMod.MOD_ID,
        name = "AE2Enhanced Mixin Contract Verification",
        version = "1.0",
        dependencies = "required-after:ae2enhanced",
        acceptableRemoteVersions = "*"
)
public final class MixinContractMod {
    public static final String MOD_ID = "ae2enhancedmixincontract";

    private static final Logger LOGGER = LogManager.getLogger(MOD_ID);
    private static final AtomicBoolean CHECKS_PASSED = new AtomicBoolean();
    private static final AtomicBoolean SHUTDOWN_REQUESTED = new AtomicBoolean();
    private static final AtomicBoolean STOPPING_OBSERVED = new AtomicBoolean();
    private static final AtomicBoolean FINISHED = new AtomicBoolean();

    private ScheduledExecutorService watchdog;
    private boolean clientMode;
    private MixinContractVerifier.Report report;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        if (!Boolean.getBoolean("ae2e.mixinContract.enabled")
                && !Boolean.getBoolean("ae2e.mixinContract.client.enabled")) {
            return;
        }
        long timeout = Long.getLong("ae2e.mixinContract.watchdogSeconds", 300L);
        watchdog = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "AE2E mixin contract watchdog");
            thread.setDaemon(true);
            return thread;
        });
        watchdog.schedule(() -> {
            if (FINISHED.compareAndSet(false, true)) {
                LOGGER.error("MIXIN_CONTRACT_FAIL: watchdog timed out after {} seconds", timeout);
                FMLCommonHandler.instance().exitJava(2, true);
            }
        }, timeout, TimeUnit.SECONDS);
    }

    @Mod.EventHandler
    public void postInit(FMLPostInitializationEvent event) {
        if (!Boolean.getBoolean("ae2e.mixinContract.client.enabled")) {
            return;
        }
        clientMode = true;
        runContracts(false);
        if (FINISHED.compareAndSet(false, true)) {
            watchdog.shutdownNow();
            if (report != null && report.passed()) {
                LOGGER.info("MIXIN_CLIENT_CONTRACT_PASS");
                FMLCommonHandler.instance().exitJava(0, true);
            } else {
                LOGGER.error("MIXIN_CLIENT_CONTRACT_FAIL: requiredFailures={}, knownDefects={}",
                        requiredFailures(), knownDefects());
                FMLCommonHandler.instance().exitJava(2, true);
            }
        }
    }

    @Mod.EventHandler
    public void serverStarted(FMLServerStartedEvent event) {
        if (!Boolean.getBoolean("ae2e.mixinContract.enabled")) {
            return;
        }
        clientMode = false;
        runContracts(true);
        if (report != null && report.passed()) {
            CHECKS_PASSED.set(true);
        }
        requestShutdown();
    }

    @Mod.EventHandler
    public void serverStopping(FMLServerStoppingEvent event) {
        if (Boolean.getBoolean("ae2e.mixinContract.enabled")) {
            STOPPING_OBSERVED.set(true);
        }
    }

    @Mod.EventHandler
    public void serverStopped(FMLServerStoppedEvent event) {
        if (!Boolean.getBoolean("ae2e.mixinContract.enabled") || !FINISHED.compareAndSet(false, true)) {
            return;
        }
        if (watchdog != null) {
            watchdog.shutdownNow();
        }
        if (CHECKS_PASSED.get() && SHUTDOWN_REQUESTED.get() && STOPPING_OBSERVED.get()
                && requiredFailures() == 0 && knownDefects() == 0) {
            LOGGER.info("MIXIN_CONTRACT_PASS");
        } else {
            LOGGER.error("MIXIN_CONTRACT_FAIL: server stopped without a complete successful contract run");
        }
    }

    private void runContracts(boolean behaviorProbes) {
        File exportDir = new File(System.getProperty("ae2e.mixinContract.exportDir", ".mixin.out"));
        MixinContractVerifier verifier = new MixinContractVerifier(
                null, exportDir, clientMode ? "client" : "server", behaviorProbes);
        report = verifier.run();
        try {
            Path target = Paths.get("mixin-contract-results.tsv");
            Files.write(target, report.tsvLines(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            report.setupError = "could not write mixin-contract-results.tsv: " + exception.getMessage();
            LOGGER.error("MIXIN_CONTRACT_FAIL: {}", report.setupError, exception);
        }
        if (report.setupError != null) {
            LOGGER.error("MIXIN_CONTRACT_FAIL: {}", report.setupError);
        }
        if (requiredFailures() != 0 || knownDefects() != 0) {
            LOGGER.error("MIXIN_CONTRACT_FAIL: requiredFailures={}, knownDefects={}",
                    requiredFailures(), knownDefects());
        }
    }

    private int requiredFailures() {
        return report == null ? 0 : report.contracts.requiredFailures;
    }

    private int knownDefects() {
        return report == null ? 0 : report.contracts.knownDefects;
    }

    private void requestShutdown() {
        MinecraftServer server = FMLCommonHandler.instance().getMinecraftServerInstance();
        SHUTDOWN_REQUESTED.set(true);
        if (server != null) {
            server.addScheduledTask(server::initiateShutdown);
        }
    }
}
