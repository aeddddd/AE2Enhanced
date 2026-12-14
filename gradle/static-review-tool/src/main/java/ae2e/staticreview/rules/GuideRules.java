package ae2e.staticreview.rules;

import ae2e.staticreview.Context;
import ae2e.staticreview.Issue;
import ae2e.staticreview.Result;
import ae2e.staticreview.Rule;
import ae2e.staticreview.Util;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** R08 指南索引完整性 / R13 指南链接存在性。 */
public final class GuideRules {

    private static final String GUIDE_DIR =
            "src/main/resources/assets/ae2enhanced/guides/ae2enhanced/guide";

    private GuideRules() {
    }

    public static List<Rule> rules() {
        return List.of(new GuideIndex(), new GuideLinks());
    }

    private static final class GuideIndex extends Rule {
        GuideIndex() {
            super("R08", "guide-index");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            File guide = context.dataFile(GUIDE_DIR);
            Set<String> listed = new TreeSet<>();
            for (String line : Util.readLines(new File(guide, "pages.txt"))) {
                String text = line.trim();
                if (text.isEmpty() || text.startsWith("#")) {
                    continue;
                }
                listed.add(text);
                if (!new File(guide, text).isFile()) {
                    issues.add(Issue.error("R08-MISSING", "pages.txt 指向不存在的页面: " + text));
                }
            }
            Set<String> english = new TreeSet<>();
            Set<String> translated = new TreeSet<>();
            for (File page : Util.files(guide, ".md")) {
                String relative = Util.rel(guide, page);
                if (relative.startsWith("_zh_cn/")) {
                    translated.add(relative.substring("_zh_cn/".length()));
                } else {
                    english.add(relative);
                }
            }
            for (String page : english) {
                if (!listed.contains(page)) {
                    issues.add(Issue.error("R08-UNLISTED", "页面未登记到 pages.txt: " + page));
                }
            }
            for (String page : listed) {
                if (!english.contains(page)) {
                    issues.add(Issue.error("R08-NON-ENGLISH", "pages.txt 登记了非英文页面: " + page));
                }
            }
            for (String page : english) {
                if (!translated.contains(page)) {
                    issues.add(Issue.error("R08-TRANSLATION", "缺少中文镜像: _zh_cn/" + page));
                }
            }
            for (String page : translated) {
                if (!english.contains(page)) {
                    issues.add(Issue.error("R08-ORPHAN", "中文镜像无英文原页: _zh_cn/" + page));
                }
            }
            return Result.of(english.size() + " 页（含中文镜像）", issues);
        }
    }

    private static final class GuideLinks extends Rule {
        private static final Pattern LINK = Pattern.compile("\\]\\(([^)\\s#]+\\.md)(?:#[^)]*)?\\)");

        GuideLinks() {
            super("R13", "guide-links");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            File guide = context.dataFile(GUIDE_DIR);
            int links = 0;
            for (File page : Util.files(guide, ".md")) {
                for (String line : Util.readLines(page)) {
                    Matcher matcher = LINK.matcher(line);
                    while (matcher.find()) {
                        String raw = matcher.group(1);
                        if (raw.contains("://")) {
                            continue;
                        }
                        links++;
                        boolean found = false;
                        try {
                            found = new File(page.getParentFile(), raw).getCanonicalFile().isFile()
                                    || new File(guide, raw).getCanonicalFile().isFile();
                        } catch (java.io.IOException exception) {
                            found = false;
                        }
                        if (!found) {
                            issues.add(Issue.error("R13-LINK", Util.rel(guide, page) + " 链接指向不存在的页面: " + raw));
                        }
                    }
                }
            }
            return Result.of(links + " 条 .md 链接", issues);
        }
    }
}
