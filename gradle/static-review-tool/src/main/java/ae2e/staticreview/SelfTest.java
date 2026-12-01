package ae2e.staticreview;

import ae2e.staticreview.rules.DependencyRules;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;

/** staticReviewSelfTest：对 invalid/valid fixture 复用同一批规则，证明规则仍能失败。 */
public final class SelfTest {

    public static final class Report {
        public final List<String> lines;
        public final int checks;
        public final String failure;

        Report(List<String> lines, int checks, String failure) {
            this.lines = lines;
            this.checks = checks;
            this.failure = failure;
        }
    }

    private SelfTest() {
    }

    public static Report run(File projectRoot, File fixtureRoot, SourceIndex index) {
        Map<String, Rule> rules = new LinkedHashMap<>();
        for (Rule rule : RuleRegistry.all()) {
            rules.put(rule.id, rule);
        }
        List<String> lines = new ArrayList<>();
        int[] checks = {0};
        String[] failure = {null};

        verify(lines, checks, failure, projectRoot, index, "R22 invalid",
                "slot-handler-invalid", rules.get("R22"), true);
        verify(lines, checks, failure, projectRoot, index, "R22 valid",
                "slot-handler-valid", rules.get("R22"), false);
        verify(lines, checks, failure, projectRoot, index, "R23 invalid",
                "tile-update-invalid", rules.get("R23"), true);
        verify(lines, checks, failure, projectRoot, index, "R23 valid",
                "tile-update-valid", rules.get("R23"), false);
        verify(lines, checks, failure, projectRoot, index, "R24 invalid",
                "gui-route-invalid", rules.get("R24"), true);
        verify(lines, checks, failure, projectRoot, index, "R24 valid",
                "gui-route-valid", rules.get("R24"), false);
        verify(lines, checks, failure, projectRoot, index, "R12 invalid",
                "debug-output-invalid", rules.get("R12"), true);
        verify(lines, checks, failure, projectRoot, index, "R12 valid",
                "debug-output-valid", rules.get("R12"), false);
        verify(lines, checks, failure, projectRoot, index, "R14 invalid",
                "single-entry-invalid", rules.get("R14"), true);
        verify(lines, checks, failure, projectRoot, index, "R14 valid",
                "single-entry-valid", rules.get("R14"), false);
        verify(lines, checks, failure, projectRoot, index, "R15 invalid",
                "legacy-recipe-invalid", rules.get("R15"), true);
        verify(lines, checks, failure, projectRoot, index, "R15 valid",
                "legacy-recipe-valid", rules.get("R15"), false);
        verify(lines, checks, failure, projectRoot, index, "R25 invalid",
                "unused-method-invalid", rules.get("R25"), true);
        verify(lines, checks, failure, projectRoot, index, "R25 valid",
                "unused-method-valid", rules.get("R25"), false);
        verify(lines, checks, failure, projectRoot, index, "R26 invalid",
                "test-only-method-invalid", rules.get("R26"), true);
        verify(lines, checks, failure, projectRoot, index, "R26 valid",
                "test-only-method-valid", rules.get("R26"), false);
        verify(lines, checks, failure, projectRoot, index, "R27 invalid",
                "test-assertion-invalid", rules.get("R27"), true);
        verify(lines, checks, failure, projectRoot, index, "R27 valid",
                "test-assertion-valid", rules.get("R27"), false);
        verify(lines, checks, failure, projectRoot, index, "R28 invalid",
                "test-source-scan-invalid", rules.get("R28"), true);
        verify(lines, checks, failure, projectRoot, index, "R28 valid",
                "test-source-scan-valid", rules.get("R28"), false);
        verify(lines, checks, failure, projectRoot, index, "R29 invalid",
                "unused-field-invalid", rules.get("R29"), true);
        verify(lines, checks, failure, projectRoot, index, "R29 valid",
                "unused-field-valid", rules.get("R29"), false);
        verify(lines, checks, failure, projectRoot, index, "R30 invalid",
                "unused-nested-invalid", rules.get("R30"), true);
        verify(lines, checks, failure, projectRoot, index, "R30 valid",
                "unused-nested-valid", rules.get("R30"), false);
        verify(lines, checks, failure, projectRoot, index, "R31 invalid",
                "test-class-invalid", rules.get("R31"), true);
        verify(lines, checks, failure, projectRoot, index, "R31 valid",
                "test-class-valid", rules.get("R31"), false);

        checks[0]++;
        Context dependency = new Context(projectRoot, new File(fixtureRoot, "dependency-import"), index);
        SortedSet<String> edges = DependencyRules.scanImports(dependency,
                new File(fixtureRoot, "dependency-import"));
        if (edges.contains("alpha>beta")) {
            lines.add("PASS dependency-import");
        } else {
            lines.add("FAIL dependency-import: AST import edge alpha>beta not found");
            if (failure[0] == null) {
                failure[0] = "staticReviewSelfTest dependency-import: AST import edge alpha>beta not found";
            }
        }
        return new Report(lines, checks[0], failure[0]);
    }

    private static void verify(List<String> lines, int[] checks, String[] failure, File projectRoot,
                               SourceIndex index, String label, String fixture, Rule rule,
                               boolean shouldFail) {
        checks[0]++;
        Context context = new Context(projectRoot, new File(fixtureRoot(projectRoot), fixture), index);
        Result result;
        try {
            result = rule.run(context);
        } catch (RuntimeException exception) {
            String message = "staticReviewSelfTest " + label + ": rule threw " + exception;
            lines.add("FAIL " + label + ": rule threw " + exception.getMessage());
            if (failure[0] == null) {
                failure[0] = message;
            }
            return;
        }
        boolean failed = result.hasErrors();
        if (failed == shouldFail) {
            lines.add("PASS " + label);
            return;
        }
        String message = "staticReviewSelfTest " + label + ": expected " + (shouldFail ? "failure" : "pass")
                + ", got " + (failed ? "failure" : "pass");
        lines.add("FAIL " + label + ": expected " + (shouldFail ? "failure" : "pass")
                + ", got " + (failed ? "failure" : "pass"));
        if (failure[0] == null) {
            failure[0] = message;
        }
    }

    private static File fixtureRoot(File projectRoot) {
        return new File(projectRoot, "src/test/resources/static-review");
    }
}
