package ae2e.staticreview;

import ae2e.staticreview.rules.DependencyRules;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class SelfTest {
    public static final class Report {
        public final List<String> lines = new ArrayList<>();
        public int checks;
        public String failure;

        private void check(String label, String error) {
            checks++;
            if (error == null) {
                lines.add("PASS " + label);
            } else {
                lines.add("FAIL " + label + ": " + error);
                if (failure == null) failure = "staticReviewSelfTest " + label + ": " + error;
            }
        }
    }

    private SelfTest() {}

    public static Report run(File projectRoot, File fixtureRoot, SourceIndex index) {
        Report report = new Report();
        List<Rule> rules = RuleRegistry.all();
        var inventory = RuleRegistry.verifyInventory(projectRoot, rules);
        Set<String> directories = new HashSet<>(Set.of("dependency-import", "registry-ratchet-missing-expectations"));
        for (Rule rule : rules) {
            var spec = inventory.get(rule.id);
            String base = spec.fixture();
            directories.add(base + "-invalid");
            directories.add(base + "-valid");
            Context invalid = new Context(projectRoot, new File(fixtureRoot, base + "-invalid"), index);
            Context valid = new Context(projectRoot, new File(fixtureRoot, base + "-valid"), index);
            report.check(rule.id + " invalid", verify(rule, invalid, spec.expected()));
            report.check(rule.id + " valid", verify(rule, valid, List.of()));
            if (rule.id.equals("R17")) {
                Context missing = new Context(projectRoot, new File(fixtureRoot, base + "-missing-expectations"), index);
                report.check("R17 missing expectations", verify(rule, missing, List.of("R17-EXPECTED")));
            }
        }
        File[] extra = fixtureRoot.listFiles(file -> file.isDirectory() && !directories.contains(file.getName()));
        if (extra == null) throw new IllegalStateException("无法读取夹具目录 " + fixtureRoot);
        for (File file : extra) report.check(file.getName(), "未登记的夹具目录");
        Context dependency = new Context(projectRoot, new File(fixtureRoot, "dependency-import"), index);
        var edges = DependencyRules.scanImports(dependency, dependency.fixtureRoot());
        report.check("dependency-import", edges.contains("alpha>beta") ? null : "AST import edge alpha>beta not found");
        return report;
    }

    private static String verify(Rule rule, Context context, List<String> expected) {
        File directory = context.fixtureRoot();
        String input = switch (rule.id) {
            case "R07", "R18" -> ".lang";
            case "R08", "R13" -> ".md";
            case "R10", "R20" -> ".json";
            case "R11" -> ".tsv";
            default -> ".java";
        };
        if (!directory.isDirectory() || Util.files(directory, input).stream().noneMatch(file -> file.length() > 0)) {
            return "fixture 缺少非空 " + input + " 输入: " + directory;
        }
        if (input.equals(".java") && context.filesUnder(directory).stream().allMatch(f -> f.classes.isEmpty())) {
            return "fixture 缺少 Java 类型: " + directory;
        }
        try {
            Result result = rule.run(context);
            var actual = result.issues.stream().map(Issue::key).sorted().toList();
            return actual.equals(expected.stream().sorted().toList()) ? null
                    : "expected " + expected + ", got " + actual + " " + result.issues;
        } catch (RuntimeException exception) {
            return "rule threw " + exception;
        }
    }
}
