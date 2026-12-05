package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.github.aeddddd.ae2enhanced.config.BootConfig;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.integration.BootstrapCapabilities;
import com.github.aeddddd.ae2enhanced.integration.RuntimeIntegrationRegistry;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.verification.CentralScopeVerifier;
import com.github.aeddddd.ae2enhanced.verification.StorageChannelVerifier;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.IForgeRegistry;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 读取 manifest、执行受控动词并生成阶段结果；不依赖日志 marker。 */
public final class ScenarioDriver {
    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedscenario");
    private static final String ENERGY = "energy";
    private static final String BOOT_CONFIG_CHANNEL_PREFIX = "bootconfig.channel.";

    private final ScenarioManifest manifest;
    private final String phaseId;
    private final Path resultPath;
    private final Path evidenceDir;
    private final long startedAtMillis;
    private final List<String> verbEvidence = Collections.synchronizedList(new ArrayList<String>());
    private final List<AssertionResult> assertions = new ArrayList<>();
    private final Map<String, Object> worldInfo = new LinkedHashMap<>();

    private final List<QueuedVerb> pendingVerbs = new ArrayList<>();
    private int pendingIndex;

    private boolean started;
    private boolean complete;
    private boolean stoppingRan;
    private WorldServer world;
    private String error;
    private String worldRoot;
    private String scopeId;
    private CentralScopeVerifier scopeVerifier;
    private ScenarioVerifier activeVerifier;
    private String activeVerifierId;
    private boolean verifierAssertionsCollected;
    private int awaitTicksTotal;
    private int awaitTicksRemaining;
    private String awaitVerifierId;
    private String awaitConditionName;
    private long awaitConditionElapsed;
    private Long awaitConditionTimeoutTicks;

    public ScenarioDriver(ScenarioManifest manifest, String phaseId, Path resultPath, Path evidenceDir) {
        this.manifest = manifest;
        this.phaseId = phaseId;
        this.resultPath = resultPath;
        this.evidenceDir = evidenceDir;
        this.startedAtMillis = System.currentTimeMillis();
    }

    /** 声明了 stopping/stopped 的 phase 需要等真实关服事件，而不是 started 后立即写结果。 */
    public boolean requiresLifecycle() {
        ScenarioManifest.Phase phase = manifest.phase(phaseId);
        return phase != null && (hasVerbs(phase.stopping) || hasVerbs(phase.stopped));
    }

    /** serverStarted：requirements + setup/actions/asserts；遇到 await 时由 tick() 续跑。 */
    public synchronized void runStarted() {
        if (started) {
            throw new IllegalStateException("started phase already ran");
        }
        started = true;
        ScenarioManifest.Phase phase = manifest.phase(phaseId);
        try {
            MinecraftServer server = FMLCommonHandler.instance().getMinecraftServerInstance();
            if (server == null || server.worlds == null || server.worlds.length == 0 || server.worlds[0] == null) {
                throw new IllegalStateException("dedicated server overworld is unavailable");
            }
            world = server.worlds[0];
            applyWorldContract(assertions);
            if (phase == null) {
                throw new IllegalArgumentException("phase " + phaseId + " is not declared by scenario " + manifest.id);
            }
            runRequiredMods(assertions);
            if (countStatus(assertions) == ScenarioStatus.PASS) {
                enqueue("setup", phase.setup);
                enqueue("actions", phase.actions);
                enqueue("asserts", phase.asserts);
                processQueue();
            } else {
                complete = true;
            }
        } catch (Throwable throwable) {
            error = describe(throwable);
            assertions.add(AssertionResult.error("driver", error, null));
            complete = true;
            LOGGER.error("[AE2E] scenario {} phase {} failed: {}", manifest.id, phaseId, error, throwable);
        }
    }

    /** 异步 phase 是否还在等待 tick/await。 */
    public boolean isPending() {
        return started && !complete;
    }

    public synchronized void tickStart() {
        if (started && !complete && activeVerifier != null && !activeVerifier.isDone()) {
            activeVerifier.tickStart();
        }
    }

    /** 由服务端 tick 推进 verifier 与 await；返回 true 表示 phase 结果可以写盘。 */
    public synchronized boolean tick() {
        if (!started || complete) {
            return complete;
        }
        try {
            if (activeVerifier != null && !activeVerifier.isDone()) {
                activeVerifier.tick();
            }
            if (activeVerifier != null && activeVerifier.isDone()) {
                collectVerifierAssertions();
            }
            if (activeVerifier != null && verifierFailed()) {
                complete = true;
                return true;
            }
            if (awaitTicksRemaining > 0) {
                awaitTicksRemaining--;
                if (awaitTicksRemaining > 0) {
                    return false;
                }
                assertions.add(AssertionResult.pass("await_ticks",
                        "awaited " + awaitTicksTotal + " server ticks",
                        "ticks=" + awaitTicksTotal, "ticks=" + awaitTicksTotal));
            }
            if (awaitConditionName != null) {
                awaitConditionElapsed++;
                if (conditionMet()) {
                    assertions.add(AssertionResult.pass("await_condition",
                            "condition satisfied: verifier=" + awaitVerifierId + " condition=" + awaitConditionName,
                            "satisfied", "satisfied"));
                    clearAwaitCondition();
                } else if (complete) {
                    return true;
                } else if (awaitConditionTimeoutTicks != null
                        && awaitConditionElapsed > awaitConditionTimeoutTicks) {
                    assertions.add(AssertionResult.fail("await_condition",
                            "condition timed out: verifier=" + awaitVerifierId + " condition=" + awaitConditionName,
                            "<= " + awaitConditionTimeoutTicks + " ticks", awaitConditionElapsed + " ticks"));
                    complete = true;
                    return true;
                } else {
                    return false;
                }
            }
            processQueue();
        } catch (Throwable throwable) {
            String message = "tick failed: " + describe(throwable);
            assertions.add(AssertionResult.error("driver", message, null));
            complete = true;
            LOGGER.error("[AE2E] scenario {} phase {} {}", manifest.id, phaseId, message, throwable);
        }
        return complete;
    }

