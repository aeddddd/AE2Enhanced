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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** R07 语言键双语完整性与使用点 / R18 语言格式符一致。 */
public final class LangRules {

    private static final String LANG_DIR = "src/main/resources/assets/ae2enhanced/lang";

    private LangRules() {
    }

    public static List<Rule> rules() {
        return List.of(new LangKeyParity(), new LangFormat());
    }

    private record LangKeys(Set<String> keys, List<String> duplicates) {
    }

    private static LangKeys parseKeys(File file) {
        List<String> ordered = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();
        for (String line : Util.readLines(file)) {
            String text = line.trim();
            if (!text.isEmpty() && !text.startsWith("#") && text.contains("=")) {
                String key = text.split("=", 2)[0].trim();
                if (ordered.contains(key)) {
                    duplicates.add(key);
                }
                ordered.add(key);
            }
        }
        return new LangKeys(new LinkedHashSet<>(ordered), duplicates);
    }

    private static final class LangKeyParity extends Rule {
        LangKeyParity() {
            super("R07", "lang-key-parity");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            File langDir = context.dataFile(LANG_DIR);
            LangKeys en = parseKeys(new File(langDir, "en_us.lang"));
            LangKeys zh = parseKeys(new File(langDir, "zh_cn.lang"));
            for (String key : en.duplicates) {
                issues.add(Issue.error("R07-DUP-EN", "en_us.lang 重复键: " + key));
            }
            for (String key : zh.duplicates) {
                issues.add(Issue.error("R07-DUP-ZH", "zh_cn.lang 重复键: " + key));
            }
            for (String key : en.keys) {
                if (!zh.keys.contains(key)) {
                    issues.add(Issue.error("R07-MISSING-ZH", "zh_cn.lang 缺少键: " + key));
                }
            }
            for (String key : zh.keys) {
                if (!en.keys.contains(key)) {
                    issues.add(Issue.error("R07-MISSING-EN", "en_us.lang 缺少键: " + key));
                }
            }
            int checked = 0;
            for (FileFacts facts : context.filesUnder(context.srcRoot())) {
                for (Facts.Call call : facts.calls) {
                    String key = usageKey(call);
                    if (key == null) {
                        continue;
                    }
                    checked++;
                    if (!en.keys.contains(key)) {
                        issues.add(Issue.error("R07-CALL-EN", facts.rel + ":" + call.line + " 缺少 en_us 键: " + key));
                    }
                    if (!zh.keys.contains(key)) {
                        issues.add(Issue.error("R07-CALL-ZH", facts.rel + ":" + call.line + " 缺少 zh_cn 键: " + key));
                    }
                }
                for (Facts.NewClassFact newClass : facts.newClasses) {
                    if (!newClass.typeText.equals("TextComponentTranslation")
                            || newClass.args == null || newClass.args.isEmpty()) {
                        continue;
                    }
                    Facts.Arg first = newClass.args.get(0);
                    if (first.kind != Facts.ArgKind.STRING) {
                        continue;
                    }
                    String key = first.stringValue;
                    if (!key.contains("ae2enhanced")) {
                        continue;
                    }
                    checked++;
                    if (!en.keys.contains(key)) {
                        issues.add(Issue.error("R07-TRANSLATION-EN", facts.rel + ":" + newClass.line + " 缺少 en_us 键: " + key));
                    }
                    if (!zh.keys.contains(key)) {
                        issues.add(Issue.error("R07-TRANSLATION-ZH", facts.rel + ":" + newClass.line + " 缺少 zh_cn 键: " + key));
                    }
                }
            }
            return Result.of("en_us=" + en.keys.size() + " keys, zh_cn=" + zh.keys.size()
                    + " keys, " + checked + " 个使用点", issues);
        }

        private static String usageKey(Facts.Call call) {
            if (!call.name.equals("format") || !"I18n".equals(call.receiver)
                    || call.args == null || call.args.isEmpty()) {
                return null;
            }
            Facts.Arg first = call.args.get(0);
            if (first.kind != Facts.ArgKind.STRING) {
                return null;
            }
            String key = first.stringValue;
            return key.contains("ae2enhanced") ? key : null;
        }
    }

    private static final class LangFormat extends Rule {
        private static final Pattern TOKEN = Pattern.compile("%(?:\\d+\\$)?[sdfxX%]");

        LangFormat() {
            super("R18", "lang-format");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            File langDir = context.dataFile(LANG_DIR);
            Map<String, String> en = Util.readLang(new File(langDir, "en_us.lang"));
            Map<String, String> zh = Util.readLang(new File(langDir, "zh_cn.lang"));
            int shared = 0;
            for (Map.Entry<String, String> entry : en.entrySet()) {
                String key = entry.getKey();
                if (!zh.containsKey(key)) {
                    continue;
                }
                shared++;
                String enValue = entry.getValue();
                String zhValue = zh.get(key);
                if (enValue.isEmpty() || zhValue.isEmpty()) {
                    issues.add(Issue.error("R18-EMPTY", key + " 的 en_us/zh_cn 值为空"));
                }
                if (!tokens(enValue).equals(tokens(zhValue))) {
                    issues.add(Issue.error("R18-FORMAT", key + " 格式符不一致: en=" + tokens(enValue)
                            + " zh=" + tokens(zhValue)));
                }
            }
            return Result.of(shared + " 个共享键", issues);
        }

        private static List<String> tokens(String value) {
            List<String> result = new ArrayList<>();
            Matcher matcher = TOKEN.matcher(value);
            while (matcher.find()) {
                if (!matcher.group().equals("%%")) {
                    result.add(matcher.group());
                }
            }
            return result;
        }
    }
}
