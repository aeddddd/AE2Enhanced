package ae2e.staticreview.rules;

import ae2e.staticreview.Context;
import ae2e.staticreview.Facts;
import ae2e.staticreview.FileFacts;
import ae2e.staticreview.Issue;
import ae2e.staticreview.Json;
import ae2e.staticreview.Result;
import ae2e.staticreview.Rule;
import ae2e.staticreview.Util;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** R32 终端 chrome / R33 虚拟 handler 绑定 / R34 中枢架构契约。 */
public final class ArchitectureRules {

    private ArchitectureRules() {
    }

    public static List<Rule> rules() {
        return List.of(new TerminalChrome(), new VirtualHandlerBinding(), new CentralArchitecture());
    }

    private static FileFacts factsOf(Context context, File file) {
        FileFacts facts = context.index().byFile(file);
        if (facts == null) {
            throw new IllegalStateException("javac 未返回 AST: " + file);
        }
        return facts;
    }

    private static Facts.MethodFact method(FileFacts facts, String name) {
        for (Facts.ClassFact cls : facts.classes) {
            for (Facts.MethodFact method : cls.methods) {
                if (method.name.equals(name)) {
                    return method;
                }
            }
        }
        return null;
    }

    private static boolean hasMember(FileFacts facts, String name) {
        for (Facts.ClassFact cls : facts.classes) {
            if (cls.methodNames.contains(name)) {
                return true;
            }
        }
        if (facts.memberSelectNames.contains(name)) {
            return true;
        }
        for (Facts.Call call : facts.calls) {
            if (call.name.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static final class TerminalChrome extends Rule {
        TerminalChrome() {
            super("R32", "terminal-chrome");
        }

        @Override
        public Result run(Context context) {
            File terminal = new File(context.srcRoot(), "client/gui/terminal");
            File chromeFile = new File(terminal, "FixedTerminalChrome.java");
            File widgetsFile = new File(terminal, "SplicedTermWidgetLayer.java");
            File hostFile = new File(terminal, "GuiSplicedTerm.java");
            if (!chromeFile.isFile() || !widgetsFile.isFile() || !hostFile.isFile()) {
                return Result.of("终端 chrome 源文件缺失", List.of(Issue.error("终端 chrome 源文件缺失")));
            }
            FileFacts chrome = factsOf(context, chromeFile);
            FileFacts widgets = factsOf(context, widgetsFile);
            FileFacts host = factsOf(context, hostFile);
            List<Issue> issues = new ArrayList<>();
            boolean footerStrip = false;
            for (Facts.Call call : chrome.calls) {
                if (!call.name.equals("stripFixed") || call.args == null || call.args.size() < 7) {
                    continue;
                }
                Facts.Arg width = call.args.get(5);
                if (width.kind == Facts.ArgKind.INT && width.intValue != null && width.intValue == 195L) {
                    footerStrip = true;
                }
            }
            if (!footerStrip) {
                issues.add(Issue.error(chrome.rel
                        + " FixedTerminalChrome footer 必须直接贴 19.x 原生底部条带（stripFixed(..., 195, ...)）"));
            }
            for (String forbidden : List.of("fillFooterRightMargin", "drawFooterFrame", "drawFooterExtension")) {
                if (hasMember(chrome, forbidden)) {
                    issues.add(Issue.error(chrome.rel + " FixedTerminalChrome 不得恢复 footer 扩列逻辑: " + forbidden));
                }
            }
            for (Facts.Call call : chrome.calls) {
                if (call.name.equals("max") && "Math".equals(call.receiver) && call.args != null
                        && !call.args.isEmpty() && call.args.get(0).kind == Facts.ArgKind.INT
                        && call.args.get(0).intValue != null && call.args.get(0).intValue == 195L) {
                    issues.add(Issue.error(chrome.rel
                            + " FixedTerminalChrome 不得用 Math.max(195, options.mainWidth()) 扩列 footer"));
                }
            }
            Facts.MethodFact layout = method(widgets, "layoutWorkspaceCraft");
            if (layout == null) {
                issues.add(Issue.error(widgets.rel + " SplicedTermWidgetLayer 缺少 layoutWorkspaceCraft"));
            } else {
                if (!assignsTabSlot(layout, "tab.x", "panel.x", "PatternEncodingPanel.MODE_TAB_X", 8L)) {
                    issues.add(Issue.error(widgets.rel + ":" + layout.line
                            + " workspaceCraftTab.x 必须复用原生 mode-tab 格（panel.x + 8 + MODE_TAB_X）"));
                }
                if (!assignsTabSlot(layout, "tab.y", "panel.y", "PatternEncodingPanel.MODE_TAB_Y", 15L)) {
                    issues.add(Issue.error(widgets.rel + ":" + layout.line
                            + " workspaceCraftTab.y 必须复用原生 mode-tab 格（panel.y + 15 + MODE_TAB_Y）"));
                }
                for (Facts.AssignmentFact assignment : layout.bodyAssignments) {
                    if (assignment.rhs().contains("panel.y-16")
                            || assignment.rhs().contains("panel.x+panel.width-24")) {
                        issues.add(Issue.error(widgets.rel + ":" + assignment.line()
                                + " workspaceCraftTab 不得贴 LIST 末行或 footer 右缘"));
                    }
                }
            }
            for (Facts.Call call : host.calls) {
                if (call.name.equals("onRenderHoveredToolTip")
                        && "TerminalTooltipBridge".equals(call.receiver)) {
                    issues.add(Issue.error(host.rel
                            + " GuiSplicedTerm 不得再显式调用 TooltipBridge，避免与 Mixin 重复绘制"));
                }
            }
            boolean settingsHit = false;
            for (Facts.AndFact and : host.andFacts) {
                if (and.left().endsWith("settingsOpen") && and.right().startsWith("settingsRect().contains")) {
                    settingsHit = true;
                }
            }
            if (!settingsHit) {
                issues.add(Issue.error(host.rel + " GuiSplicedTerm 设置面板命中条件缺失"));
            }
            if (!context.fixture()) {
                File textures = new File(context.projectRoot(),
                        "src/main/resources/assets/ae2enhanced/textures/gui/ae2modern");
                String[][] cases = {{"terminal.png", "71"}, {"crafting.png", "71"}, {"pattern.png", "71"},
                        {"patternaccessterminal.png", "125"}};
                for (String[] testCase : cases) {
                    File imageFile = new File(textures, testCase[0]);
                    if (!imageFile.isFile()) {
                        issues.add(Issue.error("终端纹理缺失: " + testCase[0]));
                        continue;
                    }
                    BufferedImage image;
                    try {
                        image = ImageIO.read(imageFile);
                    } catch (java.io.IOException exception) {
                        image = null;
                    }
                    int top = Integer.parseInt(testCase[1]);
                    if (image == null || (image.getRGB(180, top) >>> 24) == 0) {
                        issues.add(Issue.error(testCase[0] + " footer 顶行必须不透明"));
                    }
                    for (int y : new int[] {top + 9, top + 40, top + 90}) {
                        if (image != null && (image.getRGB(180, y) >>> 24) != 0) {
                            issues.add(Issue.error(testCase[0] + " body x=180 y=" + y + " 必须透明"));
                        }
                    }
                }
            }
            return Result.of("终端 chrome/tooltip 契约", issues);
        }

        private static boolean assignsTabSlot(Facts.MethodFact layout, String target, String base,
                                              String modeConstant, long offset) {
            for (Facts.AssignmentFact assignment : layout.bodyAssignments) {
                if (!assignment.target().equals(target)) {
                    continue;
                }
                if (!assignment.selects().contains(base) || !assignment.selects().contains(modeConstant)) {
                    continue;
                }
                if (!assignment.ints().contains(offset)) {
                    continue;
                }
                return true;
            }
            return false;
        }
    }

    private static final class VirtualHandlerBinding extends Rule {
        private static final List<String> HANDLERS = List.of(
                "bloodmagic/BloodMagicHandler.java", "botania/BotaniaHandler.java",
                "extendedcrafting/CompressorHandler.java", "extendedcrafting/EnderCrafterHandler.java",
                "extendedcrafting/ExtendedCraftingTableHandler.java",
                "extendedcrafting/ExtendedCraftingHandler.java",
                "avaritia/ExtremeCraftingTableHandler.java", "astralsorcery/AstralSorceryHandler.java",
                "thaumcraft/ThaumcraftHandler.java", "thaumcraft/ThaumcraftCrucibleHandler.java");

        VirtualHandlerBinding() {
            super("R33", "virtual-handler-binding");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            File root = new File(context.srcRoot(), "centralinterface/handler");
            for (String relative : HANDLERS) {
                File file = new File(root, relative);
                if (!file.isFile()) {
                    issues.add(Issue.error("虚拟 handler 不存在: " + relative));
                    continue;
                }
                FileFacts facts = context.index().byFile(file);
                if (facts == null) {
                    issues.add(Issue.error("javac 未返回 AST: " + relative));
                    continue;
                }
                boolean bindingType = facts.usedIdentifiers.contains("RecipeBinding")
                        || facts.memberSelectNames.contains("RecipeBinding");
                boolean outputsCall = false;
                for (Facts.Call call : facts.calls) {
                    if (call.name.equals("getOutputs") && "binding".equals(call.receiver)) {
                        outputsCall = true;
                    }
                    if (call.name.equals("scaleOutputsByCount") && call.args != null && !call.args.isEmpty()) {
                        Facts.Arg first = call.args.get(0);
                        if (first.kind == Facts.ArgKind.IDENT && "outputs".equals(first.ident)) {
                            issues.add(Issue.error(facts.rel + ":" + call.line
                                    + " 不得使用 pattern outputs 缩放合成产物；改用 binding.getOutputs()"));
                        }
                    }
                }
                if (!bindingType || !outputsCall) {
                    issues.add(Issue.error(relative + " 必须使用 RecipeBinding/binding.getOutputs()"));
                }
            }
            return Result.of(HANDLERS.size() + " 个虚拟 handler", issues);
        }
    }

    private static final class CentralArchitecture extends Rule {
        private static final List<String> REQUIRED = List.of(
                "MixinCraftingCPUClusterAggregate", "MixinCraftingCPUClusterBatch",
                "MixinCraftingCPUClusterVirtualBatch", "MixinCraftingCPUClusterRemaining",
                "MixinCraftingCPUClusterPushCooldown");

        private static final Map<String, Set<String>> ALLOWLIST = new LinkedHashMap<>();

        static {
            ALLOWLIST.put("NetworkAccess.java", Set.of("appeng.me.GridAccessException",
                    "appeng.me.helpers.AENetworkProxy", "appeng.me.helpers.MachineSource"));
            ALLOWLIST.put("IGridConnection.java", Set.of("appeng.me.GridAccessException"));
            ALLOWLIST.put("ICentralInterfaceHost.java", Set.of("appeng.me.helpers.IGridProxyable"));
            ALLOWLIST.put("DualityCentralInterface.java", Set.of("appeng.me.GridAccessException"));
            ALLOWLIST.put("VirtualBatchEngine.java", Set.of("appeng.me.GridAccessException"));
        }

        CentralArchitecture() {
            super("R34", "central-architecture");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            List<String> declared = declaredOrder(context, issues);
            if (!declared.equals(REQUIRED)) {
                issues.add(Issue.error("pushPattern 包装顺序必须为 " + REQUIRED + "，实际 " + declared));
            }

            for (String className : REQUIRED) {
                FileFacts facts = null;
                for (FileFacts candidate : context.filesUnder(context.srcRoot())) {
                    if (candidate.file.getName().equals(className + ".java")) {
                        facts = candidate;
                        break;
                    }
                }
                if (facts == null) {
                    issues.add(Issue.error("缺少 CPU 包装类 " + className + ".java"));
                    continue;
                }
                boolean sameCallSite = false;
                for (Facts.InjectionFact injection : facts.injections) {
                    if (injection.targets().contains("executeCrafting")) {
                        sameCallSite = true;
                        break;
                    }
                }
                if (!sameCallSite) {
                    issues.add(Issue.error(facts.rel
                            + " 必须在 executeCrafting 上有 @Inject/@Redirect/@WrapOperation（CPU 包装顺序依赖同一调用点）"));
                }
            }

            File coreRoot = new File(context.srcRoot(), "centralinterface");
            for (File file : Util.listFiles(coreRoot)) {
                if (!file.getName().endsWith(".java")) {
                    continue;
                }
                FileFacts facts = context.index().byFile(file);
                if (facts == null) {
                    continue;
                }
                Set<String> hits = new LinkedHashSet<>();
                for (String qualified : facts.imports) {
                    if (qualified.startsWith("appeng.me.")) {
                        hits.add(qualified);
                    }
                }
                if (!hits.isEmpty()) {
                    Set<String> allowed = ALLOWLIST.getOrDefault(file.getName(), Set.of());
                    Set<String> extra = new LinkedHashSet<>(hits);
                    extra.removeAll(allowed);
                    if (!extra.isEmpty()) {
                        issues.add(Issue.error(file.getName() + " 新增 appeng.me 依赖: " + extra));
                    }
                }
            }

            File handlerRoot = new File(context.srcRoot(), "centralinterface/handler");
            for (FileFacts facts : context.filesUnder(handlerRoot)) {
                for (Facts.ClassFact cls : facts.classes) {
                    for (Facts.MethodFact method : cls.methods) {
                        if ((method.name.equals("isInputMaterial") || method.name.equals("matchesLoosely"))
                                && method.isPrivate) {
                            issues.add(Issue.error(facts.rel + ":" + method.line + " 不得重复声明 "
                                    + method.name + "，使用 HandlerUtils"));
                        }
                    }
                }
            }
            return Result.of("pushPattern 顺序、appeng.me 白名单、handler 公共 helper", issues);
        }

        private static List<String> declaredOrder(Context context, List<Issue> issues) {
            File mixinFile = context.dataFile("src/main/resources/mixins.ae2enhanced.late.json");
            if (!mixinFile.isFile()) {
                issues.add(Issue.error("缺少 " + Util.rel(context.projectRoot(), mixinFile)));
                return List.of();
            }
            Object parsed;
            try {
                parsed = Json.parse(Util.readText(mixinFile));
            } catch (RuntimeException exception) {
                issues.add(Issue.error(Util.rel(context.projectRoot(), mixinFile)
                        + " JSON 无法解析: " + exception.getMessage()));
                return List.of();
            }
            List<String> declared = new ArrayList<>();
            if (parsed instanceof Map<?, ?> map && map.get("mixins") instanceof List<?> mixins) {
                for (Object item : mixins) {
                    String entry = String.valueOf(item);
                    String simple = Util.lastSegment(entry);
                    if (REQUIRED.contains(simple)) {
                        declared.add(simple);
                    }
                }
            }
            return declared;
        }
    }
}
