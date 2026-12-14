package ae2e.staticreview;

import ae2e.staticreview.rules.ArchitectureRules;
import ae2e.staticreview.rules.BuildRules;
import ae2e.staticreview.rules.ContractRules;
import ae2e.staticreview.rules.DeadCodeRules;
import ae2e.staticreview.rules.DependencyRules;
import ae2e.staticreview.rules.EngineeringRules;
import ae2e.staticreview.rules.EntrypointRules;
import ae2e.staticreview.rules.GuiRules;
import ae2e.staticreview.rules.GuideRules;
import ae2e.staticreview.rules.HardeningRules;
import ae2e.staticreview.rules.LangRules;
import ae2e.staticreview.rules.MixinRules;
import ae2e.staticreview.rules.ProtocolRules;
import ae2e.staticreview.rules.RegistryRules;
import ae2e.staticreview.rules.ResourceRules;
import ae2e.staticreview.rules.StyleRules;
import ae2e.staticreview.rules.TestRules;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

public final class RuleRegistry {

    private RuleRegistry() {
    }

    record Spec(String name, String fixture, List<String> expected) {}

    static Map<String, Spec> verifyInventory(File root, List<Rule> rules) {
        File file = new File(root, "src/test/resources/architecture/static-review.tsv");
        Map<String, Spec> inventory = new LinkedHashMap<>();
        var fixtures = new HashSet<String>();
        int number = 0;
        for (String line : Util.readLines(file)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] values = line.split("\t", -1);
            String id = "R%02d".formatted(++number);
            if (values.length != 4 || !values[0].equals(id)) {
                throw new IllegalStateException(file + " 预期 " + id + " 的四列清单，退役编号须保留: " + line);
            }
            if (values[1].equals("RETIRED")) continue;
            List<String> expected = List.of(values[3].split(",", -1));
            if (!values[2].matches("[a-z0-9-]+") || !fixtures.add(values[2])
                    || expected.stream().anyMatch(key -> !key.startsWith(id + "-") && !key.startsWith("WARN:" + id + "-"))) {
                throw new IllegalStateException(file + " 夹具重复或诊断编号错误: " + line);
            }
            inventory.put(id, new Spec(values[1], values[2], expected));
        }
        var missing = new HashSet<>(inventory.keySet());
        for (Rule rule : rules) {
            Spec spec = inventory.get(rule.id);
            if (!missing.remove(rule.id) || !rule.name.equals(spec.name())) {
                throw new IllegalStateException(file + " 注册项缺失、重复、已退役或名称不符: " + rule.label());
            }
        }
        if (inventory.isEmpty() || !missing.isEmpty()) {
            throw new IllegalStateException(file + " 清单为空或缺少规则注册: " + missing);
        }
        return inventory;
    }

    public static List<Rule> all() {
        List<Rule> result = new ArrayList<>();
        result.addAll(BuildRules.rules());
        result.addAll(DependencyRules.rules());
        result.addAll(ProtocolRules.rules());
        result.addAll(GuiRules.rules());
        result.addAll(ContractRules.rules());
        result.addAll(LangRules.rules());
        result.addAll(GuideRules.rules());
        result.addAll(MixinRules.rules());
        result.addAll(EntrypointRules.rules());
        result.addAll(StyleRules.rules());
        result.addAll(RegistryRules.rules());
        result.addAll(ResourceRules.rules());
        result.addAll(DeadCodeRules.rules());
        result.addAll(TestRules.rules());
        result.addAll(ArchitectureRules.rules());
        result.addAll(EngineeringRules.rules());
        result.addAll(HardeningRules.rules());
        result.sort(Comparator.comparingInt(rule -> Integer.parseInt(rule.id.substring(1))));
        var ids = new HashSet<String>();
        for (Rule rule : result) {
            if (!ids.add(rule.id)) {
                throw new IllegalStateException("重复的静态审查规则编号: " + rule.id);
            }
        }
        return result;
    }
}
