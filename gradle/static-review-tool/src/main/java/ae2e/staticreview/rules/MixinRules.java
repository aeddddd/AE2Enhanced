package ae2e.staticreview.rules;

import ae2e.staticreview.Context;
import ae2e.staticreview.Issue;
import ae2e.staticreview.Json;
import ae2e.staticreview.Result;
import ae2e.staticreview.Rule;
import ae2e.staticreview.Util;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** R10 Mixin 配置类存在性 / R11 Mixin 契约。 */
public final class MixinRules {

    private MixinRules() {
    }

    public static List<Rule> rules() {
        return List.of(new MixinConfigClasses(), new MixinContracts());
    }

    static Map<String, Map<String, Object>> configs(Context context) {
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        for (File file : Util.files(new File(context.projectRoot(), "src/main/resources"), ".json")) {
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
                        File candidate = new File(context.projectRoot(), "src/main/java/"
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
            File table = new File(context.projectRoot(), "src/verification/resources/mixin-contracts.tsv");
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
                List<String> entries = entries(data);
                boolean matched = false;
                for (String entry : entries) {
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
}
