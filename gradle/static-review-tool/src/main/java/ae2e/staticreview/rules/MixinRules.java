package ae2e.staticreview.rules;

import ae2e.staticreview.Context;
import ae2e.staticreview.Facts;
import ae2e.staticreview.FileFacts;
import ae2e.staticreview.Issue;
import ae2e.staticreview.Json;
import ae2e.staticreview.Result;
import ae2e.staticreview.Rule;
import ae2e.staticreview.Util;
import com.github.aeddddd.ae2enhanced.verification.scenario.MixinContractRow;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** R10 Mixin 配置类存在性 / R11 Mixin 契约 / R40 注入点契约覆盖。 */
public final class MixinRules {

    private static final Map<String, String> INJECTION_TYPES = Map.of(
            "Inject", "INJECT", "Redirect", "REDIRECT", "WrapOperation", "WRAP_OPERATION");

    private MixinRules() {
    }

    public static List<Rule> rules() {
        return List.of(new MixinConfigClasses(), new MixinContracts(), new MixinInjectionContracts());
    }

    static Map<String, Map<String, Object>> configs(Context context) {
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        for (File file : Util.files(context.dataFile("src/main/resources"), ".json")) {
            if (!file.getName().startsWith("mixins.ae2enhanced.")) {
                continue;
            }
            Object parsed = Json.parse(Util.readText(file));
            if (parsed instanceof Map<?, ?> map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> typed = (Map<String, Object>) map;
                result.put(file.getName(), typed);
            }
        }
        return result;
    }

    static List<String> entries(Map<String, Object> data) {
        List<String> entries = new ArrayList<>();
        for (String section : List.of("mixins", "client", "server")) {
            Object value = data.get(section);
            if (value instanceof List<?> list) {
                for (Object entry : list) {
                    entries.add(String.valueOf(entry));
                }
            }
        }
        return entries;
    }

    private static final class ContractRow extends MixinContractRow {
        final int line;

        ContractRow(int line, String text) {
            super(text);
            this.line = line;
        }

        boolean matchesSelector(String selector, boolean remap, Map<String, String> aliases) {
            if (matchesMethod(selector)) return true;
            int descriptor = targetMethod.indexOf('(');
            if (!remap || !targetClass.startsWith("net/minecraft/") || descriptor < 1) return false;
            String alias = aliases.get(targetMethod.substring(0, descriptor));
            return alias != null && (selector.equals(alias) || selector.equals(alias + targetMethod.substring(descriptor)));
        }

        boolean matchesPoint(Facts.AtFact point) {
            String target = point.target();
            return switch (point.value()) {
                case "HEAD", "TAIL", "RETURN" -> at.equals(point.value()) && point.shift().equals("NONE");
                case "INVOKE" -> at.equals("INVOKE:" + target);
                case "NEW" -> at.equals("NEW:" + (target.startsWith("L") && target.endsWith(";")
                        ? target.substring(1, target.length() - 1) : target));
                case "FIELD" -> {
                    String field = "FIELD:" + target.substring(target.indexOf(';') + 1);
                    yield at.equals(field) || at.equals(field + ":" + point.opcode() + ":" + point.ordinal() + ":" + point.shift());
                }
                default -> false;
            };
        }
    }

    private static List<ContractRow> contractRows(Context context, List<Issue> issues) {
        List<ContractRow> rows = new ArrayList<>();
        File table = context.dataFile("src/verification/resources/mixin-contracts.tsv");
        int lineNumber = 0;
        for (String line : Util.readLines(table)) {
            lineNumber++;
            if (line.isBlank() || line.startsWith("#") || line.startsWith("profile	")) continue;
            try {
                rows.add(new ContractRow(lineNumber, line));
            } catch (IllegalArgumentException exception) {
                issues.add(Issue.error("R40-ROW", Util.rel(context.projectRoot(), table) + ":" + lineNumber
                        + " " + exception.getMessage()));
            }
        }
        return rows;
    }

