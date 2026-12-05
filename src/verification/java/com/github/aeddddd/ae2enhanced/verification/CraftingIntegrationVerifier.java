package com.github.aeddddd.ae2enhanced.verification;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.crafting.CraftingJob;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.me.helpers.PlayerSource;
import appeng.tile.crafting.TileCraftingMonitorTile;
import appeng.tile.misc.TileInterface;
import appeng.tile.storage.TileDrive;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.mixin.bridge.ISpecialCpuAccess;
import com.github.aeddddd.ae2enhanced.mixin.late.accessor.ITaskProgressAccessor;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.verification.scenario.AssertionResult;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioStatus;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioVerifier;
import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.item.crafting.ShapelessRecipes;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.IItemHandler;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

/**
 * 真实 AE2 网格/CPU 的持久化状态机。实例化后由调用方在服务端线程推进：
 * legacy {@link IntegrationMod} 与 scenario {@code run_verifier} 共用同一实现。
 * 模式、世界和工作目录均由构造参数传入，不读取系统属性。
 */
public final class CraftingIntegrationVerifier implements ScenarioVerifier {
    public static final String VERIFIER_ID = "crafting-persist";
    public static final String OP = "run_verifier";
    public static final String RECIPE_NAMESPACE = "ae2enhancedintegration";
    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedintegration");
    private static final String RECOVERY_FILE = "integration-recovery.properties";
    private static final String WRITE_RESULTS = "integration-write-results.tsv";
    private static final String VERIFY_RESULTS = "integration-verify-results.tsv";
    private static final String LINK_CANCELED_DEFECT = "restore-link-cancelled";

    public enum Mode {
        WRITE,
        VERIFY;

        public static Mode from(String raw) {
            if ("write".equalsIgnoreCase(raw)) {
                return WRITE;
            }
            if ("verify".equalsIgnoreCase(raw)) {
                return VERIFY;
            }
            throw new IllegalArgumentException("crafting verifier mode must be write|verify, got " + raw);
        }
    }

    private enum Stage {
        BUILD,
        AWAIT_GRID,
        BEGIN_DELIVERY,
        AWAIT_DELIVERY_PLAN,
        EXECUTE_DELIVERY,
        BEGIN_CANCEL,
        AWAIT_CANCEL_PLAN,
        EXECUTE_CANCEL,
        VERIFY_CANCEL,
        BEGIN_VARIANT,
        AWAIT_VARIANT_PLAN,
        EXECUTE_VARIANT,
        BEGIN_RECOVERY,
        AWAIT_RECOVERY_PLAN,
        CAPTURE_IN_FLIGHT,
        WRITE_DONE,
        VERIFY_RESTORE,
        RESUME_RECOVERY,
        DONE
    }

    private final Mode mode;
    private final WorldServer world;
    private final Path workspace;
    private final List<String> results = new ArrayList<>();
    private final List<AssertionResult> assertions = new ArrayList<>();

    private Stage stage;
    private int ticks;
    private int planSequence;
    private int currentPlan;
    private BlockPos origin;
    private TileInterface iface;
    private PlayerSource source;
    private IGrid grid;
    private ICraftingGrid crafting;
    private IMEMonitor<IAEItemStack> inventory;
    private Future<ICraftingJob> future;
    private ICraftingJob job;
    private ICraftingLink link;
    private CraftingCPUCluster cpu;
    private long stockBefore;
    private long deliveredBefore;
    private long recoveryTasks;
    private long recoveryWaiting;
    private long recoveryStone;
    private long recoveryPlanId;
    private boolean done;
    private boolean passed;
    private boolean knownDefect;
    private String knownDefectDetail;
    private String failure;

    public CraftingIntegrationVerifier(Mode mode, WorldServer world, Path workspace) {
        this.mode = mode;
        this.world = world;
        this.workspace = workspace;
    }

    /** 在 preInit 注册夹具配方；两个入口共用，重复注册按 resource name 跳过。 */
    public static void registerRecipes() {
        ResourceLocation charcoalId = new ResourceLocation(RECIPE_NAMESPACE, "verification_charcoal");
        if (!ForgeRegistries.RECIPES.containsKey(charcoalId)) {
            NonNullList<Ingredient> charcoalInputs = NonNullList.create();
            charcoalInputs.add(Ingredient.fromStacks(new ItemStack(Items.BLAZE_POWDER)));
            ForgeRegistries.RECIPES.register(new ShapelessRecipes("",
                    new ItemStack(Items.COAL, 1, 1), charcoalInputs).setRegistryName(charcoalId));
        }
        ResourceLocation diamondId = new ResourceLocation(RECIPE_NAMESPACE, "verification_diamond");
        if (!ForgeRegistries.RECIPES.containsKey(diamondId)) {
            NonNullList<Ingredient> diamondInputs = NonNullList.create();
            diamondInputs.add(Ingredient.fromStacks(
                    new ItemStack(Items.COAL, 1, 0),
                    new ItemStack(Items.COAL, 1, 1)));
            ForgeRegistries.RECIPES.register(new ShapelessRecipes("",
                    new ItemStack(Items.DIAMOND), diamondInputs).setRegistryName(diamondId));
        }
    }

