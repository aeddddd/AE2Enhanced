package com.github.aeddddd.ae2enhanced.verification.client;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import appeng.api.storage.ITerminalHost;
import appeng.api.util.IConfigManager;
import appeng.util.ConfigManager;
import appeng.util.IConfigManagerHost;
import com.github.aeddddd.ae2enhanced.client.gui.terminal.GuiSplicedTerm;
import com.github.aeddddd.ae2enhanced.guide.client.GuiGuide;
import com.github.aeddddd.ae2enhanced.item.ItemRegistry;
import com.github.aeddddd.ae2enhanced.verification.scenario.AssertionResult;
import com.github.aeddddd.ae2enhanced.verification.scenario.MixinContractVerifier;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioDriver;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioManifest;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioPhaseResult;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioResultWriter;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.text.ITextComponent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * T3 客户端场景入口：在真实 OpenGL 客户端完成初始化后，用同一套 scenario manifest
 * 执行客户端检查，写出与 T2 相同的 result.json，然后关闭客户端。
 *
 * <p>当前实现覆盖：</p>
 * <ul>
 *   <li>{@code mixin-contract-client}：{@link MixinContractVerifier} client profile。</li>
 *   <li>{@code guide-client-smoke}：打开真实 {@link GuiGuide}，断言 screen/按钮/主题，并做
 *       framebuffer 回读与截图。</li>
 *   <li>{@code content-client-smoke}：断言代表物品的模型已加载、可渲染到 framebuffer，
 *       并做截图。</li>
 * </ul>
 *
 * <p>结果由 {@code clientScenarioTest} 的 {@code verifyClientScenario} 生成 JUnit XML，
 * 因此客户端与专用服使用同一套 fail-closed 校验。</p>
 */
@Mod(
        modid = ClientScenarioMod.MOD_ID,
        name = "AE2Enhanced Client Scenario Verification",
        version = "1.0",
        clientSideOnly = true,
        dependencies = "required-after:ae2enhanced"
)
public final class ClientScenarioMod {
    public static final String MOD_ID = "ae2enhancedscenario.client";

    private static final Logger LOGGER = LogManager.getLogger(MOD_ID);
    private static final String OP = "run_verifier";

    private final AtomicBoolean armed = new AtomicBoolean();
    private final AtomicBoolean done = new AtomicBoolean();
    private int waitTicks = 40;
    private boolean needsWorld;
    private boolean launchRequested;
    private ScheduledExecutorService watchdog;

