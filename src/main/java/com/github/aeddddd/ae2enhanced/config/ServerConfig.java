package com.github.aeddddd.ae2enhanced.config;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import net.minecraftforge.common.config.Config;
import net.minecraftforge.common.config.ConfigManager;
import com.github.aeddddd.ae2enhanced.runtime.ServerScope;

/** 单个服务器配置版本的不可变深快照。 */
public final class ServerConfig {
    /**
     * 当前活动 server scope 已发布快照的直读缓存。热路径只读这一个 volatile 引用；
     * 为空时才回退到 scope 查找（首次活动、停止中或关闭后）。
     */
    private static volatile Published active;

    public final long version;
    public final Storage storage;
    public final BlackHole blackHole;
    public final Chamber chamber;
    public final AssemblyHub assemblyHub;
    public final Crafting crafting;
    public final Cpu cpu;
    public final WirelessChannel wirelessChannel;
    public final ChannelPathing channelPathing;
    public final Diagnostics diagnostics;
    public final DisplayWall displayWall;
    public final Terminal terminal;
    public final OmniTool omniTool;
    public final SmartPattern smartPattern;
    public final CentralInterface centralInterface;
    public final MemoryCard memoryCard;
    public final Thaumcraft thaumcraft;
    public final Collector collector;
    public final Recycler recycler;
    public final Energy energy;
    public final Mana mana;
    public final Starlight starlight;
    public final EMCInterface emcInterface;
    public final PersonalDimension personalDimension;

    public ServerConfig(long version) {
        this.version = version;
        storage = new Storage(AE2EnhancedConfig.server.storage);
        blackHole = new BlackHole(AE2EnhancedConfig.server.blackHole);
        chamber = new Chamber(AE2EnhancedConfig.server.chamber);
        assemblyHub = new AssemblyHub(AE2EnhancedConfig.server.assemblyHub);
        crafting = new Crafting(AE2EnhancedConfig.server.crafting);
        cpu = new Cpu(AE2EnhancedConfig.server.cpu);
        wirelessChannel = new WirelessChannel(AE2EnhancedConfig.server.wirelessChannel);
        channelPathing = new ChannelPathing(AE2EnhancedConfig.server.channelPathing);
        diagnostics = new Diagnostics(AE2EnhancedConfig.server.diagnostics);
        displayWall = new DisplayWall(AE2EnhancedConfig.server.displayWall);
        terminal = new Terminal(AE2EnhancedConfig.server.terminal);
        omniTool = new OmniTool(AE2EnhancedConfig.server.omniTool);
        smartPattern = new SmartPattern(AE2EnhancedConfig.server.smartPattern);
        centralInterface = new CentralInterface(AE2EnhancedConfig.server.centralInterface);
        memoryCard = new MemoryCard(AE2EnhancedConfig.server.memoryCard);
        thaumcraft = new Thaumcraft(AE2EnhancedConfig.server.thaumcraft);
        collector = new Collector(AE2EnhancedConfig.server.collector);
        recycler = new Recycler(AE2EnhancedConfig.server.recycler);
        energy = new Energy(AE2EnhancedConfig.server.energy);
        mana = new Mana(AE2EnhancedConfig.server.mana);
        starlight = new Starlight(AE2EnhancedConfig.server.starlight);
        emcInterface = new EMCInterface(AE2EnhancedConfig.server.emcInterface);
        personalDimension = new PersonalDimension(AE2EnhancedConfig.server.personalDimension);
    }

    public static ServerConfig current() {
        Published cached = active;
        if (cached != null) {
            return cached.config;
        }
        ServerScope scope = RuntimeScopes.currentServerOrNull();
        if (scope == null) {
            return new ServerConfig(0L);
        }
        if (!scope.acceptingWork()) {
            return current(scope);
        }
        Store store = scope.service(Store.class, Store::new);
        activate(scope, store);
        return store.current;
    }

    public static ServerConfig current(ServerScope scope) {
        if (scope.acceptingWork()) {
            return scope.service(Store.class, Store::new).current;
        }
        return scope.existingService(Store.class).map(store -> store.current)
                .orElseGet(() -> new ServerConfig(0L));
    }

