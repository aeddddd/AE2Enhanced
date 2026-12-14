package ae2e.staticreview.rules;

import ae2e.staticreview.Context;
import ae2e.staticreview.FileFacts;
import ae2e.staticreview.Issue;
import ae2e.staticreview.Result;
import ae2e.staticreview.Rule;
import ae2e.staticreview.Util;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** R16 全限定名棘轮。 */
public final class StyleRules {

    private StyleRules() {
    }

    public static List<Rule> rules() {
        return List.of(new FqnStyle());
    }

    private static final class FqnStyle extends Rule {
        FqnStyle() {
            super("R16", "fqn-style");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (FileFacts facts : context.filesUnder(context.srcRoot())) {
                if (facts.fqnCount > 0) {
                    counts.put(facts.rel, facts.fqnCount);
                }
            }
            Map<String, Integer> baseline = new LinkedHashMap<>();
            File baselineFile = context.dataFile("src/test/resources/architecture/fqn-baseline.tsv");
            if (baselineFile.isFile()) {
                for (String line : Util.readLines(baselineFile)) {
                    String text = line.trim();
                    if (text.isEmpty() || text.startsWith("#")) {
                        continue;
                    }
                    String[] columns = text.split("\t");
                    if (columns.length != 2) {
                        throw new IllegalStateException("非法 FQN 基线行: " + text);
                    }
                    baseline.put(columns[0], Integer.parseInt(columns[1]));
                }
            }
            if (baseline.isEmpty()) {
                issues.add(Issue.warn("R16-BASELINE", "fqn-baseline.tsv", "缺少 fqn-baseline.tsv；先运行 ./gradlew updateFqnBaseline"));
            } else {
                for (Map.Entry<String, Integer> entry : counts.entrySet()) {
                    Integer allowed = baseline.get(entry.getKey());
                    if (allowed == null) {
                        issues.add(Issue.error("R16-NEW", entry.getKey() + " 新增全限定名引用（" + entry.getValue()
                                + " 处）;优先 import 确有必要再更新基线"));
                    } else if (entry.getValue() > allowed) {
                        issues.add(Issue.error("R16-INCREASE", entry.getKey() + " 全限定名引用从 " + allowed + " 增至 "
                                + entry.getValue() + ";优先 import 或说明必要性"));
                    }
                }
            }
            return Result.of(counts.size() + " 个文件使用全限定名", issues);
        }
    }
}
