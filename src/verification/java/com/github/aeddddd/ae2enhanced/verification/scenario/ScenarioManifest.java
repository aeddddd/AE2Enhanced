package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 场景 JSON 的 Gson 映射；未知字段由 Gson 默认忽略。 */
public final class ScenarioManifest {
    public int schema;
    public String id;
    public String module;
    public String tier;
    public String description;
    public Requires requires;
    public World world;
    /** same|per-phase；与 build.gradle / run-scenario.py 的世界 id 策略一致。 */
    public String worldIdPolicy;
    public List<Phase> phases;
    public List<Object> manual;
    public Object perf;
    public Result result;
    /** verifyScenario 的显式值断言；未声明时不改变既有行为。 */
    public List<Expectation> expect;

    public static ScenarioManifest read(Path path) throws IOException {
        Gson gson = new GsonBuilder().create();
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            ScenarioManifest manifest = gson.fromJson(reader, ScenarioManifest.class);
            if (manifest == null) {
                throw new IOException("scenario manifest is empty: " + path);
            }
            if (manifest.id == null || manifest.id.trim().isEmpty()) {
                throw new IOException("scenario manifest has no id: " + path);
            }
            manifest.phases = manifest.phases == null ? Collections.<Phase>emptyList() : manifest.phases;
            if (manifest.requires == null) {
                manifest.requires = new Requires();
            }
            if (manifest.requires.mods == null) {
                manifest.requires.mods = Collections.emptyList();
            }
            if (manifest.world == null) {
                manifest.world = new World();
            }
            return manifest;
        }
    }

    public Phase phase(String id) {
        for (Phase phase : phases) {
            if (id != null && id.equals(phase.id)) {
                return phase;
            }
        }
        return null;
    }

    public static final class Requires {
        public List<String> mods;
        public List<String> optional;
        public Map<String, Object> config;
    }

    public static final class World {
        public String base;
        public long seed;
        public String fixture;
        public Map<String, Object> gamerules;
        public int time;
        public String weather;
    }

    public static final class Phase {
        public String id;
        public String jvm;
        public PhaseWorld world;
        public Map<String, Object> config;
        public List<Verb> setup;
        public List<Verb> actions;
        public List<Verb> asserts;
        /** 在 FMLServerStoppingEvent 执行；声明后阶段结果改为在 serverStopped 写盘。 */
        public List<Verb> stopping;
        /** 在 FMLServerStoppedEvent 执行。 */
        public List<Verb> stopped;
        public List<String> evidence;
    }

    public static final class PhaseWorld {
        public String mode;
        public String from;
    }

    /** 受控动词；未使用的字段保持 null。 */
    public static final class Verb {
        public String op;
        public String channel;
        public Long amount;
        public String key;
        public Object value;
        public String path;
        public Boolean exists;
        public String fixture;
        /** run_verifier：registry 中的 verifier id。 */
        public String id;
        /** run_verifier：verifier 的模式参数，例如 write|verify。 */
        public String mode;
        /** await_condition：提供条件的 verifier id。 */
        public String verifier;
        /** await_condition：由 verifier 定义的命名条件。 */
        public String condition;
        /** await_ticks：等待的服务端 tick 数。 */
        public Integer ticks;
        /** await_condition：可选的服务端 tick 超时。 */
        public Long timeoutTicks;
        /** assert_class：二进制类名。 */
        @SerializedName("class")
        public String className;
        /** assert_registry：item|block|fluid|recipe。 */
        public String type;
    }

    public static final class Result {
        public List<String> formats;
        public String directory;
        public boolean failClosed;
    }

    /** 对某 phase 结果中 assertion 的 message/actual 做显式匹配。 */
    public static final class Expectation {
        public String phase;
        public String op;
        public String messageContains;
        public String actualContains;
    }
}