    public static void setSpecialCraftingEnabled(boolean enabled) {
        AE2EnhancedConfig.server.crafting.specialCrafting = enabled;
        ConfigManager.sync(AE2Enhanced.MOD_ID, Config.Type.INSTANCE);
        publish();
    }

    /** Forge reload 和运行期命令在同步原始字段后调用，发布一个全新版本。 */
    public static ServerConfig publish() {
        ServerScope scope = RuntimeScopes.currentServerOrNull();
        if (scope == null || !scope.acceptingWork()) {
            return current();
        }
        Store store = scope.service(Store.class, Store::new);
        synchronized (store) {
            ServerConfig published = store.current = new ServerConfig(store.current.version + 1L);
            if (!store.retired && RuntimeScopes.currentServerOrNull() == scope) {
                active = new Published(store, published);
            }
            return published;
        }
    }

    /**
     * 把 store 的最新快照登记为热路径直读缓存。只在它仍属于当前活动 scope 且未关闭时登记；
     * 与 {@link Store#close()} 共用 store 监视器，保证关服后不会留下旧快照。
     */
    private static void activate(ServerScope scope, Store store) {
        synchronized (store) {
            if (store.retired || RuntimeScopes.currentServerOrNull() != scope) {
                return;
            }
            active = new Published(store, store.current);
        }
    }

    /** 已登记快照及其所属 store，供关服时按归属精确清理。 */
    private static final class Published {
        private final Store store;
        private final ServerConfig config;

        private Published(Store store, ServerConfig config) {
            this.store = store;
            this.config = config;
        }
    }

    private static final class Store implements AutoCloseable {
        private volatile ServerConfig current = new ServerConfig(1L);
        private boolean retired;

        @Override
        public void close() {
            synchronized (this) {
                retired = true;
                Published cached = active;
                if (cached != null && cached.store == this) {
                    active = null;
                }
            }
        }
    }

    public static final class Storage {
        public final int flushIntervalSeconds;
        public final int monitorFullScanIntervalTicks;
        public final int checkpointIdleSeconds;
        public final int walCheckpointThresholdBytes;
        public final int sessionIdleCloseSeconds;
        private Storage(AE2EnhancedConfig.Storage source) {
            flushIntervalSeconds = source.flushIntervalSeconds;
            monitorFullScanIntervalTicks = source.monitorFullScanIntervalTicks;
            checkpointIdleSeconds = source.checkpointIdleSeconds;
            walCheckpointThresholdBytes = source.walCheckpointThresholdBytes;
            sessionIdleCloseSeconds = source.sessionIdleCloseSeconds;
        }
    }

    public static final class BlackHole {
        public final String damageMode;
        private BlackHole(AE2EnhancedConfig.BlackHole source) { damageMode = source.damageMode; }
        public AE2EnhancedConfig.BlackHole.DamageMode getDamageMode() {
            if (damageMode == null) return AE2EnhancedConfig.BlackHole.DamageMode.ALL;
            try {
                return AE2EnhancedConfig.BlackHole.DamageMode.valueOf(damageMode.trim().toUpperCase());
            } catch (IllegalArgumentException exception) {
                return AE2EnhancedConfig.BlackHole.DamageMode.ALL;
            }
        }
    }

    public static final class Chamber {
        public final int energyPerBatch;
        public final boolean requireChannel;
        private Chamber(AE2EnhancedConfig.Chamber source) {
            energyPerBatch = source.energyPerBatch;
            requireChannel = source.requireChannel;
        }
    }

    public static final class AssemblyHub {
        public final int energyPerCraft;
        public final int energyCapPerTick;
        private AssemblyHub(AE2EnhancedConfig.AssemblyHub source) {
            energyPerCraft = source.energyPerCraft;
            energyCapPerTick = source.energyCapPerTick;
        }
    }

    public static final class Crafting {
        public final boolean specialCrafting;
        private Crafting(AE2EnhancedConfig.Crafting source) {
            specialCrafting = source.specialCrafting;
        }
    }

    public static final class Cpu {
        public final String capacityMode;
        public final String speedMode;
        public final String dispatchMode;

