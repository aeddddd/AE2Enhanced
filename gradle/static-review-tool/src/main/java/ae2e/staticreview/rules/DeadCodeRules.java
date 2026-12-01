package ae2e.staticreview.rules;

import ae2e.staticreview.Context;
import ae2e.staticreview.Facts;
import ae2e.staticreview.FileFacts;
import ae2e.staticreview.Issue;
import ae2e.staticreview.Result;
import ae2e.staticreview.Rule;
import ae2e.staticreview.Util;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** R25/R26 方法与调用索引 / R29/R30 成员索引（两条规则共享一次构建）。 */
public final class DeadCodeRules {

    private static final Set<String> METHOD_FRAMEWORK_ANNOTATIONS = Set.of(
            "Override", "SubscribeEvent", "EventHandler", "Inject", "Redirect", "WrapOperation",
            "ModifyVariable", "ModifyArg", "ModifyConstant", "Accessor", "Invoker", "Shadow",
            "Unique", "ZenMethod", "MENetworkEventSubscribe");

    private static final Set<String> MEMBER_FRAMEWORK_ANNOTATIONS = Set.of(
            "Shadow", "Unique", "Inject", "Redirect", "WrapOperation", "ModifyVariable",
            "ModifyArg", "ModifyConstant", "Accessor", "Invoker", "SideOnly", "ZenMethod",
            "SubscribeEvent", "EventHandler", "MENetworkEventSubscribe");

    private static final Pattern TOKEN = Pattern.compile("[A-Za-z_]\\w*");

    private DeadCodeRules() {
    }

    public static List<Rule> rules() {
        return List.of(new UnusedMethods(), new TestOnlyMethods(), new UnusedFields(), new UnusedNestedClasses());
    }

    record Declaration(FileFacts file, String name, int line) {
    }

    static final class MethodIndex {
        final Map<String, Integer> mainCalls = new HashMap<>();
        final Map<String, Integer> testCalls = new HashMap<>();
        final Set<String> reflected = new HashSet<>();
        final Set<String> overridden = new HashSet<>();
        final List<Declaration> declarations = new ArrayList<>();
    }

    static MethodIndex methodIndex(Context context) {
        return (MethodIndex) context.shared("method-index", () -> buildMethodIndex(context));
    }

    private static MethodIndex buildMethodIndex(Context context) {
        MethodIndex index = new MethodIndex();
        collectCalls(context, context.mainRoot(), index.mainCalls, index.reflected);
        collectCalls(context, context.testRoot(), index.testCalls, index.reflected);
        if (context.verifyRoot() != null) {
            collectCalls(context, context.verifyRoot(), index.mainCalls, index.reflected);
        }
        for (FileFacts facts : context.filesUnder(context.mainRoot())) {
            if (facts.rel.contains("/mixin/")) {
                continue;
            }
            for (Facts.ClassFact cls : facts.classes) {
                if (cls.kind.equals("INTERFACE") || cls.kind.equals("ANNOTATION_TYPE")) {
                    continue;
                }
                for (Facts.MethodFact method : cls.methods) {
                    if (!method.hasReturnType || !method.hasBody) {
                        continue;
                    }
                    if (method.name.equals("main") || method.name.equals("<init>")
                            || method.name.equals("<clinit>")) {
                        continue;
                    }
                    if (method.annotations.contains("Override")) {
                        index.overridden.add(method.name);
                    }
                    boolean framework = false;
                    for (String annotation : method.annotations) {
                        if (METHOD_FRAMEWORK_ANNOTATIONS.contains(annotation)) {
                            framework = true;
                            break;
                        }
                    }
                    if (framework) {
                        continue;
                    }
                    index.declarations.add(new Declaration(facts, method.name, method.line));
                }
            }
        }
        return index;
    }

    private static void collectCalls(Context context, File root, Map<String, Integer> counts,
                                     Set<String> reflected) {
        if (root == null) {
            return;
        }
        for (FileFacts facts : context.filesUnder(root)) {
            for (Facts.Call call : facts.calls) {
                if (!call.name.isEmpty()) {
                    counts.merge(call.name, 1, Integer::sum);
                }
                if ((call.name.equals("getMethod") || call.name.equals("getDeclaredMethod")
                        || call.name.equals("getField") || call.name.equals("getDeclaredField"))
                        && call.args != null && !call.args.isEmpty()
                        && call.args.get(0).kind == Facts.ArgKind.STRING) {
                    reflected.add(call.args.get(0).stringValue);
                }
            }
            for (String name : facts.memberRefs) {
                if (!name.isEmpty()) {
                    counts.merge(name, 1, Integer::sum);
                }
            }
        }
    }

    private static boolean isTestSeamName(String name) {
        return name.endsWith("ForTest") || name.endsWith("ForTests") || name.startsWith("debug")
                || name.endsWith("TestOnly") || name.endsWith("TestHook");
    }

    private static final class UnusedMethods extends Rule {
        UnusedMethods() {
            super("R25", "unused-method-ratchet");
        }

        @Override
        public Result run(Context context) {
            MethodIndex index = methodIndex(context);
            List<Issue> issues = new ArrayList<>();
            int zeroCalls = 0;
            for (Declaration declaration : index.declarations) {
                if (declaration.file.rel.contains("/api/") || index.overridden.contains(declaration.name)) {
                    continue;
                }
                if (index.mainCalls.getOrDefault(declaration.name, 0) > 0
                        || index.testCalls.getOrDefault(declaration.name, 0) > 0
                        || index.reflected.contains(declaration.name)) {
                    continue;
                }
                zeroCalls++;
                issues.add(Issue.error(declaration.file.rel + ":" + declaration.line + " " + declaration.name
                        + " 在 main/test 中均无调用；删除或补调用/测试"));
            }
            return Result.of(index.declarations.size() + " 个方法，" + zeroCalls + " 个零调用", issues);
        }
    }