    /** serverStopping：执行 phase 的 stopping 断言。 */
    public synchronized void runStopping() {
        ScenarioManifest.Phase phase = manifest.phase(phaseId);
        if (phase == null || !hasVerbs(phase.stopping)) {
            return;
        }
        stoppingRan = true;
        try {
            runVerbs("stopping", phase.stopping, world, assertions);
        } catch (Throwable throwable) {
            String message = "stopping verbs failed: " + describe(throwable);
            assertions.add(AssertionResult.error("stopping", message, null));
            LOGGER.error("[AE2E] scenario {} phase {} {}", manifest.id, phaseId, message, throwable);
        }
    }

    /** serverStopped：执行 stopped 断言，并检查 stopping 事件确实发生过。 */
    public synchronized void runStopped() {
        ScenarioManifest.Phase phase = manifest.phase(phaseId);
        if (phase == null) {
            return;
        }
        if (hasVerbs(phase.stopping) && !stoppingRan) {
            assertions.add(AssertionResult.error("stopping",
                    "serverStopping was not observed before serverStopped (expected=observed actual=missing)", null));
        }
        try {
            runVerbs("stopped", phase.stopped, world, assertions);
        } catch (Throwable throwable) {
            String message = "stopped verbs failed: " + describe(throwable);
            assertions.add(AssertionResult.error("stopped", message, null));
            LOGGER.error("[AE2E] scenario {} phase {} {}", manifest.id, phaseId, message, throwable);
        }
    }

    /** 合并 started/stopping/stopped 断言，生成最终结果。 */
    public synchronized ScenarioPhaseResult result() {
        collectVerifierAssertions();
        List<String> evidence = new ArrayList<>();
        collectEvidence(world, manifest.phase(phaseId), evidence);
        ScenarioStatus status = countStatus(assertions);
        return new ScenarioPhaseResult(manifest.id, manifest.module, manifest.tier, phaseId, status,
                worldId(manifest), worldInfo, worldRoot, scopeId,
                Instant.ofEpochMilli(startedAtMillis).toString(),
                Math.max(0L, System.currentTimeMillis() - startedAtMillis),
                AE2Enhanced.VERSION, artifacts(evidence), worldIdPolicy(), readModHashes(), metrics(),
                assertions, evidence, error);
    }

    public synchronized ScenarioPhaseResult timeout(String message) {
        collectVerifierAssertions();
        List<AssertionResult> merged = new ArrayList<>(assertions);
        merged.add(new AssertionResult("driver", ScenarioStatus.TIMEOUT, message, null, null));
        List<String> evidence = new ArrayList<>();
        collectEvidence(world, manifest.phase(phaseId), evidence);
        return new ScenarioPhaseResult(manifest.id, manifest.module, manifest.tier, phaseId,
                ScenarioStatus.TIMEOUT, worldId(manifest), worldInfo, worldRoot, scopeId,
                Instant.ofEpochMilli(startedAtMillis).toString(),
                Math.max(0L, System.currentTimeMillis() - startedAtMillis),
                AE2Enhanced.VERSION, artifacts(evidence), worldIdPolicy(), readModHashes(), metrics(),
                merged, evidence, message);
    }

    private String worldIdPolicy() {
        String policy = manifest.worldIdPolicy;
        return policy == null || policy.trim().isEmpty() ? "same" : policy.trim();
    }

