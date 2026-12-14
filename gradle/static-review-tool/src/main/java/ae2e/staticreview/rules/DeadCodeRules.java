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
        return List.of(new UnusedMethods(), new TestOnlyMethods(), new UnusedFields(), new UnusedNestedClasses(),
                new UnusedPublicConstants());
    }

    record Declaration(FileFacts file, String name, int line) {
    }

    /** 按声明类归属的字段；references 用外围类与限定符还原真实读取方。 */
    record FieldDeclaration(FileFacts file, String className, String name, int line, boolean isPrivate, boolean isFinal) {
    }

    private record MethodDeclaration(FileFacts file, Facts.MethodFact method) {
        boolean called(Map<String, Set<Integer>> calls) {
            Set<Integer> arities = calls.getOrDefault(method.name, Set.of());
            return arities.contains(-1) || arities.stream().anyMatch(method::accepts);
        }
    }

    static final class MethodIndex {
        final Map<String, Set<Integer>> mainCalls = new HashMap<>();
        final Map<String, Set<Integer>> testCalls = new HashMap<>();
        final Set<String> reflected = new HashSet<>();
        final Set<String> overridden = new HashSet<>();
        final List<MethodDeclaration> declarations = new ArrayList<>();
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
                    index.declarations.add(new MethodDeclaration(facts, method));
                }
            }
        }
        return index;
    }

    private static void collectCalls(Context context, File root, Map<String, Set<Integer>> counts,
                                     Set<String> reflected) {
        if (root == null) {
            return;
        }
        for (FileFacts facts : context.filesUnder(root)) {
            for (Facts.Call call : facts.calls) {
                if (!call.name.isEmpty()) {
                    counts.computeIfAbsent(call.name, ignored -> new HashSet<>()).add(call.arity);
                }
                if ((call.name.equals("getMethod") || call.name.equals("getDeclaredMethod"))
                        && call.args != null && !call.args.isEmpty()
                        && call.args.get(0).kind == Facts.ArgKind.STRING) {
                    reflected.add(call.args.get(0).stringValue);
                }
            }
            for (String name : facts.memberRefs) {
                if (!name.isEmpty()) {
                    counts.computeIfAbsent(name, ignored -> new HashSet<>()).add(-1);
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
            for (MethodDeclaration declaration : index.declarations) {
                if (declaration.file.rel.contains("/api/") || index.overridden.contains(declaration.method.name)) {
                    continue;
                }
                if (declaration.called(index.mainCalls)
                        || declaration.called(index.testCalls)
                        || index.reflected.contains(declaration.method.name)) {
                    continue;
                }
                if (!declaration.method.isPrivate && (index.mainCalls.containsKey(declaration.method.name)
                        || index.testCalls.containsKey(declaration.method.name))) {
                    issues.add(Issue.warn("R25-ARITY", declaration.method.name, declaration.file.rel + ":" + declaration.method.line
                            + " " + declaration.method.name + " 仅发现其他参数个数的同名调用，需核实外部入口"));
                    continue;
                }
                zeroCalls++;
                issues.add(Issue.error("R25-UNUSED", declaration.method.name, declaration.file.rel + ":" + declaration.method.line + " " + declaration.method.name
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
            for (MethodDeclaration declaration : index.declarations) {
                if (declaration.file.rel.contains("/api/") || isTestSeamName(declaration.method.name)
                        || index.overridden.contains(declaration.method.name)) {
                    continue;
                }
                if (declaration.called(index.mainCalls)
                        || !declaration.called(index.testCalls)
                        || index.reflected.contains(declaration.method.name)) {
                    continue;
                }
                if (!declaration.method.isPrivate && index.mainCalls.containsKey(declaration.method.name)) {
                    issues.add(Issue.warn("R26-ARITY", declaration.method.name, declaration.file.rel + ":" + declaration.method.line
                            + " " + declaration.method.name + " 仅测试调用参数个数匹配，需核实外部入口"));
                    continue;
                }
                testOnly++;
                issues.add(Issue.error("R26-TEST-ONLY", declaration.method.name, declaration.file.rel + ":" + declaration.method.line + " " + declaration.method.name
                        + " 只被测试调用；生产代码没有调用方"));
            }
            return Result.of(index.declarations.size() + " 个方法，" + testOnly + " 个 test-only", issues);
        }
    }

    static final class MemberIndex {
        final Set<String> nestedReferences = new HashSet<>();
        final List<FieldDeclaration> fields = new ArrayList<>();
        final List<FieldDeclaration> publicConstants = new ArrayList<>();
        final List<Declaration> nestedClasses = new ArrayList<>();
        record Usage(FileFacts file, Facts.ReferenceFact reference) {}
        final Map<String, List<Usage>> reads = new HashMap<>();
        final Map<String, List<Usage>> writes = new HashMap<>();
        final Set<String> knownClasses = new HashSet<>();
        final Map<String, Set<String>> fieldNamesByClass = new HashMap<>();
        final Set<String> backgroundNames = new HashSet<>();
        final Map<String, List<Usage>> reflectedFields = new HashMap<>();

        boolean used(FieldDeclaration field) {
            for (Usage usage : reflectedFields.getOrDefault(field.name, List.of())) {
                String owner = usage.reference.qualifier();
                if (owner == null ? usage.file == field.file : owner.equals(field.className)) return true;
            }
            return backgroundNames.contains(field.name) || matches(field, reads);
        }

        boolean written(FieldDeclaration field) {
            return matches(field, writes);
        }

        private boolean matches(FieldDeclaration field, Map<String, List<Usage>> index) {
            Set<String> declaringClasses = fieldNamesByClass.getOrDefault(field.name, Set.of());
            for (Usage usage : index.getOrDefault(field.name, List.of())) {
                if (field.isPrivate && usage.file != field.file) continue;
                if (!field.isPrivate && !field.file.packageName.equals(usage.file.packageName) && !field.isFinal) continue;
                Facts.ReferenceFact reference = usage.reference;
                String qualifier = reference.qualifier();
                if (qualifier != null && knownClasses.contains(qualifier)) {
                    if (qualifier.equals(field.className)) {
                        return true;
                    }
                    continue;
                }
                if (qualifier != null && !qualifier.equals("this")) return true;
                if ("this".equals(qualifier) && !reference.owners().contains(field.className)) continue;
                if (declaringClasses.stream().anyMatch(reference.owners()::contains)) {
                    if (reference.owners().contains(field.className)) {
                        return true;
                    }
                    continue;
                }
                // 限定符不是已知类，且外围类都不声明该名字：静态导入/嵌套类访问，保守全局视为已用。
                return true;
            }
            return false;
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
        File resources = context.dataFile("src/main/resources");
        if (resources.exists()) {
            for (File file : Util.files(resources, "")) {
                if (!isTextResource(file)) {
                    continue;
                }
                String text = Util.readText(file);
                addTokens(text, index.nestedReferences);
                if (file.getName().endsWith(".lang")) {
                    for (String line : text.split("\\R")) {
                        int separator = line.indexOf('=');
                        if (separator > 0 && !line.trim().startsWith("#")) {
                            addTokens(line.substring(0, separator), index.backgroundNames);
                        }
                    }
                } else {
                    addTokens(text, index.backgroundNames);
                }
            }
        }
        addReferences(context, mainRoot, index);
        addReferences(context, testRoot, index);
        addReferences(context, verifyRoot, index);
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
                FieldDeclaration field = new FieldDeclaration(facts, variable.className, variable.name,
                        variable.line, variable.isPrivate, variable.isFinal);
                if (!variable.isPublic && !variable.isProtected) {
                    index.fields.add(field);
                    index.fieldNamesByClass.computeIfAbsent(variable.name, ignored -> new HashSet<>())
                            .add(variable.className);
                } else if (variable.isPublic && variable.isStatic && variable.isFinal
                        && !variable.classKind.equals("ENUM")) {
                    index.publicConstants.add(field);
                    index.fieldNamesByClass.computeIfAbsent(variable.name, ignored -> new HashSet<>())
                            .add(variable.className);
                }
            }
        }
        return index;
    }

    private static void addReferences(Context context, File root, MemberIndex index) {
        if (root == null) {
            return;
        }
        for (FileFacts facts : context.filesUnder(root)) {
            for (Facts.ClassFact cls : facts.classes) {
                index.knownClasses.add(cls.simpleName);
            }
            index.nestedReferences.addAll(facts.usedIdentifiers);
            index.nestedReferences.addAll(facts.memberSelectNames);
            for (String literal : facts.stringLiterals) addTokens(literal, index.nestedReferences);
            for (var reference : facts.reflectedFields) {
                index.reflectedFields.computeIfAbsent(reference.name(), ignored -> new ArrayList<>())
                        .add(new MemberIndex.Usage(facts, reference));
            }
            for (var reference : facts.references) {
                index.reads.computeIfAbsent(reference.name(), ignored -> new ArrayList<>()).add(new MemberIndex.Usage(facts, reference));
            }
            for (var reference : facts.writes) {
                index.writes.computeIfAbsent(reference.name(), ignored -> new ArrayList<>()).add(new MemberIndex.Usage(facts, reference));
            }
        }
    }

    private static boolean isTextResource(File file) {
        String name = file.getName();
        return name.endsWith(".json") || name.endsWith(".mcmeta") || name.endsWith(".lang")
                || name.endsWith(".tsv") || name.endsWith(".txt") || name.endsWith(".cfg")
                || name.endsWith(".properties") || name.endsWith(".xml") || name.endsWith(".md");
    }

    private static void addTokens(String text, Set<String> names) {
        Matcher matcher = TOKEN.matcher(text);
        while (matcher.find()) {
            names.add(matcher.group());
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
            for (FieldDeclaration field : index.fields) {
                if (!index.used(field) && (field.isFinal || !index.written(field))) {
                    issues.add(Issue.error("R29-UNUSED", field.className + "." + field.name, field.file.rel + ":" + field.line + " " + field.name
                            + " 是私有/包级字段但没有任何读取方；删除或补使用"));
                }
            }
            return Result.of(index.fields.size() + " 个私有/包级字段", issues);
        }
    }

    private static final class UnusedPublicConstants extends Rule {
        UnusedPublicConstants() {
            super("R48", "unused-public-constant");
        }

        @Override
        public Result run(Context context) {
            MemberIndex index = memberIndex(context);
            List<Issue> issues = new ArrayList<>();
            for (FieldDeclaration field : index.publicConstants) {
                if (!index.used(field)) {
                    issues.add(Issue.error("R48-UNUSED", field.name, field.file.rel + ":" + field.line + " " + field.name
                            + " 是 public static final 常量但项目内没有读取方；删除、降级可见性或补使用"));
                }
            }
            return Result.of(index.publicConstants.size() + " 个 public static final 常量", issues);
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
                if (!index.nestedReferences.contains(nested.name)) {
                    issues.add(Issue.error("R30-UNUSED", nested.name, nested.file.rel + ":" + nested.line + " " + nested.name
                            + " 是私有/包级嵌套类但没有任何类型引用；删除或补使用"));
                }
            }
            return Result.of(index.nestedClasses.size() + " 个私有/包级嵌套类", issues);
        }
    }
}