    private static final class TestOnlyMethods extends Rule {
        TestOnlyMethods() {
            super("R26", "test-only-method-ratchet");
        }

        @Override
        public Result run(Context context) {
            MethodIndex index = methodIndex(context);
            List<Issue> issues = new ArrayList<>();
            int testOnly = 0;
            for (Declaration declaration : index.declarations) {
                if (declaration.file.rel.contains("/api/") || isTestSeamName(declaration.name)
                        || index.overridden.contains(declaration.name)) {
                    continue;
                }
                if (index.mainCalls.getOrDefault(declaration.name, 0) > 0
                        || index.testCalls.getOrDefault(declaration.name, 0) == 0
                        || index.reflected.contains(declaration.name)) {
                    continue;
                }
                testOnly++;
                issues.add(Issue.error(declaration.file.rel + ":" + declaration.line + " " + declaration.name
                        + " 只被测试调用；生产代码没有调用方"));
            }
            return Result.of(index.declarations.size() + " 个方法，" + testOnly + " 个 test-only", issues);
        }
    }

    static final class MemberIndex {
        final Map<String, Integer> raw = new HashMap<>();
        final List<Declaration> fields = new ArrayList<>();
        final List<Declaration> nestedClasses = new ArrayList<>();

        int count(String token) {
            return raw.getOrDefault(token, 0);
        }
    }

    static MemberIndex memberIndex(Context context) {
        return (MemberIndex) context.shared("member-index", () -> buildMemberIndex(context));
    }

    private static MemberIndex buildMemberIndex(Context context) {
        MemberIndex index = new MemberIndex();
        // R29/R30 的 fixture 语义：main 根就是 fixture 根（不是 fixture/main），与旧实现一致。
        File mainRoot = context.fixture() ? context.srcRoot() : context.mainRoot();
        File testRoot = context.fixture() ? null : context.testRoot();
        File verifyRoot = context.fixture() ? null : context.verifyRoot();
        addRaw(context, mainRoot, index.raw);
        addRaw(context, testRoot, index.raw);
        addRaw(context, verifyRoot, index.raw);
        if (!context.fixture()) {
            File resources = new File(context.projectRoot(), "src/main/resources");
            if (resources.exists()) {
                for (File file : Util.files(resources, "")) {
                    addTokens(Util.readText(file), index.raw);
                }
            }
        }
        for (FileFacts facts : context.filesUnder(mainRoot)) {
            if (facts.rel.contains("/mixin/") || facts.rel.contains("/api/")) {
                continue;
            }
            for (Facts.ClassFact cls : facts.classes) {
                boolean frameworkClass = false;
                for (String annotation : cls.annotations) {
                    if (MEMBER_FRAMEWORK_ANNOTATIONS.contains(annotation)) {
                        frameworkClass = true;
                        break;
                    }
                }
                if (!frameworkClass && cls.nested && !cls.isPublic && !cls.isProtected) {
                    index.nestedClasses.add(new Declaration(facts, cls.simpleName, cls.line));
                }
            }
            for (Facts.VarFact variable : facts.vars) {
                if (!variable.parentIsClass) {
                    continue;
                }
                boolean framework = false;
                for (String annotation : variable.annotations) {
                    if (MEMBER_FRAMEWORK_ANNOTATIONS.contains(annotation)) {
                        framework = true;
                        break;
                    }
                }
                if (framework) {
                    continue;
                }
                if (variable.name.equals("serialVersionUID") || variable.name.equals("serialPersistentFields")) {
                    continue;
                }
                if (!variable.isPublic && !variable.isProtected) {
                    index.fields.add(new Declaration(facts, variable.name, variable.line));
                }
            }
        }
        return index;
    }

    private static void addRaw(Context context, File root, Map<String, Integer> raw) {
        if (root == null) {
            return;
        }
        for (FileFacts facts : context.filesUnder(root)) {
            addTokens(Util.readText(facts.file), raw);
        }
    }

    private static void addTokens(String text, Map<String, Integer> raw) {
        Matcher matcher = TOKEN.matcher(text);
        while (matcher.find()) {
            raw.merge(matcher.group(), 1, Integer::sum);
        }
    }

    private static final class UnusedFields extends Rule {
        UnusedFields() {
            super("R29", "unused-field");
        }

        @Override
        public Result run(Context context) {
            MemberIndex index = memberIndex(context);
            List<Issue> issues = new ArrayList<>();
            for (Declaration field : index.fields) {
                if (index.count(field.name) <= 1) {
                    issues.add(Issue.error(field.file.rel + ":" + field.line + " " + field.name
                            + " 是私有/包级字段但没有任何读写；删除或补使用"));
                }
            }
            return Result.of(index.fields.size() + " 个私有/包级字段", issues);
        }
    }

    private static final class UnusedNestedClasses extends Rule {
        UnusedNestedClasses() {
            super("R30", "unused-nested-class");
        }

        @Override
        public Result run(Context context) {
            MemberIndex index = memberIndex(context);
            List<Issue> issues = new ArrayList<>();
            for (Declaration nested : index.nestedClasses) {
                if (index.count(nested.name) <= 1) {
                    issues.add(Issue.error(nested.file.rel + ":" + nested.line + " " + nested.name
                            + " 是私有/包级嵌套类但没有任何类型引用；删除或补使用"));
                }
            }
            return Result.of(index.nestedClasses.size() + " 个私有/包级嵌套类", issues);
        }
    }
}
