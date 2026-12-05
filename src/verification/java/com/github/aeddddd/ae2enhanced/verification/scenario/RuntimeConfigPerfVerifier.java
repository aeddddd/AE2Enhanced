package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.github.aeddddd.ae2enhanced.config.BootConfig;
import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import com.github.aeddddd.ae2enhanced.integration.RuntimeIntegrationRegistry;
import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * T5 runtime/config 热路径基准：测量启动快照、服务端配置快照和可选集成探测的读取开销。
 *
 * <p>被测调用都是生产热路径上的只读操作：{@link BootConfig#current()}、
 * {@link BootConfig#channelEnabled(String)}、{@link BootConfig#integrationEnabled(String)}、
 * {@link ServerConfig#current()}、{@link RuntimeScopes#currentProcess()} 和
 * {@link RuntimeIntegrationRegistry#isModLoaded(String)}。不触发配置重载，不改变运行时状态。</p>
 */
public final class RuntimeConfigPerfVerifier extends AbstractPerfVerifier {
    public static final String VERIFIER_ID = "runtime-config-perf";

    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedperf");

    private long[] bootNanos = new long[0];
    private long[] configNanos = new long[0];
    private long[] integrationNanos = new long[0];
    private int bootCount;
    private int configCount;
    private int integrationCount;
    private long channelChecks;
    private long integrationChecks;

    public RuntimeConfigPerfVerifier(String mode, WorldServer world, Path workspace) {
        super(VERIFIER_ID, "core.runtime-config", world, workspace, mode);
    }

    @Override
    protected void onStart() {
        int measured = samples * iterations;
        bootNanos = new long[measured];
        configNanos = new long[measured];
        integrationNanos = new long[measured];
    }

    @Override
    protected String logTag() {
        return "RUNTIME_PERF";
    }

    @Override
    protected String resultPrefix() {
        return "runtime";
    }

    @Override
    protected void warmupOnce() {
        cycle();
    }

    @Override
    protected void measureSample(int index) {
        cycle();
    }

    private void cycle() {
        checkDeadline();
        long bootStart = System.nanoTime();
        BootConfig boot = BootConfig.current();
        boot.channelEnabled("energy");
        boot.integrationEnabled("botania");
        bootNanos[bootCount++] = System.nanoTime() - bootStart;
        channelChecks += 2L;

        checkDeadline();
        long configStart = System.nanoTime();
        ServerConfig config = ServerConfig.current();
        long version = config.version;
        if (version < 0L) {
            throw new IllegalStateException("server config version must be non-negative");
        }
        configNanos[configCount++] = System.nanoTime() - configStart;

        checkDeadline();
        long integrationStart = System.nanoTime();
        boolean ae2 = RuntimeIntegrationRegistry.isModLoaded("appliedenergistics2");
        boolean process = RuntimeScopes.currentProcess().isPresent();
        integrationNanos[integrationCount++] = System.nanoTime() - integrationStart;
        integrationChecks += 2L;
        if (!ae2) {
            throw new IllegalStateException("AE2 is not present in the Forge mod list");
        }
        if (!process) {
            throw new IllegalStateException("scenario server has no active process scope");
        }
    }

    @Override
    protected void finishMeasurements() {
        double bootP50 = percentileUs(bootNanos, bootCount, 0.50);
        double bootP95 = percentileUs(bootNanos, bootCount, 0.95);
        double bootP99 = percentileUs(bootNanos, bootCount, 0.99);
        double bootMax = percentileUs(bootNanos, bootCount, 1.0);
        double configP50 = percentileUs(configNanos, configCount, 0.50);
        double configP95 = percentileUs(configNanos, configCount, 0.95);
        double configP99 = percentileUs(configNanos, configCount, 0.99);
        double configMax = percentileUs(configNanos, configCount, 1.0);
        double integrationP50 = percentileUs(integrationNanos, integrationCount, 0.50);
        double integrationP95 = percentileUs(integrationNanos, integrationCount, 0.95);
        double integrationP99 = percentileUs(integrationNanos, integrationCount, 0.99);
        double integrationMax = percentileUs(integrationNanos, integrationCount, 1.0);

        List<Map<String, Object>> perfAssertions = new ArrayList<>();
        addBudgetedAssertion(perfAssertions, "perf.runtime.boot.p95Us", bootP95);
        addBudgetedAssertion(perfAssertions, "perf.runtime.server.p95Us", configP95);
        addBudgetedAssertion(perfAssertions, "perf.runtime.integration.p95Us", integrationP95);
        addRecordedAssertion(perfAssertions, "perf.runtime.boot.p99Us", bootP99);
        addRecordedAssertion(perfAssertions, "perf.runtime.server.p99Us", configP99);
        addRecordedAssertion(perfAssertions, "perf.runtime.integration.p99Us", integrationP99);
        addAllocAssertion(perfAssertions);
        addIntegrityAssertion(perfAssertions);

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("p50Ms", bootP50 / 1000.0);
        metrics.put("p95Ms", bootP95 / 1000.0);
        metrics.put("p99Ms", bootP99 / 1000.0);
        metrics.put("maxMs", bootMax / 1000.0);
        metrics.put("allocBytes", allocBytes);
        metrics.put("boot.p50Us", bootP50);
        metrics.put("boot.p95Us", bootP95);
        metrics.put("boot.p99Us", bootP99);
        metrics.put("boot.maxUs", bootMax);
        metrics.put("boot.count", bootCount);
        metrics.put("server.p50Us", configP50);
        metrics.put("server.p95Us", configP95);
        metrics.put("server.p99Us", configP99);
        metrics.put("server.maxUs", configMax);
        metrics.put("server.count", configCount);
        metrics.put("integration.p50Us", integrationP50);
        metrics.put("integration.p95Us", integrationP95);
        metrics.put("integration.p99Us", integrationP99);
        metrics.put("integration.maxUs", integrationMax);
        metrics.put("integration.count", integrationCount);
        metrics.put("channelChecks", channelChecks);
        metrics.put("integrationChecks", integrationChecks);

        Map<String, Object> operations = new LinkedHashMap<>();
        operations.put("boot", operation(bootP50, bootP95, bootP99, bootMax, bootCount));
        operations.put("server", operation(configP50, configP95, configP99, configMax, configCount));
        operations.put("integration",
                operation(integrationP50, integrationP95, integrationP99, integrationMax, integrationCount));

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

        LOGGER.info("RUNTIME_PERF_DONE bootP95Us={} serverP95Us={} integrationP95Us={} allocBytes={} passed={}",
                bootP95, configP95, integrationP95, allocBytes, isPassed());
    }

    private void addIntegrityAssertion(List<Map<String, Object>> perfAssertions) {
        boolean ok = channelChecks > 0L && integrationChecks > 0L;
        String expectedText = "> 0 checks";
        String actualText = channelChecks + " channel, " + integrationChecks + " integration";
        assertions.add(ok
                ? AssertionResult.pass(OP, "perf.runtime.integrity: config and integration probes completed",
                        expectedText, actualText)
                : AssertionResult.fail(OP, "perf.runtime.integrity: probes did not run", expectedText, actualText));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", "perf.runtime.integrity");
        entry.put("status", ok ? ScenarioStatus.PASS.name() : ScenarioStatus.FAIL.name());
        entry.put("value", actualText);
        entry.put("expected", expectedText);
        perfAssertions.add(entry);
    }
}
