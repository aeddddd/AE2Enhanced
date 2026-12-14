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

/** R06 GUI ID 棘轮 / R24 GUI 路由契约。 */
public final class GuiRules {

    private GuiRules() {
    }

    public static List<Rule> rules() {
        return List.of(new GuiIds(), new GuiRouteContract());
    }

    static FileFacts require(Context context, File file) {
        FileFacts facts = context.index().byFile(file);
        if (facts == null) {
            throw new IllegalStateException("javac 未返回 AST: " + file);
        }
        return facts;
    }

    static Map<String, Integer> guiCatalog(Context context, File root) {
        Map<String, Integer> actual = new LinkedHashMap<>();
        for (Facts.VarFact variable : require(context, new File(root, "guiapi/GuiCatalog.java")).vars) {
            if (variable.name.startsWith("GUI_") && variable.initKind == Facts.InitKind.INT) {
                actual.put(variable.name, variable.intValue.intValue());
            }
        }
        return actual;
    }

    private static final class GuiIds extends Rule {
        GuiIds() {
            super("R06", "gui-ids");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            Map<String, Integer> expected = new LinkedHashMap<>();
            File baseline = context.dataFile("src/test/resources/architecture/gui-ids-v1.tsv");
            for (String line : Util.readLines(baseline)) {
                String text = line.trim();
                if (!text.isEmpty() && !text.startsWith("#") && !text.startsWith("name\t")) {
                    String[] columns = text.split("\t");
                    if (columns.length != 2) {
                        issues.add(Issue.error("R06-ROW", "gui-ids-v1.tsv 非法行: " + text));
                    } else {
                        expected.put(columns[0], Integer.parseInt(columns[1]));
                    }
                }
            }
            Map<String, Integer> actual = guiCatalog(context, context.srcRoot());
            Set<String> names = new LinkedHashSet<>(actual.keySet());
            names.addAll(expected.keySet());
            for (String name : names) {
                if (!java.util.Objects.equals(actual.get(name), expected.get(name))) {
                    issues.add(Issue.error("R06-ID", "GuiCatalog." + name + "=" + actual.get(name)
                            + " 与基线 " + expected.get(name) + " 不一致"));
                }
            }
            File handlerFile = new File(context.srcRoot(), "gui/GuiHandler.java");
            for (Facts.VarFact variable : require(context, handlerFile).vars) {
                if (!variable.name.startsWith("GUI_")) {
                    continue;
                }
                if (variable.initKind == Facts.InitKind.INT) {
                    issues.add(Issue.error("R06-LITERAL", Util.rel(context.projectRoot(), handlerFile) + " " + variable.name
                            + " 必须别名 GuiCatalog，不得写死数值"));
                } else if (variable.initKind == Facts.InitKind.SELECT) {
                    if (!variable.selectExprIsIdent || !"GuiCatalog".equals(variable.selectExprSimple)
                            || !variable.name.equals(variable.selectIdent)) {
                        issues.add(Issue.error("R06-ALIAS", Util.rel(context.projectRoot(), handlerFile) + " " + variable.name
                                + " 别名必须指向同名 GuiCatalog 常量"));
                    }
                }
            }
            return Result.of(expected.size() + " 个 GUI ID", issues);
        }
    }

    private static final class GuiRouteContract extends Rule {
        private static final Set<String> RETIRED = Set.of(
                "GUI_OMNI_TERMINAL", "GUI_ASSEMBLY_PATTERN", "GUI_RING_CONFIG");

        GuiRouteContract() {
            super("R24", "gui-route-contract");
        }

