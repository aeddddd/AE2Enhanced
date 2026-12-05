package com.github.aeddddd.ae2enhanced.verification;

import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridNode;
import com.github.aeddddd.ae2enhanced.block.BlockRegistry;
import com.github.aeddddd.ae2enhanced.centralinterface.DualityCentralInterface;
import com.github.aeddddd.ae2enhanced.centralinterface.PhysicalSessionRecord;
import com.github.aeddddd.ae2enhanced.centralinterface.TargetBinding;
import com.github.aeddddd.ae2enhanced.centralinterface.TargetOwnershipTracker;
import com.github.aeddddd.ae2enhanced.centralinterface.TargetSession;
import com.github.aeddddd.ae2enhanced.pathing.GridValidationBatcher;
import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import com.github.aeddddd.ae2enhanced.runtime.ServerScope;
import com.github.aeddddd.ae2enhanced.tile.TileCentralMEInterface;
import com.github.aeddddd.ae2enhanced.tile.network.WirelessChannelConnectionRegistry;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLCommonHandler;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Central scope 生命周期的可复用断言实现。
 *
 * <p>不读取系统属性、不写 journal、不持有 static 状态：调用方负责构造实例、决定何时
 * 执行 started/stopping/stopped，并把 {@link Check} 映射成自己的结果格式。旧
 * {@code serverScopeChain} 用它生成 journal 行，场景 runner 用它生成 JSON 断言。</p>
 */
public final class CentralScopeVerifier {
    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedsmoke.scope");
    private static final String RECOVERY_FILE = "central-recovery-id.txt";

    private final String caseId;
    private final Path expectedRoot;
    private final List<Check> pending = new ArrayList<>();

    private Path saveRoot;
    private ServerScope scope;
    private TargetOwnershipTracker tracker;
    private TargetBinding binding;
    private DualityCentralInterface owner;
    private WorldServer world;
    private TileCentralMEInterface tile;
    private GridValidationBatcher gridBatcher;
    private WirelessChannelConnectionRegistry wirelessRegistry;
    private IGridNode wirelessNode;
    private IGridConnection wirelessConnection;
    private AtomicInteger wirelessDestroyCalls;
    private int baselineServiceCount;
    private boolean started;

    public CentralScopeVerifier(String caseId, Path expectedRoot) {
        if (caseId == null || caseId.trim().isEmpty()) {
            throw new IllegalArgumentException("case id must not be blank");
        }
        if (expectedRoot == null) {
            throw new IllegalArgumentException("expected root must not be null");
        }
        this.caseId = caseId;
        this.expectedRoot = expectedRoot.toAbsolutePath().normalize();
    }

    public String caseId() {
        return caseId;
    }

    /** 真实世界目录；{@link #start()} 成功后可用。 */
    public Path saveRoot() {
        return saveRoot;
    }

    /** 当前 ServerScope UUID；{@link #start()} 成功后可用。 */
    public UUID scopeId() {
        return scope == null ? null : scope.scopeId();
    }

