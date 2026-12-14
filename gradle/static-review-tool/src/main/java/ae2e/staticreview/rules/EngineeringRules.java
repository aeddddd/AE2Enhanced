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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * R35-R39 工程债规则（engineering-backlog SR-01/SR-02/SR-03+SR-18/SR-15/SR-17）。
 * SR-18 与 SR-03 是同一不变量，只由 R37 覆盖，不另设重复规则。
 */
public final class EngineeringRules {

    private static final String CONFIG_PREFIX = "config.ae2enhanced";
    private static final String REAL_CONFIG_PACKAGE = "com.github.aeddddd.ae2enhanced.config";
    private static final String LANG_DIR = "src/main/resources/assets/ae2enhanced/lang";

    private EngineeringRules() {
    }

    public static List<Rule> rules() {
        return List.of(new PacketConstruction(), new PacketWireCoverage(), new ConfigLangKeys(),
                new ConfigWriteBoundary(), new UnusedImports());
    }

    private record PacketDeclaration(int id, String packetClass, int line) {
    }

    private record Location(String rel, int line) {
    }

    private static File sourceRoot(Context context) {
        return context.fixture() ? context.mainRoot() : context.srcRoot();
    }

    private static File catalogFile(Context context) {
        return new File(sourceRoot(context), "network/PacketCatalog.java");
    }

    private static List<PacketDeclaration> packetDeclarations(Context context) {
        List<PacketDeclaration> result = new ArrayList<>();
        FileFacts catalog = context.index().byFile(catalogFile(context));
        if (catalog == null) {
            return result;
        }
        for (Facts.Call call : catalog.calls) {
            if (!call.name.equals("packet") || call.args == null || call.args.size() < 3) {
                continue;
            }
            Facts.Arg idArg = call.args.get(0);
            Facts.Arg classArg = call.args.get(2);
            if (idArg.kind != Facts.ArgKind.INT || classArg.kind != Facts.ArgKind.SELECT
                    || classArg.exprSimple == null || classArg.exprSimple.isEmpty()) {
                continue;
            }
            result.add(new PacketDeclaration(idArg.intValue.intValue(), classArg.exprSimple, call.line));
        }
        return result;
    }

    private static FileFacts findByName(Context context, File root, String name) {
        for (FileFacts facts : context.filesUnder(root)) {
            if (facts.file.getName().equals(name)) {
                return facts;
            }
        }
        return null;
    }

    private static boolean isConfigPackage(Context context, String packageName) {
        String allowed = context.fixture() ? "config" : REAL_CONFIG_PACKAGE;
        return packageName.equals(allowed) || packageName.startsWith(allowed + ".");
    }

    private static boolean isOwnConfigKey(String key) {
        if (!key.startsWith(CONFIG_PREFIX)) {
            return false;
        }
        if (key.length() == CONFIG_PREFIX.length()) {
            return true;
        }
        char next = key.charAt(CONFIG_PREFIX.length());
        return next == '.' || next == ':';
    }

    private static final class PacketConstruction extends Rule {
        /**
         * 已冻结但不再由本模组客户端产生的协议槽：保留 wire 兼容与 catalog 条目，
         * 不要求 src/main 中存在构造点。
         */
        private static final Set<String> RETIRED = Set.of("PacketPatternPage");

        PacketConstruction() {
            super("R35", "packet-construction");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            FileFacts catalog = context.index().byFile(catalogFile(context));
            if (catalog == null) {
                issues.add(Issue.error("R35-CATALOG", "缺少 " + Util.rel(context.projectRoot(), catalogFile(context))
                        + "；无法核对 discriminator 构造点"));
                return Result.of("PacketCatalog 缺失", issues);
            }
            List<PacketDeclaration> declarations = packetDeclarations(context);
            if (declarations.isEmpty()) {
                issues.add(Issue.error("R35-EMPTY", catalog.rel + " 中没有可解析的 packet(...) 声明"));
                return Result.of("0 个 discriminator", issues);
            }
            Set<String> constructed = new HashSet<>();
            for (FileFacts facts : context.filesUnder(sourceRoot(context))) {
                for (Facts.NewClassFact newClass : facts.newClasses) {
                    constructed.add(newClass.simpleName);
                }
                for (Facts.ConstructorRefFact reference : facts.constructorRefs) {
                    constructed.add(Util.lastSegment(reference.typeText()));
                }
            }
            int missing = 0;
            for (PacketDeclaration declaration : declarations) {
                if (RETIRED.contains(declaration.packetClass)) {
                    continue;
                }
                if (constructed.contains(declaration.packetClass)) {
                    continue;
                }
                missing++;
                issues.add(Issue.error("R35-CONSTRUCTOR", catalog.rel + ":" + declaration.line + " discriminator "
                        + declaration.id + " 的 " + declaration.packetClass
                        + " 在 src/main 中没有任何构造点；补 new " + declaration.packetClass
                        + "(...) 或从 PacketCatalog 移除该条目"));
            }
            return Result.of(declarations.size() + " 个 discriminator，" + missing + " 个无构造点", issues);
        }
    }

