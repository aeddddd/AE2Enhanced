package ae2e.staticreview.rules;

import ae2e.staticreview.Context;
import ae2e.staticreview.Facts;
import ae2e.staticreview.FileFacts;
import ae2e.staticreview.Issue;
import ae2e.staticreview.Result;
import ae2e.staticreview.Rule;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** R27 测试方法断言 / R28 测试不得扫描主源码 / R31 *Test 类必须有测试方法。 */
public final class TestRules {

    private static final Set<String> TEST_ANNOTATIONS = Set.of("Test", "ParameterizedTest", "RepeatedTest");
    private static final Set<String> DIAGNOSTIC_TAGS = Set.of(
            "replay", "benchmark", "census", "repro", "diagnostic", "fixture", "legacy");

    private TestRules() {
    }

    public static List<Rule> rules() {
        return List.of(new TestMethodAssertion(), new TestSourceScan(), new TestClassWithoutTest());
    }

    static boolean asserted(Facts.MethodFact method, Facts.ClassFact cls, Set<Facts.MethodFact> visited) {
        if (!visited.add(method)) return false;
        if (method.assertionErrorNew) return true;
        for (Facts.Call call : method.bodyCalls) {
            if (call.local || cls.simpleName.equals(call.receiver)) {
                var helpers = cls.methods.stream().filter(candidate -> candidate.name.equals(call.name)
                        && candidate.accepts(call.arity)).toList();
                if (!helpers.isEmpty()) {
                    if (helpers.stream().allMatch(helper -> asserted(helper, cls, new LinkedHashSet<>(visited)))) return true;
                    continue;
                }
            }
            if (call.name.equals("fail") || call.name.startsWith("assert") || call.name.startsWith("verify")) return true;
        }
        return false;
    }

    private static final class TestMethodAssertion extends Rule {
        TestMethodAssertion() {
            super("R27", "test-method-assertion");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            int testMethods = 0;
            int exempt = 0;
            for (FileFacts facts : context.filesUnder(context.testRuleRoot())) {
                if (facts.rel.contains("/test/bench/") || facts.rel.contains("/test/modpack/")) {
                    continue;
                }
                for (Facts.ClassFact cls : facts.classes) {
                    Set<String> classTags = cls.tagValues;
                    for (Facts.MethodFact method : cls.methods) {
                        boolean test = false;
                        for (String annotation : method.annotations) {
                            if (TEST_ANNOTATIONS.contains(annotation)) {
                                test = true;
                                break;
                            }
                        }
                        if (!test) {
                            continue;
                        }
                        Set<String> tags = new LinkedHashSet<>(classTags);
                        tags.addAll(method.tagValues);
                        boolean diagnostic = false;
                        for (String tag : tags) {
                            if (DIAGNOSTIC_TAGS.contains(tag)) {
                                diagnostic = true;
                                break;
                            }
                        }
                        if (diagnostic) {
                            exempt++;
                            continue;
                        }
                        testMethods++;
                        if (!asserted(method, cls, new LinkedHashSet<>())) {
                            issues.add(Issue.error("R27-ASSERTION", method.name, facts.rel + ":" + method.line + " " + method.name
                                    + " 没有直接断言，也没有可追踪到断言的同类 helper"));
                        }
                    }
                }
            }
            return Result.of(testMethods + " 个测试方法，" + exempt + " 个诊断 tag 豁免，"
                    + issues.size() + " 个无断言", issues);
        }
    }

    private static final class TestSourceScan extends Rule {
        TestSourceScan() {
            super("R28", "test-source-scan");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            for (FileFacts facts : context.filesUnder(context.testRuleRoot())) {
                for (int line : facts.sourcePathLines) {
                    issues.add(Issue.error("R28-SOURCE", facts.rel + ":" + line
                            + " 包含主源码路径；机械源码检查应移至 gradle/static-review-tool"));
                }
            }
            return Result.of(issues.size() + " 处测试主源码路径", issues);
        }
    }

    private static final class TestClassWithoutTest extends Rule {
        TestClassWithoutTest() {
            super("R31", "test-class-without-test");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            int classes = 0;
            for (FileFacts facts : context.filesUnder(context.testRuleRoot())) {
                if (!context.fixture() && !facts.rel.contains("/com/github/aeddddd/ae2enhanced/")) {
                    continue;
                }
                if (facts.rel.contains("/test/support/") || facts.rel.contains("/test/util/")
                        || facts.rel.contains("/test/bench/") || facts.rel.contains("/test/modpack/")) {
                    continue;
                }
                for (Facts.ClassFact cls : facts.classes) {
                    if (cls.nested || !cls.simpleName.endsWith("Test") || cls.isAbstract) {
                        continue;
                    }
                    classes++;
                    boolean hasTest = false;
                    for (Facts.MethodFact method : cls.methods) {
                        for (String annotation : method.annotations) {
                            if (TEST_ANNOTATIONS.contains(annotation) || annotation.equals("TestFactory")) {
                                hasTest = true;
                                break;
                            }
                        }
                        if (hasTest) {
                            break;
                        }
                    }
                    if (!hasTest) {
                        issues.add(Issue.error("R31-EMPTY", cls.simpleName, facts.rel + ":" + cls.line + " 类 " + cls.simpleName
                                + " 没有任何 @Test/@ParameterizedTest/@RepeatedTest/@TestFactory"));
                    }
                }
            }
            return Result.of(classes + " 个 *Test 测试类", issues);
        }
    }
}
