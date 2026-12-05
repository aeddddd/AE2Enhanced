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
        verify(lines, checks, failure, projectRoot, index, "R35 invalid",
                "packet-construction-invalid", rules.get("R35"), true);
        verify(lines, checks, failure, projectRoot, index, "R35 valid",
                "packet-construction-valid", rules.get("R35"), false);
        verify(lines, checks, failure, projectRoot, index, "R36 invalid",
                "packet-wire-invalid", rules.get("R36"), true);
        verify(lines, checks, failure, projectRoot, index, "R36 valid",
                "packet-wire-valid", rules.get("R36"), false);
        verify(lines, checks, failure, projectRoot, index, "R37 invalid",
                "config-lang-invalid", rules.get("R37"), true);
        verify(lines, checks, failure, projectRoot, index, "R37 valid",
                "config-lang-valid", rules.get("R37"), false);
        verify(lines, checks, failure, projectRoot, index, "R38 invalid",
                "config-write-invalid", rules.get("R38"), true);
        verify(lines, checks, failure, projectRoot, index, "R38 valid",
                "config-write-valid", rules.get("R38"), false);
        verify(lines, checks, failure, projectRoot, index, "R39 invalid",
                "unused-imports-invalid", rules.get("R39"), true);
        verify(lines, checks, failure, projectRoot, index, "R39 valid",
                "unused-imports-valid", rules.get("R39"), false);
        verify(lines, checks, failure, projectRoot, index, "R01 invalid",
                "version-invalid", rules.get("R01"), true);
        verify(lines, checks, failure, projectRoot, index, "R01 valid",
                "version-valid", rules.get("R01"), false);
        verify(lines, checks, failure, projectRoot, index, "R02 invalid",
                "dependency-ratchet-invalid", rules.get("R02"), true);
        verify(lines, checks, failure, projectRoot, index, "R02 valid",
                "dependency-ratchet-valid", rules.get("R02"), false);
        verify(lines, checks, failure, projectRoot, index, "R03 invalid",
                "dependency-cycle-invalid", rules.get("R03"), true);
        verify(lines, checks, failure, projectRoot, index, "R03 valid",
                "dependency-cycle-valid", rules.get("R03"), false);
        verify(lines, checks, failure, projectRoot, index, "R04 invalid",
                "forbidden-edge-invalid", rules.get("R04"), true);
        verify(lines, checks, failure, projectRoot, index, "R04 valid",
                "forbidden-edge-valid", rules.get("R04"), false);
        verify(lines, checks, failure, projectRoot, index, "R05 invalid",
                "protocol-catalog-invalid", rules.get("R05"), true);
        verify(lines, checks, failure, projectRoot, index, "R05 valid",
                "protocol-catalog-valid", rules.get("R05"), false);
        verify(lines, checks, failure, projectRoot, index, "R06 invalid",
                "gui-ids-invalid", rules.get("R06"), true);
        verify(lines, checks, failure, projectRoot, index, "R06 valid",
                "gui-ids-valid", rules.get("R06"), false);
        verify(lines, checks, failure, projectRoot, index, "R07 invalid",
                "lang-parity-invalid", rules.get("R07"), true);
        verify(lines, checks, failure, projectRoot, index, "R07 valid",
                "lang-parity-valid", rules.get("R07"), false);
        verify(lines, checks, failure, projectRoot, index, "R08 invalid",
                "guide-index-invalid", rules.get("R08"), true);
        verify(lines, checks, failure, projectRoot, index, "R08 valid",
                "guide-index-valid", rules.get("R08"), false);
        verify(lines, checks, failure, projectRoot, index, "R09 invalid",
                "page-limit-invalid", rules.get("R09"), true);
        verify(lines, checks, failure, projectRoot, index, "R09 valid",
                "page-limit-valid", rules.get("R09"), false);
        verifyWarning(lines, checks, failure, projectRoot, index, "R10 invalid",
                "mixin-config-invalid", rules.get("R10"));
        verify(lines, checks, failure, projectRoot, index, "R10 valid",
                "mixin-config-valid", rules.get("R10"), false);
        verify(lines, checks, failure, projectRoot, index, "R11 invalid",
                "mixin-contracts-invalid", rules.get("R11"), true);
        verify(lines, checks, failure, projectRoot, index, "R11 valid",
                "mixin-contracts-valid", rules.get("R11"), false);
        verify(lines, checks, failure, projectRoot, index, "R13 invalid",
                "guide-links-invalid", rules.get("R13"), true);
        verify(lines, checks, failure, projectRoot, index, "R13 valid",
                "guide-links-valid", rules.get("R13"), false);
        verify(lines, checks, failure, projectRoot, index, "R16 invalid",
                "fqn-invalid", rules.get("R16"), true);
        verify(lines, checks, failure, projectRoot, index, "R16 valid",
                "fqn-valid", rules.get("R16"), false);
        verify(lines, checks, failure, projectRoot, index, "R17 invalid",
                "registry-ratchet-invalid", rules.get("R17"), true);
        verify(lines, checks, failure, projectRoot, index, "R17 valid",
                "registry-ratchet-valid", rules.get("R17"), false);
        verify(lines, checks, failure, projectRoot, index, "R17 missing expectations",
                "registry-ratchet-missing-expectations", rules.get("R17"), true);
        verify(lines, checks, failure, projectRoot, index, "R18 invalid",
                "lang-format-invalid", rules.get("R18"), true);
        verify(lines, checks, failure, projectRoot, index, "R18 valid",
                "lang-format-valid", rules.get("R18"), false);
        verify(lines, checks, failure, projectRoot, index, "R19 invalid",
                "service-providers-invalid", rules.get("R19"), true);
        verify(lines, checks, failure, projectRoot, index, "R19 valid",
                "service-providers-valid", rules.get("R19"), false);
        verify(lines, checks, failure, projectRoot, index, "R20 invalid",
                "resource-references-invalid", rules.get("R20"), true);
        verify(lines, checks, failure, projectRoot, index, "R20 valid",
                "resource-references-valid", rules.get("R20"), false);
        verify(lines, checks, failure, projectRoot, index, "R32 invalid",
                "terminal-chrome-invalid", rules.get("R32"), true);
        verify(lines, checks, failure, projectRoot, index, "R32 valid",
                "terminal-chrome-valid", rules.get("R32"), false);
        verify(lines, checks, failure, projectRoot, index, "R33 invalid",
                "virtual-handler-invalid", rules.get("R33"), true);
        verify(lines, checks, failure, projectRoot, index, "R33 valid",
                "virtual-handler-valid", rules.get("R33"), false);
        verify(lines, checks, failure, projectRoot, index, "R34 invalid",
                "central-architecture-invalid", rules.get("R34"), true);
        verify(lines, checks, failure, projectRoot, index, "R34 valid",
                "central-architecture-valid", rules.get("R34"), false);
        verify(lines, checks, failure, projectRoot, index, "R40 invalid",
                "mixin-injection-contracts-invalid", rules.get("R40"), true);
        verify(lines, checks, failure, projectRoot, index, "R40 valid",
                "mixin-injection-contracts-valid", rules.get("R40"), false);
        verify(lines, checks, failure, projectRoot, index, "R41 invalid",
                "write-only-field-invalid", rules.get("R41"), true);
        verify(lines, checks, failure, projectRoot, index, "R41 valid",
                "write-only-field-valid", rules.get("R41"), false);
        verify(lines, checks, failure, projectRoot, index, "R42 invalid",
                "duplicate-method-body-invalid", rules.get("R42"), true);
        verify(lines, checks, failure, projectRoot, index, "R42 valid",
                "duplicate-method-body-valid", rules.get("R42"), false);
        verify(lines, checks, failure, projectRoot, index, "R43 invalid",
                "discarded-exact-invalid", rules.get("R43"), true);
        verify(lines, checks, failure, projectRoot, index, "R43 valid",
                "discarded-exact-valid", rules.get("R43"), false);
        verify(lines, checks, failure, projectRoot, index, "R44 invalid",
                "guisync-channel-invalid", rules.get("R44"), true);
        verify(lines, checks, failure, projectRoot, index, "R44 valid",
                "guisync-channel-valid", rules.get("R44"), false);
        verify(lines, checks, failure, projectRoot, index, "R45 invalid",
                "cache-limit-invalid", rules.get("R45"), true);
        verify(lines, checks, failure, projectRoot, index, "R45 valid",
                "cache-limit-valid", rules.get("R45"), false);
        verify(lines, checks, failure, projectRoot, index, "R46 invalid",
                "mutable-monitor-invalid", rules.get("R46"), true);
        verify(lines, checks, failure, projectRoot, index, "R46 valid",
                "mutable-monitor-valid", rules.get("R46"), false);
        verify(lines, checks, failure, projectRoot, index, "R47 invalid",
                "test-hygiene-invalid", rules.get("R47"), true);
        verify(lines, checks, failure, projectRoot, index, "R47 valid",
                "test-hygiene-valid", rules.get("R47"), false);
        verify(lines, checks, failure, projectRoot, index, "R48 invalid",
                "unused-public-constant-invalid", rules.get("R48"), true);
        verify(lines, checks, failure, projectRoot, index, "R48 valid",
                "unused-public-constant-valid", rules.get("R48"), false);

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

    /** R10 按设计只报 warning：invalid fixture 证明它能被检出，而不是要求 error。 */
    private static void verifyWarning(List<String> lines, int[] checks, String[] failure, File projectRoot,
                                      SourceIndex index, String label, String fixture, Rule rule) {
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
        if (!result.issues.isEmpty()) {
            lines.add("PASS " + label);
            return;
        }
        String message = "staticReviewSelfTest " + label + ": expected a warning, got none";
        lines.add("FAIL " + label + ": expected a warning, got none");
        if (failure[0] == null) {
            failure[0] = message;
        }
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
