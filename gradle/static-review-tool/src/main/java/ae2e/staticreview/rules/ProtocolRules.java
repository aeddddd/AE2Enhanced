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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** R05 协议目录：PacketCatalog 的 packet(...) 声明与 protocol-v1.tsv 必须一致。 */
public final class ProtocolRules {

    private ProtocolRules() {
    }

    public static List<Rule> rules() {
        return List.of(new ProtocolCatalog());
    }

    private static final class ProtocolCatalog extends Rule {

        ProtocolCatalog() {
            super("R05", "protocol-catalog");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            File baselineFile = new File(context.projectRoot(), "src/test/resources/protocol/protocol-v1.tsv");
            Map<Integer, String[]> expected = new LinkedHashMap<>();
            int nextId = -1;
            for (String line : Util.readLines(baselineFile)) {
                if (line.startsWith("# next=")) {
                    nextId = Integer.parseInt(line.substring(7).trim());
                } else if (!line.trim().isEmpty() && !line.startsWith("#") && !line.startsWith("id\t")) {
                    String[] columns = line.split("\t");
                    if (columns.length != 4) {
                        issues.add(Issue.error("protocol-v1.tsv 非法行: " + line));
                    } else {
                        expected.put(Integer.parseInt(columns[0]), new String[] {columns[1], columns[2]});
                    }
                }
            }
            Map<Integer, String[]> actual = new LinkedHashMap<>();
            FileFacts catalog = context.index().byFile(
                    new File(context.srcRoot(), "network/PacketCatalog.java"));
            int catalogNext = -1;
            if (catalog != null) {
                for (Facts.VarFact variable : catalog.vars) {
                    if (variable.name.equals("NEXT_DISCRIMINATOR") && variable.initKind == Facts.InitKind.INT) {
                        catalogNext = variable.intValue.intValue();
                    }
                }
                for (Facts.Call call : catalog.calls) {
                    if (!call.name.equals("packet") || call.args == null || call.args.size() < 3) {
                        continue;
                    }
                    Facts.Arg idArg = call.args.get(0);
                    Facts.Arg sideArg = call.args.get(1);
                    Facts.Arg classArg = call.args.get(2);
                    if (idArg.kind != Facts.ArgKind.INT || sideArg.kind != Facts.ArgKind.SELECT
                            || classArg.kind != Facts.ArgKind.SELECT
                            || classArg.exprText == null || classArg.exprSimple.isEmpty()) {
                        continue;
                    }
                    String side = sideArg.ident;
                    String direction = side.equals("SERVER") ? "C2S" : side.equals("CLIENT") ? "S2C" : null;
                    if (direction == null) {
                        continue;
                    }
                    int id = idArg.intValue.intValue();
                    if (actual.containsKey(id)) {
                        issues.add(Issue.error("重复 discriminator " + id));
                    }
                    actual.put(id, new String[] {direction, classArg.exprSimple});
                }
            }
            Set<Integer> allIds = new TreeSet<>(actual.keySet());
            allIds.addAll(expected.keySet());
            for (int id : allIds) {
                if (!same(actual.get(id), expected.get(id))) {
                    issues.add(Issue.error("discriminator " + id + " 目录不一致: PacketCatalog="
                            + render(actual.get(id)) + " baseline=" + render(expected.get(id))));
                }
            }
            if (catalogNext != nextId) {
                issues.add(Issue.error("PacketCatalog.NEXT_DISCRIMINATOR=" + catalogNext
                        + " 与 protocol-v1.tsv next=" + nextId + " 不一致"));
            }
            if (nextId != 76) {
                issues.add(Issue.error("protocol-v1.tsv next 必须保持 76，实际 " + nextId));
            }
            if (expected.size() != 72) {
                issues.add(Issue.error("protocol-v1.tsv 有效条目必须为 72，实际 " + expected.size()));
            }
            Set<Integer> holes = Set.of(12, 13, 14, 47);
            for (int id : holes) {
                if (actual.containsKey(id)) {
                    issues.add(Issue.error("协议空号不得复用: " + id));
                }
            }
            Set<Integer> coverage = new java.util.HashSet<>();
            for (int id = 0; id <= 75; id++) {
                if (!holes.contains(id)) {
                    coverage.add(id);
                }
            }
            if (!coverage.equals(expected.keySet())) {
                issues.add(Issue.error("协议 ID 必须覆盖 0..75 且仅保留 12/13/14/47 空洞"));
            }
            return Result.of(actual.size() + " 个有效 discriminator，next=" + catalogNext, issues);
        }

        private static boolean same(String[] left, String[] right) {
            if (left == null || right == null) {
                return left == right;
            }
            return left[0].equals(right[0]) && left[1].equals(right[1]);
        }

        private static String render(String[] value) {
            return value == null ? "null" : "[" + value[0] + ", " + value[1] + "]";
        }
    }
}
