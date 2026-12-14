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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** R17 注册表棘轮：registry-v1.tsv 与 ContentDefinition / Registry 字段 / 代理入口一致。 */
public final class RegistryRules {

    private static final Pattern CONSTANT_FIELD = Pattern.compile("[A-Z][A-Z0-9_]*");

    private RegistryRules() {
    }

    public static List<Rule> rules() {
        return List.of(new RegistryRatchet());
    }

    private record Row(String kind, String name, String holder, String condition) {
    }

    private record Expectations(Map<String, Integer> counts, int total, int conditional,
                                String aliasHolder, String aliasName) {
    }

    private static Expectations expectations(Context context) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        int total = -1;
        int conditional = -1;
        String aliasHolder = null;
        String aliasName = null;
        for (String line : Util.readLines(context.dataFile("src/test/resources/protocol/registry-v1.tsv"))) {
            String countsPrefix = "# expected-counts=";
            String totalPrefix = "# expected-total=";
            String conditionalPrefix = "# expected-conditional=";
            String aliasPrefix = "# required-alias=";
            if (line.startsWith(countsPrefix)) {
                for (String entry : line.substring(countsPrefix.length()).split(",")) {
                    String[] pair = entry.trim().split(":");
                    counts.put(pair[0], Integer.parseInt(pair[1]));
                }
            } else if (line.startsWith(totalPrefix)) {
                total = Integer.parseInt(line.substring(totalPrefix.length()).trim());
            } else if (line.startsWith(conditionalPrefix)) {
                conditional = Integer.parseInt(line.substring(conditionalPrefix.length()).trim());
            } else if (line.startsWith(aliasPrefix)) {
                String value = line.substring(aliasPrefix.length()).trim();
                int separator = value.indexOf('=');
                aliasHolder = value.substring(0, separator);
                aliasName = value.substring(separator + 1);
            }
        }
        return new Expectations(counts, total, conditional, aliasHolder, aliasName);
    }

    private static List<Row> rows(Context context) {
        List<Row> rows = new ArrayList<>();
        File table = context.dataFile("src/test/resources/protocol/registry-v1.tsv");
        for (String line : Util.readLines(table)) {
            String text = line.trim();
            if (text.isEmpty() || text.startsWith("#") || text.startsWith("kind\t")) {
                continue;
            }
            String[] columns = text.split("\t");
            if (columns.length != 4) {
                throw new IllegalStateException("registry-v1.tsv 非法行: " + text);
            }
            rows.add(new Row(columns[0], columns[1], columns[2], columns[3]));
        }
        return rows;
    }

    private static final class RegistryRatchet extends Rule {
        RegistryRatchet() {
            super("R17", "registry-ratchet");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            List<Row> rows = rows(context);
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (Row row : rows) {
                counts.merge(row.kind, 1, Integer::sum);
            }
            Expectations expectations = expectations(context);
            if (expectations.counts().isEmpty() || expectations.total() < 0 || expectations.conditional() < 0
                    || expectations.aliasHolder() == null || expectations.aliasName() == null) {
                issues.add(Issue.error("R17-EXPECTED", "registry-v1.tsv 必须完整声明 expected-counts/expected-total/"
                        + "expected-conditional/required-alias"));
                return Result.of("注册基线缺少预期值", issues);
            }
            for (Map.Entry<String, Integer> entry : expectations.counts().entrySet()) {
                int actual = counts.getOrDefault(entry.getKey(), 0);
                if (actual != entry.getValue()) {
                    issues.add(Issue.error("R17-COUNT", "registry-v1.tsv " + entry.getKey() + " 数必须为 "
                            + entry.getValue() + "，实际 " + actual));
                }
            }
            if (rows.size() != expectations.total()) {
                issues.add(Issue.error("R17-TOTAL", "registry-v1.tsv 必须为 " + expectations.total()
                        + " 行，实际 " + rows.size()));
            }
            int conditional = 0;
            for (Row row : rows) {
                if (!row.condition.equals("always")) {
                    conditional++;
                }
            }
            if (conditional != expectations.conditional()) {
                issues.add(Issue.error("R17-CONDITIONAL", "registry-v1.tsv 条件注册必须为 " + expectations.conditional()
                        + "，实际 " + conditional));
            }

            FileFacts definition = GuiRules.require(context,
                    new File(context.srcRoot(), "registry/content/ContentDefinition.java"));
            Map<String, String> definitions = new LinkedHashMap<>();
            Map<String, String> tiles = new LinkedHashMap<>();
            for (Facts.Call call : definition.calls) {
                String method = call.name;
                if (!(method.equals("block") || method.equals("item") || method.equals("simple")
                        || method.equals("part") || method.equals("tile")) || call.args == null || call.args.isEmpty()) {
                    continue;
                }
                Facts.Arg nameArg = call.args.get(0);
                if (nameArg.kind != Facts.ArgKind.STRING) {
                    continue;
                }
                String name = nameArg.stringValue;
                if (method.equals("tile")) {
                    if (call.args.size() < 2) {
                        continue;
                    }
                    Facts.Arg classArg = call.args.get(1);
                    if (classArg.kind != Facts.ArgKind.SELECT || !"class".equals(classArg.ident)) {
                        continue;
                    }
                    String holder = classArg.exprText == null ? "" : Util.lastSegment(classArg.exprText);
                    if (tiles.containsKey(holder)) {
                        issues.add(Issue.error("R17-DUP-TILE", "ContentDefinition 重复 tile: " + holder));
                    }
                    tiles.put(holder, "ae2enhanced:" + name);
                    continue;
                }
                String holder = null;
                for (Facts.Arg argument : call.args) {
                    if (argument.selects == null) {
                        continue;
                    }
                    for (Facts.SelectFact select : argument.selects) {
                        if (holder == null) {
                            holder = select.exprName() + "." + select.ident();
                        }
                    }
                }
                if (holder == null) {
                    continue;
                }
                if (definitions.containsKey(holder)) {
                    issues.add(Issue.error("R17-DUP-HOLDER", "ContentDefinition 重复声明: " + holder));
                }
                definitions.put(holder, "ae2enhanced:" + name);
            }

            for (String kind : List.of("block", "item", "part")) {
                String prefix = kind.equals("block") ? "BlockRegistry."
                        : kind.equals("item") ? "ItemRegistry." : "PartRegistry.";
                Map<String, String> expected = new LinkedHashMap<>();
                for (Row row : rows) {
                    if (row.kind.equals(kind) && row.holder.startsWith(prefix)) {
                        expected.put(row.holder, row.name);
                    }
                }
                Map<String, String> actual = new LinkedHashMap<>();
                for (Map.Entry<String, String> entry : definitions.entrySet()) {
                    if (entry.getKey().startsWith(prefix)) {
                        actual.put(entry.getKey(), entry.getValue());
                    }
                }
                for (String holder : expected.keySet()) {
                    if (!actual.containsKey(holder)) {
                        issues.add(Issue.error("R17-MISSING", kind + " 缺少声明: " + holder));
                    }
                }
                for (String holder : actual.keySet()) {
                    if (!expected.containsKey(holder)) {
                        issues.add(Issue.error("R17-EXTRA", kind + " 新增未登记声明: " + holder));
                    }
                }
                for (String holder : expected.keySet()) {
                    if (actual.containsKey(holder) && !expected.get(holder).equals(actual.get(holder))) {
                        issues.add(Issue.error("R17-NAME", holder + " 注册名不一致: " + actual.get(holder)
                                + " vs " + expected.get(holder)));
                    }
                }
            }

            Map<String, String> expectedTiles = new LinkedHashMap<>();
            for (Row row : rows) {
                if (row.kind.equals("tile")) {
                    expectedTiles.put(row.holder, row.name);
                }
            }
            for (String holder : expectedTiles.keySet()) {
                if (!tiles.containsKey(holder)) {
                    issues.add(Issue.error("R17-MISSING-TILE", "tile 缺少声明: " + holder));
                }
            }
            for (String holder : tiles.keySet()) {
                if (!expectedTiles.containsKey(holder)) {
                    issues.add(Issue.error("R17-EXTRA-TILE", "tile 新增未登记: " + holder));
                }
            }
            for (String holder : expectedTiles.keySet()) {
                if (tiles.containsKey(holder) && !expectedTiles.get(holder).equals(tiles.get(holder))) {
                    issues.add(Issue.error("R17-TILE-NAME", holder + " 注册名不一致: " + tiles.get(holder)
                            + " vs " + expectedTiles.get(holder)));
                }
            }

            String[][] specs = {{"block", "block", "BlockRegistry"}, {"item", "item", "ItemRegistry"},
                    {"part", "part", "PartRegistry"}};
            for (String[] spec : specs) {
                String kind = spec[0];
                String owner = spec[1];
                String registryClass = spec[2];
                Set<String> expectedShort = new LinkedHashSet<>();
                for (Row row : rows) {
                    if (row.kind.equals(kind) && row.holder.startsWith(registryClass + ".")) {
                        expectedShort.add(row.holder.substring(row.holder.lastIndexOf('.') + 1));
                    }
                }
                Set<String> actualFields = registryFields(context, owner, registryClass);
                if (!actualFields.equals(expectedShort)) {
                    Set<String> missing = new LinkedHashSet<>(expectedShort);
                    missing.removeAll(actualFields);
                    Set<String> extra = new LinkedHashSet<>(actualFields);
                    extra.removeAll(expectedShort);
                    issues.add(Issue.error("R17-FIELDS", registryClass + " 字段与 registry-v1.tsv 不一致: 缺 "
                            + missing + ", 多 " + extra));
                }
            }

            File managerFile = new File(context.srcRoot(), "registry/GameRegistryManager.java");
            if (managerFile.isFile()) {
                String manager = Util.readText(managerFile);
                if (!manager.contains("ContentDefinition.BLOCKS") || !manager.contains("ContentDefinition.TILES")
                        || !manager.contains("ContentDefinition.ITEMS")) {
                    issues.add(Issue.error("R17-REGISTRATION", "GameRegistryManager 必须通过 ContentDefinition 注册 block/tile/item"));
                }
            }
            File clientFile = new File(context.srcRoot(), "proxy/ClientProxy.java");
            if (clientFile.isFile()) {
                String client = Util.readText(clientFile);
                if (!client.contains("ContentDefinition.BLOCKS") || !client.contains("ContentDefinition.ITEMS")
                        || !client.contains("partModels().registerModels(definition.partModels.get())")
                        || client.contains("registerItemModel(PartRegistry.")) {
                    issues.add(Issue.error("R17-MODEL", "ClientProxy 必须通过 ContentDefinition 注册模型，不得直接注册 Part 模型"));
                }
            }

            List<Row> aliasRows = new ArrayList<>();
            for (Row row : rows) {
                if (row.kind.equals("alias")) {
                    aliasRows.add(row);
                }
            }
            boolean alias = false;
            for (Row row : aliasRows) {
                if (row.holder.equals(expectations.aliasHolder()) && row.name.equals(expectations.aliasName())) {
                    alias = true;
                    break;
                }
            }
            if (!alias) {
                issues.add(Issue.error("R17-ALIAS", "缺少基线要求的迁移别名 " + expectations.aliasName()
                        + " -> " + expectations.aliasHolder()));
            }
            return Result.of(rows.size() + " 条注册", issues);
        }

        private static Set<String> registryFields(Context context, String owner, String registryClass) {
            File file = new File(context.srcRoot(), owner + "/" + registryClass + ".java");
            Set<String> fields = new LinkedHashSet<>();
            if (!file.isFile()) {
                return fields;
            }
            FileFacts facts = GuiRules.require(context, file);
            for (Facts.VarFact variable : facts.vars) {
                if (variable.parentIsClass && variable.isPublic && variable.isStatic
                        && CONSTANT_FIELD.matcher(variable.name).matches()) {
                    fields.add(variable.name);
                }
            }
            return fields;
        }
    }
}