    private static final class PacketWireCoverage extends Rule {
        PacketWireCoverage() {
            super("R36", "packet-wire-coverage");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            FileFacts wire = findByName(context, context.testRoot(), "PacketWireCases.java");
            if (wire == null) {
                issues.add(Issue.error("R36-MISSING", "缺少 test/PacketWireCases.java；无法核对线上样本覆盖"));
                return Result.of("PacketWireCases 缺失", issues);
            }
            List<PacketDeclaration> declarations = packetDeclarations(context);
            if (declarations.isEmpty()) {
                issues.add(Issue.error("R36-CATALOG", "PacketCatalog 缺失或没有可解析的 packet(...) 声明"));
                return Result.of("PacketCatalog 缺失", issues);
            }
            Map<Integer, String> catalog = new LinkedHashMap<>();
            for (PacketDeclaration declaration : declarations) {
                catalog.put(declaration.id, declaration.packetClass);
            }
            Map<Integer, String> wireIds = new LinkedHashMap<>();
            Map<Integer, Integer> wireLines = new LinkedHashMap<>();
            for (Facts.Call call : wire.calls) {
                if (!call.name.equals("put") || !"cases".equals(call.receiver)
                        || call.args == null || call.args.size() < 2
                        || call.args.get(0).kind != Facts.ArgKind.INT) {
                    continue;
                }
                int id = call.args.get(0).intValue.intValue();
                if (wireIds.containsKey(id)) {
                    issues.add(Issue.error("R36-DUPLICATE", wire.rel + ":" + call.line + " discriminator " + id
                            + " 在 PacketWireCases 中重复"));
                }
                wireIds.put(id, call.args.get(1).text);
                wireLines.put(id, call.line);
            }
            int createAllLine = 1;
            for (Facts.ClassFact cls : wire.classes) {
                for (Facts.MethodFact method : cls.methods) {
                    if (method.name.equals("createAll")) {
                        createAllLine = method.line;
                    }
                }
            }
            if (wireIds.isEmpty()) {
                issues.add(Issue.error("R36-EMPTY", wire.rel + " 中没有可解析的 cases.put(discriminator, ...) 样本"));
            }
            int missing = 0;
            for (Map.Entry<Integer, String> entry : catalog.entrySet()) {
                if (!wireIds.containsKey(entry.getKey())) {
                    missing++;
                    issues.add(Issue.error("R36-ABSENT", wire.rel + ":" + createAllLine + " 缺少 discriminator "
                            + entry.getKey() + " (" + entry.getValue() + ")；补 cases.put(" + entry.getKey()
                            + ", new " + entry.getValue() + "(...))"));
                }
            }
            int extra = 0;
            for (Integer id : wireIds.keySet()) {
                if (!catalog.containsKey(id)) {
                    extra++;
                    issues.add(Issue.error("R36-EXTRA", wire.rel + ":" + wireLines.get(id) + " 多出 discriminator "
                            + id + "；PacketCatalog 未声明，删除样本或补目录"));
                }
            }
            return Result.of("catalog=" + catalog.size() + "，wire=" + wireIds.size()
                    + "，缺 " + missing + "，多 " + extra, issues);
        }
    }