    @Override
    public void start() {
        origin = world.getSpawnPoint().add(2, 2, 2);
        stage = mode == Mode.WRITE ? Stage.BUILD : Stage.VERIFY_RESTORE;
        ticks = 0;
        if (mode == Mode.VERIFY) {
            TileEntity entity = world.getTileEntity(origin.add(4, 0, 0));
            require(entity instanceof TileInterface, "restored interface tile is missing at " + origin.add(4, 0, 0));
            iface = (TileInterface) entity;
            NBTTagCompound data = iface.writeToNBT(new NBTTagCompound());
            LOGGER.info("INTEGRATION_STARTED_NBT: requesterCount={} links0={} links1={} links2={}",
                    iface.getRequestedJobs().size(), data.getTag("links-0"), data.getTag("links-1"),
                    data.getTag("links-2"));
        }
        LOGGER.info("INTEGRATION_BEGIN: mode={} world={} origin={}", modeName(),
                world.getWorldInfo().getWorldName(), origin);
    }

    @Override
    public void tick() {
        if (done) {
            return;
        }
        ticks++;
        try {
            if (ticks > 3600) {
                throw new IllegalStateException("tick budget exhausted in stage " + stage);
            }
            tickStage();
        } catch (Throwable throwable) {
            fail("stage " + stage + " failed: " + describe(throwable), throwable);
        }
    }

    @Override
    public boolean isDone() {
        return done;
    }

    @Override
    public boolean isPassed() {
        return passed;
    }

    @Override
    public boolean condition(String name) {
        if ("complete".equals(name)) {
            return done;
        }
        if ("write-complete".equals(name)) {
            return done && mode == Mode.WRITE && passed;
        }
        if ("verify-complete".equals(name)) {
            return done && mode == Mode.VERIFY && passed;
        }
        throw new IllegalArgumentException("unknown crafting verifier condition: " + name);
    }

    @Override
    public List<AssertionResult> assertions() {
        return Collections.unmodifiableList(new ArrayList<>(assertions));
    }

    public boolean isKnownDefect() {
        return knownDefect;
    }

    public String knownDefectDetail() {
        return knownDefectDetail;
    }

    public String stageName() {
        return stage == null ? "unknown" : stage.name();
    }

    public String failureReason() {
        return failure;
    }

    public void logStoppingSnapshot() {
        if (iface == null) {
            return;
        }
        try {
            NBTTagCompound data = iface.writeToNBT(new NBTTagCompound());
            LOGGER.info("INTEGRATION_STOPPING_NBT: requesterCount={} links0={} links1={} links2={}",
                    iface.getRequestedJobs().size(), data.getTag("links-0"), data.getTag("links-1"),
                    data.getTag("links-2"));
            logLinkTopology("server-stopping");
        } catch (Exception exception) {
            LOGGER.error("INTEGRATION_STOPPING_NBT: capture failed", exception);
        }
    }