    private static final class MixinConfigClasses extends Rule {
        MixinConfigClasses() {
            super("R10", "mixin-config-classes");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            Map<String, Map<String, Object>> configs = configs(context);
            for (Map.Entry<String, Map<String, Object>> entry : configs.entrySet()) {
                String name = entry.getKey();
                Map<String, Object> data = entry.getValue();
                String packageName = data.get("package") == null ? "" : String.valueOf(data.get("package"));
                for (String section : List.of("mixins", "client", "server")) {
                    Object value = data.get(section);
                    if (!(value instanceof List<?> list)) {
                        continue;
                    }
                    for (Object item : list) {
                        String mixin = String.valueOf(item);
                        File candidate = context.dataFile("src/main/java/"
                                + packageName.replace('.', '/') + "/" + mixin.replace('.', '/') + ".java");
                        if (!candidate.isFile()) {
                            issues.add(Issue.warn("R10-MISSING", mixin, name + " [" + section + "] 引用的 " + mixin
                                    + " 不存在（期望 " + Util.rel(context.projectRoot(), candidate) + "）"));
                        }
                    }
                }
            }
            return Result.of(configs.size() + " 份 Mixin 配置", issues);
        }
    }

    private static final class MixinContracts extends Rule {
        MixinContracts() {
            super("R11", "mixin-contracts");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            Map<String, Map<String, Object>> configs = configs(context);
            int rows = 0;
            File table = context.dataFile("src/verification/resources/mixin-contracts.tsv");
            for (String line : Util.readLines(table)) {
                if (line.trim().isEmpty() || line.startsWith("#") || line.startsWith("profile\t")) {
                    continue;
                }
                String[] columns = line.split("\t");
                if (columns.length < 3) {
                    issues.add(Issue.error("R11-ROW", "mixin-contracts.tsv 非法行: " + line));
                    continue;
                }
                rows++;
                String configName = columns[1];
                String mixinName = columns[2];
                Map<String, Object> data = configs.get(configName);
                if (data == null) {
                    issues.add(Issue.error("R11-CONFIG", "mixin-contracts.tsv 引用了不存在的配置: " + configName));
                    continue;
                }
                String packageName = data.get("package") == null ? "" : String.valueOf(data.get("package"));
                boolean matched = false;
                for (String entry : entries(data)) {
                    String qualified = packageName + "." + entry;
                    if (mixinName.equals(entry) || qualified.equals(mixinName)
                            || qualified.endsWith("." + mixinName) || mixinName.endsWith("." + entry)) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    issues.add(Issue.error("R11-UNDECLARED", "契约 " + columns[0] + " 的 mixin " + mixinName
                            + " 未在 " + configName + " 中声明"));
                }
            }
            if (rows == 0) {
                issues.add(Issue.error("R11-EMPTY", "mixin-contracts.tsv 为空"));
            }
            return Result.of(rows + " 条契约", issues);
        }
    }