    private static final class ConfigLangKeys extends Rule {
        ConfigLangKeys() {
            super("R37", "config-lang-keys");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            File langDir = context.fixture()
                    ? new File(context.fixtureRoot(), "lang")
                    : new File(context.projectRoot(), LANG_DIR);
            Map<String, String> en = Util.readLang(new File(langDir, "en_us.lang"));
            Map<String, String> zh = Util.readLang(new File(langDir, "zh_cn.lang"));
            Map<String, Location> keys = new LinkedHashMap<>();
            for (FileFacts facts : context.filesUnder(sourceRoot(context))) {
                for (Facts.AnnotationFact annotation : facts.annotations) {
                    if (!annotation.name().equals("LangKey")) {
                        continue;
                    }
                    for (String value : annotation.stringValues()) {
                        keys.putIfAbsent(value, new Location(facts.rel, annotation.line()));
                    }
                }
                for (Facts.LiteralFact literal : facts.configLiterals) {
                    if (isOwnConfigKey(literal.value())) {
                        keys.putIfAbsent(literal.value(), new Location(facts.rel, literal.line()));
                    }
                }
            }
            for (Map.Entry<String, Location> entry : keys.entrySet()) {
                String key = entry.getKey();
                Location location = entry.getValue();
                List<String> missing = new ArrayList<>();
                if (!en.containsKey(key)) {
                    missing.add("en_us");
                }
                if (!zh.containsKey(key)) {
                    missing.add("zh_cn");
                }
                if (!missing.isEmpty()) {
                    issues.add(Issue.error("R37-KEY", location.rel() + ":" + location.line() + " " + key
                            + " 缺少 " + String.join("/", missing)
                            + " 键；补 lang 或删除引用"));
                }
            }
            return Result.of(keys.size() + " 个配置语言键，en_us=" + en.size() + "，zh_cn=" + zh.size(), issues);
        }
    }

    private static final class ConfigWriteBoundary extends Rule {
        ConfigWriteBoundary() {
            super("R38", "config-write-boundary");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            int writes = 0;
            for (FileFacts facts : context.filesUnder(sourceRoot(context))) {
                if (isConfigPackage(context, facts.packageName)) {
                    continue;
                }
                for (Facts.AssignmentFact assignment : facts.assignments) {
                    String target = assignment.target();
                    if (!target.equals("AE2EnhancedConfig.server")
                            && !target.startsWith("AE2EnhancedConfig.server.")) {
                        continue;
                    }
                    writes++;
                    issues.add(Issue.error("R38-WRITE", facts.rel + ":" + assignment.line()
                            + " config/ 包外不得直接给 " + target
                            + " 赋值；在 config 包提供 setter 并走 ServerConfig.publish()"));
                }
            }
            return Result.of(writes + " 个包外配置写点", issues);
        }
    }

    private static final class UnusedImports extends Rule {
        private static final Pattern JAVADOC_BLOCK = Pattern.compile("/\\*\\*.*?\\*/", Pattern.DOTALL);
        private static final Pattern JAVADOC_LINK = Pattern.compile("\\{@link(?:plain)?\\s+([^}\\s]+)");
        private static final Pattern JAVADOC_VALUE = Pattern.compile("\\{@value\\s+([^}\\s]+)");
        private static final Pattern JAVADOC_SEE = Pattern.compile("@see\\s+([^\\s*]+)");

        UnusedImports() {
            super("R39", "unused-imports");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            int checked = 0;
            int unused = 0;
            for (FileFacts facts : context.filesUnder(sourceRoot(context))) {
                for (Facts.ImportFact importFact : facts.importFacts) {
                    String qualified = importFact.qualified();
                    if (qualified.endsWith(".*")) {
                        continue;
                    }
                    checked++;
                    String simple = Util.lastSegment(qualified);
                    boolean used = importFact.staticImport()
                            ? facts.usedIdentifiers.contains(simple) || facts.memberRefs.contains(simple)
                            : facts.usedIdentifiers.contains(simple) || facts.memberSelectNames.contains(simple)
                                    || referencedInJavadoc(facts.file, simple);
                    if (!used) {
                        unused++;
                        issues.add(Issue.error("R39-UNUSED", facts.rel + ":" + importFact.line() + " 未使用的 "
                                + (importFact.staticImport() ? "静态 " : "") + "import: " + qualified
                                + "；删除该导入"));
                    }
                }
            }
            return Result.of(checked + " 个非通配 import，" + unused + " 个未使用", issues);
        }

        /** Javadoc 的 {@link}/{@linkplain}/{@value}/@see 会解析 import；只查询注释块。 */
        private static boolean referencedInJavadoc(File file, String simple) {
            String text = Util.readText(file);
            Matcher blocks = JAVADOC_BLOCK.matcher(text);
            while (blocks.find()) {
                String block = blocks.group();
                if (matchesTarget(JAVADOC_LINK.matcher(block), simple)
                        || matchesTarget(JAVADOC_VALUE.matcher(block), simple)
                        || matchesTarget(JAVADOC_SEE.matcher(block), simple)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean matchesTarget(Matcher matcher, String simple) {
            while (matcher.find()) {
                String target = matcher.group(1);
                for (String segment : target.split("[#.]")) {
                    if (segment.equals(simple)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }
}
