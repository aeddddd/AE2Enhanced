package com.github.aeddddd.ae2enhanced.verification.scenario;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 一个场景阶段在单个真实服务端 JVM 中的完整结果。 */
public final class ScenarioPhaseResult {
    public final int schema = 1;
    public final String scenarioId;
    public final String module;
    public final String tier;
    public final String phase;
    public final ScenarioStatus status;
    public final String worldId;
    /** 实际世界契约：请求/实际 base、worldType、seed、gamerules、time、weather。 */
    public final Map<String, Object> world;
    /** 真实世界目录；仅 scope_start 阶段写入，用于跨阶段 root 拓扑校验。 */
    public final String worldRoot;
    /** 本 JVM 的 ServerScope UUID；仅 scope_start 阶段写入。 */
    public final String scopeId;
    public final String startedAt;
    public final long durationMs;
    public final String build;
    public final List<String> artifacts;
    public final String worldIdPolicy;
    public final Map<String, String> modHashes;
    public final Map<String, Object> metrics;
    public final List<AssertionResult> assertions;
    public final List<String> evidence;
    public final String error;

    public ScenarioPhaseResult(String scenarioId, String module, String tier, String phase,
                               ScenarioStatus status, String worldId, String worldRoot, String scopeId,
                               String startedAt, long durationMs,
                               List<AssertionResult> assertions, List<String> evidence, String error) {
        this(scenarioId, module, tier, phase, status, worldId, null, worldRoot, scopeId,
                startedAt, durationMs, assertions, evidence, error);
    }

    public ScenarioPhaseResult(String scenarioId, String module, String tier, String phase,
                               ScenarioStatus status, String worldId, Map<String, Object> world,
                               String worldRoot, String scopeId, String startedAt, long durationMs,
                               List<AssertionResult> assertions, List<String> evidence, String error) {
        this(scenarioId, module, tier, phase, status, worldId, world, worldRoot, scopeId,
                startedAt, durationMs, null, null, null, null, null, assertions, evidence, error);
    }

    public ScenarioPhaseResult(String scenarioId, String module, String tier, String phase,
                               ScenarioStatus status, String worldId, Map<String, Object> world,
                               String worldRoot, String scopeId, String startedAt, long durationMs,
                               String build, List<String> artifacts, String worldIdPolicy,
                               Map<String, String> modHashes, Map<String, Object> metrics,
                               List<AssertionResult> assertions, List<String> evidence, String error) {
        this.scenarioId = scenarioId;
        this.module = module;
        this.tier = tier;
        this.phase = phase;
        this.status = status;
        this.worldId = worldId;
        this.world = world == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(world));
        this.worldRoot = worldRoot;
        this.scopeId = scopeId;
        this.startedAt = startedAt;
        this.durationMs = durationMs;
        this.build = build;
        this.artifacts = artifacts == null
                ? Collections.<String>emptyList() : Collections.unmodifiableList(new ArrayList<>(artifacts));
        this.worldIdPolicy = worldIdPolicy;
        this.modHashes = modHashes == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(modHashes));
        this.metrics = metrics == null
                ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(metrics));
        this.assertions = assertions == null
                ? Collections.<AssertionResult>emptyList() : Collections.unmodifiableList(new ArrayList<>(assertions));
        this.evidence = evidence == null
                ? Collections.<String>emptyList() : Collections.unmodifiableList(new ArrayList<>(evidence));
        this.error = error;
    }

    public static ScenarioPhaseResult error(ScenarioManifest manifest, String phase, String worldId,
                                            long startedAtMillis, String error) {
        return new ScenarioPhaseResult(
                manifest == null ? "unknown" : manifest.id,
                manifest == null ? "unknown" : manifest.module,
                manifest == null ? "T2" : manifest.tier,
                phase,
                ScenarioStatus.ERROR,
                worldId,
                null,
                null,
                Instant.ofEpochMilli(startedAtMillis).toString(),
                Math.max(0L, System.currentTimeMillis() - startedAtMillis),
                Collections.<AssertionResult>emptyList(),
                Collections.<String>emptyList(),
                error);
    }
}