        private Cpu(AE2EnhancedConfig.Cpu source) {
            capacityMode = source.capacityMode;
            speedMode = source.speedMode;
            dispatchMode = source.dispatchMode;
        }

        public boolean unlimitedCapacity() {
            return "UNLIMITED".equalsIgnoreCase(capacityMode);
        }

        public boolean speedUnlimited() {
            return "UNLIMITED".equalsIgnoreCase(speedMode);
        }

        public boolean batchedDispatch() {
            return "BATCHED".equalsIgnoreCase(dispatchMode);
        }
    }

    public static final class WirelessChannel {
        public final boolean crossDimension;
        public final int maxRange;
        public final int transmitterPower;
        public final int extraUpgradeSlots;
        public final int reconnectIntervalTicks;
        private WirelessChannel(AE2EnhancedConfig.WirelessChannel source) {
            crossDimension = source.crossDimension;
            maxRange = source.maxRange;
            transmitterPower = source.transmitterPower;
            extraUpgradeSlots = source.extraUpgradeSlots;
            reconnectIntervalTicks = source.reconnectIntervalTicks;
        }
    }

    public static final class ChannelPathing {
        public final boolean skipRecalcWhenChannelsDisabled;
        private ChannelPathing(AE2EnhancedConfig.ChannelPathing source) {
            skipRecalcWhenChannelsDisabled = source.skipRecalcWhenChannelsDisabled;
        }
    }

    public static final class Diagnostics {
        public final int analysisPermissionLevel;
        private Diagnostics(AE2EnhancedConfig.Diagnostics source) {
            analysisPermissionLevel = source.analysisPermissionLevel;
        }
    }

    public static final class DisplayWall {
        public final double powerPerBlock;
        private DisplayWall(AE2EnhancedConfig.DisplayWall source) { powerPerBlock = source.powerPerBlock; }
    }

    public static final class Terminal {
        public final int modSearchFuzzyThreshold;
        public final int guiSyncFloodThreshold;
        public final int guiSyncFloodIntervalTicks;
        public final boolean pinyinSearch;
        private Terminal(AE2EnhancedConfig.Terminal source) {
            modSearchFuzzyThreshold = source.modSearchFuzzyThreshold;
            guiSyncFloodThreshold = source.guiSyncFloodThreshold;
            guiSyncFloodIntervalTicks = source.guiSyncFloodIntervalTicks;
            pinyinSearch = source.pinyinSearch;
        }
    }

    public static final class OmniTool {
        public final int maxBlinkDistance;
        public final int maxBreakCooldown;
        public final double baseAttackDamage;
        public final boolean enableWallPhase;
        public final int maxEnchantmentLevel;
        public final boolean forceKillSubstituteGuard;
        public final boolean forceKillPlayers;
        private final String[] breakableBlacklist;
        private OmniTool(AE2EnhancedConfig.OmniTool source) {
            maxBlinkDistance = source.maxBlinkDistance;
            maxBreakCooldown = source.maxBreakCooldown;
            baseAttackDamage = source.baseAttackDamage;
            enableWallPhase = source.enableWallPhase;
            breakableBlacklist = source.breakableBlacklist.clone();
            maxEnchantmentLevel = source.maxEnchantmentLevel;
            forceKillSubstituteGuard = source.forceKillSubstituteGuard;
            forceKillPlayers = source.forceKillPlayers;
        }
        public String[] breakableBlacklist() { return breakableBlacklist.clone(); }
    }

    public static final class SmartPattern {
        public final int maxRecipes;
        private final String[] blacklist;
        private SmartPattern(AE2EnhancedConfig.SmartPattern source) {
            maxRecipes = source.maxRecipes;
            blacklist = source.blacklist.clone();
        }
        public String[] blacklist() { return blacklist.clone(); }
    }

    public static final class CentralInterface {
        public final int processingTimeoutTicks;
        public final int virtualCooldownTicks;
        public final double virtualParallelEnergyCost;
        public final boolean virtualParticles;
        private CentralInterface(AE2EnhancedConfig.CentralInterface source) {
            processingTimeoutTicks = source.processingTimeoutTicks;
            virtualCooldownTicks = source.virtualCooldownTicks;
            virtualParallelEnergyCost = source.virtualParallelEnergyCost;
            virtualParticles = source.virtualParticles;
        }
    }

