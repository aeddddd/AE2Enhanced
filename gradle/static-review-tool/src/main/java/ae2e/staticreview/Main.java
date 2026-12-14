package ae2e.staticreview;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 静态审查入口。
 *
 * --root <dir>       项目根
 * --mode review      运行全部规则（默认）
 * --mode selftest    运行 invalid/valid fixture 自证
 * --mode update-fqn  重新生成 fqn-baseline.tsv
 * --report <file>    报告写入文件
 * --status <file>    状态写入 properties
 * --timings          额外输出索引/规则耗时
 * --threads <n>      解析与规则线程数（默认 min(8, CPU)）
 * --echo             同时把报告打印到 stdout
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        Map<String, String> options = parse(args);
        File root = new File(options.getOrDefault("root", ".")).getAbsoluteFile();
        String mode = options.getOrDefault("mode", "review");
        int threads = Integer.parseInt(options.getOrDefault("threads", String.valueOf(defaultThreads())));
        boolean timings = options.containsKey("timings");
        try {
            switch (mode) {
                case "review" -> review(root, threads, timings, options);
                case "selftest" -> selftest(root, threads, timings, options);
                case "update-fqn" -> updateFqn(root, threads);
                default -> throw new IllegalArgumentException("未知 mode: " + mode);
            }
        } catch (RuntimeException exception) {
            System.err.println("staticReview tool failed: " + exception);
            System.exit(2);
        }
    }

    private static void review(File root, int threads, boolean timings, Map<String, String> options) {
        List<File> files = new ArrayList<>();
        files.addAll(Util.files(new File(root, "src/main/java"), ".java"));
        files.addAll(Util.files(new File(root, "src/test/java"), ".java"));
        files.addAll(Util.files(new File(root, "src/verification/java"), ".java"));
        long indexStart = System.nanoTime();
        SourceIndex index = JavaIndexer.index(root, files, threads);
        long indexMillis = (System.nanoTime() - indexStart) / 1_000_000L;
        Context context = new Context(root, null, index);
        List<Rule> rules = RuleRegistry.all();
        RuleRegistry.verifyInventory(root, rules);

        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, Math.min(threads, rules.size())),
                named("sr-rule"));
        Map<String, Future<Result>> futures = new LinkedHashMap<>();
        Map<String, Long> ruleMillis = new java.util.concurrent.ConcurrentHashMap<>();
        long rulesStart = System.nanoTime();
        try {
            for (Rule rule : rules) {
                futures.put(rule.id, pool.submit(() -> {
                    long start = System.nanoTime();
                    Result result = rule.run(context);
                    ruleMillis.put(rule.id, (System.nanoTime() - start) / 1_000_000L);
                    return result;
                }));
            }
        } finally {
            pool.shutdown();
        }

        StringBuilder report = new StringBuilder();
        report.append("AE2Enhanced static review: ").append(root.getAbsolutePath()).append('\n');
        int errors = 0;
        int warnings = 0;
        for (Rule rule : rules) {
            Result result;
            try {
                result = futures.get(rule.id).get();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("规则执行被中断", exception);
            } catch (ExecutionException exception) {
                Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                report.append("FAIL ").append(rule.label()).append(": ").append(cause.getMessage()).append('\n');
                errors++;
                continue;
            }
            List<Issue> issues = result.issues;
            boolean hasError = false;
            for (Issue issue : issues) {
                if (issue.error()) {
                    hasError = true;
                    break;
                }
            }
            String level = hasError ? "FAIL" : (issues.isEmpty() ? "PASS" : "WARN");
            report.append(level).append(' ').append(rule.label()).append(": ").append(result.detail).append('\n');
            for (Issue issue : issues) {
                report.append(issue.error() ? "  ERROR " : "  WARN  ").append('[').append(issue.code())
                        .append("] ").append(issue.message()).append('\n');
                if (issue.error()) {
                    errors++;
                } else {
                    warnings++;
                }
            }
        }
        report.append("staticReview: ").append(errors).append(" errors, ").append(warnings)
                .append(" warnings, ").append(rules.size()).append(" checks\n");
        long rulesMillis = (System.nanoTime() - rulesStart) / 1_000_000L;
        if (timings) {
            report.append("[timings] index: ").append(indexMillis).append(" ms (")
                    .append(files.size()).append(" files, ").append(threads).append(" threads)\n");
            report.append("[timings] rules: ").append(rulesMillis).append(" ms\n");
            for (Rule rule : rules) {
                Long millis = ruleMillis.get(rule.id);
                report.append("[timings] ").append(rule.label()).append(": ")
                        .append(millis == null ? 0L : millis).append(" ms\n");
            }
        }
        emit(report, options, errors > 0 ? "staticReview failed with " + errors + " error(s)" : null,
                errors, warnings, rules.size());
    }

    private static void selftest(File root, int threads, boolean timings, Map<String, String> options) {
        File fixtureRoot = new File(root, "src/test/resources/static-review");
        List<File> files = Util.files(fixtureRoot, ".java");
        long start = System.nanoTime();
        SourceIndex index = JavaIndexer.index(root, files, threads);
        long indexMillis = (System.nanoTime() - start) / 1_000_000L;
        long runStart = System.nanoTime();
        SelfTest.Report result = SelfTest.run(root, fixtureRoot, index);
        long runMillis = (System.nanoTime() - runStart) / 1_000_000L;
        StringBuilder report = new StringBuilder();
        report.append("staticReviewSelfTest: fixtures under ").append(Util.rel(root, fixtureRoot)).append('\n');
        for (String line : result.lines) {
            report.append(line).append('\n');
        }
        int failures = 0;
        for (String line : result.lines) {
            if (line.startsWith("FAIL ")) {
                failures++;
            }
        }
        report.append("staticReviewSelfTest: ").append(result.checks).append(" checks, ")
                .append(failures).append(" failures\n");
        if (timings) {
            report.append("[timings] index: ").append(indexMillis).append(" ms (")
                    .append(files.size()).append(" files)\n");
            report.append("[timings] fixtures: ").append(runMillis).append(" ms\n");
        }
        emit(report, options, result.failure, failures, 0, result.checks);
    }

    private static void updateFqn(File root, int threads) {
        List<File> files = Util.files(
                new File(root, "src/main/java/com/github/aeddddd/ae2enhanced"), ".java");
        SourceIndex index = JavaIndexer.index(root, files, threads);
        List<String> lines = new ArrayList<>();
        lines.add("# AE2Enhanced 全限定名基线；只允许减少。新增/增加请改 import 或说明必要性。");
        int count = 0;
        for (FileFacts facts : index.files()) {
            if (facts.fqnCount > 0) {
                lines.add(facts.rel + "\t" + facts.fqnCount);
                count++;
            }
        }
        File file = new File(root, "src/test/resources/architecture/fqn-baseline.tsv");
        write(file, String.join("\n", lines) + "\n");
        System.out.println("wrote " + file + " (" + count + " files)");
    }

    private static void emit(StringBuilder report, Map<String, String> options, String failure,
                             int errors, int warnings, int checks) {
        String text = report.toString();
        String reportPath = options.get("report");
        if (reportPath != null) {
            write(new File(reportPath), text);
        }
        if (options.containsKey("echo") || reportPath == null) {
            System.out.print(text);
        }
        String statusPath = options.get("status");
        if (statusPath != null) {
            Properties status = new Properties();
            status.setProperty("status", failure == null ? "ok" : "failed");
            status.setProperty("errors", Integer.toString(errors));
            status.setProperty("warnings", Integer.toString(warnings));
            status.setProperty("checks", Integer.toString(checks));
            if (failure != null) {
                status.setProperty("failure", failure);
            }
            writeProperties(new File(statusPath), status);
        }
        if (failure != null) {
            System.exit(1);
        }
    }

    private static void write(File file, String text) {
        try {
            File parent = file.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            Files.writeString(file.toPath(), text, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("无法写入 " + file, exception);
        }
    }

    private static void writeProperties(File file, Properties properties) {
        try {
            File parent = file.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            try (var out = Files.newOutputStream(file.toPath())) {
                properties.store(out, null);
            }
        } catch (IOException exception) {
            throw new IllegalStateException("无法写入 " + file, exception);
        }
    }

    private static Map<String, String> parse(String[] args) {
        Map<String, String> options = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (!arg.startsWith("--")) {
                throw new IllegalArgumentException("未知参数: " + arg);
            }
            String key = arg.substring(2);
            if (key.equals("timings") || key.equals("echo")) {
                options.put(key, "true");
            } else {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("参数缺少值: " + arg);
                }
                options.put(key, args[++i]);
            }
        }
        return options;
    }

    private static int defaultThreads() {
        return Math.min(8, Math.max(1, Runtime.getRuntime().availableProcessors()));
    }

    private static ThreadFactory named(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