    /** 启动阶段：绑定真实世界根、获取 Central pilot 所有权、注册无线 pilot。 */
    public Step start() throws Exception {
        if (started) {
            throw new IllegalStateException("scope verifier was already started for " + caseId);
        }
        pending.clear();
        world = FMLCommonHandler.instance().getMinecraftServerInstance().getWorld(0);
        if (world == null) {
            throw new IllegalStateException("overworld is unavailable for " + caseId);
        }
        saveRoot = world.getSaveHandler().getWorldDirectory().getCanonicalFile().toPath();
        check("root", saveRoot.equals(expectedRoot),
                "world directory matches the declared launch root",
                expectedRoot.toString(), saveRoot.toString());

        scope = RuntimeScopes.requireServer();
        check("saveRootBound", scope.saveRoot().isPresent() && scope.saveRoot().get().equals(saveRoot),
                "ServerScope is bound to the real world directory",
                saveRoot.toString(),
                scope.saveRoot().map(Path::toString).orElse("unbound"));
        check("active", scope.acceptingWork() && !scope.closed(),
                "new ServerScope accepts work and is open",
                "accepting=true closed=false",
                "accepting=" + scope.acceptingWork() + " closed=" + scope.closed());

        tracker = TargetOwnershipTracker.instance();
        check("ownershipClean", tracker.trackedTargetCount() == 0,
                "no ownership leaked into the phase",
                "owners=0", "owners=" + tracker.trackedTargetCount());

        BlockPos pos = new BlockPos(0, world.getHeight(0, 0), 0);
        net.minecraft.block.Block centralBlock = BlockRegistry.CENTRAL_ME_INTERFACE;
        TileEntity candidate = world.getTileEntity(pos);
        if (!(candidate instanceof TileCentralMEInterface)) {
            if (!world.setBlockState(pos, centralBlock.getDefaultState())) {
                throw new IllegalStateException("could not place the Central pilot block for " + caseId);
            }
            candidate = world.getTileEntity(pos);
        }
        if (!(candidate instanceof TileCentralMEInterface)) {
            throw new IllegalStateException("Central pilot Tile is absent for " + caseId);
        }
        tile = (TileCentralMEInterface) candidate;

        owner = tile.getInterfaceDuality();
        binding = new TargetBinding(pos, world.provider.getDimension(),
                centralBlock.getRegistryName().toString());
        check("ownershipAcquired", tracker.tryAcquire(binding, owner),
                "Central pilot ownership can be acquired", "acquired=true",
                "acquired=" + tracker.isOwner(binding, owner));
        check("ownershipCount", tracker.trackedTargetCount() == 1,
                "pilot ownership is recorded exactly once",
                "owners=1", "owners=" + tracker.trackedTargetCount());

        baselineServiceCount = scope.serviceCount();
        gridBatcher = scope.service(GridValidationBatcher.class, GridValidationBatcher::new);
        check("gridClean", gridBatcher.batchDepth() == 0 && gridBatcher.pendingNodeCount() == 0,
                "grid validation state is clean at start", "depth=0 pending=0",
                "depth=" + gridBatcher.batchDepth() + " pending=" + gridBatcher.pendingNodeCount());
        wirelessRegistry = scope.service(
                WirelessChannelConnectionRegistry.class, WirelessChannelConnectionRegistry::new);
        check("wirelessClean", wirelessRegistry.connectionCount() == 0,
                "wireless registry is empty at start", "connections=0",
                "connections=" + wirelessRegistry.connectionCount());

        wirelessNode = (IGridNode) Proxy.newProxyInstance(CentralScopeVerifier.class.getClassLoader(),
                new Class<?>[]{IGridNode.class}, CentralScopeVerifier::stubProxy);
        wirelessDestroyCalls = new AtomicInteger();
        wirelessConnection = (IGridConnection) Proxy.newProxyInstance(CentralScopeVerifier.class.getClassLoader(),
                new Class<?>[]{IGridConnection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("destroy")) {
                        wirelessDestroyCalls.incrementAndGet();
                    }
                    return stubProxy(proxy, method, args);
                });
        wirelessRegistry.register(wirelessNode, wirelessConnection);
        check("wirelessRegistered", wirelessRegistry.connectionCount() == 1,
                "wireless pilot connection is registered", "connections=1",
                "connections=" + wirelessRegistry.connectionCount());
        check("serviceCount", scope.serviceCount() == baselineServiceCount + 2,
                "scope owns exactly the grid batcher and wireless registry added by the pilot",
                "services=" + (baselineServiceCount + 2), "services=" + scope.serviceCount());