    public static final class MemoryCard {
        public final boolean vanillaContainerCopy;
        private MemoryCard(AE2EnhancedConfig.MemoryCard source) {
            vanillaContainerCopy = source.vanillaContainerCopy;
        }
    }

    public static final class Thaumcraft {
        public final boolean clearAfterCraft;
        private Thaumcraft(AE2EnhancedConfig.Thaumcraft source) { clearAfterCraft = source.clearAfterCraft; }
    }

    public static final class Collector {
        public final int defaultRange;
        public final int maxRange;
        public final int maxCenterOffset;
        public final double idlePower;
        private Collector(AE2EnhancedConfig.Collector source) {
            defaultRange = source.defaultRange;
            maxRange = source.maxRange;
            maxCenterOffset = source.maxCenterOffset;
            idlePower = source.idlePower;
        }
    }

    public static final class Recycler {
        public final boolean forceHyperdimensionalStorage;
        public final boolean machineOutputRedirect;
        public final boolean requireHyperStorageForRedirect;
        public final int maxTargets;
        public final int heartbeatIntervalTicks;
        public final double idlePower;
        public final int fullScanIntervalTicks;
        private Recycler(AE2EnhancedConfig.Recycler source) {
            forceHyperdimensionalStorage = source.forceHyperdimensionalStorage;
            machineOutputRedirect = source.machineOutputRedirect;
            requireHyperStorageForRedirect = source.requireHyperStorageForRedirect;
            maxTargets = source.maxTargets;
            heartbeatIntervalTicks = source.heartbeatIntervalTicks;
            idlePower = source.idlePower;
            fullScanIntervalTicks = source.fullScanIntervalTicks;
        }
    }

    public static final class Energy {
        public final double creativeRfSourceBoostAmount;
        public final int rfAccessNodeMaxTransfer;
        private Energy(AE2EnhancedConfig.Energy source) {
            creativeRfSourceBoostAmount = source.creativeRfSourceBoostAmount;
            rfAccessNodeMaxTransfer = source.rfAccessNodeMaxTransfer;
        }
        public long getParsedBoostAmount() {
            if (creativeRfSourceBoostAmount <= 0.0) return 0L;
            if (creativeRfSourceBoostAmount >= Long.MAX_VALUE) return Long.MAX_VALUE;
            return (long) creativeRfSourceBoostAmount;
        }
    }

    public static final class Mana {
        public final int manaAccessNodeMaxTransfer;
        private Mana(AE2EnhancedConfig.Mana source) { manaAccessNodeMaxTransfer = source.manaAccessNodeMaxTransfer; }
    }

    public static final class Starlight {
        public final int starlightAccessNodeMaxInput;
        public final int starlightAccessNodeMaxOutput;
        private Starlight(AE2EnhancedConfig.Starlight source) {
            starlightAccessNodeMaxInput = source.starlightAccessNodeMaxInput;
            starlightAccessNodeMaxOutput = source.starlightAccessNodeMaxOutput;
        }
    }

    public static final class EMCInterface {
        public final int idlePower;
        public final int syncIntervalTicks;
        private EMCInterface(AE2EnhancedConfig.EMCInterface source) {
            idlePower = source.idlePower;
            syncIntervalTicks = source.syncIntervalTicks;
        }
    }

    public static final class PersonalDimension {
        public final String presetPath;
        public final int floorY;
        public final int entryY;
        public final int repaintChunksPerTick;
        public final boolean allowAllyEnter;
        public final boolean allyCanBuild;
        public final boolean officerCanManage;
        public final boolean useFtbRanks;
        public final int opOverrideLevel;
        private PersonalDimension(AE2EnhancedConfig.PersonalDimension source) {
            presetPath = source.presetPath;
            floorY = source.floorY;
            entryY = source.entryY;
            repaintChunksPerTick = source.repaintChunksPerTick;
            allowAllyEnter = source.allowAllyEnter;
            allyCanBuild = source.allyCanBuild;
            officerCanManage = source.officerCanManage;
            useFtbRanks = source.useFtbRanks;
            opOverrideLevel = source.opOverrideLevel;
        }
    }
}
