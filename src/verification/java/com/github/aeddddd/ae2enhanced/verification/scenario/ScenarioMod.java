package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.github.aeddddd.ae2enhanced.verification.CraftingIntegrationVerifier;
import net.minecraft.server.MinecraftServer;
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

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** 场景套件的服务端入口；结果以 JSON 为准，日志只作辅助。 */
@Mod(
        modid = ScenarioMod.MOD_ID,
        name = "AE2Enhanced Scenario Verification",
        version = "1.0",
        dependencies = "required-after:ae2enhanced",
        acceptableRemoteVersions = "*"
)
public final class ScenarioMod {
    public static final String MOD_ID = "ae2enhancedscenario";

    private static final Logger LOGGER = LogManager.getLogger(MOD_ID);
    private static final AtomicBoolean FINISHED = new AtomicBoolean();

    private ScheduledExecutorService watchdog;
    private long watchdogSeconds;
    private ScenarioManifest manifest;
    private ScenarioDriver driver;
    private String phaseId;
    private Path resultPath;
    private volatile boolean lifecyclePending;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        if (!Boolean.getBoolean("ae2e.scenario.enabled")) {
            return;
        }
        try {
            resultPath = Paths.get(requiredProperty("ae2e.scenario.result")).toAbsolutePath();
            manifest = ScenarioManifest.read(Paths.get(requiredProperty("ae2e.scenario.file")));
            if (usesVerifier(manifest, CraftingIntegrationVerifier.VERIFIER_ID)) {
                CraftingIntegrationVerifier.registerRecipes();
            }
            if (usesVerifier(manifest, AssemblyExecutionPerfVerifier.REAL_ID)
                    || usesVerifier(manifest, AssemblyExecutionPerfVerifier.FLUID_ID)) {
                AssemblyExecutionPerfVerifier.registerRecipes();
            }
            phaseId = requiredProperty("ae2e.scenario.phase");
            Path evidenceDir = Paths.get(requiredProperty("ae2e.scenario.evidenceDir")).toAbsolutePath();
            driver = new ScenarioDriver(manifest, phaseId, resultPath, evidenceDir);
            watchdogSeconds = longProperty("ae2e.scenario.watchdogSeconds", 300L);
            if (watchdogSeconds <= 0L) {
                throw new IllegalArgumentException("ae2e.scenario.watchdogSeconds must be positive");
            }
            watchdog = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "AE2E scenario watchdog");
                thread.setDaemon(true);
                return thread;
            });
            // 覆盖 started + stopping + stopped 整个 phase；只有最终结果写盘或 timeout 才结束。
            watchdog.schedule(this::onTimeout, watchdogSeconds, TimeUnit.SECONDS);
            MinecraftForge.EVENT_BUS.register(this);
        } catch (Throwable throwable) {
            String message = "preInit failed: " + describe(throwable);
            LOGGER.error("SCENARIO_FAIL: {}", message, throwable);
            writeFallbackError(message);
        }
    }

    @Mod.EventHandler
    public void serverStarted(FMLServerStartedEvent event) {
        if (!Boolean.getBoolean("ae2e.scenario.enabled")) {
            return;
        }
        if (driver == null) {
            if (FINISHED.compareAndSet(false, true)) {
                writeFallbackError("serverStarted failed: scenario driver was not initialized");
            }
            requestShutdown();
            return;
        }
        boolean lifecycle;
        try {
            lifecycle = driver.requiresLifecycle();
            lifecyclePending = lifecycle;
            driver.runStarted();
        } catch (Throwable throwable) {
            String message = "serverStarted failed: " + describe(throwable);
            LOGGER.error("SCENARIO_FAIL: {}", message, throwable);
            lifecyclePending = false;
            if (FINISHED.compareAndSet(false, true)) {
                writeFallbackError(message);
            }
            requestShutdown();
            return;
        }
        if (driver.isPending()) {
            LOGGER.info("SCENARIO_ASYNC waiting for server ticks phase={} lifecycle={}", phaseId, lifecycle);
            return;
        }
        if (lifecycle) {
            LOGGER.info("SCENARIO_LIFECYCLE waiting for serverStopping/serverStopped phase={}", phaseId);
            requestShutdown();
            return;
        }
        if (FINISHED.compareAndSet(false, true)) {
            write(driver.result());
        }
        requestShutdown();
    }

    /** 异步 phase 的唯一推进点；完成后写结果并请求关服。 */
    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (driver == null || FINISHED.get() || !Boolean.getBoolean("ae2e.scenario.enabled")) {
            return;
        }
        if (event.phase == TickEvent.Phase.START) {
            driver.tickStart();
            return;
        }
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (!driver.isPending()) {
            return;
        }
        boolean done;
        try {
            done = driver.tick();
        } catch (Throwable throwable) {
            String message = "server tick failed: " + describe(throwable);
            LOGGER.error("SCENARIO_FAIL: {}", message, throwable);
            if (FINISHED.compareAndSet(false, true)) {
                writeFallbackError(message);
            }
            requestShutdown();
            return;
        }
        if (!done) {
            return;
        }
        if (lifecyclePending) {
            LOGGER.info("SCENARIO_LIFECYCLE waiting for serverStopping/serverStopped phase={}", phaseId);
            requestShutdown();
            return;
        }
        if (FINISHED.compareAndSet(false, true)) {
            write(driver.result());
        }
        requestShutdown();
    }

    @Mod.EventHandler
    public void serverStopping(FMLServerStoppingEvent event) {
        if (!Boolean.getBoolean("ae2e.scenario.enabled") || driver == null) {
            return;
        }
        try {
            driver.runStopping();
        } catch (Throwable throwable) {
            LOGGER.error("SCENARIO_FAIL: serverStopping assertions failed", throwable);
        }
    }

    @Mod.EventHandler
    public void serverStopped(FMLServerStoppedEvent event) {
        if (!Boolean.getBoolean("ae2e.scenario.enabled")) {
            return;
        }
        if (watchdog != null) {
            watchdog.shutdownNow();
        }
        if (!lifecyclePending) {
            confirmLegacyResult();
            return;
        }
        if (!FINISHED.compareAndSet(false, true)) {
            return;
        }
        try {
            if (driver == null) {
                writeFallbackError("serverStopped arrived without an initialized scenario driver");
                return;
            }
            driver.runStopped();
            write(driver.result());
        } catch (Throwable throwable) {
            String message = "serverStopped failed: " + describe(throwable);
            LOGGER.error("SCENARIO_FAIL: {}", message, throwable);
            writeFallbackError(message);
        }
    }

    private void confirmLegacyResult() {
        if (resultPath == null) {
            LOGGER.error("SCENARIO_FAIL: no result path was configured");
            return;
        }
        try {
            if (!Files.isRegularFile(resultPath) && FINISHED.compareAndSet(false, true)) {
                writeFallbackError("server stopped before the scenario result was written");
            }
        } catch (Throwable throwable) {
            LOGGER.error("SCENARIO_FAIL: serverStopped could not confirm the result file", throwable);
        }
    }

    private void onTimeout() {
        if (!FINISHED.compareAndSet(false, true)) {
            return;
        }
        String message = "scenario phase timed out after " + watchdogSeconds + " seconds";
        LOGGER.error("SCENARIO_FAIL: {}", message);
        ScenarioPhaseResult result = driver != null
                ? driver.timeout(message)
                : ScenarioPhaseResult.error(manifest, phaseId, "unknown", System.currentTimeMillis(), message);
        write(result);
        FMLCommonHandler.instance().exitJava(2, true);
    }

    private void writeFallbackError(String message) {
        if (resultPath == null) {
            return;
        }
        write(ScenarioPhaseResult.error(manifest, phaseId, "unknown", System.currentTimeMillis(), message));
    }

    private void write(ScenarioPhaseResult result) {
        if (resultPath == null) {
            LOGGER.error("SCENARIO_FAIL: cannot write result without ae2e.scenario.result");
            return;
        }
        try {
            ScenarioResultWriter.write(resultPath, result);
            LOGGER.info("SCENARIO_RESULT status={} phase={} path={}",
                    result.status, result.phase, resultPath);
        } catch (Throwable throwable) {
            LOGGER.error("SCENARIO_FAIL: could not write result to {}", resultPath, throwable);
        }
    }

    private static void requestShutdown() {
        MinecraftServer server = FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server != null && !server.isServerStopped()) {
            server.addScheduledTask(server::initiateShutdown);
        }
    }

    private static boolean usesVerifier(ScenarioManifest manifest, String id) {
        if (manifest.phases == null) {
            return false;
        }
        for (ScenarioManifest.Phase phase : manifest.phases) {
            if (phase == null) {
                continue;
            }
            if (hasVerifier(phase.setup, id) || hasVerifier(phase.actions, id)
                    || hasVerifier(phase.asserts, id) || hasVerifier(phase.stopping, id)
                    || hasVerifier(phase.stopped, id)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasVerifier(List<ScenarioManifest.Verb> verbs, String id) {
        if (verbs == null) {
            return false;
        }
        for (ScenarioManifest.Verb verb : verbs) {
            if (verb != null && "run_verifier".equals(verb.op) && id.equals(verb.id)) {
                return true;
            }
        }
        return false;
    }

    private static String requiredProperty(String name) {
        String value = System.getProperty(name);
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("missing system property " + name);
        }
        return value;
    }

    private static long longProperty(String name, long defaultValue) {
        String value = System.getProperty(name);
        if (value == null) {
            return defaultValue;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be an integer", exception);
        }
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }
}
