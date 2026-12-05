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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * R41-R47 工程加固规则（engineering-backlog SR-07/SR-08/SR-09/SR-10/SR-11/SR-12/SR-13）。
 * 规则只使用 AST 事实，不解析字符串源码；无法从 AST 证明的边界在各自 detail 中排除。
 */
public final class HardeningRules {

    private static final Set<String> FRAMEWORK_FIELD_ANNOTATIONS = Set.of(
            "Shadow", "Unique", "SideOnly", "SubscribeEvent", "EventHandler", "MENetworkEventSubscribe");
    private static final Set<String> MUTATION_CALLS = Set.of(
            "put", "putIfAbsent", "add", "addAll", "offer", "push", "append");
    private static final Set<String> DIAGNOSTIC_TAGS = Set.of(
            "replay", "benchmark", "census", "repro", "diagnostic", "fixture", "legacy");

    private HardeningRules() {
    }

    public static List<Rule> rules() {
        return List.of(new WriteOnlyFields(), new DuplicateMethodBodies(), new DiscardedExactResults(),
                new GuiSyncUniqueChannels(), new CacheLimitGuards(), new MutableFieldMonitors(),
                new TestHygiene());
    }

    private static boolean isFrameworkField(Facts.VarFact field) {
        for (String annotation : field.annotations) {
            if (FRAMEWORK_FIELD_ANNOTATIONS.contains(annotation)) {
                return true;
            }
        }
        return false;
    }

    private static String lastSegment(String target) {
        int index = target.lastIndexOf('.');
        return index < 0 ? target : target.substring(index + 1);
    }

    private static final class WriteOnlyFields extends Rule {
        WriteOnlyFields() {
            super("R41", "write-only-field");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            List<FileFacts> sources = context.filesUnder(context.srcRoot());
            Map<String, Set<String>> packageReads = new HashMap<>();
            for (FileFacts facts : sources) {
                Set<String> reads = packageReads.computeIfAbsent(facts.packageName,
                        ignored -> new HashSet<>());
                reads.addAll(facts.readIdentifiers);
                reads.addAll(facts.readMembers);
            }
            int checked = 0;
            for (FileFacts facts : sources) {
                if (facts.rel.contains("/mixin/") || facts.rel.contains("/api/")) {
                    continue;
                }
                for (Facts.VarFact field : facts.vars) {
                    if (!field.parentIsClass || field.isPublic || field.isProtected || field.isFinal
                            || isFrameworkField(field)) {
                        continue;
                    }
                    if (field.name.equals("serialVersionUID") || field.name.equals("serialPersistentFields")) {
                        continue;
                    }
                    checked++;
                    boolean read = facts.readIdentifiers.contains(field.name)
                            || facts.readMembers.contains(field.name)
                            || isReflectionFieldRead(facts, field.name)
                            || (!field.isPrivate && packageReads.get(facts.packageName).contains(field.name));
                    if (read) {
                        continue;
                    }
                    int writes = 0;
                    for (Facts.AssignmentFact assignment : facts.assignments) {
                        if (lastSegment(assignment.target()).equals(field.name)) {
                            writes++;
                        }
                    }
                    if (writes > 0) {
                        issues.add(Issue.error(facts.rel + ":" + field.line + " " + field.name
                                + " 只被赋值、没有任何读取方；删除或补读取（只写字段通常是漏用）"));
                    }
                }
            }
            return Result.of(checked + " 个私有/包级可变字段", issues);
        }
    }

    private static boolean isReflectionFieldRead(FileFacts facts, String fieldName) {
        for (Facts.Call call : facts.calls) {
            if (!call.name.equals("getDeclaredField") && !call.name.equals("getField") || call.args == null) {
                continue;
            }
            for (Facts.Arg argument : call.args) {
                if (argument.kind == Facts.ArgKind.STRING && fieldName.equals(argument.stringValue)) {
                    return true;
                }
            }
        }
        return false;
    }

    private record MethodBody(FileFacts file, String className, String name, int line, String body,
                              boolean reportable) {
    }

    private static final class DuplicateMethodBodies extends Rule {
        DuplicateMethodBodies() {
            super("R42", "duplicate-method-body");
        }

