package com.github.aeddddd.ae2enhanced.verification;

import appeng.api.AEApi;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.IStorageChannel;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.me.helpers.PlayerSource;
import appeng.tile.inventory.AppEngInternalInventory;
import appeng.tile.storage.TileDrive;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.crafting.smartpattern.SmartPatternData;
import com.github.aeddddd.ae2enhanced.crafting.smartpattern.SmartPatternRepository;
import com.github.aeddddd.ae2enhanced.crafting.smartpattern.SmartRecipe;
import com.github.aeddddd.ae2enhanced.item.ItemSmartPattern;
import com.github.aeddddd.ae2enhanced.verification.scenario.AssertionResult;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioStatus;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioVerifier;
import net.minecraft.block.Block;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.IItemHandler;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * MMCE 智能样板展开与真实派发的可复用状态机。
 *
 * <p>实例持有全部状态，不依赖 EventBus；旧 serverSmoke 入口由
 * {@link MMCEVerifier} / {@link MMCEDispatchVerifier} 包装并保留原 marker。
 * {@link Mode#DISPATCH} 在真实 AE2 网格上提交合成任务，只声明供应器收到
 * 展开配方并选中样板槽，不声明模块化机器已经完成加工。</p>
 */
public final class MMCEEmbeddedVerifier implements ScenarioVerifier {
    public static final String VERIFIER_ID = "mmce-expand-dispatch";
    public static final String CONDITION_PROVIDER_EXPANDED = "provider-expanded";
    public static final String CONDITION_DISPATCHED = "dispatched";
    public static final String CONDITION_REUSE_COMPLETE = "reuse-complete";
    public static final String CONDITION_COMPLETE = "complete";

    private static final Logger LOGGER = LogManager.getLogger("AE2E-MMCE-VERIFY");
    private static final String PROVIDER_CLASS = "github.kasuminova.mmce.common.tile.MEPatternProvider";
    private static final String PROVIDER_BLOCKS_CLASS = "hellfirepvp.modularmachinery.common.lib.BlocksMM";
    private static final String TARGET_BLOCK = "minecraft:furnace";
    private static final String STATE_FILE = "mmce-expand-dispatch-state.txt";
    private static final int EXPECTED_INITIAL_DETAILS = 2;
    private static final int EXPECTED_EDITED_DETAILS = 3;
    private static final int SMART_SLOT = 0;
    private static final int MAX_WAIT_TICKS = 2400;
    private static final long BONE_STOCK = 8L;
    private static final int STAGE_WAIT_GRID = 0;
    private static final int STAGE_WAIT_JOB = 1;
    private static final int STAGE_WAIT_DISPATCH = 2;
    private static final String OP = "run_verifier";

    public enum Mode {
        /** 旧 MMCEVerifier：独立 Tile 上的展开/编辑/阻挡槽检查，不接真实网格。 */
        EXPAND,
        /** 真实 AE2 网格 + 样板供应器 + 合成任务派发。 */
        DISPATCH,
        /** 同目录重启后检查供应器 NBT、样板与阻挡槽。 */
        REUSE;

        public static Mode from(String raw) {
            if (raw == null || raw.trim().isEmpty()
                    || "new".equalsIgnoreCase(raw) || "dispatch".equalsIgnoreCase(raw)) {
                return DISPATCH;
            }
            if ("expand".equalsIgnoreCase(raw)) {
                return EXPAND;
            }
            if ("reuse".equalsIgnoreCase(raw) || "restart".equalsIgnoreCase(raw)) {
                return REUSE;
            }
            throw new IllegalArgumentException("mmce verifier mode must be new|dispatch|expand|reuse, got " + raw);
        }
    }

    private final Mode mode;
    private final WorldServer world;
    private final Path workspace;
    private final List<AssertionResult> assertions = new ArrayList<>();

    private Object provider;
    private Class<?> providerClass;
    private BlockPos providerPos;
    private UUID patternId;
    private String providerVersion = "unknown";
    private int detailsInitial = -1;
    private int detailsAfterEdit = -1;
    private int blockingSlot = -1;
    private boolean boneAccepted;
    private boolean linkCanceled;
    private long stockInjected = -1L;
    private long stockAfter = -1L;

    private IGrid grid;
    private ICraftingGrid crafting;
    private IMEMonitor<IAEItemStack> inventory;
    private ICraftingJob job;
    private ICraftingLink link;
    private java.util.concurrent.Future<ICraftingJob> future;
    private PlayerSource source;
    private int stage = STAGE_WAIT_GRID;
    private int ticks;

    private boolean started;
    private boolean done;
    private boolean passed;
    private String failure;

    public MMCEEmbeddedVerifier(Mode mode, WorldServer world, Path workspace) {
        this.mode = mode;
        this.world = world;
        this.workspace = workspace;
    }

    @Override
    public void start() {
        if (started) {
            throw new IllegalStateException("mmce verifier already started");
        }
        started = true;
        try {
            if (world == null) {
                throw new IllegalStateException("MMCE verifier has no server world");
            }
            switch (mode) {
                case EXPAND:
                    setupStandaloneProvider();
                    try {
                        runExpansion();
                    } finally {
                        removeStandaloneProvider();
                    }
                    finish();
                    return;
                case DISPATCH:
                    setupRealGrid();
                    runExpansion();
                    resetCurrentPattern();
                    writeState();
                    stage = STAGE_WAIT_GRID;
                    return;
                case REUSE:
                    loadState();
                    verifyReuse();
                    finish();
                    return;
                default:
                    throw new IllegalStateException("unsupported mmce verifier mode " + mode);
            }
        } catch (Throwable throwable) {
            fail("mmce.start failed: " + describe(throwable), throwable);
        }
    }

    @Override
    public void tick() {
        if (!started || done) {
            return;
        }
        try {
            ticks++;
            if (ticks > MAX_WAIT_TICKS) {
                require(false, "mmce.timeout",
                        "dispatch completes within the tick budget",
                        "<= " + MAX_WAIT_TICKS + " ticks",
                        "stage=" + stage + " after " + ticks + " ticks",
                        "MMCE dispatch timed out in stage " + stage);
            }
            if (stage == STAGE_WAIT_GRID) {
                awaitGrid();
            } else if (stage == STAGE_WAIT_JOB) {
                awaitCraftingJob();
            } else if (stage == STAGE_WAIT_DISPATCH) {
                awaitDispatch();
            }
        } catch (Throwable throwable) {
            fail("mmce.tick failed: " + describe(throwable), throwable);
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
        switch (name) {
            case CONDITION_PROVIDER_EXPANDED:
                return detailsAfterEdit == EXPECTED_EDITED_DETAILS && blockingSlot == SMART_SLOT;
            case CONDITION_DISPATCHED:
                return done && mode == Mode.DISPATCH && passed && !linkCanceled;
            case CONDITION_REUSE_COMPLETE:
                return done && mode == Mode.REUSE && passed;
            case CONDITION_COMPLETE:
                return done && passed;
            default:
                throw new IllegalArgumentException("unknown mmce verifier condition: " + name);
        }
    }

    @Override
    public List<AssertionResult> assertions() {
        return Collections.unmodifiableList(new ArrayList<>(assertions));
    }

    public String failureSummary() {
        return failure == null ? "mmce verification did not pass" : failure;
    }

    public String providerVersion() {
        return providerVersion;
    }

    public int detailsAfterEdit() {
        return detailsAfterEdit;
    }

    public int blockingSlot() {
        return blockingSlot;
    }

    public boolean boneAccepted() {
        return boneAccepted;
    }

    private void setupStandaloneProvider() throws Exception {
        providerClass = Class.forName(PROVIDER_CLASS);
        provider = providerClass.getDeclaredConstructor().newInstance();
        providerPos = world.getSpawnPoint().add(0, 12, 0);
        world.setTileEntity(providerPos, (TileEntity) provider);
    }

    private void removeStandaloneProvider() {
        if (providerPos != null && provider instanceof TileEntity) {
            world.removeTileEntity(providerPos);
        }
        provider = null;
        providerClass = null;
    }

    private void setupRealGrid() throws Exception {
        BlockPos origin = world.getSpawnPoint().add(0, 12, 0);
        place(origin, "creative_energy_cell");
        place(origin.add(1, 0, 0), "drive");
        place(origin.add(2, 0, 0), "crafting_storage_1k");
        place(origin.add(3, 0, 0), "crafting_monitor");
        Class<?> blocks = Class.forName(PROVIDER_BLOCKS_CLASS);
        Block providerBlock = (Block) blocks.getField("mePatternProvider").get(null);
        providerPos = origin.add(4, 0, 0);
        world.setBlockState(providerPos, providerBlock.getDefaultState(), 3);
        TileEntity tile = world.getTileEntity(providerPos);
        require(tile != null, "mmce.provider",
                "MMCE pattern provider placement",
                "tile=created",
                "tile=null",
                "MMCE pattern provider block did not create a tile entity at " + providerPos);
        provider = tile;
        providerClass = tile.getClass();
        setWorkModeEnhancedBlocking();
        TileDrive drive = (TileDrive) world.getTileEntity(origin.add(1, 0, 0));
        require(drive != null, "mmce.provider",
                "AE2 drive placement", "drive=created", "drive=null",
                "AE2 drive tile was not created");
        drive.getInternalInventory().insertItem(0,
                AEApi.instance().definitions().items().cell1k().maybeStack(1).orElseThrow(
                        () -> new IllegalStateException("1k cell unavailable")), false);
        pass("mmce.provider", "real AE2 grid and MMCE pattern provider placed",
                "provider=placed blocks=5", "provider=placed blocks=5");
    }

    private void setWorkModeEnhancedBlocking() throws Exception {
        Field workModeField = field(providerClass, "workMode");
        workModeField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Class<Enum> workModeType = (Class<Enum>) workModeField.getType();
        workModeField.set(provider, Enum.valueOf(workModeType, "ENHANCED_BLOCKING_MODE"));
    }

    private void runExpansion() throws Exception {
        patternId = UUID.randomUUID();
        SmartPatternRepository repository = SmartPatternRepository.get(world);
        SmartPatternData initial = new SmartPatternData(patternId, TARGET_BLOCK, Arrays.asList(
                recipe(Items.APPLE, Items.BREAD),
                recipe(Items.BONE, Items.DIAMOND)));
        require(repository.migrate(initial, 0L).committed(), "mmce.expand.initial",
                "initial smart pattern commit", "committed=true", "committed=false",
                "MMCE initial SmartPattern commit failed");

        ItemStack pattern = ItemSmartPattern.createPattern(patternId, new BitSet(),
                EXPECTED_INITIAL_DETAILS, TARGET_BLOCK, 1L);
        AppEngInternalInventory patterns = patternInventory();
        patterns.setStackInSlot(SMART_SLOT, pattern);
        invokeProvider("refreshPatterns");
        detailsInitial = detailCount();
        require(detailsInitial == EXPECTED_INITIAL_DETAILS, "mmce.expand.initial",
                "expanded details before edit", "details=" + EXPECTED_INITIAL_DETAILS,
                "details=" + detailsInitial, "MMCE initial expanded detail count is not 2");
        pass("mmce.expand.initial", "smart pattern expanded into the provider details",
                "details=" + EXPECTED_INITIAL_DETAILS, "details=" + detailsInitial);

        require(repository.edit(patternId, 1L, data -> {
            data.appendRecipe(recipe(Items.CARROT, Items.EMERALD));
            return data;
        }).committed(), "mmce.expand",
                "repository edit commit", "committed=true", "committed=false",
                "MMCE SmartPattern edit failed");
        detailsAfterEdit = detailCount();
        require(detailsAfterEdit == EXPECTED_EDITED_DETAILS, "mmce.expand",
                "expanded details after repository edit", "details=" + EXPECTED_EDITED_DETAILS,
                "details=" + detailsAfterEdit, "MMCE deployed listener did not refresh expanded details");
        pass("mmce.expand", "deployed listener refreshed the expanded details",
                "details=" + EXPECTED_EDITED_DETAILS, "details=" + detailsAfterEdit);

        ICraftingPatternDetails extra = firstExtra();
        setCurrentPattern(extra);
        blockingSlot = intField("currentPatternIdx");
        ICraftingPatternDetails current = (ICraftingPatternDetails) objectField("currentPattern");
        require(blockingSlot == SMART_SLOT, "mmce.blocking-slot",
                "enhanced blocking smart-pattern slot", "slot=" + SMART_SLOT,
                "slot=" + blockingSlot, "MMCE enhanced blocking mode did not resolve the smart-pattern slot");
        require(current != null && current.equals(extra), "mmce.blocking-slot",
                "current pattern equals the selected expansion", "currentPattern=" + extra,
                "currentPattern=" + current, "MMCE current pattern did not follow the selected expansion");
        pass("mmce.blocking-slot", "enhanced blocking mode selected the smart-pattern slot",
                "slot=" + SMART_SLOT, "slot=" + blockingSlot);

        providerVersion = Loader.instance().getIndexedModList().get("modularmachinery").getVersion();
    }

    private void resetCurrentPattern() throws Exception {
        Method reset = providerClass.getDeclaredMethod("resetCurrentPattern");
        reset.setAccessible(true);
        reset.invoke(provider);
        int slot = intField("currentPatternIdx");
        Object current = objectField("currentPattern");
        require(slot == -1 && current == null, "mmce.pre-dispatch",
                "current pattern reset before the crafting job", "slot=-1 current=null",
                "slot=" + slot + " current=" + current,
                "MMCE current pattern was not reset before dispatch");
        pass("mmce.pre-dispatch", "current pattern cleared so dispatch must select it again",
                "slot=-1 current=null", "slot=-1 current=null");
    }

    private void awaitGrid() throws Exception {
        IActionHost host = (IActionHost) provider;
        if (host.getActionableNode() == null || !host.getActionableNode().isActive()) {
            logWait("grid-inactive");
            return;
        }
        grid = host.getActionableNode().getGrid();
        crafting = grid.getCache(ICraftingGrid.class);
        IStorageGrid storage = grid.getCache(IStorageGrid.class);
        require(crafting != null, "mmce.grid", "crafting grid cache", "present", "null",
                "AE2 crafting grid cache is unavailable");
        require(storage != null, "mmce.grid", "storage grid cache", "present", "null",
                "AE2 storage grid cache is unavailable");
        inventory = storage.getInventory(channel());
        require(inventory != null, "mmce.grid", "item storage channel", "present", "null",
                "AE2 item storage channel is unavailable");
        require(!crafting.getCpus().isEmpty(), "mmce.cpu", "crafting CPU forms",
                "cpus>=1", "cpus=" + crafting.getCpus().size(), "MMCE crafting CPU did not form");
        source = new PlayerSource(net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(world),
                (IActionHost) provider);
        IAEItemStack bone = item(Items.BONE);
        bone.setStackSize(BONE_STOCK);
        IAEItemStack remainder = inventory.injectItems(bone, appeng.api.config.Actionable.MODULATE, source);
        require(remainder == null || remainder.getStackSize() == 0L, "mmce.stock.inject",
                "bone stock injection", "remaining=0",
                remainder == null ? "remaining=0" : "remaining=" + remainder.getStackSize(),
                "MMCE bone stock insertion failed");
        stockInjected = BONE_STOCK;
        future = crafting.beginCraftingJob(world, grid, source, item(Items.DIAMOND), null);
        require(future != null, "mmce.job", "crafting job future", "present", "null",
                "AE2 beginCraftingJob returned null");
        pass("mmce.grid", "provider activated on a real AE2 grid",
                "active=true cpu>=1", "active=true cpu=" + crafting.getCpus().size());
        stage = STAGE_WAIT_JOB;
    }

    private void awaitCraftingJob() throws Exception {
        if (!future.isDone()) {
            return;
        }
        job = future.get();
        require(job != null && !job.isSimulation(), "mmce.job",
                "crafting job plan", "plan", job == null ? "null" : "simulation",
                "MMCE dispatch plan is missing or simulated");
        IAEItemStack output = job.getOutput();
        long outputCount = output == null ? 0L : output.getStackSize();
        require(output != null && output.getItem() == Items.DIAMOND && outputCount == 1L, "mmce.output",
                "crafting job output", "diamond=1",
                output == null ? "null" : output.getItem().getRegistryName() + "=" + outputCount,
                "MMCE crafting job output is not one diamond");
        pass("mmce.output", "crafting job requests the expanded output",
                "diamond=1", "diamond=" + outputCount);
        link = crafting.submitJob(job, (ICraftingRequester) provider, null, false, source);
        require(link != null, "mmce.link", "submitJob link", "link", "null",
                "MMCE submitJob returned null");
        stage = STAGE_WAIT_DISPATCH;
    }

    private void awaitDispatch() throws Exception {
        ICraftingPatternDetails current =
                (ICraftingPatternDetails) objectField("currentPattern");
        IItemHandler handler = (IItemHandler) providerClass.getMethod("getInfHandler").invoke(provider);
        long providerBone = countBone(handler);
        if (current == null || providerBone == 0L) {
            logWait("dispatch-pending current=" + current + " providerBone=" + providerBone);
            return;
        }
        require(current.getOutputs() != null && current.getOutputs().length > 0
                        && current.getOutputs()[0].createItemStack().getItem() == Items.DIAMOND,
                "mmce.current-pattern", "dispatched pattern", "currentPattern=diamond",
                "currentPattern=" + describePattern(current),
                "MMCE dispatched pattern is not the expanded diamond recipe");
        int slot = intField("currentPatternIdx");
        require(slot == SMART_SLOT, "mmce.blocking-slot",
                "dispatch slot", "slot=" + SMART_SLOT, "slot=" + slot,
                "MMCE dispatch did not select the smart-pattern slot");
        linkCanceled = link.isCanceled();
        require(!linkCanceled, "mmce.link", "dispatch link", "linkCanceled=false",
                "linkCanceled=true", "MMCE dispatch link was cancelled");
        long networkBone = networkCount(Items.BONE);
        stockAfter = networkBone + providerBone;
        require(stockAfter == stockInjected, "mmce.stock", "bone stock conservation",
                "bone=" + stockInjected,
                "network=" + networkBone + " provider=" + providerBone + " total=" + stockAfter,
                "MMCE bone stock was not conserved across dispatch");
        boneAccepted = true;
        pass("mmce.current-pattern", "crafting CPU dispatched the expanded diamond pattern",
                "currentPattern=diamond", "currentPattern=diamond");
        pass("mmce.blocking-slot", "dispatch selected the smart-pattern slot",
                "slot=" + SMART_SLOT, "slot=" + slot);
        pass("mmce.bone", "provider accepted the crafting input",
                "boneAccepted=true", "boneAccepted=true providerBone=" + providerBone);
        pass("mmce.link", "dispatch link stayed active",
                "linkCanceled=false", "linkCanceled=false");
        pass("mmce.stock", "bone stock conserved across provider dispatch",
                "bone=" + stockInjected,
                "network=" + networkBone + " provider=" + providerBone + " total=" + stockAfter);
        finish();
    }

    private void verifyReuse() throws Exception {
        Class<?> expectedClass = Class.forName(PROVIDER_CLASS);
        TileEntity tile = world.getTileEntity(providerPos);
        require(tile != null, "mmce.restart-provider", "provider tile after restart",
                "restored", "missing", "reused world did not restore the MMCE pattern provider");
        provider = tile;
        providerClass = tile.getClass();
        require(expectedClass.isInstance(tile), "mmce.restart-provider",
                "restored provider class", expectedClass.getName(), tile.getClass().getName(),
                "reused world restored a different tile entity class");
        pass("mmce.restart-provider", "MMCE pattern provider survived restart",
                "restored=true", "restored=true pos=" + providerPos);

        Field workModeField = field(providerClass, "workMode");
        workModeField.setAccessible(true);
        Object workMode = workModeField.get(provider);
        String workModeName = workMode instanceof Enum ? ((Enum<?>) workMode).name() : String.valueOf(workMode);
        require("ENHANCED_BLOCKING_MODE".equals(workModeName), "mmce.restart-workmode",
                "provider work mode after restart", "ENHANCED_BLOCKING_MODE", workModeName,
                "MMCE provider work mode did not survive restart");
        pass("mmce.restart-workmode", "provider work mode survived restart",
                "workMode=ENHANCED_BLOCKING_MODE", "workMode=" + workModeName);

        AppEngInternalInventory patterns = patternInventory();
        ItemStack stack = patterns.getStackInSlot(SMART_SLOT);
        UUID restoredId = ItemSmartPattern.getPatternDataId(stack);
        int restoredRecipes = ItemSmartPattern.getRecipeCount(stack);
        require(patternId.equals(restoredId), "mmce.restart-pattern",
                "smart pattern slot after restart", "patternId=" + patternId,
                "patternId=" + restoredId, "reused world did not restore the smart pattern item");
        require(restoredRecipes == EXPECTED_INITIAL_DETAILS, "mmce.restart-pattern",
                "smart pattern item metadata after restart", "recipes=" + EXPECTED_INITIAL_DETAILS,
                "recipes=" + restoredRecipes, "reused smart pattern item metadata changed");
        SmartPatternRepository.Snapshot snapshot = SmartPatternRepository.get(world).get(patternId);
        require(snapshot != null && snapshot.data().getRecipeCount() == EXPECTED_EDITED_DETAILS,
                "mmce.restart-pattern",
                "repository recipes after restart", "recipes=" + EXPECTED_EDITED_DETAILS,
                snapshot == null ? "snapshot=missing" : "recipes=" + snapshot.data().getRecipeCount(),
                "reused world did not restore the edited smart pattern repository data");
        pass("mmce.restart-pattern", "smart pattern slot and repository data survived restart",
                "patternId=restored recipes=" + EXPECTED_EDITED_DETAILS,
                "patternId=" + restoredId + " recipes=" + snapshot.data().getRecipeCount());

        invokeProvider("refreshPatterns");
        detailsAfterEdit = detailCount();
        require(detailsAfterEdit == EXPECTED_EDITED_DETAILS, "mmce.restart-details",
                "expanded details after restart", "details=" + EXPECTED_EDITED_DETAILS,
                "details=" + detailsAfterEdit, "reused provider did not expand the restored smart pattern");
        pass("mmce.restart-details", "restored smart pattern expanded in the provider",
                "details=" + EXPECTED_EDITED_DETAILS, "details=" + detailsAfterEdit);

        blockingSlot = intField("currentPatternIdx");
        require(blockingSlot == SMART_SLOT, "mmce.restart-blocking",
                "blocking slot after restart", "slot=" + SMART_SLOT, "slot=" + blockingSlot,
                "MMCE blocking slot did not survive restart");
        pass("mmce.restart-blocking", "provider blocking slot survived restart",
                "slot=" + SMART_SLOT, "slot=" + blockingSlot);

        IItemHandler handler = (IItemHandler) providerClass.getMethod("getInfHandler").invoke(provider);
        long providerBone = countBone(handler);
        require(providerBone == 1L, "mmce.restart-buffer",
                "provider input buffer after restart", "bone=1", "bone=" + providerBone,
                "MMCE provider input buffer did not survive restart");
        pass("mmce.restart-buffer", "provider input buffer survived restart",
                "bone=1", "bone=" + providerBone);

        providerVersion = Loader.instance().getIndexedModList().get("modularmachinery").getVersion();
    }

    private void finish() {
        passed = !hasFailure();
        done = true;
        if (passed) {
            if (mode == Mode.EXPAND) {
                pass("mmce.complete", "MMCE smart pattern expansion completed",
                        "expanded=true", "expanded=true");
            } else if (mode == Mode.DISPATCH) {
                pass("mmce.complete", "MMCE smart pattern expansion and real dispatch completed",
                        "dispatched=true", "dispatched=true");
            } else {
                pass("mmce.complete", "MMCE provider persistence verified",
                        "reused=true", "reused=true");
            }
        }
        passed = !hasFailure();
        if (mode == Mode.DISPATCH && link != null) {
            try {
                link.cancel();
            } catch (Throwable throwable) {
                LOGGER.warn("MMCE dispatch link could not be cancelled", throwable);
            }
        }
        LOGGER.info("MMCE_VERIFIER_DONE mode={} passed={} details={} slot={} boneAccepted={} linkCanceled={}",
                mode, passed, detailsAfterEdit, blockingSlot, boneAccepted, linkCanceled);
    }

    private void fail(String message, Throwable throwable) {
        failure = message;
        LOGGER.error("MMCE_VERIFIER_FAIL: {}", message, throwable);
        if (!hasFailure()) {
            assertions.add(AssertionResult.fail(OP, "mmce.failure: " + message,
                    "verification completes without exception",
                    throwable == null ? "unknown" : describe(throwable)));
        }
        passed = false;
        done = true;
    }

    private void writeState() throws IOException {
        if (workspace == null) {
            return;
        }
        Files.createDirectories(workspace);
        String state = "pos=" + providerPos.getX() + "," + providerPos.getY() + "," + providerPos.getZ() + "\n"
                + "patternId=" + patternId + "\n"
                + "details=" + EXPECTED_EDITED_DETAILS + "\n";
        Files.write(workspace.resolve(STATE_FILE), state.getBytes(StandardCharsets.UTF_8));
    }

    private void loadState() throws IOException {
        if (workspace == null) {
            throw new IOException("mmce reuse verifier has no workspace");
        }
        Path stateFile = workspace.resolve(STATE_FILE);
        if (!Files.isRegularFile(stateFile)) {
            throw new IOException("missing " + stateFile);
        }
        boolean sawPosition = false;
        for (String line : Files.readAllLines(stateFile, StandardCharsets.UTF_8)) {
            int split = line.indexOf('=');
            if (split <= 0) {
                continue;
            }
            String key = line.substring(0, split);
            String value = line.substring(split + 1);
            if ("pos".equals(key)) {
                String[] parts = value.split(",");
                if (parts.length != 3) {
                    throw new IOException("invalid provider position in " + stateFile);
                }
                providerPos = new BlockPos(Integer.parseInt(parts[0].trim()),
                        Integer.parseInt(parts[1].trim()), Integer.parseInt(parts[2].trim()));
                sawPosition = true;
            } else if ("patternId".equals(key)) {
                patternId = UUID.fromString(value.trim());
            }
        }
        if (!sawPosition || patternId == null) {
            throw new IOException("incomplete mmce reuse state in " + stateFile);
        }
    }

    private void place(BlockPos pos, String name) {
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("appliedenergistics2", name));
        if (block == null) {
            throw new IllegalStateException("AE2 block missing " + name);
        }
        world.setBlockState(pos, block.getDefaultState(), 3);
    }

    private AppEngInternalInventory patternInventory() throws Exception {
        Field patternsField = field(providerClass, "patterns");
        patternsField.setAccessible(true);
        return (AppEngInternalInventory) patternsField.get(provider);
    }

    private void invokeProvider(String method) throws Exception {
        Method target = providerClass.getDeclaredMethod(method);
        target.setAccessible(true);
        target.invoke(provider);
    }

    private void setCurrentPattern(ICraftingPatternDetails detail) throws Exception {
        Method target = providerClass.getDeclaredMethod("setCurrentPattern", ICraftingPatternDetails.class);
        target.setAccessible(true);
        target.invoke(provider, detail);
    }

    private Object objectField(String name) throws Exception {
        Field target = field(providerClass, name);
        target.setAccessible(true);
        return target.get(provider);
    }

    private int intField(String name) throws Exception {
        Field target = field(providerClass, name);
        target.setAccessible(true);
        return target.getInt(provider);
    }

    private int detailCount() throws Exception {
        Field detailsField = field(providerClass, "details");
        detailsField.setAccessible(true);
        Object details = detailsField.get(provider);
        int count = 0;
        if (details instanceof List) {
            for (Object detail : (List<?>) details) {
                if (detail != null) {
                    count++;
                }
            }
        } else if (details instanceof Object[]) {
            for (Object detail : (Object[]) details) {
                if (detail != null) {
                    count++;
                }
            }
        } else {
            throw new IllegalStateException("Unsupported MMCE details storage");
        }
        Field extrasField = field(providerClass, "ae2e$extraDetails");
        extrasField.setAccessible(true);
        Map<?, ?> extras = (Map<?, ?>) extrasField.get(provider);
        for (Object value : extras.values()) {
            count += ((List<?>) value).size();
        }
        return count;
    }

    private ICraftingPatternDetails firstExtra() throws Exception {
        Field extrasField = field(providerClass, "ae2e$extraDetails");
        extrasField.setAccessible(true);
        Map<?, ?> extras = (Map<?, ?>) extrasField.get(provider);
        for (Object value : extras.values()) {
            List<?> details = (List<?>) value;
            if (!details.isEmpty()) {
                return (ICraftingPatternDetails) details.get(0);
            }
        }
        throw new IllegalStateException("MMCE extra details are empty");
    }

    private long networkCount(Item item) {
        long total = 0L;
        for (IAEItemStack stack : inventory.getStorageList()) {
            if (stack.getItem() == item) {
                total += stack.getStackSize();
            }
        }
        return total;
    }

    private static long countBone(IItemHandler handler) {
        long count = 0L;
        for (int slot = 0; slot < handler.getSlots(); slot++) {
            ItemStack stack = handler.getStackInSlot(slot);
            if (!stack.isEmpty() && stack.getItem() == Items.BONE) {
                count += stack.getCount();
            }
        }
        return count;
    }

    private void logWait(String detail) {
        if (ticks % 200 == 0) {
            LOGGER.info("MMCE_DISPATCH_WAIT stage={} created={} {}", stage, ticks, detail);
        }
    }

    private static String describePattern(ICraftingPatternDetails detail) {
        if (detail == null) {
            return "null";
        }
        IAEItemStack[] outputs = detail.getOutputs();
        if (outputs == null || outputs.length == 0 || outputs[0] == null) {
            return "no-output";
        }
        String name = outputs[0].getItem() == null ? "unknown" : outputs[0].getItem().getRegistryName().toString();
        return name + "=" + outputs[0].getStackSize();
    }

    private SmartRecipe recipe(Item input, Item output) {
        return new SmartRecipe(new IAEItemStack[]{AEItemStack.fromItemStack(new ItemStack(input))},
                new IAEItemStack[]{AEItemStack.fromItemStack(new ItemStack(output))}, false);
    }

    private static IAEItemStack item(Item item) {
        return AEItemStack.fromItemStack(new ItemStack(item));
    }

    private static IStorageChannel<IAEItemStack> channel() {
        return AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Class<?> current = type;
        while (current != null) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name + " in " + type.getName());
    }

    private boolean hasFailure() {
        for (AssertionResult assertion : assertions) {
            if (assertion.status != ScenarioStatus.PASS) {
                return true;
            }
        }
        return false;
    }

    private void pass(String id, String detail, String expected, String actual) {
        assertions.add(AssertionResult.pass(OP, id + ": " + detail, expected, actual));
    }

    private void require(boolean condition, String id, String expected, String actual,
                         String message) {
        require(condition, id, expected, actual, actual, message);
    }

    private void require(boolean condition, String id, String expected, String assertedActual,
                         String actual, String message) {
        if (!condition) {
            assertions.add(AssertionResult.fail(OP, id + ": " + message, expected, actual));
            throw new IllegalStateException(id + ": " + message
                    + " (expected " + expected + ", actual " + assertedActual + ")");
        }
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }
}