    /** 每个 @Inject/@Redirect/@WrapOperation 都必须有可定位的 TSV 契约行。 */
    private static final class MixinInjectionContracts extends Rule {
        private static Map<String, String> methodAliases(Context context) {
            Map<String, String> aliases = new LinkedHashMap<>();
            File table = new File(context.projectRoot(), "src/test/resources/architecture/mixin-methods-stable39.tsv");
            for (String line : Util.readLines(table)) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] pair = line.split("\t");
                if (pair.length != 2 || aliases.put(pair[0], pair[1]) != null) {
                    throw new IllegalStateException(table + " 非法映射: " + line);
                }
            }
            return aliases;
        }

        private static Set<String> selectors(Facts.InjectionFact injection, String target, Map<String, String> aliases) {
            Set<String> selectors = new LinkedHashSet<>(injection.targets());
            if (target.startsWith("net/minecraft/")) {
                for (String name : injection.targets()) {
                    int start = name.indexOf('(');
                    String alias = aliases.get(start < 0 ? name : name.substring(0, start));
                    if (alias != null) selectors.remove(alias + (start < 0 ? "" : name.substring(start)));
                }
            }
            return selectors;
        }

        private record Site(String config, String entry, String type, String target, String selector,
                            Facts.AtFact point, Facts.InjectionFact injection) {
            boolean matches(ContractRow row, Map<String, String> aliases) {
                return row.config.equals(config) && (row.mixin.equals(entry) || row.mixin.equals(type))
                        && row.injectionType.equals(INJECTION_TYPES.get(injection.annotation()))
                        && MixinContractRow.isHandlerMethod(injection.handler(), row.handler)
                        && row.targetClass.equals(target) && row.matchesSelector(selector, injection.remap(), aliases)
                        && row.matchesPoint(point);
            }
        }

        private static List<Site> sites(Map<String, String> declarations, String type, Facts.ClassFact cls,
                                        Facts.InjectionFact injection, Map<String, String> aliases) {
            List<Site> sites = new ArrayList<>();
            for (var config : declarations.entrySet()) {
                for (String target : cls.mixinTargets) {
                    for (String selector : selectors(injection, target, aliases)) {
                        for (var point : injection.points()) {
                            sites.add(new Site(config.getKey(), config.getValue(), type, target, selector, point, injection));
                        }
                    }
                }
            }
            return sites;
        }

        MixinInjectionContracts() {
            super("R40", "mixin-injection-contracts");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            Map<String, Map<String, Object>> configs = configs(context);
            List<ContractRow> rows = contractRows(context, issues);
            var aliases = methodAliases(context);
            Set<ContractRow> matched = new LinkedHashSet<>();
            int injections = 0;
            int missing = 0;
            Set<String> missingFiles = new LinkedHashSet<>();
            for (FileFacts facts : context.filesUnder(context.srcRoot())) {
                for (Facts.ClassFact cls : facts.classes) {
                    if (cls.injections.isEmpty()) continue;
                    String type = facts.packageName.isEmpty() ? cls.simpleName : facts.packageName + "." + cls.simpleName;
                    Map<String, String> declarations = new LinkedHashMap<>();
                    for (var config : configs.entrySet()) {
                        String pkg = String.valueOf(config.getValue().getOrDefault("package", ""));
                        for (String entry : entries(config.getValue())) {
                            if (type.equals(entry) || type.equals(pkg + "." + entry)) declarations.put(config.getKey(), entry);
                        }
                    }
                    for (var injection : cls.injections) {
                        injections++;
                        String location = facts.rel + ":" + injection.line() + " @" + injection.annotation()
                                + " " + injection.handler();
                        if (declarations.isEmpty()) {
                            issues.add(Issue.error("R40-UNDECLARED", injection.handler(), location + " 未在 Mixin 配置声明"));
                            continue;
                        }
                        if (cls.mixinTargets.isEmpty() || injection.targets().isEmpty() || injection.points().isEmpty()) {
                            issues.add(Issue.error("R40-UNRESOLVED", injection.handler(), location + " 无法确定目标类、方法或注入点"));
                            continue;
                        }
                        for (Site site : sites(declarations, type, cls, injection, aliases)) {
                            List<ContractRow> hits = rows.stream().filter(row -> site.matches(row, aliases)).toList();
                            if (hits.isEmpty()) {
                                missing++;
                                missingFiles.add(facts.rel);
                                issues.add(Issue.error("R40-MISSING-CONTRACT", injection.handler(), location
                                        + " 缺少契约: " + site.config + " " + site.target + "." + site.selector
                                        + " " + site.point.value() + " " + site.point.target() + "（require=0 也必须登记）"));
                            }
                            for (ContractRow row : hits) {
                                if (!matched.add(row) || hits.size() > 1) {
                                    issues.add(Issue.error("R40-AMBIGUOUS", row.handler, location
                                            + " 重复匹配 mixin-contracts.tsv:" + row.line + "，核对描述符和重复行"));
                                }
                            }
                        }
                    }
                }
            }
            int stale = 0;
            for (ContractRow row : rows) {
                if (INJECTION_TYPES.containsValue(row.injectionType) && !matched.contains(row)) {
                    stale++;
                    issues.add(Issue.error("R40-STALE-CONTRACT", row.handler, "src/verification/resources/mixin-contracts.tsv:" + row.line
                            + " " + row.mixin + " 的 " + row.injectionType + " " + row.handler
                            + " 没有对应源码注入；核对配置、类型和处理方法，移除已退役的契约"));
                }
            }
            return Result.of(injections + " 处注入，" + missing + " 处缺契约，涉及 "
                    + missingFiles.size() + " 个 mixin 文件，" + stale + " 条过期契约", issues);
        }
    }
}
