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
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** R01 版本同步 / R09 分页上限。 */
public final class BuildRules {

    private BuildRules() {
    }

    public static List<Rule> rules() {
        return List.of(new VersionSync(), new PageLimit());
    }

    private static final class VersionSync extends Rule {
        private static final Pattern VERSION_LINE = Pattern.compile("(?m)^\\s*version\\s*=\\s*project\\.mod_version\\s*$");

        VersionSync() {
            super("R01", "version-sync");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            Map<String, String> properties = Util.readProperties(context.dataFile("gradle.properties"));
            String modVersion = properties.get("mod_version");
            if (modVersion == null || modVersion.isEmpty()) {
                issues.add(Issue.error("R01-PROPERTY", "gradle.properties 缺少 mod_version"));
            }
            FileFacts main = context.index().byFile(new File(context.srcRoot(), "AE2Enhanced.java"));
            String version = null;
            if (main != null) {
                for (Facts.VarFact variable : main.vars) {
                    if (variable.name.equals("VERSION") && variable.initKind == Facts.InitKind.STRING) {
                        version = variable.stringValue;
                    }
                }
            }
            if (version == null) {
                issues.add(Issue.error("R01-VERSION", "AE2Enhanced.java 缺少字符串常量 VERSION"));
            } else if (modVersion != null && !modVersion.isEmpty() && !version.equals(modVersion)) {
                issues.add(Issue.error("R01-MISMATCH", "AE2Enhanced.VERSION=" + version + " 与 mod_version=" + modVersion + " 不一致"));
            }
            String buildText = Util.readText(context.dataFile("build.gradle"));
            if (!VERSION_LINE.matcher(buildText).find()) {
                issues.add(Issue.error("R01-GRADLE", "build.gradle 未使用 version = project.mod_version"));
            }
            return Result.of("mod_version=" + (modVersion == null ? "?" : modVersion), issues);
        }
    }

    private static final class PageLimit extends Rule {
        private static final Pattern MAX_LIMIT = Pattern.compile(
                "public\\s+static\\s+final\\s+int\\s+MAX_LIMIT\\s*=\\s*(\\d+)\\s*;");

        PageLimit() {
            super("R09", "page-limit");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            File file = new File(context.srcRoot(), "network/packet/PacketOmniPageRequest.java");
            String limit = null;
            if (file.isFile()) {
                Matcher matcher = MAX_LIMIT.matcher(Util.readText(file));
                if (matcher.find()) {
                    limit = matcher.group(1);
                }
            }
            if (limit == null) {
                issues.add(Issue.error("R09-MISSING", "缺少 PacketOmniPageRequest.MAX_LIMIT"));
            } else if (!limit.equals("135")) {
                issues.add(Issue.error("R09-LIMIT", "MAX_LIMIT 必须保持 135，实际 " + limit));
            }
            return Result.of("MAX_LIMIT=" + (limit == null ? "?" : limit), issues);
        }
    }
}