        @Override
        public Result run(Context context) {
            Map<String, List<MethodBody>> groups = new LinkedHashMap<>();
            int checked = 0;
            for (FileFacts facts : context.filesUnder(context.srcRoot())) {
                if (facts.rel.contains("/mixin/") || facts.rel.contains("/api/")) {
                    continue;
                }
                for (Facts.ClassFact cls : facts.classes) {
                    if (cls.kind.equals("INTERFACE") || cls.kind.equals("ANNOTATION_TYPE")) {
                        continue;
                    }
                    for (Facts.MethodFact method : cls.methods) {
                        if (!method.name.equals("copyOfList") && !method.name.equals("copyOfMap")
                                && !method.name.equals("isBlank")) {
                            continue;
                        }
                        if (!method.hasBody || method.name.equals("<init>") || method.name.equals("<clinit>")) {
                            continue;
                        }
                        if (isTrivial(method.normalizedBody)) {
                            continue;
                        }
                        boolean reportable = !method.isPublic && !method.isProtected;
                        if (reportable) {
                            checked++;
                        }
                        groups.computeIfAbsent(method.normalizedBody, ignored -> new ArrayList<>())
                                .add(new MethodBody(facts, cls.simpleName, method.name, method.line,
                                        method.normalizedBody, reportable));
                    }
                }
            }
            List<Issue> issues = new ArrayList<>();
            for (List<MethodBody> group : groups.values()) {
                if (group.size() < 2) {
                    continue;
                }
                for (MethodBody body : group) {
                    if (!body.reportable()) {
                        continue;
                    }
                    List<String> peers = new ArrayList<>();
                    for (MethodBody peer : group) {
                        if (peer != body) {
                            peers.add(peer.className + "." + peer.name + ":" + peer.line);
                        }
                    }
                    issues.add(Issue.error(body.file.rel + ":" + body.line + " " + body.className + "."
                            + body.name + " 的方法体与 " + String.join(", ", peers)
                            + " 归一化后完全相同；抽公共方法，不要复制实现"));
                }
            }
            return Result.of(checked + " 个私有/包级方法体，" + issues.size() + " 个重复声明", issues);
        }

        /** 忽略空体、单条 return/throw 和过短方法体，避免把 getter/防御式返回当作复制实现。 */
        private static boolean isTrivial(String body) {
            if (body.isEmpty() || body.length() < 40) {
                return true;
            }
            if (body.equals("{}")) {
                return true;
            }
            return body.matches("\\{return[^;]{0,80};?}") || body.matches("\\{thrownew[^;]{0,120};?}");
        }
    }

    private static final class DiscardedExactResults extends Rule {
        DiscardedExactResults() {
            super("R43", "discarded-math-exact");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            int discarded = 0;
            int prechecks = 0;
            for (FileFacts facts : context.filesUnder(context.srcRoot())) {
                for (Facts.DiscardedCallFact call : facts.discardedCalls) {
                    discarded++;
                    if (call.arithmeticProtected()) {
                        prechecks++;
                        continue;
                    }
                    boolean twoPhasePrecheck = false;
                    for (Facts.ExactUseFact use : facts.exactUses) {
                        if (use.method().equals(call.method()) && use.signature().equals(call.signature())) {
                            twoPhasePrecheck = true;
                            break;
                        }
                    }
                    if (twoPhasePrecheck) {
                        prechecks++;
                        continue;
                    }
                    issues.add(Issue.error(facts.rel + ":" + call.line() + " Math." + call.name()
                            + " 的结果被丢弃，外层也没有捕获 ArithmeticException；"
                            + "要么把结果用于计算，要么放进 try/catch (ArithmeticException) 明确作为预检"));
                }
            }
            return Result.of(discarded + " 个丢弃的 Math.*Exact，其中 " + prechecks
                    + " 个为明确预检（try/catch ArithmeticException 或同方法两段式校验）", issues);
        }
    }

    private record SyncField(String className, String name, int line, long channel) {
    }

    private static final class GuiSyncUniqueChannels extends Rule {
        GuiSyncUniqueChannels() {
            super("R44", "guisync-unique-channel");
        }

