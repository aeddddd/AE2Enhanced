package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HyperdimensionalStorageFile;
import com.github.aeddddd.ae2enhanced.verification.StorageChannelVerifier;
import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * T5 storage 热路径基准：在真实专用服上测量 energy 通道的写入、查询和 checkpoint。
 *
 * <p>测量点是 {@link StorageChannelVerifier#injectEnergy}、{@link StorageChannelVerifier#energyTotal}
 * 和 {@link StorageChannelVerifier#flushEnergy}，即场景 runner 在生产路径上使用的同一组调用。
 * 采样生命周期由 {@link AbstractPerfVerifier} 负责；本类只记录每次操作的微秒耗时并生成断言。</p>
 */
public final class StoragePerfVerifier extends AbstractPerfVerifier {
    public static final String VERIFIER_ID = "storage-perf";
    public static final String CONDITION_COMPLETE = AbstractPerfVerifier.CONDITION_COMPLETE;

    private static final long ENERGY_PER_INJECT = 64L;
    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedperf");

    private long injectedTotal;
    private final NanoSamples injectNanos = new NanoSamples();
    private final NanoSamples extractNanos = new NanoSamples();
    private final NanoSamples queryNanos = new NanoSamples();
    private final NanoSamples flushNanos = new NanoSamples();
    private final NanoSamples flushWaitNanos = new NanoSamples();
    private final NanoSamples walNanos = new NanoSamples();
    private final NanoSamples walForceNanos = new NanoSamples();
    private final NanoSamples checkpointNanos = new NanoSamples();
    private final NanoSamples truncationNanos = new NanoSamples();
    private long extractedTotal;
    private long flushTicksOver50ms;

    public StoragePerfVerifier(String mode, WorldServer world, Path workspace) {
        super(VERIFIER_ID, "core.storage", world, workspace, mode);
    }

    @Override
    protected void onStart() {
        injectedTotal = 0L;
        extractedTotal = 0L;
    }

    @Override
    protected String logTag() {
        return "STORAGE_PERF";
    }

    @Override
    protected String resultPrefix() {
        return "storage";
    }

    @Override
    protected void warmupOnce() {
        injectOnce();
        checkDeadline();
        queryOnce();
    }

    @Override
    protected void warmupFinished() {
        flushOnce();
        LOGGER.info("STORAGE_PERF_WARMUP warmup={} total={}", warmup, injectedTotal);
    }

    @Override
    protected void measureSample(int index) {
        for (int i = 0; i < iterations; i++) {
            checkDeadline();
            long start = System.nanoTime();
            injectOnce();
            injectNanos.add(System.nanoTime() - start);
            checkDeadline();
            start = System.nanoTime();
            extractOnce();
            extractNanos.add(System.nanoTime() - start);
        }
        for (int i = 0; i < iterations; i++) {
            checkDeadline();
            long start = System.nanoTime();
            queryOnce();
            queryNanos.add(System.nanoTime() - start);
        }
        checkDeadline();
        long start = System.nanoTime();
        HyperdimensionalStorageFile.IoCycleTimings timings = flushOnce();
        long elapsed = System.nanoTime() - start;
        flushNanos.add(elapsed);
        if (elapsed >= 50_000_000L) {
            flushTicksOver50ms++;
        }
        flushWaitNanos.add(Math.max(0L,
                elapsed - timings.walNanos - timings.checkpointNanos - timings.truncationNanos));
        walNanos.add(timings.walNanos);
        walForceNanos.add(timings.walForceNanos);
        checkpointNanos.add(timings.checkpointNanos);
        truncationNanos.add(timings.truncationNanos);
    }

    @Override
    protected void finishMeasurements() {
        double injectP50 = injectNanos.percentileUs(0.50);
        double injectP95 = injectNanos.percentileUs(0.95);
        double injectP99 = injectNanos.percentileUs(0.99);
        double injectMax = injectNanos.percentileUs(1.0);
        double extractP50 = extractNanos.percentileUs(0.50);
        double extractP95 = extractNanos.percentileUs(0.95);
        double extractP99 = extractNanos.percentileUs(0.99);
        double extractMax = extractNanos.percentileUs(1.0);
        double queryP50 = queryNanos.percentileUs(0.50);
        double queryP95 = queryNanos.percentileUs(0.95);
        double queryP99 = queryNanos.percentileUs(0.99);
        double queryMax = queryNanos.percentileUs(1.0);
        double flushP50 = flushNanos.percentileUs(0.50);
        double flushP95 = flushNanos.percentileUs(0.95);
        double flushP99 = flushNanos.percentileUs(0.99);
        double flushMax = flushNanos.percentileUs(1.0);

        long expected = injectedTotal - extractedTotal;
        HugeCount actualCount;
        try {
            actualCount = StorageChannelVerifier.energyTotal(world);
        } catch (Throwable throwable) {
            fail("perf.storage.integrity could not be checked: " + describe(throwable));
            return;
        }

        List<Map<String, Object>> perfAssertions = new ArrayList<>();
        addBudgetedAssertion(perfAssertions, "perf.storage.inject.p95Us", injectP95);
        addBudgetedAssertion(perfAssertions, "perf.storage.extract.p95Us", extractP95);
        addBudgetedAssertion(perfAssertions, "perf.storage.query.p95Us", queryP95);
        addBudgetedAssertion(perfAssertions, "perf.storage.flush.p95Us", flushP95);
        addRecordedAssertion(perfAssertions, "perf.storage.inject.p99Us", injectP99);
        addRecordedAssertion(perfAssertions, "perf.storage.extract.p99Us", extractP99);
        addRecordedAssertion(perfAssertions, "perf.storage.query.p99Us", queryP99);
        addRecordedAssertion(perfAssertions, "perf.storage.flush.p99Us", flushP99);
        addAllocAssertion(perfAssertions);
        addIntegrityAssertion(perfAssertions, expected, actualCount);

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("p50Ms", injectP50 / 1000.0);
        metrics.put("p95Ms", injectP95 / 1000.0);
        metrics.put("p99Ms", injectP99 / 1000.0);
        metrics.put("maxMs", injectMax / 1000.0);
        metrics.put("allocBytes", allocBytes);
        metrics.put("inject.p50Us", injectP50);
        metrics.put("inject.p95Us", injectP95);
        metrics.put("inject.p99Us", injectP99);
        metrics.put("inject.maxUs", injectMax);
        metrics.put("inject.count", injectNanos.count());
        metrics.put("extract.p50Us", extractP50);
        metrics.put("extract.p95Us", extractP95);
        metrics.put("extract.p99Us", extractP99);
        metrics.put("extract.maxUs", extractMax);
        metrics.put("extract.count", extractNanos.count());
        metrics.put("query.p50Us", queryP50);
        metrics.put("query.p95Us", queryP95);
        metrics.put("query.p99Us", queryP99);
        metrics.put("query.maxUs", queryMax);
        metrics.put("query.count", queryNanos.count());
        metrics.put("flush.p50Us", flushP50);
        metrics.put("flush.p95Us", flushP95);
        metrics.put("flush.p99Us", flushP99);
        metrics.put("flush.maxUs", flushMax);
        metrics.put("flush.count", flushNanos.count());
        metrics.put("flush.ticksOver50ms", flushTicksOver50ms);
        metrics.put("flush.wait.p95Us", flushWaitNanos.percentileUs(0.95));
        metrics.put("wal.p95Us", walNanos.percentileUs(0.95));
        metrics.put("wal.force.p95Us", walForceNanos.percentileUs(0.95));
        metrics.put("checkpoint.p95Us", checkpointNanos.percentileUs(0.95));
        metrics.put("truncation.p95Us", truncationNanos.percentileUs(0.95));
        metrics.put("throughputPerSec", injectNanos.throughputPerSec());
        metrics.put("energyPerInject", ENERGY_PER_INJECT);
        metrics.put("injectedTotal", injectedTotal);
        metrics.put("extractedTotal", extractedTotal);
        metrics.put("walBytes", StorageChannelVerifier.storageFile(world, "energy.wal").length());
        metrics.put("checkpointBytes", StorageChannelVerifier.storageFile(world, "energy.bin").length());

        Map<String, Object> operations = new LinkedHashMap<>();
        operations.put("inject", injectNanos.operation());
        operations.put("extract", extractNanos.operation());
        operations.put("query", queryNanos.operation());
        operations.put("flush", flushNanos.operation());
        operations.put("flushWait", flushWaitNanos.operation());
        operations.put("wal", walNanos.operation());
        operations.put("walForce", walForceNanos.operation());
        operations.put("checkpoint", checkpointNanos.operation());
        operations.put("truncation", truncationNanos.operation());

        Map<String, Object> budget = new LinkedHashMap<>();
        if (budgetP95Us > 0.0) {
            budget.put("p95Ms", budgetP95Us / 1000.0);
        }

        Map<String, Object> perf = basePerf();
        perf.put("metrics", metrics);
        perf.put("operations", operations);
        perf.put("budget", budget);
        perf.put("assertions", perfAssertions);
        publishPerf(perf);

        LOGGER.info("STORAGE_PERF_DONE injectP95Us={} queryP95Us={} flushP95Us={} allocBytes={} passed={}",
                injectP95, queryP95, flushP95, allocBytes, isPassed());
    }

    private void injectOnce() {
        long remaining = StorageChannelVerifier.injectEnergy(world, ENERGY_PER_INJECT);
        if (remaining != 0L) {
            throw new IllegalStateException("energy injection left remainder=" + remaining);
        }
        injectedTotal += ENERGY_PER_INJECT;
    }

    private void extractOnce() {
        long extracted = StorageChannelVerifier.extractEnergy(world, ENERGY_PER_INJECT);
        if (extracted != ENERGY_PER_INJECT) {
            throw new IllegalStateException("energy extraction was short: " + extracted);
        }
        extractedTotal += extracted;
    }

    private void queryOnce() {
        StorageChannelVerifier.energyTotal(world);
    }

    private HyperdimensionalStorageFile.IoCycleTimings flushOnce() {
        StorageChannelVerifier.StorageFlushResult result = StorageChannelVerifier.flushEnergyMeasured(world);
        if (result.timings == null) {
            throw new IllegalStateException("energy checkpoint flush did not complete");
        }
        if (result.timings.failed) {
            throw new IllegalStateException("energy checkpoint flush failed: wal=" + result.timings.walFailed
                    + " checkpoint=" + result.timings.checkpointFailed
                    + " truncation=" + result.timings.truncationFailed);
        }
        if (!result.base.isFile()) {
            throw new IllegalStateException("energy checkpoint missing: " + result.base.getAbsolutePath());
        }
        return result.timings;
    }

    private void addIntegrityAssertion(List<Map<String, Object>> perfAssertions, long expected,
                                       HugeCount actualCount) {
        boolean ok = HugeCount.of(expected).equals(actualCount);
        String expectedText = Long.toString(expected);
        String actualText = actualCount.toString();
        assertions.add(ok
                ? AssertionResult.pass(OP, "perf.storage.integrity: energy total matches injected work",
                        expectedText, actualText)
                : AssertionResult.fail(OP, "perf.storage.integrity: energy total diverged from injected work",
                        expectedText, actualText));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", "perf.storage.integrity");
        entry.put("status", ok ? ScenarioStatus.PASS.name() : ScenarioStatus.FAIL.name());
        entry.put("value", actualText);
        entry.put("expected", expectedText);
        perfAssertions.add(entry);
    }
}
