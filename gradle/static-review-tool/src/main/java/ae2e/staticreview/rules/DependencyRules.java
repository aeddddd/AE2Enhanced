package ae2e.staticreview.rules;

import ae2e.staticreview.Context;
import ae2e.staticreview.FileFacts;
import ae2e.staticreview.Issue;
import ae2e.staticreview.Result;
import ae2e.staticreview.Rule;
import ae2e.staticreview.Util;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/** R02 依赖棘轮 / R03 无环 / R04 禁止边。 */
public final class DependencyRules {

    private DependencyRules() {
    }

    public static List<Rule> rules() {
        return List.of(new Ratchet(), new Acyclic(), new Forbidden());
    }

    public static SortedSet<String> scanImports(Context context, File root) {
        SortedSet<String> edges = new TreeSet<>();
        Path rootPath = root.toPath().toAbsolutePath().normalize();
        for (FileFacts facts : context.filesUnder(root)) {
            Path relative = rootPath.relativize(facts.file.toPath().toAbsolutePath().normalize());
            String source = relative.getNameCount() > 1 ? relative.getName(0).toString() : "(root)";
            for (String qualified : facts.imports) {
                if (!qualified.startsWith(Util.PKG_PREFIX)) {
                    continue;
                }
                String rest = qualified.substring(Util.PKG_PREFIX.length());
                String target = rest.split("\\.")[0];
                if (!target.equals(source)) {
                    edges.add(source + ">" + target);
                }
            }
        }
        return edges;
    }

    static Set<String> loadBaseline(File file) {
        SortedSet<String> result = new TreeSet<>();
        for (String line : Util.readLines(file)) {
            String text = line.trim();
            if (text.isEmpty() || text.startsWith("#")) {
                continue;
            }
            String[] columns = text.split("\t");
            if (columns.length != 2) {
                throw new IllegalStateException("非法依赖基线行: " + text);
            }
            result.add(columns[0] + ">" + columns[1]);
        }
        return result;
    }

    private static final class Ratchet extends Rule {
        Ratchet() {
            super("R02", "dependency-ratchet");
        }

        @Override
        public Result run(Context context) {
            File baselineFile = context.dataFile("src/test/resources/architecture/package-dependencies.tsv");
            Set<String> baseline = loadBaseline(baselineFile);
            SortedSet<String> actual = scanImports(context, context.srcRoot());
            List<Issue> issues = new ArrayList<>();
            for (String edge : actual) {
                if (!baseline.contains(edge)) {
                    issues.add(Issue.error("R02-EDGE", "新增跨包依赖 " + edge + "；先复算 SCC 并更新 package-dependencies.tsv"));
                }
            }
            return Result.of(actual.size() + " 条边（基线 " + baseline.size() + "）", issues);
        }
    }

    private static final class Acyclic extends Rule {
        Acyclic() {
            super("R03", "dependency-acyclic");
        }

        @Override
        public Result run(Context context) {
            SortedSet<String> nodes = new TreeSet<>();
            Map<String, SortedSet<String>> edges = new LinkedHashMap<>();
            for (String edge : scanImports(context, context.srcRoot())) {
                int split = edge.indexOf('>');
                String from = edge.substring(0, split);
                String to = edge.substring(split + 1);
                nodes.add(from);
                nodes.add(to);
                edges.computeIfAbsent(from, key -> new TreeSet<>()).add(to);
            }
            List<Issue> issues = new ArrayList<>();
            for (Set<String> component : cyclicComponents(nodes, edges)) {
                List<String> sorted = new ArrayList<>(component);
                sorted.sort(String::compareTo);
                issues.add(Issue.error("R03-CYCLE", "包依赖环: " + String.join(" <-> ", sorted)));
            }
            int edgeCount = 0;
            for (Set<String> targets : edges.values()) {
                edgeCount += targets.size();
            }
            return Result.of(nodes.size() + " 个包，" + edgeCount + " 条边", issues);
        }
    }

    private static final class Forbidden extends Rule {
        private static final List<String> FORBIDDEN = List.of(
                "api>integration", "api>storage", "client>mixin", "container>client",
                "crafting>centralinterface", "crafting>diag", "crafting>integration",
                "crafting>mixin", "crafting>specialcrafting", "crafting>tile",
                "diag>crafting", "diag>specialcrafting", "diag>storage", "diag>tile",
                "dimension>client", "dimension>ring", "gui>client", "network>client",
                "im>centralinterface", "im>client", "im>crafting", "im>event", "im>gui",
                "im>integration", "im>mixin", "im>network", "im>specialcrafting", "im>tile",
                "pathing>mixin", "specialcrafting>crafting", "specialcrafting>diag",
                "specialcrafting>mixin", "storage>integration", "tile>integration",
                "tile>mixin", "util>client");

        Forbidden() {
            super("R04", "forbidden-edges");
        }

        @Override
        public Result run(Context context) {
            SortedSet<String> actual = scanImports(context, context.srcRoot());
            List<Issue> issues = new ArrayList<>();
            for (String edge : FORBIDDEN) {
                if (actual.contains(edge)) {
                    issues.add(Issue.error("R04-FORBIDDEN", "禁止恢复的依赖边: " + edge));
                }
            }
            return Result.of(FORBIDDEN.size() + " 条禁止边", issues);
        }
    }

    static List<Set<String>> cyclicComponents(Set<String> nodes, Map<String, ? extends Set<String>> edges) {
        Map<String, Integer> index = new HashMap<>();
        Map<String, Integer> low = new HashMap<>();
        List<String> stack = new ArrayList<>();
        Set<String> onStack = new HashSet<>();
        List<Set<String>> result = new ArrayList<>();
        int[] counter = {0};
        for (String node : nodes) {
            if (!index.containsKey(node)) {
                strongConnect(node, edges, index, low, stack, onStack, result, counter);
            }
        }
        return result;
    }

    private static void strongConnect(String node, Map<String, ? extends Set<String>> edges,
                                      Map<String, Integer> index, Map<String, Integer> low,
                                      List<String> stack, Set<String> onStack, List<Set<String>> result,
                                      int[] counter) {
        index.put(node, counter[0]);
        low.put(node, counter[0]);
        counter[0]++;
        stack.add(node);
        onStack.add(node);
        Set<String> targets = edges.get(node);
        if (targets != null) {
            for (String target : targets) {
                if (!index.containsKey(target)) {
                    strongConnect(target, edges, index, low, stack, onStack, result, counter);
                    low.put(node, Math.min(low.get(node), low.get(target)));
                } else if (onStack.contains(target)) {
                    low.put(node, Math.min(low.get(node), index.get(target)));
                }
            }
        }
        if (low.get(node).equals(index.get(node))) {
            Set<String> component = new HashSet<>();
            String member;
            do {
                member = stack.remove(stack.size() - 1);
                onStack.remove(member);
                component.add(member);
            } while (!member.equals(node));
            Set<String> selfEdges = edges.get(node);
            if (component.size() > 1 || (selfEdges != null && selfEdges.contains(node))) {
                result.add(component);
            }
        }
    }
}
