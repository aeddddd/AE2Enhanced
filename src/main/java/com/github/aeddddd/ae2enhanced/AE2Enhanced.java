package com.github.aeddddd.ae2enhanced;

import com.github.aeddddd.ae2enhanced.config.ClientPreferences;
import com.github.aeddddd.ae2enhanced.dimension.PersonalDimensionManager;
import com.github.aeddddd.ae2enhanced.event.ModEventHandler;
import com.github.aeddddd.ae2enhanced.gui.GuiHandler;
import com.github.aeddddd.ae2enhanced.item.ItemRegistry;
import com.github.aeddddd.ae2enhanced.network.ModNetwork;
import com.github.aeddddd.ae2enhanced.proxy.CommonProxy;
import com.github.aeddddd.ae2enhanced.registry.GameRegistryManager;
import com.github.aeddddd.ae2enhanced.registry.ModContent;
import com.github.aeddddd.ae2enhanced.registry.ModRecipes;
import com.github.aeddddd.ae2enhanced.runtime.ModProcessScope;
import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import com.github.aeddddd.ae2enhanced.runtime.ServerScope;
import com.github.aeddddd.ae2enhanced.storage.EmcStorage;
import com.github.aeddddd.ae2enhanced.storage.EmcStoragePort;
import com.github.aeddddd.ae2enhanced.storage.channel.ChannelRegistrationManager;
import com.github.aeddddd.ae2enhanced.tile.network.WirelessChannelTickHandler;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.config.ConfigManager;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.SidedProxy;
import net.minecraftforge.fml.common.event.*;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

@Mod(
    modid = AE2Enhanced.MOD_ID,
    name = AE2Enhanced.MOD_NAME,
    version = AE2Enhanced.VERSION,
    dependencies = "required-after:mixinbooter@[10.6,);required-after:appliedenergistics2;after:terminal_interaction_integration;after:projecte"
)
public class AE2Enhanced {

    public static final String MOD_ID = "ae2enhanced";
    public static final String MOD_NAME = "AE2Enhanced";
    public static final String VERSION = "1.8.0.0-beta";

    public static final String CLIENT_PROXY = "com.github.aeddddd.ae2enhanced.proxy.ClientProxy";
    public static final String SERVER_PROXY = "com.github.aeddddd.ae2enhanced.proxy.CommonProxy";

    @Mod.Instance(MOD_ID)
    public static AE2Enhanced instance;

    @SidedProxy(clientSide = CLIENT_PROXY, serverSide = SERVER_PROXY)
    public static CommonProxy proxy;

    public static final Logger LOGGER = LogManager.getLogger(MOD_ID);
    public static SimpleNetworkWrapper network;

    static {
        com.github.aeddddd.ae2enhanced.config.ConfigMigration.ensureCurrentLayout();
    }

    public static final CreativeTabs CREATIVE_TAB = new CreativeTabs(MOD_ID) {
        @Override
        public ItemStack createIcon() {
            return new ItemStack(ItemRegistry.CONFORMAL_CHARGE);
        }
    };

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        ConfigManager.sync(MOD_ID, net.minecraftforge.common.config.Config.Type.INSTANCE);
        RuntimeScopes.startProcess(new ModProcessScope(MOD_ID, VERSION, event.getSide().isServer(),
                com.github.aeddddd.ae2enhanced.config.BootConfig.freeze()));
        ClientPreferences.publish();
        com.github.aeddddd.ae2enhanced.integration.RuntimeIntegrationRegistry.preInit();
        PersonalDimensionManager.registerDimensionType();
        com.github.aeddddd.ae2enhanced.dimension.PresetLoader.copyDefaultPresetToConfigIfMissing();
        GameRegistryManager.initItems();
        ModContent.preInit();
        ModNetwork.init();
        proxy.preInit(event);
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        com.github.aeddddd.ae2enhanced.dimension.PrivateDimensionPermissions.register();
        NetworkRegistry.INSTANCE.registerGuiHandler(instance, new GuiHandler());
        proxy.init(event);

        checkMixinEnvironment();
        com.github.aeddddd.ae2enhanced.integration.RuntimeIntegrationRegistry.init();

        // 注册存储通道：根据外部通道存在性决定是否注册 AE2E 自有通道
        ChannelRegistrationManager.registerChannels();

        // 注册 TII 资源提供者(仅在 TII 存在时加载注册器类,避免无条件引用 TII 类)
        if (com.github.aeddddd.ae2enhanced.integration.terminal.tii.TiiCompat.isLoaded()
                && com.github.aeddddd.ae2enhanced.config.BootConfig.current().integrationEnabled("tii")) {
            com.github.aeddddd.ae2enhanced.integration.terminal.TiiResourceRegistration tiiRegistration =
                    new com.github.aeddddd.ae2enhanced.integration.terminal.TiiResourceRegistration();
            MinecraftForge.EVENT_BUS.register(tiiRegistration);
            tiiRegistration.registerDirect();
        }