    private void tickStage() throws Exception {
        switch (stage) {
            case BUILD:
                buildFixture();
                advance(Stage.AWAIT_GRID);
                break;
            case AWAIT_GRID:
                if (!gridNodeReady()) {
                    return;
                }
                bindGrid();
                pass("crafting.grid", "real energy/drive/CPU/interface grid is active", "interface node active",
                        "cpus=" + crafting.getCpus().size());
                advance(Stage.BEGIN_DELIVERY);
                break;
            case BEGIN_DELIVERY:
                stockBefore = count(item(Blocks.STONE));
                require(stockBefore == 256L, "initial network stone must be 256, got " + stockBefore);
                deliveredBefore = countDeliveredButtons();
                require(deliveredBefore == 0L, "initial network button must be zero");
                pass("crafting.initial-stock", "network stock before ordinary delivery",
                        "stone=256 button=0", "stone=" + stockBefore + " button=" + deliveredBefore);
                beginJob(1, Stage.AWAIT_DELIVERY_PLAN);
                break;
            case AWAIT_DELIVERY_PLAN:
                pollPlan(Stage.EXECUTE_DELIVERY);
                break;
            case EXECUTE_DELIVERY:
                if (ticks % 20 == 0) {
                    logCpu("delivery");
                }
                if (cpu.isBusy()) {
                    return;
                }
                long stone = count(item(Blocks.STONE));
                long button = countDeliveredButtons();
                require(stone == stockBefore - 1L && button == 1L,
                        "ordinary delivery conservation failed: stone=" + stone + ", button=" + button);
                pass("crafting.ordinary-delivery",
                        "planId=" + currentPlan + " stone=" + stone + " button=" + button,
                        "stone=255 button=1", "stone=" + stone + " button=" + button);
                record("ordinary-delivery", "PASS", "planId=" + currentPlan + " stone=" + stone + " button=" + button);
                advance(Stage.BEGIN_CANCEL);
                break;
            case BEGIN_CANCEL:
                stockBefore = count(item(Blocks.STONE));
                deliveredBefore = countDeliveredButtons();
                beginJob(32, Stage.AWAIT_CANCEL_PLAN);
                break;
            case AWAIT_CANCEL_PLAN:
                pollPlan(Stage.EXECUTE_CANCEL);
                break;
            case EXECUTE_CANCEL:
                requireBusyCpu();
                cpu.cancel();
                LOGGER.info("INTEGRATION_CANCEL: planId={} cancelled on server thread", currentPlan);
                advance(Stage.VERIFY_CANCEL);
                break;
            case VERIFY_CANCEL:
                if (ticks % 20 != 0) {
                    return;
                }
                require(!cpu.isBusy(), "cancelled CPU remains busy");
                require(countDeliveredButtons() == deliveredBefore, "cancelled plan delivered buttons");
                require(count(item(Blocks.STONE)) == stockBefore,
                        "cancelled plan did not restore stone inventory");
                pass("crafting.cancel", "planId=" + currentPlan + " cancelled inventory restored",
                        "stone=" + stockBefore + " button=" + deliveredBefore,
                        "stone=" + count(item(Blocks.STONE)) + " button=" + countDeliveredButtons());
                record("cancel", "PASS", "planId=" + currentPlan + " inventory restored");
                advance(Stage.BEGIN_VARIANT);
                break;
            case BEGIN_VARIANT:
                IAEItemStack diamond = netItems().createStack(new ItemStack(Items.DIAMOND));
                stockBefore = count(diamond);
                deliveredBefore = countDelivered(diamond);
                require(stockBefore == 0L && deliveredBefore == 0L,
                        "variant fixture requires zero initial diamonds");
                IAEItemStack variantOutput = diamond.copy();
                variantOutput.setStackSize(1L);
                beginJob(variantOutput, Stage.AWAIT_VARIANT_PLAN);
                break;
            case AWAIT_VARIANT_PLAN:
                pollPlan(Stage.EXECUTE_VARIANT);
                break;
            case EXECUTE_VARIANT:
                if (ticks % 20 == 0) {
                    logCpu("variant-subcraft");
                }
                if (cpu.isBusy()) {
                    return;
                }
                IAEItemStack deliveredDiamond = netItems().createStack(new ItemStack(Items.DIAMOND));
                long variantStock = count(deliveredDiamond);
                long variantDelivered = countDelivered(deliveredDiamond);
                long encodedCoal = count(netItems().createStack(new ItemStack(Items.COAL)));
                require(variantDelivered == 1L && encodedCoal == 0L,
                        "variant subcraft delivery failed: stock=" + variantStock + ", delivered="
                                + variantDelivered + ", encodedCoal=" + encodedCoal);
                pass("crafting.variant-subcraft", "planId=" + currentPlan + " diamonds=" + variantDelivered
                                + " encodedCoal=" + encodedCoal,
                        "delivered=1 encodedCoal=0", "delivered=" + variantDelivered + " encodedCoal=" + encodedCoal);
                record("lp-variant-subcraft-delivery", "PASS", "planId=" + currentPlan
                        + " diamonds=" + variantDelivered + " encodedCoal=" + encodedCoal);
                advance(Stage.BEGIN_RECOVERY);
                break;
            case BEGIN_RECOVERY:
                stockBefore = count(item(Blocks.STONE));
                deliveredBefore = countDeliveredButtons();
                beginJob(64, Stage.AWAIT_RECOVERY_PLAN);
                break;
            case AWAIT_RECOVERY_PLAN:
                pollPlan(Stage.CAPTURE_IN_FLIGHT);
                break;
            case CAPTURE_IN_FLIGHT:
                requireBusyCpu();
                long tasks = taskCount(cpu);
                long waiting = stackCount(((ISpecialCpuAccess) (Object) cpu).ae2e$waitingFor());
                logCpu("capture");
                if (tasks <= 0L || waiting <= 0L) {
                    return;
                }
                logLinkTopology("before-save");
                recoveryTasks = tasks;
                recoveryWaiting = waiting;
                recoveryStone = count(item(Blocks.STONE));
                recoveryPlanId = currentPlan;
                writeRecoveryState();
                require(recoveryPlanId == 4L, "recovery planId must be 4, got " + recoveryPlanId);
                pass("crafting.in-flight", "planId=" + recoveryPlanId + " tasks=" + tasks
                                + " waitingFor=" + waiting + " stone=" + recoveryStone,
                        "tasks>0 waitingFor>0 stone=255",
                        "tasks=" + tasks + " waitingFor=" + waiting + " stone=" + recoveryStone);
                pass("crafting.recovery-state", "in-flight recovery state persisted",
                        RECOVERY_FILE + " planId=4 tasks=" + tasks + " waitingFor=" + waiting,
                        RECOVERY_FILE + " written at " + workspace.resolve(RECOVERY_FILE));
                assertLinkState("crafting.link-in-flight", "before-save", true);
                pass("crafting.known-defect", "no known defect during write",
                        "knownDefect=none", "knownDefect=none");
                record("integrationWrite", "PASS", "planId=" + currentPlan + " tasks=" + tasks
                        + " waitingFor=" + waiting);
                finish(Stage.WRITE_DONE);
                break;
            case WRITE_DONE:
                break;
            case VERIFY_RESTORE:
                if (!gridNodeReady()) {
                    return;
                }
                bindGrid();
                readRecoveryState();
                require(recoveryPlanId == 4L, "restored recovery planId must be 4, got " + recoveryPlanId);
                pass("crafting.recovery-read", "restored recovery state",
                        "planId=4 tasks>0 waitingFor>0",
                        "planId=" + recoveryPlanId + " tasks=" + recoveryTasks + " waitingFor=" + recoveryWaiting);
                requireBusyCpu();
                require(((ISpecialCpuAccess) (Object) cpu).ae2e$context() != null,
                        "restored CPU has no explicit execution context");
                long restoredTasks = taskCount(cpu);
                long restoredWaiting = stackCount(((ISpecialCpuAccess) (Object) cpu).ae2e$waitingFor());
                boolean expectedOutputDelivered = countDeliveredButtons() > deliveredBefore;
                require(restoredTasks > 0L && restoredTasks <= recoveryTasks
                                && (restoredWaiting == recoveryWaiting || expectedOutputDelivered),
                        "in-flight state was not restored with resumable progress: captured tasks/waiting="
                                + recoveryTasks + '/' + recoveryWaiting + ", restored " + restoredTasks + '/' + restoredWaiting
                                + ", expectedOutputDelivered=" + expectedOutputDelivered);
                pass("crafting.cpu-restored", "restored in-flight CPU progress",
                        "tasks>0 tasks<=captured waitingFor=restored-or-output-delivered",
                        "captured=" + recoveryTasks + '/' + recoveryWaiting
                                + " restored=" + restoredTasks + '/' + restoredWaiting
                                + " outputDelivered=" + expectedOutputDelivered);
                require(count(item(Blocks.STONE)) == recoveryStone,
                        "network stone changed across restart before resume");
                pass("crafting.stone-before-resume", "network stone preserved across restart",
                        "stone=" + recoveryStone, "stone=" + count(item(Blocks.STONE)));
                logCpu("restored");
                logLinkTopology("after-reload");
                assertLinkState("crafting.link-restored", "after-reload", true);
                record("integrationVerify-reload", "PASS", "planId=" + currentPlan + " tasks=" + restoredTasks
                        + " waitingFor=" + restoredWaiting);
                advance(Stage.RESUME_RECOVERY);
                break;
            case RESUME_RECOVERY:
                CraftingCPUCluster currentCluster = (CraftingCPUCluster) crafting.getCpus().iterator().next();
                if (currentCluster != cpu) {
                    LOGGER.info("INTEGRATION_CPU_REFORMED: previous={} current={}", System.identityHashCode(cpu),
                            System.identityHashCode(currentCluster));
                    cpu = currentCluster;
                }
                if (ticks % 20 == 0) {
                    logCpu("resume");
                }
                if (cpu.isBusy()) {
                    return;
                }
                logCpu("resume-finished");
                logLinkTopology("after-resume");
                pass("crafting.resume", "resumed job reached idle CPU", "cpu idle", "cpu idle");
                long resumeButton = countDeliveredButtons();
                long resumeStone = count(item(Blocks.STONE));
                if (resumeButton < deliveredBefore + 64L && taskCount(cpu) == 0L && resumeStone > recoveryStone) {
                    String detail = "planId=" + currentPlan + " restored CraftingLink was cancelled; "
                            + "unprocessed stone refunded=" + (resumeStone - recoveryStone)
                            + ", deliveredBeforeCompletion=" + resumeButton;
                    knownDefect(detail);
                    return;
                }
                pass("crafting.known-defect", "no known defect after resume",
                        "knownDefect=none", "knownDefect=none");
                require(resumeButton == deliveredBefore + 64L,
                        "resumed job button delivery mismatch: " + resumeButton);
                require(resumeStone == stockBefore - 64L,
                        "resumed job stone conservation mismatch: " + resumeStone);
                pass("crafting.delivered", "planId=" + currentPlan + " resumed delivery",
                        "button=" + (deliveredBefore + 64L), "button=" + resumeButton);
                pass("crafting.stone-after-resume", "resumed job stone conservation",
                        "stone=" + (stockBefore - 64L), "stone=" + resumeStone);
                assertLinkState("crafting.link-after-resume", "after-resume", false);
                record("integrationVerify-resume", "PASS", "planId=" + currentPlan
                        + " button=" + resumeButton + " stone=" + resumeStone);
                finish(Stage.DONE);
                break;
            case DONE:
                break;
            default:
                throw new IllegalStateException("unknown stage " + stage);
        }
    }