        @Override
        public Result run(Context context) {
            Map<String, List<Facts.ClassFact>> classesByName = new HashMap<>();
            Map<String, List<SyncField>> fieldsByClass = new LinkedHashMap<>();
            Map<String, Set<Long>> constantValues = new HashMap<>();
            List<FileFacts> sources = context.filesUnder(context.srcRoot());
            for (FileFacts facts : sources) {
                if (facts.rel.contains("/mixin/") || facts.rel.contains("/api/")) {
                    continue;
                }
                for (Facts.VarFact field : facts.vars) {
                    if (field.intValue != null) {
                        constantValues.computeIfAbsent(field.name, ignored -> new LinkedHashSet<>())
                                .add(field.intValue);
                    }
                }
                for (Facts.ClassFact cls : facts.classes) {
                    classesByName.computeIfAbsent(cls.simpleName, ignored -> new ArrayList<>()).add(cls);
                }
            }
            int unresolved = 0;
            for (FileFacts facts : sources) {
                if (facts.rel.contains("/mixin/") || facts.rel.contains("/api/")) {
                    continue;
                }
                for (Facts.VarFact field : facts.vars) {
                    if (!field.parentIsClass) {
                        continue;
                    }
                    Long channel = field.guiSyncValue;
                    if (channel == null && field.guiSyncConstant != null) {
                        Set<Long> values = constantValues.get(field.guiSyncConstant);
                        if (values != null && values.size() == 1) {
                            channel = values.iterator().next();
                        }
                    }
                    if (channel != null) {
                        fieldsByClass.computeIfAbsent(field.className, ignored -> new ArrayList<>())
                                .add(new SyncField(field.className, field.name, field.line, channel));
                    } else if (field.annotations.contains("GuiSync")) {
                        unresolved++;
                    }
                }
            }
            List<Issue> issues = new ArrayList<>();
            int chains = 0;
            int externalParents = 0;
            for (String className : fieldsByClass.keySet()) {
                List<Facts.ClassFact> owners = classesByName.get(className);
                if (owners == null || owners.size() != 1) {
                    // 同名类无法可靠解析继承链，跳过而不是猜。
                    continue;
                }
                chains++;
                Map<Long, SyncField> seen = new LinkedHashMap<>();
                Set<String> visited = new LinkedHashSet<>();
                Facts.ClassFact current = owners.get(0);
                while (current != null && visited.add(current.simpleName)) {
                    for (SyncField field : fieldsByClass.getOrDefault(current.simpleName, List.of())) {
                        SyncField previous = seen.putIfAbsent(field.channel, field);
                        if (previous != null) {
                            issues.add(Issue.error(field.className + "." + field.name + " (line " + field.line
                                    + ") 的 @GuiSync(" + field.channel + ") 与 " + previous.className + "."
                                    + previous.name + " (line " + previous.line
                                    + ") 冲突；继承链上同一通道会覆盖父类同步字段"));
                        }
                    }
                    String superName = current.superName;
                    if (superName == null || superName.isEmpty() || superName.equals("Object")) {
                        current = null;
                        continue;
                    }
                    List<Facts.ClassFact> parents = classesByName.get(superName);
                    if (parents == null || parents.size() != 1) {
                        externalParents++;
                        current = null;
                    } else {
                        current = parents.get(0);
                    }
                }
            }
            return Result.of(chains + " 条项目内 @GuiSync 继承链，" + externalParents
                    + " 条止于外部父类（外部通道无法从源码索引核对），" + unresolved
                    + " 个通道无法解析为唯一常量", issues);
        }
    }

    private static final class CacheLimitGuards extends Rule {
        CacheLimitGuards() {
            super("R45", "cache-limit-guard");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            int guards = 0;
            for (FileFacts facts : context.filesUnder(context.srcRoot())) {
                Set<String> limits = new HashSet<>();
                for (Facts.VarFact field : facts.vars) {
                    if (field.parentIsClass && field.isStatic && field.isFinal && field.intValue != null
                            && isLimitName(field.name)) {
                        limits.add(field.name);
                    }
                }
                if (limits.isEmpty()) {
                    continue;
                }
                Set<String> collectionFields = new HashSet<>();
                for (Facts.VarFact field : facts.vars) {
                    if (!field.parentIsClass) {
                        continue;
                    }
                    String type = field.typeText;
                    if (type.contains("Map") || type.contains("Set") || type.contains("List")
                            || type.contains("Collection") || type.contains("Deque")) {
                        collectionFields.add(field.className + "." + field.name);
                    }
                }
                for (Facts.SizeGuardFact guard : facts.sizeGuards) {
                    if (!limits.contains(guard.constant())
                            || !collectionFields.contains(guard.className() + "." + guard.collection())) {
                        continue;
                    }
                    guards++;
                    if (!guard.hasRemoval() && !guard.hasExit()) {
                        issues.add(Issue.error(facts.rel + ":" + guard.line() + " " + guard.collection()
                                + ".size() 已达到上限 " + guard.constant()
                                + "，但守卫体既不淘汰也不提前退出；插入前没有真正阻止增长"));
                        continue;
                    }
                    for (Facts.Call call : facts.calls) {
                        if (!call.method.equals(guard.method()) || !guard.collection().equals(call.receiver)
                                || !MUTATION_CALLS.contains(call.name)) {
                            continue;
                        }
                        if (call.line < guard.line()) {
                            issues.add(Issue.error(facts.rel + ":" + call.line + " 先向 " + guard.collection()
                                    + " 插入，再在 line " + guard.line() + " 检查上限 " + guard.constant()
                                    + "；上限必须在下一次插入前生效"));
                            break;
                        }
                    }
                }
            }
            return Result.of(guards + " 个 size 上限守卫", issues);
        }