    private Map<String, String> readModHashes() {
        Map<String, String> hashes = new LinkedHashMap<>();
        Path file = launchDir().resolve("mods-sha256.txt");
        if (!Files.isRegularFile(file)) {
            return hashes;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                int split = trimmed.indexOf("  ");
                if (split <= 0 || split + 2 >= trimmed.length()) {
                    continue;
                }
                hashes.put(trimmed.substring(0, split), trimmed.substring(split + 2).trim());
            }
        } catch (Throwable throwable) {
            LOGGER.warn("[AE2E] could not read mods-sha256.txt: {}", describe(throwable));
        }
        return hashes;
    }

    private List<String> artifacts(List<String> evidence) {
        List<String> artifacts = new ArrayList<>();
        for (String entry : evidence) {
            int separator = entry.indexOf(':');
            if (separator > 0 && separator + 1 < entry.length()) {
                artifacts.add(entry.substring(separator + 1));
            }
        }
        addArtifactIfExists(launchDir().resolve("mods-sha256.txt"), artifacts);
        addArtifactIfExists(launchDir().resolve("logs/latest.log"), artifacts);
        return artifacts;
    }

    private static void addArtifactIfExists(Path path, List<String> artifacts) {
        if (Files.isRegularFile(path)) {
            String value = path.toAbsolutePath().toString();
            if (!artifacts.contains(value)) {
                artifacts.add(value);
            }
        }
    }

    private Map<String, Object> metrics() {
        int passed = 0;
        for (AssertionResult assertion : assertions) {
            if (assertion.status == ScenarioStatus.PASS) {
                passed++;
            }
        }
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("assertions", assertions.size());
        metrics.put("assertionsPassed", passed);
        metrics.put("phaseCount", manifest.phases == null ? 0 : manifest.phases.size());
        ScenarioManifest.Phase phase = manifest.phase(phaseId);
        metrics.put("freshJvm", phase == null || phase.jvm == null
                ? true : !"reuse".equalsIgnoreCase(phase.jvm));
        return metrics;
    }

    private void applyWorldContract(List<AssertionResult> assertions) {
        ScenarioManifest.World spec = manifest.world == null ? new ScenarioManifest.World() : manifest.world;
        String requestedBase = spec.base == null || spec.base.trim().isEmpty()
                ? "void" : spec.base.trim().toLowerCase(Locale.ROOT);
        WorldType type = world.getWorldInfo().getTerrainType();
        boolean flat = type == WorldType.FLAT;
        String actualType = type == null ? "unknown" : String.valueOf(type.getName());
        String actualBase = flat ? "void" : "default";
        boolean baseMatches = "default".equals(requestedBase)
                ? !flat
                : ("void".equals(requestedBase) || "flat".equals(requestedBase)) && flat;
        assertions.add(baseMatches
                ? AssertionResult.pass("world.base",
                        "world.base=" + requestedBase + " matches actual worldType=" + actualType,
                        requestedBase, actualBase)
                : AssertionResult.fail("world.base",
                        "world.base=" + requestedBase + " but actual worldType=" + actualType,
                        requestedBase, actualBase));
        worldInfo.put("requestedBase", requestedBase);
        worldInfo.put("actualBase", actualBase);
        worldInfo.put("worldType", actualType);
        worldInfo.put("generatorOptions", nullSafe(world.getWorldInfo().getGeneratorOptions()));
        worldInfo.put("seed", world.getSeed());
        if (spec.seed != 0L) {
            boolean seedMatches = world.getSeed() == spec.seed;
            assertions.add(seedMatches
                    ? AssertionResult.pass("world.seed", "world seed matches manifest seed",
                            Long.toString(spec.seed), Long.toString(world.getSeed()))
                    : AssertionResult.fail("world.seed", "world seed diverged from manifest seed",
                            Long.toString(spec.seed), Long.toString(world.getSeed())));
        }

        Map<String, Object> rules = new LinkedHashMap<>();
        rules.put("doDaylightCycle", Boolean.FALSE);
        rules.put("doWeatherCycle", Boolean.FALSE);
        rules.put("doMobSpawning", Boolean.FALSE);
        rules.put("keepInventory", Boolean.TRUE);
        if (spec.gamerules != null) {
            rules.putAll(spec.gamerules);
        }
        Map<String, Object> appliedRules = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : rules.entrySet()) {
            String name = entry.getKey();
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            if (!world.getGameRules().hasRule(name)) {
                assertions.add(AssertionResult.fail("world.gamerule",
                        "unknown gamerule declared by manifest: " + name, "known gamerule", name));
                continue;
            }
            String value = String.valueOf(entry.getValue());
            world.getGameRules().setOrCreateGameRule(name, value);
            appliedRules.put(name, value);
        }
        worldInfo.put("gamerules", appliedRules);

        int time = spec.time == 0 ? 6000 : spec.time;
        world.setWorldTime(time);
        worldInfo.put("time", world.getWorldTime());

        String weather = spec.weather == null || spec.weather.trim().isEmpty()
                ? "clear" : spec.weather.trim().toLowerCase(Locale.ROOT);
        WorldInfo info = world.getWorldInfo();
        if ("clear".equals(weather)) {
            info.setCleanWeatherTime(1_000_000);
            info.setRainTime(0);
            info.setThunderTime(0);
            info.setRaining(false);
            info.setThundering(false);
        } else if ("rain".equals(weather)) {
            info.setCleanWeatherTime(0);
            info.setRainTime(12_000);
            info.setThunderTime(0);
            info.setRaining(true);
            info.setThundering(false);
        } else if ("thunder".equals(weather)) {
            info.setCleanWeatherTime(0);
            info.setRainTime(12_000);
            info.setThunderTime(12_000);
            info.setRaining(true);
            info.setThundering(true);
        } else {
            assertions.add(AssertionResult.fail("world.weather",
                    "unsupported world.weather '" + spec.weather + "'", "clear|rain|thunder", weather));
        }
        worldInfo.put("weather", weather);
    }

    private static boolean hasVerbs(List<ScenarioManifest.Verb> verbs) {
        return verbs != null && !verbs.isEmpty();
    }

    public static String worldId(ScenarioManifest manifest) {
        ScenarioManifest.World world = manifest.world == null ? new ScenarioManifest.World() : manifest.world;
        List<String> mods = new ArrayList<>();
        if (manifest.requires != null && manifest.requires.mods != null) {
            for (String mod : manifest.requires.mods) {
                mods.add(realModId(mod));
            }
        }
        Collections.sort(mods);
        StringBuilder canonical = new StringBuilder("ae2e-world-v1");
        canonical.append("|base=").append(nullSafe(world.base));
        canonical.append("|seed=").append(world.seed);
        canonical.append("|fixture=").append(nullSafe(world.fixture));
        canonical.append("|mods=").append(join(mods, ","));
        return sha256(canonical.toString()).substring(0, 16);
    }

    private void runRequiredMods(List<AssertionResult> assertions) {
        if (manifest.requires == null || manifest.requires.mods == null) {
            return;
        }
        for (String declared : manifest.requires.mods) {
            String real = realModId(declared);
            boolean loaded = Loader.isModLoaded(real);
            assertions.add(loaded
                    ? AssertionResult.pass("requires.mod", "required mod is loaded: " + declared,
                            real, "loaded")
                    : AssertionResult.fail("requires.mod", "required mod is missing: " + declared,
                            real, "not loaded"));
        }
    }

    private static String realModId(String declared) {
        if (declared == null) {
            return "";
        }
        String normalized = declared.trim().toLowerCase(Locale.ROOT);
        if ("ae2-uel".equals(normalized) || "ae2uel".equals(normalized) || "ae2".equals(normalized)) {
            return "appliedenergistics2";
        }
        return normalized;
    }

    private void enqueue(String group, List<ScenarioManifest.Verb> verbs) {
        if (verbs == null) {
            return;
        }
        for (ScenarioManifest.Verb verb : verbs) {
            pendingVerbs.add(new QueuedVerb(group, verb));
        }
    }

    private void processQueue() {
        while (!complete && pendingIndex < pendingVerbs.size()) {
            if (awaitTicksRemaining > 0 || awaitConditionName != null) {
                return;
            }
            QueuedVerb queued = pendingVerbs.get(pendingIndex++);
            ScenarioManifest.Verb verb = queued.verb;
            String op = verb == null ? "" : nullSafe(verb.op);
            try {
                if ("await_ticks".equals(op)) {
                    long requested = verb.ticks == null ? -1L : verb.ticks.longValue();
                    if (requested < 0L) {
                        assertions.add(AssertionResult.fail("await_ticks",
                                "ticks must be a non-negative integer", ">=0", String.valueOf(requested)));
                        continue;
                    }
                    if (requested == 0L) {
                        assertions.add(AssertionResult.pass("await_ticks", "awaited 0 server ticks",
                                "ticks=0", "ticks=0"));
                        continue;
                    }
                    awaitTicksTotal = (int) Math.min(Integer.MAX_VALUE, requested);
                    awaitTicksRemaining = awaitTicksTotal;
                    return;
                }
                if ("await_condition".equals(op)) {
                    beginAwaitCondition(verb);
                    if (awaitConditionName != null) {
                        return;
                    }
                    continue;
                }
                runVerb(verb, world, assertions);
            } catch (Throwable throwable) {
                String message = queued.group + " verb failed: " + describe(throwable);
                assertions.add(AssertionResult.error(op.isEmpty() ? "unknown" : op, message, null));
                LOGGER.error("[AE2E] scenario {} phase {} {}", manifest.id, phaseId, message, throwable);
            }
        }
        maybeFinish();
    }

    private void beginAwaitCondition(ScenarioManifest.Verb verb) {
        if (activeVerifier == null) {
            assertions.add(AssertionResult.fail("await_condition",
                    "await_condition requires a preceding run_verifier", "active verifier", "none"));
            return;
        }
        String verifierId = nullSafe(verb.verifier).trim();
        if (!verifierId.isEmpty() && !verifierId.equals(activeVerifierId)) {
            assertions.add(AssertionResult.fail("await_condition",
                    "condition verifier is not the active verifier",
                    activeVerifierId, verifierId));
            return;
        }
        String name = nullSafe(verb.condition).trim();
        if (name.isEmpty()) {
            assertions.add(AssertionResult.fail("await_condition",
                    "condition name is empty", "non-empty condition", name));
            return;
        }
        if (verb.timeoutTicks != null && verb.timeoutTicks < 0L) {
            assertions.add(AssertionResult.fail("await_condition",
                    "timeoutTicks must be non-negative", ">=0", String.valueOf(verb.timeoutTicks)));
            return;
        }
        awaitVerifierId = verifierId.isEmpty() ? activeVerifierId : verifierId;
        awaitConditionName = name;
        awaitConditionElapsed = 0L;
        awaitConditionTimeoutTicks = verb.timeoutTicks;
        if (conditionMet()) {
            assertions.add(AssertionResult.pass("await_condition",
                    "condition satisfied: verifier=" + awaitVerifierId + " condition=" + awaitConditionName,
                    "satisfied", "satisfied"));
            clearAwaitCondition();
        }
    }

    private boolean conditionMet() {
        if (activeVerifier == null || awaitConditionName == null) {
            return false;
        }
        try {
            return activeVerifier.condition(awaitConditionName);
        } catch (Throwable throwable) {
            assertions.add(AssertionResult.error("await_condition",
                    "condition failed: " + describe(throwable), awaitConditionName));
            complete = true;
            clearAwaitCondition();
            return false;
        }
    }

    private void clearAwaitCondition() {
        awaitConditionName = null;
        awaitVerifierId = null;
        awaitConditionElapsed = 0L;
        awaitConditionTimeoutTicks = null;
    }

    private void runVerifier(ScenarioManifest.Verb verb, List<AssertionResult> out) {
        String id = nullSafe(verb.id).trim();
        if (id.isEmpty()) {
            out.add(AssertionResult.fail("run_verifier", "verifier id is empty", "registered verifier id", id));
            return;
        }
        if (activeVerifier != null) {
            if (!activeVerifier.isDone()) {
                out.add(AssertionResult.fail("run_verifier",
                        "another verifier is still active: " + activeVerifierId, "no active verifier", activeVerifierId));
                return;
            }
            collectVerifierAssertions();
        }
        String verifierMode = nullSafe(verb.mode).trim();
        try {
            ScenarioVerifier verifier = ScenarioVerifierRegistry.create(id, verifierMode, world, launchDir());
            activeVerifier = verifier;
            activeVerifierId = id;
            verifierAssertionsCollected = false;
            verifier.start();
            out.add(AssertionResult.pass("run_verifier",
                    "verifier started: id=" + id + " mode=" + verifierMode, "started", "started"));
        } catch (Throwable throwable) {
            out.add(AssertionResult.error("run_verifier",
                    "verifier start failed: " + describe(throwable), id));
            complete = true;
        }
    }

    private void collectVerifierAssertions() {
        if (activeVerifier == null || verifierAssertionsCollected) {
            return;
        }
        assertions.addAll(activeVerifier.assertions());
        verifierAssertionsCollected = true;
    }

    private boolean verifierFailed() {
        if (activeVerifier == null || !activeVerifier.isDone()) {
            return false;
        }
        for (AssertionResult assertion : activeVerifier.assertions()) {
            if (assertion.status != ScenarioStatus.PASS) {
                return true;
            }
        }
        return false;
    }

    private void maybeFinish() {
        if (activeVerifier != null && !activeVerifier.isDone()) {
            return;
        }
        collectVerifierAssertions();
        if (!hasScenarioAssertion(assertions)) {
            assertions.add(AssertionResult.fail("assertions",
                    "phase produced no scenario assertions", ">=1", "0"));
        }
        complete = true;
    }

    private static final class QueuedVerb {
        private final String group;
        private final ScenarioManifest.Verb verb;

        private QueuedVerb(String group, ScenarioManifest.Verb verb) {
            this.group = group;
            this.verb = verb;
        }
    }

    private void runVerbs(String group, List<ScenarioManifest.Verb> verbs, WorldServer world,
                          List<AssertionResult> assertions) {
        if (verbs == null) {
            return;
        }
        for (ScenarioManifest.Verb verb : verbs) {
            try {
                runVerb(verb, world, assertions);
            } catch (Throwable throwable) {
                String op = verb == null ? "unknown" : nullSafe(verb.op);
                String message = group + " verb failed: " + describe(throwable);
                assertions.add(AssertionResult.error(op, message, null));
                LOGGER.error("[AE2E] scenario {} phase {} {}", manifest.id, phaseId, message, throwable);
            }
        }
    }

    private void runVerb(ScenarioManifest.Verb verb, WorldServer world, List<AssertionResult> assertions) {
        String op = verb == null ? "" : nullSafe(verb.op);
        switch (op) {
            case "place_fixture":
                placeFixture(verb, assertions);
                return;
            case "storage_inject":
                storageInject(verb, world, assertions);
                return;
            case "storage_flush":
                storageFlush(verb, world, assertions);
                return;
            case "assert_storage":
                assertStorage(verb, world, assertions);
                return;
            case "assert_storage_absent":
                assertStorageAbsent(verb, world, assertions);
                return;
            case "assert_config":
                assertConfig(verb, assertions);
                return;
            case "assert_file":
                assertFile(verb, world, assertions);
                return;
            case "assert_class":
                assertClass(verb, assertions);
                return;
            case "assert_resource":
                assertResource(verb, assertions);
                return;
            case "assert_registry":
                assertRegistry(verb, assertions);
                return;
            case "mixin_contract_scan":
                mixinContractScan(assertions);
                return;
            case "scope_start":
                scopeStart(assertions);
                return;
            case "scope_recovery_write":
                scopeRecoveryWrite(assertions);
                return;
            case "scope_recovery_restore":
                scopeRecoveryRestore(assertions);
                return;
            case "scope_stopping":
                scopeStopping(assertions);
                return;
            case "scope_stopped":
                scopeStopped(assertions);
                return;
            case "run_verifier":
                runVerifier(verb, assertions);
                return;
            default:
                assertions.add(AssertionResult.fail(op.isEmpty() ? "unknown" : op,
                        "unknown scenario verb", "supported verb", op));
        }
    }

    private static void placeFixture(ScenarioManifest.Verb verb, List<AssertionResult> assertions) {
        String fixture = nullSafe(verb.fixture).trim();
        if ("storage-nexus".equals(fixture)) {
            assertions.add(AssertionResult.pass("place_fixture",
                    "storage nexus uses the world-resident verification nexus", fixture, fixture));
        } else {
            assertions.add(AssertionResult.fail("place_fixture", "unknown fixture",
                    "storage-nexus", fixture));
        }
    }

    private static void storageInject(ScenarioManifest.Verb verb, WorldServer world,
                                      List<AssertionResult> assertions) {
        String channel = nullSafe(verb.channel).trim().toLowerCase(Locale.ROOT);
        if (!ENERGY.equals(channel)) {
            assertions.add(AssertionResult.fail("storage_inject", "unsupported storage channel",
                    ENERGY, channel));
            return;
        }
        Long amount = verb.amount;
        if (amount == null || amount < 0L) {
            assertions.add(AssertionResult.fail("storage_inject", "amount must be a non-negative integer",
                    ">=0", String.valueOf(amount)));
            return;
        }
        long remaining = StorageChannelVerifier.injectEnergy(world, amount);
        assertions.add(remaining == 0L
                ? AssertionResult.pass("storage_inject", "energy injection fully accepted",
                        "remaining=0", "remaining=0")
                : AssertionResult.fail("storage_inject", "energy injection left a remainder",
                        "remaining=0", "remaining=" + remaining));
    }

    private static void storageFlush(ScenarioManifest.Verb verb, WorldServer world,
                                     List<AssertionResult> assertions) {
        String channel = nullSafe(verb.channel).trim().toLowerCase(Locale.ROOT);
        if (!ENERGY.equals(channel)) {
            assertions.add(AssertionResult.fail("storage_flush", "unsupported storage channel",
                    ENERGY, channel));
            return;
        }
        File base = StorageChannelVerifier.flushEnergy(world);
        assertions.add(base.isFile()
                ? AssertionResult.pass("storage_flush", "energy checkpoint was written",
                        "energy.bin exists", "energy.bin bytes=" + base.length())
                : AssertionResult.fail("storage_flush", "energy checkpoint was not written",
                        "energy.bin exists", "energy.bin missing"));
    }

    private static void assertStorage(ScenarioManifest.Verb verb, WorldServer world,
                                      List<AssertionResult> assertions) {
        String channel = nullSafe(verb.channel).trim().toLowerCase(Locale.ROOT);
        if (!ENERGY.equals(channel)) {
            assertions.add(AssertionResult.fail("assert_storage", "unsupported storage channel",
                    ENERGY, channel));
            return;
        }
        Long amount = verb.amount;
        if (amount == null || amount < 0L) {
            assertions.add(AssertionResult.fail("assert_storage", "amount must be a non-negative integer",
                    ">=0", String.valueOf(amount)));
            return;
        }
        HugeCount actual = StorageChannelVerifier.energyTotal(world);
        HugeCount expected = HugeCount.of(amount);
        assertions.add(expected.equals(actual)
                ? AssertionResult.pass("assert_storage", "energy count matches",
                        expected.toString(), actual.toString())
                : AssertionResult.fail("assert_storage", "energy count mismatch",
                        expected.toString(), actual.toString()));
    }

    private static void assertStorageAbsent(ScenarioManifest.Verb verb, WorldServer world,
                                            List<AssertionResult> assertions) {
        String channel = nullSafe(verb.channel).trim().toLowerCase(Locale.ROOT);
        if (!ENERGY.equals(channel)) {
            assertions.add(AssertionResult.fail("assert_storage_absent", "unsupported storage channel",
                    ENERGY, channel));
            return;
        }
        boolean enabled = StorageChannelVerifier.channelEnabled(channel);
        boolean adapterPresent = StorageChannelVerifier.energyAdapterPresent(world);
        String actual = "enabled=" + enabled + " adapterPresent=" + adapterPresent;
        assertions.add(!enabled && !adapterPresent
                ? AssertionResult.pass("assert_storage_absent", "disabled channel created no adapter",
                        "enabled=false adapterPresent=false", actual)
                : AssertionResult.fail("assert_storage_absent", "disabled channel still has an adapter",
                        "enabled=false adapterPresent=false", actual));
    }

    private static void assertConfig(ScenarioManifest.Verb verb, List<AssertionResult> assertions) {
        String key = nullSafe(verb.key).trim();
        if (!key.startsWith(BOOT_CONFIG_CHANNEL_PREFIX)) {
            assertions.add(AssertionResult.fail("assert_config", "unsupported config key",
                    BOOT_CONFIG_CHANNEL_PREFIX + "<channel>", key));
            return;
        }
        String channel = key.substring(BOOT_CONFIG_CHANNEL_PREFIX.length());
        String expected = String.valueOf(verb.value);
        String actual = String.valueOf(BootConfig.current().channelEnabled(channel));
        assertions.add(expected.equals(actual)
                ? AssertionResult.pass("assert_config", "boot config value matches",
                        expected, actual)
                : AssertionResult.fail("assert_config", "boot config value mismatch",
                        expected, actual));
    }

    private void assertFile(ScenarioManifest.Verb verb, WorldServer world,
                            List<AssertionResult> assertions) {
        String path = nullSafe(verb.path).trim();
        if (path.isEmpty()) {
            assertions.add(AssertionResult.fail("assert_file", "path is empty", "non-empty path", path));
            return;
        }
        boolean expectedExists = verb.exists == null || verb.exists;
        File file = resolveWorldPath(world, path).toFile();
        boolean actualExists = file.isFile();
        String actual = file.getAbsolutePath() + " exists=" + actualExists
                + (actualExists ? " bytes=" + file.length() : "");
        assertions.add(expectedExists == actualExists
                ? AssertionResult.pass("assert_file", "file existence matches",
                        "exists=" + expectedExists, actual)
                : AssertionResult.fail("assert_file", "file existence mismatch",
                        "exists=" + expectedExists, actual));
    }

    private static void assertClass(ScenarioManifest.Verb verb, List<AssertionResult> assertions) {
        String className = nullSafe(verb.className).trim();
        if (className.isEmpty()) {
            assertions.add(AssertionResult.fail("assert_class", "class is empty",
                    "binary class name", className));
            return;
        }
        try {
            RuntimeIntegrationRegistry.classForName(className);
            assertions.add(AssertionResult.pass("assert_class",
                    "class is loadable: " + className, className, className));
        } catch (Throwable throwable) {
            assertions.add(AssertionResult.fail("assert_class",
                    "class is not loadable: " + className, className,
                    className + " missing: " + describe(throwable)));
        }
    }

    private static void assertResource(ScenarioManifest.Verb verb, List<AssertionResult> assertions) {
        String path = nullSafe(verb.path).trim();
        if (path.isEmpty()) {
            assertions.add(AssertionResult.fail("assert_resource", "path is empty",
                    "classpath resource path", path));
            return;
        }
        boolean present = BootstrapCapabilities.hasResource(path);
        assertions.add(present
                ? AssertionResult.pass("assert_resource", "classpath resource is present: " + path,
                        "present", path + " present")
                : AssertionResult.fail("assert_resource", "classpath resource is missing: " + path,
                        "present", path + " missing"));
    }

    private static void assertRegistry(ScenarioManifest.Verb verb, List<AssertionResult> assertions) {
        String type = nullSafe(verb.type).trim().toLowerCase(Locale.ROOT);
        String id = nullSafe(verb.id).trim();
        if (id.isEmpty()) {
            assertions.add(AssertionResult.fail("assert_registry", "id is empty",
                    "registry name", id));
            return;
        }
        IForgeRegistry<?> registry;
        switch (type) {
            case "item":
                registry = ForgeRegistries.ITEMS;
                break;
            case "block":
                registry = ForgeRegistries.BLOCKS;
                break;
            case "recipe":
                registry = ForgeRegistries.RECIPES;
                break;
            case "fluid":
                registry = null;
                break;
            default:
                assertions.add(AssertionResult.fail("assert_registry", "unsupported registry type",
                        "item|block|fluid|recipe", type.isEmpty() ? "empty" : type));
                return;
        }
        ResourceLocation key;
        try {
            key = new ResourceLocation(id);
        } catch (RuntimeException exception) {
            assertions.add(AssertionResult.fail("assert_registry", "invalid registry name: " + id,
                    "namespace:path", id + " invalid: " + describe(exception)));
            return;
        }
        // 1.12.2 没有 ForgeRegistries.FLUIDS；流体名由 FluidRegistry 维护。
        boolean present = registry == null
                ? fluidPresent(key)
                : registry.getValue(key) != null;
        String actual = "type=" + type + " id=" + id + (present ? " present" : " missing");
        assertions.add(present
                ? AssertionResult.pass("assert_registry", "registry entry exists: " + actual,
                        "registered", actual)
                : AssertionResult.fail("assert_registry", "registry entry is missing: " + actual,
                        "registered", actual));
    }

    private static boolean fluidPresent(ResourceLocation key) {
        return FluidRegistry.getFluid(key.toString()) != null
                || FluidRegistry.getFluid(key.getPath()) != null;
    }

    private static Path resolveWorldPath(WorldServer world, String path) {
        if (path.startsWith("storage/")) {
            return StorageChannelVerifier.storageFile(world, path.substring("storage/".length())).toPath();
        }
        Path worldDir = world.getSaveHandler().getWorldDirectory().toPath();
        return worldDir.resolve(path);
    }

    private void mixinContractScan(List<AssertionResult> assertions) {
        String tableValue = System.getProperty("ae2e.mixinContract.contracts");
        Path table = tableValue == null || tableValue.trim().isEmpty()
                ? null : Paths.get(tableValue).toAbsolutePath();
        String exportValue = System.getProperty("ae2e.mixinContract.exportDir");
        File exportDir = exportValue == null || exportValue.trim().isEmpty() ? null : new File(exportValue);
        String profile = System.getProperty("ae2e.mixinContract.profile", "server");
        boolean behaviorProbes = Boolean.parseBoolean(
                System.getProperty("ae2e.mixinContract.behaviorProbes", "true"));

        MixinContractVerifier.Report report = new MixinContractVerifier(
                table, exportDir, profile, behaviorProbes).run();
        writeMixinEvidence(report, assertions);

        String summary = report.summary();
        assertions.add(report.passed()
                ? AssertionResult.pass("mixin_contract_scan",
                        "mixin contract scan passed: " + summary,
                        "requiredFailures=0 knownDefects=0 transformedClasses>0", summary)
                : AssertionResult.fail("mixin_contract_scan",
                        "mixin contract scan failed: " + report.failureSummary(),
                        "requiredFailures=0 knownDefects=0 transformedClasses>0", summary));
        for (MixinContractVerifier.ProbeResult probe : report.behaviorProbes) {
            String detail = "behavior probe " + probe.contract + " (" + probe.handler + ") "
                    + probe.status + (probe.detail == null ? "" : ": " + probe.detail);
            assertions.add("PASS".equals(probe.status)
                    ? AssertionResult.pass("mixin_contract_scan", detail, "PASS", "PASS")
                    : AssertionResult.fail("mixin_contract_scan", detail, "PASS", probe.status));
        }
    }

    private void writeMixinEvidence(MixinContractVerifier.Report report, List<AssertionResult> assertions) {
        if (evidenceDir == null) {
            return;
        }
        try {
            Files.createDirectories(evidenceDir);
            Gson gson = new GsonBuilder().setPrettyPrinting().serializeNulls().create();
            Path json = evidenceDir.resolve("mixin-contract-report.json");
            Files.write(json, gson.toJson(report).getBytes(StandardCharsets.UTF_8));
            verbEvidence.add("mixin-contract-report:" + json.toAbsolutePath());
            Path tsv = evidenceDir.resolve("mixin-contract-results.tsv");
            Files.write(tsv, report.tsvLines(), StandardCharsets.UTF_8);
            verbEvidence.add("mixin-contract-results:" + tsv.toAbsolutePath());
        } catch (Throwable throwable) {
            assertions.add(AssertionResult.error("mixin_contract_scan",
                    "could not write mixin contract evidence: " + describe(throwable), null));
        }
    }

    private void scopeStart(List<AssertionResult> out) {
        if (scopeVerifier != null) {
            out.add(AssertionResult.fail("scope_start", "scope_start was declared more than once", "1", "2"));
            return;
        }
        Path launchDir = launchDir();
        try {
            scopeVerifier = new CentralScopeVerifier(phaseId, launchDir.resolve("world"));
            appendScopeStep("scope_start", scopeVerifier.start(), out);
            if (scopeVerifier.saveRoot() != null) {
                worldRoot = scopeVerifier.saveRoot().toString();
            }
            if (scopeVerifier.scopeId() != null) {
                scopeId = scopeVerifier.scopeId().toString();
            }
        } catch (Throwable throwable) {
            out.add(AssertionResult.error("scope_start",
                    "scope start failed: " + describe(throwable), null));
        }
    }

    private void scopeRecoveryWrite(List<AssertionResult> out) {
        if (scopeVerifier == null) {
            out.add(AssertionResult.error("scope_recovery_write",
                    "scope_start must run before scope_recovery_write", null));
            return;
        }
        try {
            appendScopeStep("scope_recovery_write", scopeVerifier.writeRecoveryMarker(), out);
        } catch (Throwable throwable) {
            out.add(AssertionResult.error("scope_recovery_write",
                    "recovery marker failed: " + describe(throwable), null));
        }
    }

    private void scopeRecoveryRestore(List<AssertionResult> out) {
        if (scopeVerifier == null) {
            out.add(AssertionResult.error("scope_recovery_restore",
                    "scope_start must run before scope_recovery_restore", null));
            return;
        }
        try {
            appendScopeStep("scope_recovery_restore", scopeVerifier.verifyRecoveryRestored(), out);
        } catch (Throwable throwable) {
            out.add(AssertionResult.error("scope_recovery_restore",
                    "recovery restore check failed: " + describe(throwable), null));
        }
    }

    private void scopeStopping(List<AssertionResult> out) {
        if (scopeVerifier == null) {
            out.add(AssertionResult.error("scope_stopping",
                    "scope_start must run before scope_stopping", null));
            return;
        }
        try {
            appendScopeStep("scope_stopping", scopeVerifier.stopping(), out);
        } catch (Throwable throwable) {
            out.add(AssertionResult.error("scope_stopping",
                    "stopping check failed: " + describe(throwable), null));
        }
    }

    private void scopeStopped(List<AssertionResult> out) {
        if (scopeVerifier == null) {
            out.add(AssertionResult.error("scope_stopped",
                    "scope_start must run before scope_stopped", null));
            return;
        }
        try {
            appendScopeStep("scope_stopped", scopeVerifier.stopped(), out);
        } catch (Throwable throwable) {
            out.add(AssertionResult.error("scope_stopped",
                    "stopped check failed: " + describe(throwable), null));
        }
    }

    private static void appendScopeStep(String op, CentralScopeVerifier.Step step,
                                        List<AssertionResult> out) {
        if (step == null || step.checks.isEmpty()) {
            out.add(AssertionResult.error(op, "scope verifier produced no checks", null));
            return;
        }
        for (CentralScopeVerifier.Check check : step.checks) {
            String message = check.name + ": " + check.message;
            out.add(check.passed
                    ? AssertionResult.pass(op, message, check.expected, check.actual)
                    : AssertionResult.fail(op, message, check.expected, check.actual));
        }
    }

    private static Path launchDir() {
        String configured = System.getProperty("ae2e.scenario.launchDir");
        if (configured == null || configured.trim().isEmpty()) {
            return new File(".").getAbsoluteFile().toPath();
        }
        return Paths.get(configured).toAbsolutePath();
    }

    private void collectEvidence(WorldServer world, ScenarioManifest.Phase phase, List<String> evidence) {
        synchronized (verbEvidence) {
            evidence.addAll(verbEvidence);
        }
        if (phase != null && phase.evidence != null) {
            evidence.addAll(phase.evidence);
        }
        if (resultPath != null) {
            evidence.add("result:" + resultPath.toAbsolutePath());
        }
        if (phase == null || phase.evidence == null || !phase.evidence.contains("storage-files")) {
            return;
        }
        if (world == null) {
            return;
        }
        File storageDir = StorageChannelVerifier.storageFile(world, "energy.bin").getParentFile();
        if (evidenceDir != null) {
            try {
                Files.createDirectories(evidenceDir);
                StringBuilder listing = new StringBuilder();
                File[] files = storageDir.listFiles();
                if (files != null) {
                    List<File> sorted = new ArrayList<>();
                    Collections.addAll(sorted, files);
                    sorted.sort(Comparator.comparing(File::getName));
                    for (File file : sorted) {
                        listing.append(file.getName()).append('\t').append(file.length()).append('\n');
                    }
                }
                Path listingPath = evidenceDir.resolve("storage-files.txt");
                Files.write(listingPath, listing.toString().getBytes(StandardCharsets.UTF_8));
                evidence.add("storage-files:" + listingPath.toAbsolutePath());
            } catch (Throwable throwable) {
                evidence.add("storage-files-error:" + describe(throwable));
            }
        }
        evidence.add("storage-dir:" + storageDir.getAbsolutePath());
    }

    private static ScenarioStatus countStatus(List<AssertionResult> assertions) {
        ScenarioStatus status = ScenarioStatus.PASS;
        for (AssertionResult assertion : assertions) {
            if (assertion == null) {
                continue;
            }
            if (assertion.status == ScenarioStatus.ERROR) {
                return ScenarioStatus.ERROR;
            }
            if (assertion.status == ScenarioStatus.TIMEOUT) {
                return ScenarioStatus.TIMEOUT;
            }
            if (assertion.status == ScenarioStatus.FAIL) {
                status = ScenarioStatus.FAIL;
            }
        }
        return status;
    }

    private static boolean hasScenarioAssertion(List<AssertionResult> assertions) {
        for (AssertionResult assertion : assertions) {
            if (assertion != null && !"requires.mod".equals(assertion.op)) {
                return true;
            }
        }
        return false;
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String join(List<String> values, String separator) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                result.append(separator);
            }
            result.append(values.get(i));
        }
        return result.toString();
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }
}
