package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * T5 性能 verifier 的公共生命周期：按 tick 分阶段采样、超时/异常 fail-closed、
 * 线程分配计数和 {@code evidence/perf.json} 写入。
 *
 * <p>子类只实现自己的测量钩子：{@link #warmupOnce()}、{@link #measureSample(int)} 和
 * {@link #finishMeasurements()}。每个 sample 占一个 server tick，避免把整段基准压进单 tick；
 * 结果 schema 与 {@link StoragePerfVerifier} 一致，供 {@code gradle/perf_compare.py} 直接比较。</p>
 */
public abstract class AbstractPerfVerifier implements ScenarioVerifier {

    protected static final String OP = "run_verifier";
    protected static final String PERF_FILE = "perf.json";
    protected static final String CONDITION_COMPLETE = "perf-complete";

    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedperf");
    protected static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .serializeNulls()
            .create();

    protected final WorldServer world;
    protected final Path workspace;
    protected final List<AssertionResult> assertions = new ArrayList<>();
    protected final AllocationMeter allocationMeter = new AllocationMeter();

    private final String scenarioId;
    private final String moduleId;
    private final String mode;

    private Stage stage = Stage.INIT;
    private boolean started;
    private boolean done;
    private boolean passed;

    protected int warmup;
    protected int samples;
    protected int iterations;
    protected double budgetP95Us;
    protected String machineClass;
    protected long timeoutSeconds;
    protected long windowSeconds;
    private long deadlineMillis;
    private long measurementStartedNanos;
    private long measurementDeadlineNanos;
    private long tickStartedNanos = -1L;
    private final NanoSamples tickNanos = new NanoSamples();
    private long actualTicks;
    private long ticksOver50ms;
    private long ticksOver100ms;
    private long ticksOver500ms;

    protected long allocBytes;
    protected boolean allocUnavailable;
    private int sampleIndex;
    private boolean finishRequested;

    protected AbstractPerfVerifier(String scenarioId, String moduleId, WorldServer world, Path workspace,
                                   String mode) {
        String normalized = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        if (!normalized.isEmpty() && !"measure".equals(normalized) && !"run".equals(normalized)) {
            throw new IllegalArgumentException("unknown " + scenarioId + " mode: " + mode);
        }
        this.scenarioId = scenarioId;
        this.moduleId = moduleId;
        this.mode = normalized;
        this.world = world;
        this.workspace = workspace == null ? new File(".").getAbsoluteFile().toPath() : workspace;
    }

    @Override
    public synchronized void start() {
        if (started) {
            throw new IllegalStateException(scenarioId + " verifier already started");
        }
        started = true;
        warmup = intProperty("ae2e.perf.warmup", 50, 0, 100_000);
        samples = intProperty("ae2e.perf.samples", 7, 1, 10_000);
        iterations = intProperty("ae2e.perf.iterations", 50, 1, 100_000);
        long measured = (long) samples * (long) iterations;
        if (measured > 1_000_000L) {
            throw new IllegalArgumentException("ae2e.perf.samples * ae2e.perf.iterations must be <= 1000000, got "
                    + measured);
        }
        budgetP95Us = doubleProperty("ae2e.perf.budgetP95Us", 0.0, 0.0);
        machineClass = resolveMachineClass(System.getProperty("ae2e.perf.machineClass"));
        timeoutSeconds = longProperty("ae2e.perf.timeoutSeconds", 240L, 1L);
        windowSeconds = longProperty("ae2e.perf.windowSeconds", 0L, 0L);
        if (windowSeconds > 0L && timeoutSeconds <= windowSeconds) {
            throw new IllegalArgumentException("ae2e.perf.timeoutSeconds must exceed ae2e.perf.windowSeconds");
        }
        deadlineMillis = System.currentTimeMillis() + timeoutSeconds * 1000L;
        onStart();
        stage = Stage.WARMUP;
        LOGGER.info("{}_START warmup={} samples={} iterations={} windowSeconds={} budgetP95Us={} machineClass={} mode={}",
                logTag(), warmup, samples, iterations, windowSeconds, budgetP95Us, machineClass, mode);
    }

    @Override
    public synchronized void tickStart() {
        tickStartedNanos = stage == Stage.MEASURE && windowSeconds > 0L ? System.nanoTime() : -1L;
    }

    @Override
    public synchronized void tick() {
        if (!started || done) {
            return;
        }
        try {
            if (System.currentTimeMillis() > deadlineMillis) {
                timeout("perf measurement exceeded " + timeoutSeconds + "s before completion");
                return;
            }
            if (stage == Stage.WARMUP) {
                for (int i = 0; i < warmup; i++) {
                    checkDeadline();
                    warmupOnce();
                }
                warmupFinished();
                stage = Stage.MEASURE;
                if (windowSeconds > 0L) {
                    measurementStartedNanos = System.nanoTime();
                    measurementDeadlineNanos = measurementStartedNanos
                            + TimeUnit.SECONDS.toNanos(windowSeconds);
                }
                return;
            }
            if (stage == Stage.MEASURE) {
                long before = allocationMeter.sample();
                measureSample(sampleIndex);
                long after = allocationMeter.sample();
                if (before < 0L || after < before) {
                    allocUnavailable = true;
                } else {
                    allocBytes += after - before;
                }
                sampleIndex++;
                actualTicks++;
                if (windowSeconds > 0L) {
                    if (finishRequested || System.nanoTime() >= measurementDeadlineNanos) {
                        finishMeasurements();
                    }
                } else if (sampleIndex >= samples) {
                    finishMeasurements();
                }
            }
        } catch (PerfTimeoutException exception) {
            timeout(exception.getMessage());
        } catch (Throwable throwable) {
            fail(describe(throwable));
        } finally {
            recordTickDuration();
        }
    }

    @Override
    public synchronized boolean isDone() {
        return done;
    }

    @Override
    public synchronized boolean isPassed() {
        return passed;
    }

    @Override
    public synchronized boolean condition(String name) {
        if (!CONDITION_COMPLETE.equals(name)) {
            throw new IllegalArgumentException("unknown " + scenarioId + " condition: " + name);
        }
        return done && passed;
    }

    @Override
    public synchronized List<AssertionResult> assertions() {
        return Collections.unmodifiableList(new ArrayList<>(assertions));
    }

    /** 读取完参数后、进入 warmup 前的准备；默认什么都不做。 */
    protected void onStart() {
    }

    /** 每个 warmup 迭代调用一次；循环次数由 {@code ae2e.perf.warmup} 控制。 */
    protected abstract void warmupOnce();

    /** warmup 循环结束、进入采样前的收尾；默认什么都不做。 */
    protected void warmupFinished() {
    }

    /** 每个 server tick 采样一次；{@code index} 从 0 递增。 */
    protected abstract void measureSample(int index);

    /** 所有 sample 完成后计算指标、写断言并调用 {@link #publishPerf(Map)}。 */
    protected abstract void finishMeasurements();

    /** 日志与结果文件名使用的前缀，例如 {@code STORAGE_PERF}。 */
    protected abstract String logTag();

    protected final void publishPerf(Map<String, Object> perf) {
        boolean writeOk = true;
        try {
            writePerf(perf);
        } catch (Throwable throwable) {
            writeOk = false;
            assertions.add(AssertionResult.error(OP,
                    "perf." + scenarioId + ".write: could not write " + PERF_FILE + ": " + describe(throwable),
                    null));
        }
        boolean allPass = writeOk;
        for (AssertionResult assertion : assertions) {
            if (assertion.status != ScenarioStatus.PASS) {
                allPass = false;
                break;
            }
        }
        passed = allPass;
        done = true;
        stage = Stage.DONE;
        LOGGER.info("{}_DONE passed={} allocBytes={}", logTag(), passed, allocBytes);
    }

    protected final Map<String, Object> basePerf() {
        long finishedNanos = System.nanoTime();
        double wallSeconds = measurementStartedNanos == 0L
                ? 0.0 : Math.max(0L, finishedNanos - measurementStartedNanos) / 1_000_000_000.0;
        Map<String, Object> perf = new LinkedHashMap<>();
        perf.put("schema", 1);
        perf.put("scenario", scenarioId);
        perf.put("module", moduleId);
        perf.put("tier", "T5");
        perf.put("machineClass", machineClass);
        perf.put("build", AE2Enhanced.VERSION);
        perf.put("generatedAt", Instant.now().toString());
        perf.put("warmup", warmup);
        perf.put("samples", samples);
        perf.put("iterations", iterations);
        perf.put("windowSeconds", windowSeconds);
        perf.put("actualTicks", actualTicks);
        perf.put("wallTimeSeconds", wallSeconds);
        perf.put("tps", wallSeconds <= 0.0 ? 0.0 : actualTicks / wallSeconds);
        perf.put("mspt", tickMetrics());
        perf.put("ticksOver50ms", ticksOver50ms);
        perf.put("ticksOver100ms", ticksOver100ms);
        perf.put("ticksOver500ms", ticksOver500ms);
        perf.put("budgetP95Us", budgetP95Us);
        perf.put("profilingMode", System.getProperty("ae2e.perf.profilingMode", "none"));
        perf.put("gitCommit", System.getProperty("ae2e.build.gitCommit", "unknown"));
        perf.put("worktreeContentHash", System.getProperty("ae2e.build.worktreeContentHash", "unknown"));
        perf.put("artifactSha256", System.getProperty("ae2e.build.artifactSha256", "unknown"));
        perf.put("scenarioSha256", System.getProperty("ae2e.scenario.sha256", "unknown"));
        perf.put("machine", machine());
        perf.put("alloc", allocInfo());
        return perf;
    }

    private Map<String, Object> tickMetrics() {
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("count", tickNanos.count());
        metrics.put("p50Ms", tickNanos.percentileUs(0.50) / 1000.0);
        metrics.put("p95Ms", tickNanos.percentileUs(0.95) / 1000.0);
        metrics.put("p99Ms", tickNanos.percentileUs(0.99) / 1000.0);
        metrics.put("maxMs", tickNanos.percentileUs(1.0) / 1000.0);
        return metrics;
    }

    private void recordTickDuration() {
        if (tickStartedNanos < 0L) {
            return;
        }
        long elapsed = System.nanoTime() - tickStartedNanos;
        tickStartedNanos = -1L;
        tickNanos.add(elapsed);
        if (elapsed >= TimeUnit.MILLISECONDS.toNanos(50L)) {
            ticksOver50ms++;
        }
        if (elapsed >= TimeUnit.MILLISECONDS.toNanos(100L)) {
            ticksOver100ms++;
        }
        if (elapsed >= TimeUnit.MILLISECONDS.toNanos(500L)) {
            ticksOver500ms++;
        }
    }

    protected final void addBudgetedAssertion(List<Map<String, Object>> perfAssertions, String name,
                                              double valueUs) {
        boolean budgeted = budgetP95Us > 0.0;
        boolean ok = !budgeted || valueUs <= budgetP95Us;
        String expected = budgeted
                ? String.format(Locale.ROOT, "<= %.3f us", budgetP95Us)
                : "recorded";
        String actual = String.format(Locale.ROOT, "%.3f us", valueUs);
        String message = name + ": " + actual + (budgeted ? " (budget " + expected + ")" : " (no budget)");
        assertions.add(ok
                ? AssertionResult.pass(OP, message, expected, actual)
                : AssertionResult.fail(OP, message, expected, actual));
        perfAssertions.add(perfAssertion(name, ok, valueUs, budgeted ? budgetP95Us : null));
    }

    protected final void addRecordedAssertion(List<Map<String, Object>> perfAssertions, String name,
                                              double valueUs) {
        String actual = String.format(Locale.ROOT, "%.3f us", valueUs);
        assertions.add(AssertionResult.pass(OP, name + ": " + actual + " (recorded)", "recorded", actual));
        perfAssertions.add(perfAssertion(name, true, valueUs, null));
    }

    /** 断言和 perf.json 里使用的短前缀；默认与 scenario id 相同。 */
    protected String resultPrefix() {
        return scenarioId;
    }

    protected final void addAllocAssertion(List<Map<String, Object>> perfAssertions) {
        String note = allocNote();
        String actual = allocBytes + " bytes (" + note + ")";
        assertions.add(AssertionResult.pass(OP,
                "perf." + resultPrefix() + ".allocBytes: " + actual, ">= 0 bytes", actual));
        Map<String, Object> entry = perfAssertion("perf." + resultPrefix() + ".allocBytes", true, allocBytes, null);
        entry.put("unit", "bytes");
        perfAssertions.add(entry);
    }

    protected static Map<String, Object> perfAssertion(String name, boolean pass, double value, Double budgetUs) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", name);
        entry.put("status", pass ? ScenarioStatus.PASS.name() : ScenarioStatus.FAIL.name());
        entry.put("value", value);
        entry.put("unit", "us");
        if (budgetUs != null) {
            entry.put("budgetUs", budgetUs);
        }
        return entry;
    }

    protected static Map<String, Object> operation(double p50, double p95, double p99, double max, int count) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("count", count);
        entry.put("p50Us", p50);
        entry.put("p95Us", p95);
        entry.put("p99Us", p99);
        entry.put("maxUs", max);
        return entry;
    }

    protected static double percentileUs(long[] values, int count, double percentile) {
        if (count <= 0) {
            return 0.0;
        }
        long[] sorted = Arrays.copyOf(values, count);
        Arrays.sort(sorted);
        int index = (int) Math.ceil(percentile * count) - 1;
        if (index < 0) {
            index = 0;
        }
        if (index >= count) {
            index = count - 1;
        }
        return sorted[index] / 1000.0;
    }

    protected static double throughput(long[] values, int count) {
        if (count <= 0) {
            return 0.0;
        }
        long total = 0L;
        for (int i = 0; i < count; i++) {
            total += values[i];
        }
        if (total <= 0L) {
            return 0.0;
        }
        return count * 1_000_000_000.0 / total;
    }

    protected final void requestFinish() {
        finishRequested = true;
    }

    protected final void checkDeadline() {
        if (System.currentTimeMillis() > deadlineMillis) {
            throw new PerfTimeoutException("perf measurement exceeded " + timeoutSeconds + "s");
        }
    }

    protected final void timeout(String message) {
        if (done) {
            return;
        }
        done = true;
        passed = false;
        stage = Stage.DONE;
        assertions.add(new AssertionResult(OP, ScenarioStatus.TIMEOUT,
                "perf." + scenarioId + ".timeout: " + message, "completed measurement", message));
        LOGGER.error("{}_TIMEOUT {}", logTag(), message);
    }

    protected final void fail(String message) {
        if (done) {
            return;
        }
        done = true;
        passed = false;
        stage = Stage.DONE;
        assertions.add(AssertionResult.error(OP, "perf." + scenarioId + ".error: " + message, null));
        LOGGER.error("{}_ERROR {}", logTag(), message);
    }

    private void writePerf(Map<String, Object> perf) throws Exception {
        Path dir = evidenceDir();
        Files.createDirectories(dir);
        Path target = dir.resolve(PERF_FILE);
        Path temp = target.resolveSibling(target.getFileName().toString() + ".tmp");
        Files.write(temp, GSON.toJson(perf).getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
        LOGGER.info("{}_EVIDENCE {}", logTag(), target.toAbsolutePath());
    }

    private Path evidenceDir() {
        String configured = System.getProperty("ae2e.scenario.evidenceDir");
        if (configured != null && !configured.trim().isEmpty()) {
            return Paths.get(configured.trim()).toAbsolutePath();
        }
        return workspace.resolve("evidence").toAbsolutePath();
    }

    private Map<String, Object> machine() {
        Map<String, Object> machine = new LinkedHashMap<>();
        machine.put("os", System.getProperty("os.name", "unknown"));
        machine.put("osVersion", System.getProperty("os.version", "unknown"));
        machine.put("arch", System.getProperty("os.arch", "unknown"));
        machine.put("cpus", Runtime.getRuntime().availableProcessors());
        machine.put("maxHeapMb", Runtime.getRuntime().maxMemory() / (1024L * 1024L));
        machine.put("jvm", System.getProperty("java.version", "unknown"));
        machine.put("javaVendor", System.getProperty("java.vendor", "unknown"));
        return machine;
    }

    private Map<String, Object> allocInfo() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("available", allocationMeter.available() && !allocUnavailable);
        info.put("bytes", allocBytes);
        info.put("source", allocNote());
        return info;
    }

    private String allocNote() {
        if (!allocationMeter.available()) {
            return allocationMeter.note() + "; recorded 0";
        }
        if (allocUnavailable) {
            return "thread allocation counter failed during measurement; recorded partial bytes";
        }
        return allocationMeter.note();
    }

    private static String resolveMachineClass(String configured) {
        if (configured != null) {
            String trimmed = configured.trim();
            if (!trimmed.isEmpty() && !"auto".equalsIgnoreCase(trimmed)) {
                return trimmed;
            }
        }
        String os = System.getProperty("os.name", "unknown").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            os = "windows";
        } else if (os.contains("mac") || os.contains("darwin")) {
            os = "mac";
        } else if (os.contains("linux")) {
            os = "linux";
        } else {
            os = os.replaceAll("[^a-z0-9]+", "");
            if (os.isEmpty()) {
                os = "unknown";
            }
        }
        int cpus = Runtime.getRuntime().availableProcessors();
        long heapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L);
        long heapGb = Math.max(1L, Math.round(heapMb / 1024.0));
        return os + "-" + cpus + "c-" + heapGb + "g";
    }

    protected static int intProperty(String name, int defaultValue, int min, int max) {
        String value = System.getProperty(name);
        if (value == null || value.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(value.trim());
            if (parsed < min || parsed > max) {
                throw new IllegalArgumentException(name + " must be within [" + min + ", " + max + "]");
            }
            return parsed;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be an integer", exception);
        }
    }

    protected static long longProperty(String name, long defaultValue, long min) {
        String value = System.getProperty(name);
        if (value == null || value.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            long parsed = Long.parseLong(value.trim());
            if (parsed < min) {
                throw new IllegalArgumentException(name + " must be >= " + min);
            }
            return parsed;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be an integer", exception);
        }
    }

    protected static double doubleProperty(String name, double defaultValue, double min) {
        String value = System.getProperty(name);
        if (value == null || value.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            double parsed = Double.parseDouble(value.trim());
            if (Double.isNaN(parsed) || Double.isInfinite(parsed) || parsed < min) {
                throw new IllegalArgumentException(name + " must be a finite number >= " + min);
            }
            return parsed;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be a number", exception);
        }
    }

    protected static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }

    private enum Stage {
        INIT,
        WARMUP,
        MEASURE,
        DONE
    }

    private static final class PerfTimeoutException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private PerfTimeoutException(String message) {
            super(message);
        }
    }

    protected static final class NanoSamples {
        private long[] values = new long[128];
        private int count;

        void add(long value) {
            if (count == values.length) {
                values = Arrays.copyOf(values, values.length * 2);
            }
            values[count++] = value;
        }

        int count() {
            return count;
        }

        void clear() {
            count = 0;
        }

        double percentileUs(double percentile) {
            return AbstractPerfVerifier.percentileUs(values, count, percentile);
        }

        double throughputPerSec() {
            return AbstractPerfVerifier.throughput(values, count);
        }

        double meanUs() {
            if (count == 0) {
                return 0.0;
            }
            double total = 0.0;
            for (int i = 0; i < count; i++) {
                total += values[i];
            }
            return total / count / 1000.0;
        }

        Map<String, Object> operation() {
            return AbstractPerfVerifier.operation(percentileUs(0.50), percentileUs(0.95),
                    percentileUs(0.99), percentileUs(1.0), count);
        }
    }

    /** com.sun.management.ThreadMXBean 是可选能力；不可用时显式记录 0，不伪装。 */
    protected static final class AllocationMeter {
        private final Object bean;
        private final Method allocatedBytes;
        private final String note;

        private AllocationMeter() {
            Object resolvedBean = null;
            Method resolvedMethod = null;
            String resolvedNote;
            try {
                Class<?> sunBean = Class.forName("com.sun.management.ThreadMXBean");
                Object candidate = ManagementFactory.getThreadMXBean();
                if (sunBean.isInstance(candidate)) {
                    resolvedBean = candidate;
                    resolvedMethod = sunBean.getMethod("getThreadAllocatedBytes", long.class);
                    try {
                        sunBean.getMethod("setThreadAllocatedMemoryEnabled", boolean.class)
                                .invoke(candidate, Boolean.TRUE);
                    } catch (Throwable ignored) {
                        // 计数已启用或不可切换时继续，采样仍可能可用。
                    }
                    resolvedNote = "com.sun.management.ThreadMXBean#getThreadAllocatedBytes";
                    if (!isEnabled(sunBean, candidate)) {
                        resolvedNote += " (allocation counting disabled)";
                    }
                } else {
                    resolvedNote = "com.sun.management.ThreadMXBean not implemented by the runtime";
                }
            } catch (Throwable throwable) {
                resolvedNote = "thread allocation counter unavailable: " + throwable.getClass().getSimpleName();
            }
            this.bean = resolvedBean;
            this.allocatedBytes = resolvedMethod;
            this.note = resolvedNote;
        }

        private static boolean isEnabled(Class<?> sunBean, Object candidate) {
            try {
                Object value = sunBean.getMethod("isThreadAllocatedMemoryEnabled").invoke(candidate);
                return !(value instanceof Boolean) || (Boolean) value;
            } catch (Throwable ignored) {
                return true;
            }
        }

        private boolean available() {
            return bean != null && allocatedBytes != null;
        }

        private String note() {
            return note;
        }

        private long sample() {
            if (!available()) {
                return -1L;
            }
            try {
                Object value = allocatedBytes.invoke(bean, Thread.currentThread().getId());
                return value instanceof Number ? ((Number) value).longValue() : -1L;
            } catch (Throwable ignored) {
                return -1L;
            }
        }
    }
}