        started = true;
        return step("started");
    }

    /** A1：提交一条持久化恢复会话，并把 session id 写入世界目录。 */
    public Step writeRecoveryMarker() throws Exception {
        requireStarted();
        pending.clear();
        TargetSession session = new TargetSession(binding, owner);
        boolean begun = session.beginPush(Collections.emptyList());
        check("recoveryBeginPush", begun, "Central recovery pilot can begin a push",
                "begun=true", "begun=" + begun);
        if (begun) {
            session.commitPush(null, Collections.emptyList(), Collections.emptyList(),
                    world.getTotalWorldTime());
        }
        UUID sessionId = session.getSessionId();
        check("recoveryCommitted", sessionId != null,
                "Central recovery pilot committed a session", "sessionId present",
                sessionId == null ? "missing" : sessionId.toString());
        if (sessionId == null) {
            return step(null);
        }
        Path marker = saveRoot.resolve(RECOVERY_FILE);
        Files.write(marker, Collections.singletonList(sessionId.toString()), StandardCharsets.UTF_8);
        check("recoveryIdFile", Files.isRegularFile(marker),
                "Central recovery id was written to the world directory",
                "file exists", marker + " exists=" + Files.isRegularFile(marker));
        LOGGER.info("CENTRAL_RECOVERY_COMMITTED case={} id={}", caseId, sessionId);
        return step(null);
    }

    /** A2：确认恢复会话在真实重启后从 tile NBT 恢复且 id 不变。 */
    public Step verifyRecoveryRestored() throws Exception {
        requireStarted();
        pending.clear();
        Path marker = saveRoot.resolve(RECOVERY_FILE);
        check("recoveryIdFile", Files.isRegularFile(marker),
                "Central recovery id survived the restart", "file exists",
                marker + " exists=" + Files.isRegularFile(marker));
        if (!Files.isRegularFile(marker)) {
            return step(null);
        }
        String expected = new String(Files.readAllBytes(marker), StandardCharsets.UTF_8).trim();
        NBTTagList records = writeTileNbt(tile).getTagList("inflightSessions", 10);
        check("recoveryRecordCount", records.tagCount() == 1,
                "Central recovery record count is unchanged across restart",
                "records=1", "records=" + records.tagCount());
        if (records.tagCount() == 1) {
            PhysicalSessionRecord restored = PhysicalSessionRecord.readFromNBT(records.getCompoundTagAt(0));
            check("recoveryId", restored.id != null && restored.id.toString().equals(expected),
                    "Central recovery session ID is unchanged across restart",
                    expected, restored.id == null ? "missing" : restored.id.toString());
            LOGGER.info("CENTRAL_RECOVERY_RESTORED case={} id={}", caseId, restored.id);
        }
        return step(null);
    }

    /** serverStopping：scope 必须拒绝新工作、关闭服务并释放 ownership/wireless。 */
    public Step stopping() throws Exception {
        requireStarted();
        pending.clear();
        if (scope == null || tracker == null) {
            throw new IllegalStateException("stopping arrived without started scope capture");
        }
        check("accepting", !scope.acceptingWork(),
                "serverStopping rejects new work", "accepting=false",
                "accepting=" + scope.acceptingWork());
        check("closed", scope.closed(), "serverStopping closes the scope", "closed=true",
                "closed=" + scope.closed());
        check("ownershipReleased", tracker.trackedTargetCount() == 0,
                "ownership does not survive serverStopping", "owners=0",
                "owners=" + tracker.trackedTargetCount());
        check("ownerReleased", binding != null && owner != null && !tracker.isOwner(binding, owner),
                "closed tracker no longer references the Central owner", "isOwner=false",
                "isOwner=" + (binding == null || owner == null || tracker.isOwner(binding, owner)));
        check("gridClean", gridBatcher != null
                        && gridBatcher.batchDepth() == 0 && gridBatcher.pendingNodeCount() == 0,
                "grid validation state does not survive serverStopping", "depth=0 pending=0",
                "depth=" + (gridBatcher == null ? "missing" : gridBatcher.batchDepth())
                        + " pending=" + (gridBatcher == null ? "missing" : gridBatcher.pendingNodeCount()));
        check("wirelessLifecycle", wirelessRegistry != null && wirelessRegistry.connectionCount() == 0
                        && wirelessDestroyCalls != null && wirelessDestroyCalls.get() == 1,
                "wireless connection is destroyed exactly once during serverStopping",
                "connections=0 destroys=1",
                "connections=" + (wirelessRegistry == null ? "missing" : wirelessRegistry.connectionCount())
                        + " destroys=" + (wirelessDestroyCalls == null ? "missing" : wirelessDestroyCalls.get()));
        check("servicesReleased", scope.serviceCount() == 0 && !scope.saveRoot().isPresent(),
                "closed scope retains no services or save root", "services=0 saveRoot=absent",
                "services=" + scope.serviceCount() + " saveRoot="
                        + scope.saveRoot().map(Path::toString).orElse("absent"));
        Step step = step("stopping");
        binding = null;
        owner = null;
        tile = null;
        world = null;
        wirelessNode = null;
        wirelessConnection = null;
        return step;
    }

    /** serverStopped：活动 scope 必须已释放，且验证器不保留任何世界引用。 */
    public Step stopped() throws Exception {
        requireStarted();
        pending.clear();
        check("scopeReleased", !RuntimeScopes.currentServer().isPresent(),
                "serverStopped released the active scope", "active=false",
                "active=" + RuntimeScopes.currentServer().isPresent());
        check("scopeClosed", scope != null && scope.closed() && scope.serviceCount() == 0
                        && !scope.saveRoot().isPresent(),
                "released scope has no live state", "closed=true services=0 saveRoot=absent",
                "closed=" + (scope != null && scope.closed())
                        + " services=" + (scope == null ? "missing" : scope.serviceCount())
                        + " saveRoot=" + (scope == null ? "missing"
                        : scope.saveRoot().map(Path::toString).orElse("absent")));
        check("trackerEmpty", tracker != null && tracker.trackedTargetCount() == 0,
                "released tracker has no owners", "owners=0",
                "owners=" + (tracker == null ? "missing" : tracker.trackedTargetCount()));
        check("referencesCleared", world == null && tile == null && owner == null
                        && wirelessNode == null && wirelessConnection == null,
                "verification retained no World/Tile/owner/Grid reference", "cleared=true",
                "world=" + (world == null) + " tile=" + (tile == null) + " owner=" + (owner == null)
                        + " node=" + (wirelessNode == null) + " connection=" + (wirelessConnection == null));
        Step step = step("stopped");
        scope = null;
        tracker = null;
        gridBatcher = null;
        wirelessRegistry = null;
        wirelessDestroyCalls = null;
        return step;
    }

    private Step step(String event) {
        List<Check> checks = new ArrayList<>(pending);
        pending.clear();
        String journalLine = event == null ? null : journalLine(event);
        return new Step(checks, journalLine);
    }

    private String journalLine(String event) {
        StringBuilder line = new StringBuilder();
        line.append(caseId).append('\t').append(event).append('\t').append(saveRoot).append('\t');
        line.append(scope == null ? "" : scope.scopeId()).append('\t');
        line.append(tracker == null ? "" : tracker.trackedTargetCount()).append('\t');
        line.append(scope == null ? "" : scope.serviceCount()).append('\t');
        line.append(scope != null && scope.acceptingWork()).append('\t');
        line.append(scope != null && scope.closed()).append('\t');
        line.append(RuntimeScopes.currentServer().isPresent());
        return line.toString();
    }

    private void check(String name, boolean condition, String message, String expected, String actual) {
        pending.add(new Check(name, condition, message, expected, actual));
    }

    private void requireStarted() {
        if (!started) {
            throw new IllegalStateException("scope verifier was not started for " + caseId);
        }
    }

    private static NBTTagCompound writeTileNbt(TileEntity tile) throws Exception {
        NBTTagCompound compound = new NBTTagCompound();
        for (String name : new String[]{"func_189515_b", "writeToNBT"}) {
            try {
                TileEntity.class.getMethod(name, NBTTagCompound.class).invoke(tile, compound);
                return compound;
            } catch (NoSuchMethodException ignored) {
            }
        }
        throw new NoSuchMethodException("TileEntity NBT writer unavailable");
    }

    private static Object stubProxy(Object proxy, java.lang.reflect.Method method, Object[] args) {
        if (method.getName().equals("hashCode")) {
            return System.identityHashCode(proxy);
        }
        if (method.getName().equals("equals")) {
            return proxy == args[0];
        }
        if (method.getName().equals("toString")) {
            return "M6d lifecycle pilot " + proxy.getClass().getInterfaces()[0].getSimpleName();
        }
        return null;
    }

    /** 单条断言及其证据；{@code name} 在同一 step 内唯一。 */
    public static final class Check {
        public final String name;
        public final boolean passed;
        public final String message;
        public final String expected;
        public final String actual;

        private Check(String name, boolean passed, String message, String expected, String actual) {
            this.name = name;
            this.passed = passed;
            this.message = message;
            this.expected = expected;
            this.actual = actual;
        }
    }

    /** 一次生命周期阶段的结果；{@code journalLine} 仅 started/stopping/stopped 有值。 */
    public static final class Step {
        public final List<Check> checks;
        public final String journalLine;

        private Step(List<Check> checks, String journalLine) {
            this.checks = checks;
            this.journalLine = journalLine;
        }

        public boolean passed() {
            for (Check check : checks) {
                if (!check.passed) {
                    return false;
                }
            }
            return true;
        }

        public String failureSummary() {
            StringBuilder summary = new StringBuilder();
            for (Check check : checks) {
                if (check.passed) {
                    continue;
                }
                if (summary.length() > 0) {
                    summary.append("; ");
                }
                summary.append(check.name).append(": ").append(check.message)
                        .append(" expected=").append(check.expected)
                        .append(" actual=").append(check.actual);
            }
            return summary.toString();
        }
    }
}
