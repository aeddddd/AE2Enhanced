package ae2e.staticreview.rules;

import ae2e.staticreview.Context;
import ae2e.staticreview.Facts;
import ae2e.staticreview.FileFacts;
import ae2e.staticreview.Issue;
import ae2e.staticreview.Json;
import ae2e.staticreview.Result;
import ae2e.staticreview.Rule;
import ae2e.staticreview.Util;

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

    private record ContractRow(int line, String config, String mixin, String injectionType, String handler) {
    }

    private static List<ContractRow> contractRows(Context context) {
        List<ContractRow> rows = new ArrayList<>();
        File table = context.dataFile("src/verification/resources/mixin-contracts.tsv");
        for (String line : Util.readLines(table)) {
            if (line.trim().isEmpty() || line.startsWith("#") || line.startsWith("profile\t")) {
                continue;
            }
            String[] columns = line.split("\t");
            if (columns.length < 3) {
                continue;
            }
            String type = columns.length > 5 ? columns[5] : "";
            String handler = columns.length > 7 ? columns[7] : "";
            rows.add(new ContractRow(0, columns[1], columns[2], type, handler));
        }
        return rows;
    }

    private static boolean isHandlerMethod(String rowHandler, String handler) {
        return rowHandler.equals(handler) || handler.endsWith("$" + rowHandler)
                || rowHandler.endsWith("$" + handler);
    }

    private static boolean declares(String entry, String packageName, String fileType) {
        String qualified = packageName.isEmpty() ? entry : packageName + "." + entry;
        return qualified.equals(fileType) || entry.equals(fileType);
    }

    private static boolean mixinMatches(String rowMixin, String entry, String packageName, String fileType) {
        String qualified = packageName.isEmpty() ? entry : packageName + "." + entry;
        return rowMixin.equals(entry) || rowMixin.equals(qualified) || rowMixin.equals(fileType)
                || rowMixin.endsWith("." + entry);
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
                            issues.add(Issue.warn(name + " [" + section + "] 引用的 " + mixin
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
                    issues.add(Issue.error("mixin-contracts.tsv 非法行: " + line));
                    continue;
                }
                rows++;
                String configName = columns[1];
                String mixinName = columns[2];
                Map<String, Object> data = configs.get(configName);
                if (data == null) {
                    issues.add(Issue.error("mixin-contracts.tsv 引用了不存在的配置: " + configName));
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
                    issues.add(Issue.error("契约 " + columns[0] + " 的 mixin " + mixinName
                            + " 未在 " + configName + " 中声明"));
                }
            }
            if (rows == 0) {
                issues.add(Issue.error("mixin-contracts.tsv 为空"));
            }
            return Result.of(rows + " 条契约", issues);
        }
    }

    /** 每个 @Inject/@Redirect/@WrapOperation 都必须有可定位的 TSV 契约行。 */
    private static final class MixinInjectionContracts extends Rule {
        MixinInjectionContracts() {
            super("R40", "mixin-injection-contracts");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            Map<String, Map<String, Object>> configs = configs(context);
            List<ContractRow> rows = contractRows(context);
            int injections = 0;
            int missing = 0;
            Set<String> missingFiles = new LinkedHashSet<>();
            for (FileFacts facts : context.filesUnder(context.srcRoot())) {
                if (facts.injections.isEmpty()) {
                    continue;
                }
                String simple = facts.file.getName().endsWith(".java")
                        ? facts.file.getName().substring(0, facts.file.getName().length() - 5) : facts.file.getName();
                String fileType = facts.packageName.isEmpty() ? simple : facts.packageName + "." + simple;
                for (Facts.InjectionFact injection : facts.injections) {
                    injections++;
                    String expectedType = INJECTION_TYPES.get(injection.annotation());
                    boolean declared = false;
                    boolean contracted = false;
                    for (Map.Entry<String, Map<String, Object>> config : configs.entrySet()) {
                        String packageName = config.getValue().get("package") == null
                                ? "" : String.valueOf(config.getValue().get("package"));
                        for (String entry : entries(config.getValue())) {
                            if (!declares(entry, packageName, fileType)) {
                                continue;
                            }
                            declared = true;
                            for (ContractRow row : rows) {
                                if (row.config().equals(config.getKey())
                                        && mixinMatches(row.mixin(), entry, packageName, fileType)
                                        && isHandlerMethod(row.handler(), injection.handler())
                                        && row.injectionType().equals(expectedType)) {
                                    contracted = true;
                                    break;
                                }
                            }
                        }
                    }
                    if (!declared) {
                        missing++;
                        missingFiles.add(facts.rel);
                        issues.add(Issue.error(facts.rel + ":" + injection.line() + " 的 @"
                                + injection.annotation() + " " + injection.handler()
                                + " 所在 mixin 未在任何配置中声明；先在 mixins.ae2enhanced.*.json 注册"));
                    } else if (!contracted) {
                        missing++;
                        missingFiles.add(facts.rel);
                        String require = injection.require() < 0 ? "" : " require=" + injection.require();
                        issues.add(Issue.error(facts.rel + ":" + injection.line() + " 的 @"
                                + injection.annotation() + " " + injection.handler() + require
                                + " 没有对应的 mixin-contracts.tsv 行；补 " + expectedType
                                + " 契约（require=0 也必须登记）"));
                    }
                }
            }
            return Result.of(injections + " 处注入，" + missing + " 处缺契约，涉及 "
                    + missingFiles.size() + " 个 mixin 文件", issues);
        }
    }
}