    private void buildFixture() {
        place("creative_energy_cell", origin);
        place("drive", origin.add(1, 0, 0));
        place("crafting_storage_1k", origin.add(2, 0, 0));
        place("crafting_monitor", origin.add(3, 0, 0));
        place("interface", origin.add(4, 0, 0));
        place("molecular_assembler", origin.add(4, 0, 1));
        TileEntity driveEntity = world.getTileEntity(origin.add(1, 0, 0));
        require(driveEntity instanceof TileDrive, "drive tile missing");
        TileEntity interfaceEntity = world.getTileEntity(origin.add(4, 0, 0));
        require(interfaceEntity instanceof TileInterface, "interface tile missing");
        require(world.getTileEntity(origin.add(3, 0, 0)) instanceof TileCraftingMonitorTile,
                "CPU monitor tile missing");
        iface = (TileInterface) interfaceEntity;
        TileDrive drive = (TileDrive) driveEntity;
        ItemStack cell = AEApi.instance().definitions().items().cell1k().maybeStack(1).orElseThrow(
                () -> new IllegalStateException("1k cell unavailable"));
        drive.getInternalInventory().insertItem(0, cell, false);
        iface.getInventoryByName("patterns").insertItem(0, createPattern(), false);
        iface.getInventoryByName("patterns").insertItem(1, createPattern(
                new ItemStack(Items.BLAZE_POWDER),
                new ItemStack(Items.COAL, 1, 1)), false);
        iface.getInventoryByName("patterns").insertItem(2, createPattern(
                new ItemStack[] { new ItemStack(Items.COAL) },
                new ItemStack(Items.DIAMOND), true), false);
        EntityPlayer player = FakePlayerFactory.getMinecraft(world);
        source = new PlayerSource(player, iface);
        pass("crafting.fixture", "real AE2 grid constructed",
                "blocks=6 cell=1 patterns=3",
                "origin=" + origin + " blocks=creative_energy_cell,drive,crafting_storage_1k,"
                        + "crafting_monitor,interface,molecular_assembler cell=cell1k patterns=3");
        LOGGER.info("INTEGRATION_FIXTURE: real energy/drive/cell/CPU/interface/assembler constructed at {}", origin);
    }