        private static boolean isLimitName(String name) {
            return name.contains("MAX") || name.contains("LIMIT") || name.contains("CAP");
        }
    }

    private static final class MutableFieldMonitors extends Rule {
        MutableFieldMonitors() {
            super("R46", "mutable-field-monitor");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            int checked = 0;
            for (FileFacts facts : context.filesUnder(context.srcRoot())) {
                if (facts.rel.contains("/mixin/") || facts.rel.contains("/api/")) {
                    continue;
                }
                for (Facts.VarFact field : facts.vars) {
                    if (!field.parentIsClass || field.isFinal || isFrameworkField(field)) {
                        continue;
                    }
                    String type = field.typeText.replace(" ", "");
                    if (!type.equals("int") && !type.equals("Integer")) {
                        continue;
                    }
                    List<Facts.AssignmentFact> writes = new ArrayList<>();
                    for (Facts.AssignmentFact assignment : facts.assignments) {
                        if (lastSegment(assignment.target()).equals(field.name)) {
                            writes.add(assignment);
                        }
                    }
                    if (writes.size() < 2) {
                        continue;
                    }
                    checked++;
                    Set<String> monitors = new LinkedHashSet<>();
                    for (Facts.AssignmentFact write : writes) {
                        if (write.monitor() != null) {
                            monitors.add(write.monitor());
                        }
                    }
                    if (monitors.size() > 1) {
                        issues.add(Issue.error(facts.rel + ":" + field.line + " " + field.name
                                + " 的写点使用了不同监视器 " + monitors
                                + "；同一可变 int 字段的全部写点必须使用同一监视器"));
                    }
                }
            }
            return Result.of(checked + " 个多写点可变 int 字段", issues);
        }
    }

    private static final class TestHygiene extends Rule {
        TestHygiene() {
            super("R47", "test-hygiene");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            int files = 0;
            Set<String> literals = new HashSet<>();
            for (FileFacts facts : context.filesUnder(context.testRuleRoot())) {
                files++;
                literals.addAll(facts.stringLiterals);
                alwaysTrueAssertions(facts, issues);
                for (Facts.EmptyCatchFact emptyCatch : facts.emptyCatches) {
                    issues.add(Issue.error(facts.rel + ":" + emptyCatch.line() + " catch ("
                            + emptyCatch.caughtType() + ") 为空；至少记录或重新抛出，不能静默吞掉"));
                }
                for (Facts.WritePathFact write : facts.writePaths) {
                    if (insideAllowedWriteTarget(write.value())) {
                        continue;
                    }
                    issues.add(Issue.error(facts.rel + ":" + write.line() + " 测试直接写入仓库内路径 "
                            + write.value() + "；写到 build/ 或 @TempDir 下"));
                }
                testFactories(facts, issues);
            }
            orphanResources(context, literals, issues);
            return Result.of(files + " 个测试源文件", issues);
        }