        @Override
        public Result run(Context context) {
            File root = context.srcRoot();
            File catalogFile = new File(root, "guiapi/GuiCatalog.java");
            File serverFile = new File(root, "gui/GuiServerEndpoint.java");
            File clientFile = new File(root, "client/gui/GuiClientEndpoint.java");
            if (!catalogFile.isFile() || !serverFile.isFile() || !clientFile.isFile()) {
                return Result.of("GUI 路由文件缺失",
                        List.of(Issue.error("R24-SOURCE", "GuiCatalog/GuiServerEndpoint/GuiClientEndpoint 不完整")));
            }
            List<Issue> issues = new ArrayList<>();
            Map<String, Integer> catalog = guiCatalog(context, root);
            Map<String, Set<String>> server = endpointBranches(context, serverFile);
            Map<String, Set<String>> client = endpointBranches(context, clientFile);
            Map<String, Set<String>> guiContainers = guiContainerMap(context, root);
            int active = 0;
            int paired = 0;
            List<String> ids = new ArrayList<>(catalog.keySet());
            ids.sort(String::compareTo);
            for (String id : ids) {
                if (RETIRED.contains(id)) {
                    continue;
                }
                active++;
                Set<String> serverContainers = filter(server.get(id), "Container");
                Set<String> clientGuis = filter(client.get(id), "Gui");
                if (serverContainers.isEmpty()) {
                    issues.add(Issue.error("R24-SERVER", Util.rel(context.projectRoot(), serverFile) + " " + id
                            + " 没有服务端容器分支"));
                }
                if (clientGuis.isEmpty()) {
                    issues.add(Issue.error("R24-CLIENT", Util.rel(context.projectRoot(), clientFile) + " " + id
                            + " 没有客户端 GUI 分支"));
                }
                boolean idPaired = false;
                Set<String> clientContainers = filter(client.get(id), "Container");
                if (!clientContainers.isEmpty()) {
                    if (intersect(clientContainers, serverContainers).isEmpty()) {
                        issues.add(Issue.error("R24-CONTAINER", id + " 的客户端分支直接构造 " + clientContainers
                                + "，服务端返回 " + serverContainers));
                    } else {
                        idPaired = true;
                    }
                }
                for (String gui : clientGuis) {
                    Set<String> containers = guiContainers.get(gui);
                    if (containers == null || containers.isEmpty()) {
                        continue;
                    }
                    if (intersect(containers, serverContainers).isEmpty()) {
                        issues.add(Issue.error("R24-GUI", id + " 的客户端 " + gui + " 使用 " + containers
                                + "，服务端返回 " + serverContainers));
                    } else {
                        idPaired = true;
                    }
                }
                if (idPaired) {
                    paired++;
                }
            }
            return Result.of(active + " 个活动 GUI ID，" + paired + " 个 GUI/容器配对", issues);
        }

        private static Set<String> filter(Set<String> values, String prefix) {
            Set<String> result = new LinkedHashSet<>();
            if (values != null) {
                for (String value : values) {
                    if (value.startsWith(prefix)) {
                        result.add(value);
                    }
                }
            }
            return result;
        }

        private static Set<String> intersect(Set<String> left, Set<String> right) {
            Set<String> result = new LinkedHashSet<>(left);
            result.retainAll(right);
            return result;
        }

        private static Map<String, Set<String>> endpointBranches(Context context, File file) {
            Map<String, Set<String>> result = new LinkedHashMap<>();
            for (Facts.NewClassFact newClass : require(context, file).newClasses) {
                if (newClass.enclosingGuiId == null) {
                    continue;
                }
                result.computeIfAbsent(newClass.enclosingGuiId, key -> new LinkedHashSet<>())
                        .add(newClass.typeText);
            }
            return result;
        }

        private static Map<String, Set<String>> guiContainerMap(Context context, File root) {
            Map<String, Set<String>> result = new LinkedHashMap<>();
            for (FileFacts facts : context.filesUnder(new File(root, "client/gui"))) {
                String name = facts.file.getName();
                if (!name.startsWith("Gui") || !name.endsWith(".java")) {
                    continue;
                }
                String guiName = name.substring(0, name.length() - 5);
                Set<String> containers = new LinkedHashSet<>();
                for (Facts.Call call : facts.calls) {
                    if (!call.name.equals("super") || call.args == null) {
                        continue;
                    }
                    for (Facts.Arg argument : call.args) {
                        if (argument.kind == Facts.ArgKind.NEW && argument.ident.startsWith("Container")) {
                            containers.add(argument.ident);
                        }
                    }
                }
                if (!containers.isEmpty()) {
                    result.put(guiName, containers);
                }
            }
            return result;
        }
    }
}
