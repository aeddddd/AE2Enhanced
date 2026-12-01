package ae2e.staticreview.rules;

import ae2e.staticreview.Context;
import ae2e.staticreview.Facts;
import ae2e.staticreview.FileFacts;
import ae2e.staticreview.Issue;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** R32 终端 chrome / R33 虚拟 handler 绑定 / R34 中枢架构契约。 */
public final class ArchitectureRules {

    private ArchitectureRules() {
    }

    public static List<Rule> rules() {
        return List.of(new TerminalChrome(), new VirtualHandlerBinding(), new CentralArchitecture());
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
            List<Issue> issues = new ArrayList<>();
            String chrome = Util.readText(chromeFile);
            String widgets = Util.readText(widgetsFile);
            String host = Util.readText(hostFile);
            if (!chrome.contains("stripFixed(texture, sourceY, height, root.x(), footerTop, 195, zLevel)")) {
                issues.add(Issue.error("FixedTerminalChrome footer 必须直接贴 19.x 原生底部条带"));
            }
            for (String forbidden : List.of("fillFooterRightMargin", "drawFooterFrame", "drawFooterExtension",
                    "Math.max(195, options.mainWidth())")) {
                if (chrome.contains(forbidden)) {
                    issues.add(Issue.error("FixedTerminalChrome 不得恢复 footer 扩列逻辑: " + forbidden));
                }
            }
            int workspaceAt = widgets.indexOf("void layoutWorkspaceCraft");
            if (workspaceAt < 0) {
                issues.add(Issue.error("SplicedTermWidgetLayer 缺少 layoutWorkspaceCraft"));
            } else {
                String body = widgets.substring(workspaceAt, Math.min(widgets.length(), workspaceAt + 700));
                if (!body.contains("panel.x + 8 + PatternEncodingPanel.MODE_TAB_X")
                        || !body.contains("panel.y + 15 + PatternEncodingPanel.MODE_TAB_Y")) {
                    issues.add(Issue.error("workspaceCraftTab 必须复用原生 mode-tab 格"));
                }
                if (body.contains("panel.y - 16") || body.contains("panel.x + panel.width - 24")) {
                    issues.add(Issue.error("workspaceCraftTab 不得贴 LIST 末行或 footer 右缘"));
                }
            }
            if (host.contains("TerminalTooltipBridge.onRenderHoveredToolTip")) {
                issues.add(Issue.error("GuiSplicedTerm 不得再显式调用 TooltipBridge，避免与 Mixin 重复绘制"));
            }
            if (!host.contains("settingsOpen && settingsRect().contains")) {
                issues.add(Issue.error("GuiSplicedTerm 设置面板命中条件缺失"));
            }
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
            return Result.of("终端 chrome/tooltip 契约", issues);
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
                String text = Util.readText(file);
                if (!text.contains("RecipeBinding") || !text.contains("binding.getOutputs()")) {
                    issues.add(Issue.error(relative + " 必须使用 RecipeBinding/binding.getOutputs()"));
                }
                if (text.contains("scaleOutputsByCount(outputs, count)")) {
                    issues.add(Issue.error(relative + " 不得使用 pattern outputs 缩放合成产物"));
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
        private static final Pattern MIXIN_PATTERN = Pattern.compile("\"ae2\\.(MixinCraftingCPUCluster[A-Za-z]*)\"");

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
            File mixinFile = new File(context.projectRoot(), "src/main/resources/mixins.ae2enhanced.late.json");
            Matcher matcher = MIXIN_PATTERN.matcher(Util.readText(mixinFile));
            List<String> declared = new ArrayList<>();
            while (matcher.find()) {
                String name = matcher.group(1);
                if (REQUIRED.contains(name)) {
                    declared.add(name);
                }
            }
            if (!declared.equals(REQUIRED)) {
                issues.add(Issue.error("pushPattern 包装顺序必须为 " + REQUIRED + "，实际 " + declared));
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
    }
}