        ModContent.init();
        ModRecipes.init();
        ModEventHandler.register();
        MinecraftForge.EVENT_BUS.register(new WirelessChannelTickHandler());
        // 服务器 TPS/tick 耗时采集（/ae2e perf tps,总开关 /ae2e debug perf off）
        // 超维度仓储会话注册表的闲置扫描（会话常驻 + 闲置落盘关闭）
        com.github.aeddddd.ae2enhanced.storage.HyperdimensionalStorageManager.startIdleScanner();
    }

    @Mod.EventHandler
    public void postInit(FMLPostInitializationEvent event) {
        proxy.postInit(event);
    }

    @Mod.EventHandler
    public void serverAboutToStart(FMLServerAboutToStartEvent event) {
        // 世界初始区块在 FMLServerStartingEvent 之前加载，方块实体此时已可能访问 ServerScope 服务
        RuntimeScopes.startServer();
        // 新 scope 在任何区块读取前建立，上一生命周期的 EMC delegate 不得在此期间可见。
        EmcStoragePort.shutdown();
    }

    @Mod.EventHandler
    public void serverStarting(FMLServerStartingEvent event) {
        ServerScope scope = RuntimeScopes.requireServer();
        boolean bound = scope.existingService(EmcStoragePort.Registration.class).isPresent();
        if (!bound) {
            // 新服务器生命周期不复用上一代 delegate；EMC 集成禁用时也在此永久结束旧代。
            EmcStoragePort.shutdown();
            EmcStorage emcStorage =
                    com.github.aeddddd.ae2enhanced.integration.StorageIntegration.createEmcStorage();
            if (emcStorage != null) {
                scope.service(EmcStoragePort.Registration.class,
                        () -> EmcStoragePort.register(emcStorage));
            }
        }
        event.registerServerCommand(new com.github.aeddddd.ae2enhanced.command.CommandAE2Enhanced());
    }

    @Mod.EventHandler
    public void serverStarted(FMLServerStartedEvent event) {
        RuntimeScopes.bindServerSaveRoot(net.minecraftforge.fml.common.FMLCommonHandler.instance()
                .getMinecraftServerInstance().getWorld(0).getSaveHandler().getWorldDirectory().toPath());
        PersonalDimensionManager.onServerStarted(event);
        // 世界加载完成后使处理仓配方索引失效,首次使用时以完整注册表重建
        //（cells/CraftTweaker 等在 init 之后才完成注册,过早构建会漏配方）
        com.github.aeddddd.ae2enhanced.chamber.ChamberRecipeIndex.markDirty();
    }

    @Mod.EventHandler
    public void serverStopping(net.minecraftforge.fml.common.event.FMLServerStoppingEvent event) {
        net.minecraft.server.MinecraftServer server = net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server != null) {
            for (net.minecraft.entity.player.EntityPlayerMP player : server.getPlayerList().getPlayers()) {
                com.github.aeddddd.ae2enhanced.ring.RingManager.discard(player.getUniqueID());
            }
        }
        com.github.aeddddd.ae2enhanced.dimension.rules.PlayerAbilityApplier.clearAll();
        com.github.aeddddd.ae2enhanced.util.TeleportWhitelist.clear();
        com.github.aeddddd.ae2enhanced.ring.CredentialRecoveryTracker.clear();
        com.github.aeddddd.ae2enhanced.util.ServerTickCounter.clear();
        try {
            com.github.aeddddd.ae2enhanced.tile.TileEMCInterface.flushAllPendingOfflineEmc();
            closeServerScope();
        } catch (Throwable throwable) {
            LOGGER.error("[AE2E] serverStopping cleanup failed; shutdown continues", throwable);
        } finally {
            // 即使冲刷或 scope 关闭失败，旧 EMC delegate 也不得活到下一次服务器生命周期。
            EmcStoragePort.shutdown();
        }
    }

    @Mod.EventHandler
    public void serverStopped(net.minecraftforge.fml.common.event.FMLServerStoppedEvent event) {
        // 启动失败或崩溃路径不会触发 serverStopping，此处兜底关闭并释放，避免 scope 泄漏导致下次无法开服
        try {
            RuntimeScopes.currentServer().ifPresent(scope -> {
                try {
                    if (!scope.closed()) {
                        closeServerScope();
                    }
                } catch (Throwable throwable) {
                    LOGGER.error("[AE2E] serverStopped cleanup failed; server shutdown continues", throwable);
                } finally {
                    RuntimeScopes.releaseServer();
                }
            });
        } finally {
            EmcStoragePort.shutdown();
        }
    }

    private static void closeServerScope() {
        RuntimeScopes.stopServer();
        try {
            // 全部超维度仓储会话落盘关闭（WAL 冲刷 + checkpoint），保证关服耐久。
            // 单个会话失败不能阻断其余会话或服务端关服，失败现场保留给下次恢复。
            com.github.aeddddd.ae2enhanced.storage.HyperdimensionalStorageManager.closeAll();
        } catch (Throwable throwable) {
            LOGGER.error("[AE2E] failed to close hyperdimensional storage sessions", throwable);
        } finally {
            try {
                RuntimeScopes.closeServer();
            } finally {
                EmcStoragePort.shutdown();
            }
        }
    }

    private void checkMixinEnvironment() {
        boolean hasMixinBooter = net.minecraftforge.fml.common.Loader.isModLoaded("mixinbooter");
        boolean hasCleanroom = false;
        try {
            Class.forName("com.cleanroommc.common.launch.ActualClassLoader");
            hasCleanroom = true;
        } catch (ClassNotFoundException ignored) {
            try {
                Class.forName("com.cleanroommc.loader.ActualClassLoader");
                hasCleanroom = true;
            } catch (ClassNotFoundException ignored2) {}
        }
        if (!hasMixinBooter && !hasCleanroom) {
            LOGGER.error("[AE2E] ============================================================");
            LOGGER.error("[AE2E] CRITICAL: MixinBooter not detected!");
            LOGGER.error("[AE2E] AE2Enhanced requires MixinBooter on standard Forge environments.");
            LOGGER.error("[AE2E] Without it, all Mixin-based features will be silently disabled");
            LOGGER.error("[AE2E] Please install MixinBooter:");
            LOGGER.error("[AE2E]   https://www.curseforge.com/minecraft/mc-mods/mixinbooter");
            LOGGER.error("[AE2E] ============================================================");
        }
    }
}