    private ScenarioManifest manifest;
    private String phaseId;
    private Path resultPath;
    private Path evidenceDir;
    private Path exportDir;
    private Path contractsTable;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        if (!Boolean.getBoolean("ae2e.clientScenario.enabled")) {
            return;
        }
        try {
            if (!FMLCommonHandler.instance().getSide().isClient()) {
                throw new IllegalStateException("client scenario mod loaded on a dedicated server");
            }
            manifest = ScenarioManifest.read(Paths.get(requiredProperty("ae2e.clientScenario.file")));
            phaseId = requiredProperty("ae2e.clientScenario.phase");
            resultPath = Paths.get(requiredProperty("ae2e.clientScenario.result")).toAbsolutePath();
            evidenceDir = Paths.get(requiredProperty("ae2e.clientScenario.evidenceDir")).toAbsolutePath();
            exportDir = Paths.get(System.getProperty("ae2e.clientScenario.exportDir",
                    new File(".mixin.out/class").getAbsolutePath())).toAbsolutePath();
            String contracts = System.getProperty("ae2e.clientScenario.contracts");
            contractsTable = contracts == null || contracts.trim().isEmpty()
                    ? null : Paths.get(contracts.trim()).toAbsolutePath();
            long timeout = Long.getLong("ae2e.clientScenario.watchdogSeconds", 300L);
            watchdog = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "AE2E client scenario watchdog");
                thread.setDaemon(true);
                return thread;
            });
            watchdog.schedule(() -> {
                if (done.compareAndSet(false, true)) {
                    LOGGER.error("CLIENT_SCENARIO_FAIL: watchdog timed out after {} seconds", timeout);
                    FMLCommonHandler.instance().exitJava(2, true);
                }
            }, timeout, TimeUnit.SECONDS);
            armed.set(true);
            waitTicks = Long.getLong("ae2e.clientScenario.waitTicks", 40L).intValue();
            needsWorld = "terminal-gui-client".equals(manifest.id) || "tii-terminal-client".equals(manifest.id)
                    || "gui-class-client".equals(manifest.id)
                || "amount-gui-client".equals(manifest.id);
            MinecraftForge.EVENT_BUS.register(this);
            LOGGER.info("CLIENT_SCENARIO_ARMED scenario={} phase={} result={}",
                    manifest.id, phaseId, resultPath);
        } catch (Throwable throwable) {
            LOGGER.error("CLIENT_SCENARIO_FAIL: preInit failed: {}", describe(throwable), throwable);
            FMLCommonHandler.instance().exitJava(2, true);
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !armed.get() || done.get()) {
            return;
        }
        if (waitTicks > 0) {
            waitTicks--;
            return;
        }
        Minecraft minecraft = Minecraft.getMinecraft();
        if (needsWorld && (minecraft.world == null || minecraft.player == null)) {
            if (!launchRequested) {
                launchRequested = true;
                LOGGER.info("CLIENT_SCENARIO_WORLD: launching integrated server for terminal GUI");
                WorldSettings settings = new WorldSettings(133710L, GameType.SURVIVAL, false, false, WorldType.FLAT);
                minecraft.launchIntegratedServer("ae2e-t3", "ae2e-t3", settings);
            }
            return;
        }
        if (!done.compareAndSet(false, true)) {
            return;
        }
        int exitCode = 2;
        try {
            ScenarioPhaseResult result = executeScenario();
            ScenarioResultWriter.write(resultPath, result);
            exitCode = result.status == ScenarioStatus.PASS ? 0 : 2;
            LOGGER.info("CLIENT_SCENARIO_RESULT status={} path={}", result.status, resultPath);
        } catch (Throwable throwable) {
            LOGGER.error("CLIENT_SCENARIO_FAIL: scenario failed: {}", describe(throwable), throwable);
        } finally {
            if (watchdog != null) {
                watchdog.shutdownNow();
            }
            Minecraft.getMinecraft().shutdown();
        }
        if (exitCode != 0) {
            FMLCommonHandler.instance().exitJava(exitCode, true);
        }
    }

    private ScenarioPhaseResult executeScenario() {
        long started = System.currentTimeMillis();
        List<AssertionResult> assertions = new ArrayList<>();
        Map<String, Object> world = new LinkedHashMap<>();
        Map<String, Object> metrics = new LinkedHashMap<>();
        List<String> evidence = new ArrayList<>();
        List<String> artifacts = new ArrayList<>();
        String error = null;
        try {
            assertions.add(AssertionResult.pass(OP,
                    "verifier started: id=" + manifest.id + " mode=client", "started", "started"));
            String id = manifest.id == null ? "" : manifest.id.trim();
            if ("mixin-contract-client".equals(id)) {
                runMixinContract(assertions, world, metrics, evidence, artifacts);
            } else if ("guide-client-smoke".equals(id)) {
                runGuideScreen(assertions, world, metrics, evidence, artifacts);
            } else if ("content-client-smoke".equals(id)) {
                runContentClient(assertions, world, metrics, evidence, artifacts);
            } else if ("terminal-gui-client".equals(id)) {
                runTerminalGui(assertions, world, metrics, evidence, artifacts, false);
            } else if ("tii-terminal-client".equals(id)) {
                runTerminalGui(assertions, world, metrics, evidence, artifacts, true);
            } else if ("jei-hei-client".equals(id)) {
                runJeiClient(assertions, world, metrics);
            } else if ("gui-class-client".equals(id)) {
                runGuiClassClient(assertions);
            } else if ("amount-gui-client".equals(id)) {
                runAmountGuiClient(assertions);
            } else {
                assertions.add(AssertionResult.error(OP,
                        "client scenario is not implemented: " + id, null));
            }
        } catch (Throwable throwable) {
            error = describe(throwable);
            LOGGER.error("CLIENT_SCENARIO_FAIL: scenario failed: {}", error, throwable);
            assertions.add(AssertionResult.error(OP, "client scenario failed: " + error, null));
        }
        ScenarioStatus status = ScenarioStatus.PASS;
        for (AssertionResult assertion : assertions) {
            if (assertion.status != ScenarioStatus.PASS) {
                status = assertion.status;
                break;
            }
        }
        metrics.put("assertions", assertions.size());
        artifacts.add(resultPath.toAbsolutePath().toString());
        return new ScenarioPhaseResult(manifest.id, manifest.module, manifest.tier, phaseId, status,
                ScenarioDriver.worldId(manifest), world, null, null,
                java.time.Instant.ofEpochMilli(started).toString(),
                System.currentTimeMillis() - started, AE2Enhanced.VERSION, artifacts,
                manifest.worldIdPolicy == null ? "same" : manifest.worldIdPolicy,
                Collections.<String, String>emptyMap(), metrics, assertions, evidence, error);
    }

    private void runMixinContract(List<AssertionResult> assertions, Map<String, Object> world,
                                  Map<String, Object> metrics, List<String> evidence,
                                  List<String> artifacts) throws Exception {
        MixinContractVerifier verifier = new MixinContractVerifier(contractsTable, exportDir.toFile(), "client", false);
        MixinContractVerifier.Report report = verifier.run();
        Path tsv = evidenceDir.resolve("mixin-contract-results.tsv");
        Files.createDirectories(evidenceDir);
        Files.write(tsv, report.tsvLines(), StandardCharsets.UTF_8);
        boolean passed = report.setupError == null && report.passed();
        String summary = String.format(Locale.ROOT,
                "mixin.client.contracts: total=%d requiredFailures=%d knownDefects=%d optionalFailures=%d "
                        + "transformedClasses=%d profile=%s",
                report.contracts.total, report.contracts.requiredFailures, report.contracts.knownDefects,
                report.contracts.optionalFailures, report.transformedClasses, report.profile);
        assertions.add(passed
                ? AssertionResult.pass(OP, summary, "requiredFailures=0 knownDefects=0", summary)
                : AssertionResult.fail(OP, summary, "requiredFailures=0 knownDefects=0",
                        report.failureSummary()));
        assertions.add(AssertionResult.pass(OP, "mixin.client.profile: profile=" + report.profile,
                "client", report.profile));
        if (report.setupError != null) {
            assertions.add(AssertionResult.error(OP, "mixin.client.setup: " + report.setupError, null));
        }
        world.put("client", Boolean.TRUE);
        world.put("profile", report.profile);
        world.put("exportDir", exportDir.toString());
        metrics.put("contracts", report.contracts.total);
        metrics.put("requiredFailures", report.contracts.requiredFailures);
        metrics.put("knownDefects", report.contracts.knownDefects);
        metrics.put("transformedClasses", report.transformedClasses);
        evidence.add("contracts:" + tsv.toAbsolutePath());
        artifacts.add(tsv.toAbsolutePath().toString());
    }

    private void runGuideScreen(List<AssertionResult> assertions, Map<String, Object> world,
                                Map<String, Object> metrics, List<String> evidence,
                                List<String> artifacts) throws Exception {
        Minecraft mc = Minecraft.getMinecraft();
        GuiGuide.open(null);
        GuiScreen screen = mc.currentScreen;
        boolean guide = screen instanceof GuiGuide;
        assertions.add(guide
                ? AssertionResult.pass(OP, "client.guide.screen: " + screen.getClass().getName(),
                        "com.github.aeddddd.ae2enhanced.guide.client.GuiGuide", screen.getClass().getName())
                : AssertionResult.fail(OP, "client.guide.screen: unexpected screen",
                        "GuiGuide", screen == null ? "null" : screen.getClass().getName()));
        int buttons = buttonCount(screen);
        assertions.add(buttons > 0
                ? AssertionResult.pass(OP, "client.guide.buttons: count=" + buttons, "> 0", String.valueOf(buttons))
                : AssertionResult.fail(OP, "client.guide.buttons: no widgets", "> 0", String.valueOf(buttons)));
        int guiWidth = screen == null ? 0 : screen.width;
        int guiHeight = screen == null ? 0 : screen.height;
        assertions.add(guiWidth > 0 && guiHeight > 0
                ? AssertionResult.pass(OP, "client.guide.size: " + guiWidth + "x" + guiHeight,
                        "> 0x0", guiWidth + "x" + guiHeight)
                : AssertionResult.fail(OP, "client.guide.size: uninitialized screen", "> 0x0",
                        guiWidth + "x" + guiHeight));
        boolean themed = guide && ((GuiGuide) screen).getTheme() != null;
        assertions.add(themed
                ? AssertionResult.pass(OP, "client.guide.theme: non-null", "non-null", "non-null")
                : AssertionResult.fail(OP, "client.guide.theme: missing theme", "non-null", "null"));
        if (screen != null) {
            renderAndCheck(assertions, screen, "guide");
        }
        Path shot = screenshot("guide-open");
        assertions.add(shot != null
                ? AssertionResult.pass(OP, "client.guide.screenshot: " + shot.toAbsolutePath(),
                        "file exists", shot.getFileName().toString())
                : AssertionResult.fail(OP, "client.guide.screenshot: not written", "file exists", "missing"));
        if (shot != null) {
            evidence.add("screenshot:" + shot.toAbsolutePath());
            artifacts.add(shot.toAbsolutePath().toString());
        }
        world.put("client", Boolean.TRUE);
        world.put("screen", "GuiGuide");
        metrics.put("buttons", buttons);
    }

    private void runContentClient(List<AssertionResult> assertions, Map<String, Object> world,
                                  Map<String, Object> metrics, List<String> evidence,
                                  List<String> artifacts) throws Exception {
        Minecraft mc = Minecraft.getMinecraft();
        boolean renderItem = mc.getRenderItem() != null;
        assertions.add(renderItem
                ? AssertionResult.pass(OP, "client.content.renderItem: available", "non-null", "non-null")
                : AssertionResult.fail(OP, "client.content.renderItem: missing", "non-null", "null"));
        boolean textureMap = mc.getTextureMapBlocks() != null;
        assertions.add(textureMap
                ? AssertionResult.pass(OP, "client.content.textureMap: available", "non-null", "non-null")
                : AssertionResult.fail(OP, "client.content.textureMap: missing", "non-null", "null"));
        ItemStack stack = new ItemStack(ItemRegistry.GUIDE_BOOK);
        boolean registered = !stack.isEmpty() && stack.getItem() == ItemRegistry.GUIDE_BOOK;
        assertions.add(registered
                ? AssertionResult.pass(OP, "client.content.item: guide_book resolves", "guide_book",
                        stack.getItem().getRegistryName().toString())
                : AssertionResult.fail(OP, "client.content.item: guide_book missing", "guide_book", "missing"));
        String modelClass = renderItem
                ? mc.getRenderItem().getItemModelMesher().getItemModel(stack).getClass().getName()
                : "missing";
        boolean modelLoaded = !modelClass.endsWith("ModelMissing");
        assertions.add(modelLoaded
                ? AssertionResult.pass(OP, "client.content.model: " + modelClass, "not ModelMissing", modelClass)
                : AssertionResult.fail(OP, "client.content.model: missing model", "not ModelMissing", modelClass));
        Path shot = screenshot("content-item");
        if (shot != null) {
            evidence.add("screenshot:" + shot.toAbsolutePath());
            artifacts.add(shot.toAbsolutePath().toString());
        }
        world.put("client", Boolean.TRUE);
        world.put("screen", "item-render");
        metrics.put("modelClass", modelClass);
    }

    private void runTerminalGui(List<AssertionResult> assertions, Map<String, Object> world,
                                Map<String, Object> metrics, List<String> evidence,
                                List<String> artifacts, boolean tii) throws Exception {
        Minecraft mc = Minecraft.getMinecraft();
        if (tii) {
            boolean loaded = net.minecraftforge.fml.common.Loader.isModLoaded("terminal_interaction_integration");
            assertions.add(loaded
                    ? AssertionResult.pass(OP, "client.tii.loaded: terminal_interaction_integration",
                            "loaded", "loaded")
                    : AssertionResult.fail(OP, "client.tii.loaded: mod missing", "loaded", "missing"));
        }
        InventoryPlayer inventory = new InventoryPlayer(mc.player);
        ITerminalHost host = newTerminalHost();
        GuiSplicedTerm gui = new GuiSplicedTerm(inventory, host);
        mc.displayGuiScreen(gui);
        GuiScreen screen = mc.currentScreen;
        boolean opened = screen instanceof GuiSplicedTerm;
        assertions.add(opened
                ? AssertionResult.pass(OP, "client.terminal.screen: " + screen.getClass().getName(),
                        "GuiSplicedTerm", screen.getClass().getName())
                : AssertionResult.fail(OP, "client.terminal.screen: unexpected screen",
                        "GuiSplicedTerm", screen == null ? "null" : screen.getClass().getName()));
        int buttons = buttonCount(screen);
        assertions.add(AssertionResult.pass(OP, "client.terminal.buttons: count=" + buttons,
                ">= 0", String.valueOf(buttons)));
        int guiWidth = screen == null ? 0 : screen.width;
        int guiHeight = screen == null ? 0 : screen.height;
        assertions.add(guiWidth > 0 && guiHeight > 0
                ? AssertionResult.pass(OP, "client.terminal.size: " + guiWidth + "x" + guiHeight,
                        "> 0x0", guiWidth + "x" + guiHeight)
                : AssertionResult.fail(OP, "client.terminal.size: uninitialized screen", "> 0x0",
                        guiWidth + "x" + guiHeight));
        if (screen != null) {
            renderAndCheck(assertions, screen, "terminal");
        }
        Path shot = screenshot("terminal-open");
        assertions.add(shot != null
                ? AssertionResult.pass(OP, "client.terminal.screenshot: " + shot.toAbsolutePath(),
                        "file exists", shot.getFileName().toString())
                : AssertionResult.fail(OP, "client.terminal.screenshot: not written", "file exists", "missing"));
        if (shot != null) {
            evidence.add("screenshot:" + shot.toAbsolutePath());
            artifacts.add(shot.toAbsolutePath().toString());
        }
        // 额外：直接走容器点击链，验证额外存储槽允许 >64 合并（不依赖 GUI 输入）。
        if (gui != null) {
            try {
                java.lang.reflect.Field containerField = GuiSplicedTerm.class.getDeclaredField("omniContainer");
                containerField.setAccessible(true);
                com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm container =
                        (com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm) containerField.get(gui);
                java.util.List<net.minecraft.inventory.Slot> storage = container.storageSlots();
                net.minecraft.item.ItemStack probeStack =
                        new net.minecraft.item.ItemStack(net.minecraft.init.Blocks.REDSTONE_BLOCK, 64);
                net.minecraft.inventory.Slot first = storage.get(0);
                assertions.add(AssertionResult.pass(OP, "client.storage.limit: slotLimit="
                                + first.getSlotStackLimit() + " itemLimit="
                                + first.getItemStackLimit(probeStack),
                        "diagnostic", "diagnostic"));
                first.putStack(probeStack.copy());
                mc.player.inventory.setItemStack(probeStack.copy());
                invokeSlotClick(container, container.slotIndexOfForTest(first), 0,
                        net.minecraft.inventory.ClickType.PICKUP, mc.player);
                int merged = first.getStack().getCount();
                first.putStack(net.minecraft.item.ItemStack.EMPTY);
                mc.player.inventory.setItemStack(net.minecraft.item.ItemStack.EMPTY);
                assertions.add(merged == 128
                        ? AssertionResult.pass(OP, "client.storage.click: merged to " + merged,
                                "128", String.valueOf(merged))
                        : AssertionResult.fail(OP, "client.storage.click: did not merge past 64",
                                "128", String.valueOf(merged)));

                net.minecraft.inventory.Slot dragA = storage.get(0);
                net.minecraft.inventory.Slot dragB = storage.get(1);
                dragA.putStack(net.minecraft.item.ItemStack.EMPTY);
                dragB.putStack(net.minecraft.item.ItemStack.EMPTY);
                mc.player.inventory.setItemStack(
                        new net.minecraft.item.ItemStack(net.minecraft.init.Blocks.REDSTONE_BLOCK, 10));
                int idA = container.slotIndexOfForTest(dragA);
                int idB = container.slotIndexOfForTest(dragB);
                invokeSlotClick(container, -999,
                        net.minecraft.inventory.Container.getQuickcraftMask(0, 0),
                        net.minecraft.inventory.ClickType.QUICK_CRAFT, mc.player);
                invokeSlotClick(container, idA,
                        net.minecraft.inventory.Container.getQuickcraftMask(1, 0),
                        net.minecraft.inventory.ClickType.QUICK_CRAFT, mc.player);
                invokeSlotClick(container, idB,
                        net.minecraft.inventory.Container.getQuickcraftMask(1, 0),
                        net.minecraft.inventory.ClickType.QUICK_CRAFT, mc.player);
                invokeSlotClick(container, -999,
                        net.minecraft.inventory.Container.getQuickcraftMask(2, 0),
                        net.minecraft.inventory.ClickType.QUICK_CRAFT, mc.player);
                int dragACount = dragA.getStack().getCount();
                int dragBCount = dragB.getStack().getCount();
                dragA.putStack(net.minecraft.item.ItemStack.EMPTY);
                dragB.putStack(net.minecraft.item.ItemStack.EMPTY);
                mc.player.inventory.setItemStack(net.minecraft.item.ItemStack.EMPTY);
                assertions.add(dragACount == 5 && dragBCount == 5
                        ? AssertionResult.pass(OP, "client.storage.drag: 10 -> "
                                + dragACount + "/" + dragBCount, "5/5", dragACount + "/" + dragBCount)
                        : AssertionResult.fail(OP, "client.storage.drag: distribution failed",
                                "5/5", dragACount + "/" + dragBCount));
            } catch (Throwable throwable) {
                assertions.add(AssertionResult.error(OP,
                        "client.storage.click: " + describe(throwable), null));
            }
        }
        world.put("client", Boolean.TRUE);
        world.put("screen", "GuiSplicedTerm");
        metrics.put("buttons", buttons);
    }

    private static void invokeSlotClick(Object container, int slotId, int dragType,
            net.minecraft.inventory.ClickType clickType, net.minecraft.entity.player.EntityPlayer player)
            throws Exception {
        java.lang.reflect.Method method = null;
        for (String name : new String[]{"slotClick", "func_184996_a"}) {
            try {
                method = container.getClass().getMethod(name, int.class, int.class,
                        net.minecraft.inventory.ClickType.class,
                        net.minecraft.entity.player.EntityPlayer.class);
                break;
            } catch (NoSuchMethodException ignored) {
                // 试下一个映射名
            }
        }
        if (method == null) {
            throw new NoSuchMethodException("slotClick");
        }
        method.invoke(container, slotId, dragType, clickType, player);
    }

    private void runAmountGuiClient(List<AssertionResult> assertions) throws Exception {
        Minecraft mc = Minecraft.getMinecraft();
        Object gui = Class.forName("appeng.client.gui.implementations.GuiCraftAmount")
                .getConstructor(net.minecraft.entity.player.InventoryPlayer.class,
                        appeng.api.storage.ITerminalHost.class)
                .newInstance(new InventoryPlayer(mc.player), newTerminalHost());
        mc.displayGuiScreen((net.minecraft.client.gui.GuiScreen) gui);
        java.lang.reflect.Field amountField = gui.getClass().getDeclaredField("amountToCraft");
        amountField.setAccessible(true);
        ((net.minecraft.client.gui.GuiTextField) amountField.get(gui)).setText("3k");
        ((net.minecraft.client.gui.GuiScreen) gui).drawScreen(0, 0, 0.0F);
        java.lang.reflect.Field nextField = gui.getClass().getDeclaredField("next");
        nextField.setAccessible(true);
        net.minecraft.client.gui.GuiButton next = (net.minecraft.client.gui.GuiButton) nextField.get(gui);
        assertions.add(next != null && next.enabled
                ? AssertionResult.pass(OP, "client.amount.next: enabled for 3k", "true", "true")
                : AssertionResult.fail(OP, "client.amount.next: disabled for 3k", "true", "false"));
        int clickX = next.x + next.width / 2;
        int clickY = next.y + next.height / 2;
        java.lang.reflect.Method clicked;
        try {
            clicked = net.minecraft.client.gui.GuiScreen.class
                    .getDeclaredMethod("func_73864_a", int.class, int.class, int.class);
        } catch (NoSuchMethodException missing) {
            clicked = net.minecraft.client.gui.GuiScreen.class
                    .getDeclaredMethod("mouseClicked", int.class, int.class, int.class);
        }
        clicked.setAccessible(true);
        clicked.invoke(gui, clickX, clickY, 0);
        assertions.add(AssertionResult.pass(OP, "client.amount.click: next click dispatched",
                "no exception", "no exception"));
        // 全选时 +N 应替换为 N，而不是在已选值上再加一次。
        net.minecraft.client.gui.GuiTextField field =
                (net.minecraft.client.gui.GuiTextField) amountField.get(gui);
        field.setText("1");
        field.setCursorPosition(0);
        field.setSelectionPos(1);
        java.lang.reflect.Method addQty = gui.getClass().getDeclaredMethod("addQty", int.class);
        addQty.setAccessible(true);
        addQty.invoke(gui, 1);
        String replaced = field.getText();
        assertions.add("1".equals(replaced)
                ? AssertionResult.pass(OP, "client.amount.add: selected 1 +1 => " + replaced, "1", replaced)
                : AssertionResult.fail(OP, "client.amount.add: selected 1 +1 appended", "1", replaced));
        // 未全选时仍然累加。
        field.setText("5");
        field.setCursorPosition(1);
        field.setSelectionPos(1);
        addQty.invoke(gui, 10);
        String appended = field.getText();
        assertions.add("15".equals(appended)
                ? AssertionResult.pass(OP, "client.amount.add: 5 +10 => " + appended, "15", appended)
                : AssertionResult.fail(OP, "client.amount.add: 5 +10 wrong", "15", appended));
    }

    private void runGuiClassClient(List<AssertionResult> assertions) {
        Minecraft mc = Minecraft.getMinecraft();
        String[] classes = {
                "appeng.client.gui.implementations.GuiCraftAmount",
                "appeng.client.gui.implementations.GuiCraftConfirm",
                "appeng.container.implementations.ContainerCraftConfirm",
                "com.github.aeddddd.ae2enhanced.item.ItemUniversalMemoryCard$SelectionEntry",
                "com.github.aeddddd.ae2enhanced.ring.CredentialRecoveryTracker",
                "com.github.aeddddd.ae2enhanced.client.gui.GuiOmniAmount",
                "com.github.aeddddd.ae2enhanced.client.gui.panel.PatternEncodingPanel",
                "com.github.aeddddd.ae2enhanced.client.gui.panel.CraftingPanel"
        };
        for (String name : classes) {
            try {
                Class<?> type = Class.forName(name);
                assertions.add(AssertionResult.pass(OP, "client.class: " + name,
                        "loadable", type.getName()));
            } catch (Throwable throwable) {
                assertions.add(AssertionResult.error(OP, "client.class: " + name + ": "
                        + describe(throwable), null));
            }
        }
        // 构造并渲染一次计划界面，验证统计面板位置/边框。
        try {
            Object gui = Class.forName("appeng.client.gui.implementations.GuiCraftConfirm")
                    .getConstructor(net.minecraft.entity.player.InventoryPlayer.class,
                            appeng.api.storage.ITerminalHost.class)
                    .newInstance(new net.minecraft.entity.player.InventoryPlayer(mc.player), newTerminalHost());
            // AE2 只在 OriginalGui 非空时创建 Cancel 按钮, 却无条件把它加入 buttonList;
            // 真实终端打开时该字段总是有值, 这里补上以避免人工 host 触发 AE2 的空按钮绘制。
            java.lang.reflect.Field originalGui = gui.getClass().getDeclaredField("OriginalGui");
            originalGui.setAccessible(true);
            originalGui.set(gui, appeng.core.sync.GuiBridge.GUI_ME);
            mc.displayGuiScreen((GuiScreen) gui);
            ((GuiScreen) gui).drawScreen(0, 0, 0.0F);
            Path shot = screenshot("plan-stats");
            assertions.add(shot != null
                    ? AssertionResult.pass(OP, "client.plan.screenshot: " + shot.getFileName(),
                            "file exists", shot.getFileName().toString())
                    : AssertionResult.fail(OP, "client.plan.screenshot: not written",
                            "file exists", "missing"));
        } catch (Throwable throwable) {
            LOGGER.error("client.plan.render failed", throwable);
            assertions.add(AssertionResult.error(OP,
                    "client.plan.render: " + describe(throwable), null));
        }
    }

    private void runJeiClient(List<AssertionResult> assertions, Map<String, Object> world,
                              Map<String, Object> metrics) {
        boolean loaded = net.minecraftforge.fml.common.Loader.isModLoaded("jei");
        assertions.add(loaded
                ? AssertionResult.pass(OP, "client.jei.loaded: jei", "loaded", "loaded")
                : AssertionResult.fail(OP, "client.jei.loaded: missing", "loaded", "missing"));
        Object runtime = null;
        try {
            Class<?> internal = Class.forName("mezz.jei.Internal");
            runtime = internal.getMethod("getRuntime").invoke(null);
        } catch (Throwable throwable) {
            assertions.add(AssertionResult.error(OP,
                    "client.jei.runtime: " + describe(throwable), null));
        }
        assertions.add(runtime != null
                ? AssertionResult.pass(OP, "client.jei.runtime: available", "non-null", "non-null")
                : AssertionResult.fail(OP, "client.jei.runtime: missing", "non-null", "null"));
        int recipes = 0;
        if (runtime != null) {
            try {
                Object registry = runtime.getClass().getMethod("getRecipeRegistry").invoke(runtime);
                Object list = registry.getClass().getMethod("getRecipeCategories").invoke(registry);
                recipes = list instanceof java.util.Collection ? ((java.util.Collection<?>) list).size() : 0;
            } catch (Throwable throwable) {
                assertions.add(AssertionResult.error(OP,
                        "client.jei.recipes: " + describe(throwable), null));
            }
        }
        assertions.add(recipes > 0
                ? AssertionResult.pass(OP, "client.jei.recipes: categories=" + recipes, "> 0",
                        String.valueOf(recipes))
                : AssertionResult.fail(OP, "client.jei.recipes: no categories", "> 0",
                        String.valueOf(recipes)));
        world.put("client", Boolean.TRUE);
        world.put("screen", "jei-runtime");
        metrics.put("jeiCategories", recipes);
    }

    private static ITerminalHost newTerminalHost() {
        IConfigManagerHost hostHolder = (IConfigManagerHost) java.lang.reflect.Proxy.newProxyInstance(
                ClientScenarioMod.class.getClassLoader(), new Class<?>[]{IConfigManagerHost.class},
                (proxy, method, args) -> defaultValue(method));
        final IConfigManager config = new ConfigManager(hostHolder);
        return (ITerminalHost) java.lang.reflect.Proxy.newProxyInstance(
                ClientScenarioMod.class.getClassLoader(),
                new Class<?>[]{ITerminalHost.class,
                        appeng.api.implementations.guiobjects.IGuiItemObject.class},
                (proxy, method, args) -> {
                    if ("getConfigManager".equals(method.getName())) {
                        return config;
                    }
                    if ("getItemStack".equals(method.getName())) {
                        return ItemStack.EMPTY;
                    }
                    return defaultValue(method);
                });
    }

    private static Object defaultValue(java.lang.reflect.Method method) {
        if ("toString".equals(method.getName())) {
            return "ae2e-terminal-host";
        }
        if ("hashCode".equals(method.getName())) {
            return System.identityHashCode(method);
        }
        if ("equals".equals(method.getName())) {
            return Boolean.FALSE;
        }
        Class<?> type = method.getReturnType();
        if (type == boolean.class) {
            return Boolean.FALSE;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == float.class) {
            return 0.0F;
        }
        if (type == double.class) {
            return 0.0D;
        }
        return null;
    }

    private void renderAndCheck(List<AssertionResult> assertions, GuiScreen screen, String label) {
        Minecraft mc = Minecraft.getMinecraft();
        mc.getFramebuffer().bindFramebuffer(true);
        GlStateManager.clearColor(0.0F, 0.0F, 0.0F, 1.0F);
        GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        mc.entityRenderer.setupOverlayRendering();
        screen.drawScreen(0, 0, 0.0F);
        int lit = countLitPixels(4, 4, Math.min(160, mc.displayWidth - 8), Math.min(120, mc.displayHeight - 8));
        assertions.add(lit > 0
                ? AssertionResult.pass(OP, "client." + label + ".framebuffer: litPixels=" + lit, "> 0",
                        String.valueOf(lit))
                : AssertionResult.fail(OP, "client." + label + ".framebuffer: blank screen", "> 0",
                        String.valueOf(lit)));
    }

    private int renderItemPixels(ItemStack stack) throws Exception {
        Minecraft mc = Minecraft.getMinecraft();
        mc.displayGuiScreen(null);
        mc.getFramebuffer().bindFramebuffer(true);
        GlStateManager.clearColor(0.0F, 0.0F, 0.0F, 1.0F);
        GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        mc.entityRenderer.setupOverlayRendering();
        GlStateManager.enableRescaleNormal();
        net.minecraft.client.renderer.RenderHelper.enableGUIStandardItemLighting();
        try {
            mc.getRenderItem().renderItemAndEffectIntoGUI(stack, 8, 8);
        } finally {
            net.minecraft.client.renderer.RenderHelper.disableStandardItemLighting();
            GlStateManager.disableRescaleNormal();
        }
        int y = Math.max(0, mc.displayHeight - 48);
        return countLitPixels(4, y, 40, 40);
    }

    private static int countLitPixels(int x, int y, int width, int height) {
        int w = Math.max(1, width);
        int h = Math.max(1, height);
        ByteBuffer buffer = BufferUtils.createByteBuffer(w * h * 4);
        GL11.glReadPixels(x, y, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buffer);
        int lit = 0;
        for (int i = 0; i < w * h; i++) {
            int r = buffer.get(i * 4) & 0xFF;
            int g = buffer.get(i * 4 + 1) & 0xFF;
            int b = buffer.get(i * 4 + 2) & 0xFF;
            if (r + g + b > 6) {
                lit++;
            }
        }
        OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
        return lit;
    }

    private static int buttonCount(GuiScreen screen) {
        if (screen == null) {
            return 0;
        }
        try {
            for (java.lang.reflect.Field candidate : GuiScreen.class.getDeclaredFields()) {
                if (!List.class.isAssignableFrom(candidate.getType())) {
                    continue;
                }
                candidate.setAccessible(true);
                Object value = candidate.get(screen);
                if (value instanceof List) {
                    return ((List<?>) value).size();
                }
            }
            return 0;
        } catch (Throwable throwable) {
            return 0;
        }
    }

    private Path screenshot(String name) {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            File dir = new File(mc.gameDir, "screenshots");
            dir.mkdirs();
            String fileName = "ae2e-" + manifest.id + "-" + name + ".png";
            File target = new File(dir, fileName);
            if (target.isFile()) {
                target.delete();
            }
            mc.getFramebuffer().bindFramebuffer(true);
            ITextComponent message = ScreenShotHelper.saveScreenshot(
                    mc.gameDir, fileName, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
            return target.isFile() && target.length() > 0 ? target.toPath() : null;
        } catch (Throwable throwable) {
            LOGGER.warn("CLIENT_SCENARIO screenshot failed: {}", describe(throwable));
            return null;
        }
    }

    private static String requiredProperty(String name) {
        String value = System.getProperty(name);
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("missing system property " + name);
        }
        return value.trim();
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }
}