    private void place(String definition, BlockPos pos) {
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("appliedenergistics2", definition));
        require(block != null, "AE2 block not registered: " + definition);
        require(world.setBlockState(pos, block.getDefaultState(), 3), "failed to place " + definition + " at " + pos);
    }

    private boolean gridNodeReady() {
        TileEntity entity = world.getTileEntity(origin.add(4, 0, 0));
        if (!(entity instanceof TileInterface)) {
            return false;
        }
        TileInterface candidate = (TileInterface) entity;
        boolean ready = candidate.getActionableNode() != null && candidate.getActionableNode().isActive();
        if (!ready && ticks % 100 == 0) {
            LOGGER.info("INTEGRATION_WAIT_GRID: mode={} stage={} interface node is not active", modeName(), stage);
        }
        return ready;
    }

    private void bindGrid() {
        require(iface != null || mode == Mode.VERIFY, "interface unavailable");
        if (iface == null) {
            iface = (TileInterface) world.getTileEntity(origin.add(4, 0, 0));
            EntityPlayer player = FakePlayerFactory.getMinecraft(world);
            source = new PlayerSource(player, iface);
        }
        require(iface.getActionableNode() != null && iface.getActionableNode().isActive(),
                "interface grid node inactive");
        grid = iface.getActionableNode().getGrid();
        crafting = grid.getCache(ICraftingGrid.class);
        IStorageGrid storage = grid.getCache(IStorageGrid.class);
        inventory = storage.getInventory(netItems());
        require(!crafting.getCpus().isEmpty(), "no production crafting CPU formed");
        cpu = (CraftingCPUCluster) crafting.getCpus().iterator().next();
        require(cpu.isActive(), "production CPU is not active");
        if (mode == Mode.WRITE && stage == Stage.AWAIT_GRID) {
            long inserted = inject(item(Blocks.STONE), 256L);
            require(inserted == 0L, "failed to insert initial stone stock");
            inserted = inject(netItems().createStack(new ItemStack(Items.BLAZE_POWDER)), 1L);
            require(inserted == 0L, "failed to insert alternative charcoal ingredient");
            LOGGER.info("INTEGRATION_GRID: cpus={} storage={} ready", crafting.getCpus().size(),
                    inventory.getClass().getName());
        }
    }

    private void beginJob(long amount, Stage next) {
        IAEItemStack output = item(Blocks.STONE_BUTTON);
        output.setStackSize(amount);
        beginJob(output, next);
    }

    private void beginJob(IAEItemStack output, Stage next) {
        currentPlan = ++planSequence;
        future = crafting.beginCraftingJob(world, grid, source, output, null);
        job = null;
        link = null;
        stage = next;
        LOGGER.info("INTEGRATION_PLAN: planId={} beginCraftingJob amount={} stage={}", currentPlan,
                output.getStackSize(), stage);
    }

    private boolean pollPlan(Stage completedStage) {
        if (!future.isDone()) {
            return false;
        }
        try {
            job = future.get();
            if (job == null || job.isSimulation()) {
                IItemList<IAEItemStack> plan = netItems().createList();
                if (job instanceof CraftingJob) {
                    ((CraftingJob) job).populatePlan(plan);
                }
                LOGGER.error("INTEGRATION_PLAN_MISSING: planId={} class={}", currentPlan,
                        job == null ? "null" : job.getClass().getName());
                if (job instanceof ImCraftingJob) {
                    try {
                        LOGGER.error("INTEGRATION_PLAN_LP_STATE: reason={} unresolved={}",
                                readField(job, "unresolvedReason"), readField(job, "unresolvedUnits"));
                        if (((ImCraftingJob) job).resolvedPlan() != null) {
                            LOGGER.error("INTEGRATION_PLAN_LP_PROJECTION: available={} initial={} emissions={} missing={}",
                                    ((ImCraftingJob) job).resolvedPlan().longProjectionAvailable(),
                                    ((ImCraftingJob) job).resolvedPlan().initialExtractionsHuge(),
                                    ((ImCraftingJob) job).resolvedPlan().emissionObligationsHuge(),
                                    ((ImCraftingJob) job).resolvedPlan().missingHuge());
                            for (com.github.aeddddd.ae2enhanced.specialcrafting.ResolvedPlan.ExecutionRecord execution
                                    : ((ImCraftingJob) job).resolvedPlan().executions()) {
                                LOGGER.error("INTEGRATION_PLAN_LP_EXECUTION: count={} outputs={} inputs={}",
                                        execution.count(), execution.pattern().getCondensedOutputs(),
                                        execution.variantInputs());
                            }
                        }
                    } catch (ReflectiveOperationException exception) {
                        throw new IllegalStateException("failed to inspect LP fallback state", exception);
                    }
                }
                for (IAEItemStack entry : plan) {
                    LOGGER.error("INTEGRATION_PLAN_MISSING_ENTRY: stack={} size={} requestable={}", entry,
                            entry.getStackSize(), entry.getCountRequestable());
                }
            }
            require(job != null && !job.isSimulation(), "plan is simulation or missing");
            link = crafting.submitJob(job, iface, null, false, source);
            require(link != null, "submitJob returned null");
            trackRequesterLink();
            requireBusyCpu();
            LOGGER.info("INTEGRATION_SUBMIT: planId={} job={} output={} bytes={}", currentPlan,
                    System.identityHashCode(job), job.getOutput(), job.getByteTotal());
            logCpu("submitted");
            stage = completedStage;
            return completedStage != Stage.EXECUTE_DELIVERY;
        } catch (ExecutionException exception) {
            throw new IllegalStateException("planning Future failed: " + describe(exception.getCause()), exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("planning Future interrupted", exception);
        }
    }

    private void trackRequesterLink() {
        try {
            java.lang.reflect.Field trackerField = iface.getInterfaceDuality().getClass()
                    .getDeclaredField("craftingTracker");
            trackerField.setAccessible(true);
            Object tracker = trackerField.get(iface.getInterfaceDuality());
            java.lang.reflect.Method setLink = tracker.getClass().getDeclaredMethod("setLink", int.class,
                    ICraftingLink.class);
            setLink.setAccessible(true);
            setLink.invoke(tracker, currentPlan - 1, link);
            iface.markDirty();
            LOGGER.info("INTEGRATION_TRACKER: planId={} requester link registered for NBT persistence", currentPlan);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("failed to register requester link in MultiCraftingTracker", exception);
        }
    }

    private void requireBusyCpu() {
        require(cpu != null && cpu.isBusy(), "production CPU is not busy");
    }

    private long inject(IAEItemStack template, long amount) {
        IAEItemStack stack = template.copy();
        stack.setStackSize(amount);
        IAEItemStack leftover = inventory.injectItems(stack, Actionable.MODULATE, source);
        return leftover == null ? 0L : leftover.getStackSize();
    }

    private long count(IAEItemStack template) {
        IItemList<IAEItemStack> list = inventory.getStorageList();
        IAEItemStack found = list.findPrecise(template);
        return found == null ? 0L : found.getStackSize();
    }

    private long countDeliveredButtons() {
        return countDelivered(item(Blocks.STONE_BUTTON));
    }

    private long countDelivered(IAEItemStack delivered) {
        long total = count(delivered);
        ItemStack definition = delivered.createItemStack();
        if (iface != null) {
            IItemHandler storage = (IItemHandler) iface.getInventoryByName("storage");
            for (int slot = 0; slot < storage.getSlots(); slot++) {
                ItemStack stack = storage.getStackInSlot(slot);
                if (stack.isItemEqual(definition)) {
                    total += stack.getCount();
                }
            }
        }
        return total;
    }

    private static IAEItemStack item(Block block) {
        return AEItemStack.fromItemStack(new ItemStack(block));
    }

    private static IItemStorageChannel netItems() {
        return AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
    }

    private static long taskCount(CraftingCPUCluster cluster) {
        long count = 0L;
        for (Object progress : ((ISpecialCpuAccess) (Object) cluster).ae2e$tasks().values()) {
            count += ((ITaskProgressAccessor) progress).ae2e$getValue();
        }
        return count;
    }

    private static long stackCount(IItemList<IAEItemStack> list) {
        long count = 0L;
        if (list != null) {
            for (IAEItemStack stack : list) {
                count += stack.getStackSize();
            }
        }
        return count;
    }

    private void logCpu(String label) {
        LOGGER.info("INTEGRATION_CPU: {} planId={} busy={} tasks={} waitingFor={} remaining={} "
                        + "networkStone={} networkButton={}",
                label, currentPlan, cpu.isBusy(), taskCount(cpu),
                stackCount(((ISpecialCpuAccess) (Object) cpu).ae2e$waitingFor()), cpu.getRemainingItemCount(),
                count(item(Blocks.STONE)), countDeliveredButtons());
    }

    private void logLinkTopology(String label) throws Exception {
        ICraftingLink cpuLink = ((ISpecialCpuAccess) (Object) cpu).ae2e$myLastLink();
        if (cpuLink != null) {
            NBTTagCompound data = new NBTTagCompound();
            cpuLink.writeToNBT(data);
            LOGGER.info("INTEGRATION_LINK: {} cpuLink canceled={} done={} standalone={} nbt={}",
                    label, cpuLink.isCanceled(), cpuLink.isDone(), cpuLink.isStandalone(), data);
        }
        for (ICraftingLink requested : iface.getRequestedJobs()) {
            NBTTagCompound data = new NBTTagCompound();
            requested.writeToNBT(data);
            LOGGER.info("INTEGRATION_LINK: {} requesterLink canceled={} done={} standalone={} nbt={}",
                    label, requested.isCanceled(), requested.isDone(), requested.isStandalone(), data);
        }
        NBTTagCompound duality = iface.writeToNBT(new NBTTagCompound());
        LOGGER.info("INTEGRATION_LINK_NBT: {} requesterCount={} links0={} links1={}", label,
                iface.getRequestedJobs().size(), duality.getTag("links-0"), duality.getTag("links-1"));
        java.lang.reflect.Field linksField = crafting.getClass().getDeclaredField("craftingLinks");
        linksField.setAccessible(true);
        java.util.Map<?, ?> links = (java.util.Map<?, ?>) linksField.get(crafting);
        for (java.util.Map.Entry<?, ?> entry : links.entrySet()) {
            Object nexus = entry.getValue();
            LOGGER.info("INTEGRATION_NEXUS: {} id={} req={} cpu={} tickOfDeath={} canceled={} done={}",
                    label, entry.getKey(), readField(nexus, "req"), readField(nexus, "cpu"),
                    readField(nexus, "tickOfDeath"), readField(nexus, "canceled"), readField(nexus, "done"));
        }
    }

    private void assertLinkState(String id, String label, boolean requireCpuLink) {
        ICraftingLink cpuLink = cpu == null ? null : ((ISpecialCpuAccess) (Object) cpu).ae2e$myLastLink();
        boolean cpuPresent = cpuLink != null;
        boolean cpuCanceled = cpuLink != null && cpuLink.isCanceled();
        boolean cpuDone = cpuLink != null && cpuLink.isDone();
        int requesterCount = 0;
        boolean requesterCanceled = false;
        if (iface != null) {
            for (ICraftingLink requested : iface.getRequestedJobs()) {
                requesterCount++;
                requesterCanceled |= requested.isCanceled();
            }
        }
        String actual = "cpu=" + (cpuPresent
                ? "canceled=" + cpuCanceled + ",done=" + cpuDone
                : "absent") + ";requesterCount=" + requesterCount
                + ",requesterCanceled=" + requesterCanceled;
        boolean ok;
        String expected;
        if (requireCpuLink) {
            expected = "cpuPresent=true,canceled=false,requesterCount>=1,requesterCanceled=false";
            ok = cpuPresent && !cpuCanceled && requesterCount >= 1 && !requesterCanceled;
        } else {
            expected = "canceled=false,requesterCanceled=false";
            ok = !cpuCanceled && !requesterCanceled;
        }
        if (ok) {
            pass(id, "link state " + label, expected, actual);
        } else {
            failAssert(id, "link state " + label, expected, actual);
        }
    }

    private ItemStack createPattern() {
        return createPattern(new ItemStack(Blocks.STONE), new ItemStack(Blocks.STONE_BUTTON));
    }

    private ItemStack createPattern(ItemStack input, ItemStack output) {
        return createPattern(new ItemStack[] { input }, output, false);
    }

    private ItemStack createPattern(ItemStack[] input, ItemStack output, boolean substitute) {
        ItemStack pattern = AEApi.instance().definitions().items().encodedPattern().maybeStack(1).orElseThrow(
                () -> new IllegalStateException("encoded pattern unavailable"));
        NBTTagCompound data = new NBTTagCompound();
        NBTTagList inputs = new NBTTagList();
        for (ItemStack stack : input) {
            inputs.appendTag(stack.writeToNBT(new NBTTagCompound()));
        }
        NBTTagList outputs = new NBTTagList();
        outputs.appendTag(output.writeToNBT(new NBTTagCompound()));
        data.setTag("in", inputs);
        data.setTag("out", outputs);
        data.setBoolean("crafting", true);
        data.setBoolean("substitute", substitute);
        pattern.setTagCompound(data);
        return pattern;
    }

    private void writeRecoveryState() throws IOException {
        Properties properties = new Properties();
        properties.setProperty("planId", Integer.toString(currentPlan));
        properties.setProperty("tasks", Long.toString(recoveryTasks));
        properties.setProperty("waitingFor", Long.toString(recoveryWaiting));
        properties.setProperty("networkStone", Long.toString(recoveryStone));
        properties.setProperty("stockBefore", Long.toString(stockBefore));
        properties.setProperty("deliveredBefore", Long.toString(deliveredBefore));
        Files.createDirectories(workspace);
        try (FileOutputStream output = new FileOutputStream(recoveryFile().toFile())) {
            properties.store(output, "AE2Enhanced integration recovery fixture");
        }
        writeResults();
    }

    private void readRecoveryState() throws IOException {
        Properties properties = new Properties();
        try (FileInputStream input = new FileInputStream(recoveryFile().toFile())) {
            properties.load(input);
        }
        recoveryPlanId = Long.parseLong(properties.getProperty("planId"));
        currentPlan = Integer.parseInt(properties.getProperty("planId"));
        recoveryTasks = Long.parseLong(properties.getProperty("tasks"));
        recoveryWaiting = Long.parseLong(properties.getProperty("waitingFor"));
        recoveryStone = Long.parseLong(properties.getProperty("networkStone"));
        stockBefore = Long.parseLong(properties.getProperty("stockBefore"));
        deliveredBefore = Long.parseLong(properties.getProperty("deliveredBefore"));
    }

    private Path recoveryFile() {
        return workspace.resolve(RECOVERY_FILE);
    }

    private void record(String scenario, String status, String detail) throws IOException {
        String row = scenario + '\t' + status + '\t' + clean(detail);
        results.add(row);
        LOGGER.info("INTEGRATION_RESULT: {}", row);
        writeResults();
    }

    private void writeResults() throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("scenario\tstatus\tdetail");
        lines.addAll(results);
        Files.createDirectories(workspace);
        Files.write(workspace.resolve(mode == Mode.WRITE ? WRITE_RESULTS : VERIFY_RESULTS), lines,
                StandardCharsets.UTF_8);
    }

    private void pass(String id, String detail, String expected, String actual) {
        assertions.add(AssertionResult.pass(OP, id + ": " + detail, expected, actual));
    }

    private void failAssert(String id, String detail, String expected, String actual) {
        assertions.add(AssertionResult.fail(OP, id + ": " + detail, expected, actual));
    }

    private boolean hasFailure() {
        for (AssertionResult assertion : assertions) {
            if (assertion.status != ScenarioStatus.PASS) {
                return true;
            }
        }
        return false;
    }

    private void finish(Stage terminal) {
        passed = !hasFailure();
        done = true;
        stage = terminal;
        LOGGER.info("INTEGRATION_DONE: mode={} passed={} assertions={}", modeName(), passed, assertions.size());
    }

    private void knownDefect(String detail) throws IOException {
        knownDefect = true;
        knownDefectDetail = detail;
        failAssert("crafting.known-defect", LINK_CANCELED_DEFECT + ": " + detail,
                "knownDefect=none", "knownDefect=" + LINK_CANCELED_DEFECT);
        record(LINK_CANCELED_DEFECT, "KNOWN_DEFECT", detail);
        LOGGER.error("INTEGRATION_KNOWN_DEFECT: {} {}", LINK_CANCELED_DEFECT, detail);
        passed = false;
        done = true;
        stage = Stage.DONE;
    }

    private void fail(String reason, Throwable throwable) {
        LOGGER.error("INTEGRATION_FAIL: " + reason, throwable);
        failure = reason;
        failAssert("crafting.failure", reason, "stage completes without exception",
                throwable == null ? "unknown" : describe(throwable));
        try {
            record("failure", "FAIL", reason);
        } catch (IOException ignored) {
            LOGGER.error("INTEGRATION_FAIL: could not record failure row", ignored);
        }
        passed = false;
        done = true;
        stage = Stage.DONE;
    }

    private void advance(Stage next) {
        stage = next;
        ticks = 0;
    }

    private String modeName() {
        return mode == Mode.WRITE ? "write" : "verify";
    }

    private static Object readField(Object instance, String name) throws ReflectiveOperationException {
        java.lang.reflect.Field field = instance.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(instance);
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }

    private static String clean(String value) {
        return value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }
}