        /** 测试资源必须能由测试源码的字面量定位；工具基线、协议与 ServiceLoader 资源不在此列。 */
        private static void orphanResources(Context context, Set<String> literals, List<Issue> issues) {
            File root = context.fixture()
                    ? new File(context.fixtureRoot(), "src/test/resources")
                    : new File(context.projectRoot(), "src/test/resources");
            if (!root.isDirectory()) {
                return;
            }
            List<File> candidates = new ArrayList<>();
            Map<File, String> texts = new LinkedHashMap<>();
            for (File file : Util.files(root, "")) {
                String rel = Util.rel(root, file);
                if (rel.startsWith("static-review/") || rel.startsWith("architecture/")
                        || rel.startsWith("protocol/") || rel.startsWith("mockito-extensions/")
                        || rel.startsWith("META-INF/")) {
                    continue;
                }
                candidates.add(file);
                texts.put(file, Util.readText(file));
            }
            for (File file : candidates) {
                String rel = Util.rel(root, file);
                String basename = file.getName();
                boolean referencedByResource = false;
                if (basename.length() >= 4) {
                    for (Map.Entry<File, String> entry : texts.entrySet()) {
                        if (entry.getKey() != file && entry.getValue().contains(basename)) {
                            referencedByResource = true;
                            break;
                        }
                    }
                }
                if (referencedByResource) {
                    // 资源清单（如 manifest.tsv）可以指向同目录的其他资源。
                    continue;
                }
                boolean referenced = false;
                for (String literal : literals) {
                    String value = literal.replace('\\', '/');
                    if (value.equals(rel) || value.equals(basename) || value.endsWith("/" + rel)
                            || value.endsWith("/" + basename)
                            || (value.length() >= 10 && (basename.startsWith(value) || rel.startsWith(value)))) {
                        referenced = true;
                        break;
                    }
                    for (String segment : value.split("/")) {
                        if (segment.length() >= 10 && (basename.contains(segment) || rel.contains(segment))) {
                            referenced = true;
                            break;
                        }
                    }
                    if (referenced) {
                        break;
                    }
                }
                if (!referenced) {
                    issues.add(Issue.error(rel + " 没有任何测试源码字面量读取；删除或补读取方"));
                }
            }
        }

        private static void alwaysTrueAssertions(FileFacts facts, List<Issue> issues) {
            for (Facts.AssertionFact assertion : facts.assertions) {
                List<String> args = assertion.args();
                if (args.isEmpty()) {
                    continue;
                }
                String first = args.get(0);
                boolean constant = switch (assertion.name()) {
                    case "assertTrue" -> first.equals("true");
                    case "assertFalse" -> first.equals("false");
                    case "assertNull" -> first.equals("null");
                    case "assertNotNull" -> first.equals("null");
                    default -> false;
                };
                if (!constant && isEqualityAssertion(assertion.name())) {
                    for (int i = 0; i + 1 < args.size(); i++) {
                        if (args.get(i).equals(args.get(i + 1)) && isSideEffectFree(args.get(i))) {
                            constant = true;
                            break;
                        }
                    }
                }
                if (constant) {
                    issues.add(Issue.error(facts.rel + ":" + assertion.line() + " " + assertion.name()
                            + " 的参数恒真/恒假，断言没有验证任何行为"));
                }
            }
        }

        private static boolean isEqualityAssertion(String name) {
            return name.equals("assertEquals") || name.equals("assertNotEquals")
                    || name.equals("assertSame") || name.equals("assertNotSame");
        }

        /** 只有同一标识符/常量表达式重复出现才是恒真；方法调用每次求值可能不同。 */
        private static boolean isSideEffectFree(String text) {
            return text.matches("[A-Za-z_$][\\w$]*(\\.[A-Za-z_$][\\w$]*)*")
                    || text.matches("-?\\d+[lL]?") || text.matches("\"[^\"]*\"");
        }

        private static boolean insideAllowedWriteTarget(String value) {
            String path = value.replace('\\', '/');
            if (path.startsWith("/") || path.matches("^[A-Za-z]:/.*")) {
                return true;
            }
            return path.equals("build") || path.startsWith("build/");
        }

        private static void testFactories(FileFacts facts, List<Issue> issues) {
            for (Facts.ClassFact cls : facts.classes) {
                for (Facts.MethodFact method : cls.methods) {
                    if (!method.annotations.contains("TestFactory")) {
                        continue;
                    }
                    boolean diagnostic = false;
                    Set<String> tags = new LinkedHashSet<>(cls.tagValues);
                    tags.addAll(method.tagValues);
                    for (String tag : tags) {
                        if (DIAGNOSTIC_TAGS.contains(tag)) {
                            diagnostic = true;
                            break;
                        }
                    }
                    if (!diagnostic && !asserted(method, cls.methodNames)) {
                        issues.add(Issue.error(facts.rel + ":" + method.line + " @TestFactory " + method.name
                                + " 没有断言/验证，也没有调用同测试类 helper"));
                    }
                }
            }
        }

        private static boolean asserted(Facts.MethodFact method, Set<String> methodNames) {
            if (method.assertionErrorNew) {
                return true;
            }
            for (Facts.Call call : method.bodyCalls) {
                String name = call.name;
                if (name.equals("fail") || name.startsWith("assert") || name.startsWith("verify")) {
                    return true;
                }
                if (methodNames.contains(name) && !name.equals(method.name)) {
                    return true;
                }
            }
            return false;
        }
    }
}
