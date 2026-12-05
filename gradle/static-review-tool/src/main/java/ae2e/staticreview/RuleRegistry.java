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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class RuleRegistry {

    private RuleRegistry() {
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
        return result;
    }
}
