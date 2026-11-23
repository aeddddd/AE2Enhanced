package com.github.aeddddd.ae2enhanced.config;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import net.minecraftforge.common.config.Config;
import net.minecraftforge.common.config.ConfigManager;
import net.minecraftforge.fml.client.event.ConfigChangedEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/**
 * Central configuration for AE2Enhanced.
 * File location: config/ae2enhanced.cfg
 * Changes via in-game Mod Options GUI are applied immediately unless a field is
 * explicitly documented as restart-only (integrations and storage channel providers).
 */
@Config(modid = AE2Enhanced.MOD_ID)
@Config.LangKey("config.ae2enhanced.title")
public class AE2EnhancedConfig {

    @Config.Name("Integrations")
    @Config.Comment({
        "Optional mod integrations. Defaults preserve the current auto-detection behavior.",
        "Changes require a full game/server restart; they never hot-register content."
    })
    public static Integrations integrations = new Integrations();
    @Config.Name("StorageChannels")
    @Config.Comment({
        "Hyperdimensional storage channel switches and provider selection.",
        "Disabled channels keep all on-disk data. Restart is required."
    })
    public static StorageChannels storageChannels = new StorageChannels();

    public static class Integrations {
        @Config.Comment("Enable Mekanism/MekanismEnergistics integration. Default: true")
        public boolean mekanism = true;
        @Config.Comment("Enable Thaumcraft/Thaumic Energistics integration. Default: true")
        public boolean thaumcraft = true;
        @Config.Comment("Enable Flux Applied external energy channel. Default: true")
        public boolean fluxApplied = true;
        @Config.Comment("Enable Botania integration and internal mana support. Default: true")
        public boolean botania = true;
        @Config.Comment("Enable Botania Applie external mana channel. Default: true")
        public boolean botaniaApplie = true;
        @Config.Comment("Enable Astral Sorcery integration. Default: true")
        public boolean astralSorcery = true;
        @Config.Comment("Enable ProjectE integration. Default: true")
        public boolean projecte = true;
        @Config.Comment("Enable TII resource terminal integration. Default: true")
        public boolean tii = true;
        @Config.Comment("Enable FTB team/permission integration. Default: true")
        public boolean ftb = true;
        @Config.Comment({
            "Enable pinyin search in AE2E terminals, mirroring JECH/HECH semantics.",
            "When the pinyin mod (me.towdium.pinin) is installed its matcher is used;",
            "otherwise a bundled table provides the same prefix matching (e.g. 'sh' matches 水).",
            "Disable this to keep terminal search strictly literal. Default: true"
        })
        public boolean pinyinSearch = true;
        @Config.Comment("Enable CraftTweaker integration. Default: true")
        public boolean crafttweaker = true;
    }

    public static class StorageChannels {
        @Config.Comment("Enable the energy channel. Default: true")
        public boolean energy = true;
        @Config.Comment("Enable the mana channel. Default: true")
        public boolean mana = true;
        @Config.Comment("Enable the starlight channel. Default: true")
        public boolean starlight = true;
        @Config.Comment("Enable the gas channel. Default: true")
        public boolean gas = true;
        @Config.Comment("Enable the essentia channel. Default: true")
        public boolean essentia = true;
        @Config.Comment("Enable the EMC channel. Default: true")
        public boolean emc = true;
        @Config.Comment("Energy provider: AUTO, EXTERNAL, or INTERNAL. Default: AUTO")
        public String energyProvider = "AUTO";
        @Config.Comment("Mana provider: AUTO, EXTERNAL, or INTERNAL. Default: AUTO")
        public String manaProvider = "AUTO";
    }

    @Config.Name("Storage")
    @Config.Comment({
        "Persistent storage settings for the Hyperdimensional Storage Nexus.",
        "These values affect server-side I/O behavior and data safety."
    })
    public static Storage storage = new Storage();

    @Config.Name("Render")
    @Config.Comment({
        "Client-side visual settings for the Hyperdimensional Controller TESR.",
        "Only processed on the client; changing them on a dedicated server has no effect."
    })
    public static Render render = new Render();

    @Config.Name("BlackHole")
    @Config.Comment({
        "Event-horizon behavior for Micro Singularity black holes.",
        "Controls whether entities inside the 3x3x3 horizon take damage."
    })
    public static BlackHole blackHole = new BlackHole();

    @Config.Name("Chamber")
    @Config.Comment({
        "Singularity Processing Chamber settings.",
        "Energy buffer is Integer.MAX_VALUE FE; these control consumption."
    })
    public static Chamber chamber = new Chamber();

    @Config.Name("AssemblyHub")
    @Config.Comment({
        "Supercausal Assembly Hub settings.",
        "Every settled crafting operation is billed in FE: per-tick demand = crafts x",
        "energyPerCraft, capped at energyCapPerTick (2.1G FE by default). Crafts beyond",
        "the cap are not charged extra, so a maxed parallel card cannot drain an",
        "unbounded amount of energy per tick. Each Energy Optimization Module halves",
        "the price, and a full stack (5) makes crafting completely free.",
        "Energy is only metered: it never throttles or blocks crafting."
    })
    public static AssemblyHub assemblyHub = new AssemblyHub();

    @Config.Name("Crafting")
    @Config.Comment({
        "Supercausal Computation Core crafting engine settings.",
        "Affects parallel limit, order scheduling, and batch behavior."
    })
    public static Crafting crafting = new Crafting();

    @Config.Name("Cpu")
    @Config.Comment({
        "Native CPU execution semantics. UNLIMITED removes the corresponding vanilla quota;",
        "VANILLA restores it. BATCHED enables aggregated dispatch; VANILLA restores direct dispatch."
    })
    public static Cpu cpu = new Cpu();

    @Config.Name("WirelessChannel")
    @Config.Comment({
        "Wireless Channel System settings.",
        "Controls cross-dimension behavior, range, and transmitter power draw."
    })
    public static WirelessChannel wirelessChannel = new WirelessChannel();

    @Config.Name("ChannelPathing")
    @Config.Comment({
        "Experimental fast channel pathing algorithm settings.",
        "Ported from AE2 PR #8285: hierarchical BFS + iterative DFS.",
        "Requires manual command to enable. May change channel assignment in edge cases."
    })
    public static ChannelPathing channelPathing = new ChannelPathing();

    @Config.Name("Diagnostics")
    @Config.Comment({
        "Diagnostics & performance analysis tool settings."
    })
    public static Diagnostics diagnostics = new Diagnostics();

    @Config.Name("Guide")
    @Config.Comment({
        "In-game guide settings.",
        "Client-side only; controls the guide GUI and the 'hold G to show guide' hotkey."
    })
    public static Guide guide = new Guide();

    @Config.Name("DisplayWall")
    @Config.Comment({
        "Statistics Display Wall settings.",
        "Controls power draw and client-side render distance."
    })
    public static DisplayWall displayWall = new DisplayWall();

    public static class DisplayWall {

        @Config.Comment({
            "Idle power draw per screen panel block (AE/t).",
            "Total = width x height x this value. Default: 2.0"
        })
        @Config.RangeDouble(min = 0.0, max = 1000.0)
        public double powerPerBlock = 2.0;

        @Config.Comment({
            "Client-side max render distance of the screen TESR (blocks).",
            "Default: 128"
        })
        @Config.RangeInt(min = 16, max = 512)
        public int renderDistance = 128;
    }

    public static class Diagnostics {

        @Config.Comment({
            "Permission level required for /ae2e perf and /ae2e plan.",
            "0 = everyone, 2 = OP only. Default: 0"
        })
        @Config.RangeInt(min = 0, max = 4)
        public int analysisPermissionLevel = 0;
    }

    public static class Guide {

        @Config.Comment({
            "Enable the in-game guide system (page loading, hold-G hotkey, guide GUI).",
            "Default: true"
        })
        public boolean enabled = true;

        @Config.Comment({
            "Color theme of the guide GUI.",
            "Valid values: vscode-dark (VS Code Dark+), github-light (GitHub Light),",
            "dracula (Dracula), nord (Nord).",
            "Default: vscode-dark"
        })
        public String theme = "vscode-dark";
    }

    @Config.Name("Terminal")
    @Config.Comment({
        "Omni Terminal settings."
    })
    public static Terminal terminal = new Terminal();

    @Config.Name("CraftingDisplay")
    @Config.Comment({
        "Crafting plan / crafting CPU status GUI display settings.",
        "Client-side only; stores the player's preferred sort modes.",
        "Changed in-game via the sort button in each GUI."
    })
    public static CraftingDisplay craftingDisplay = new CraftingDisplay();

    @Config.Name("OmniTool")
    @Config.Comment({
        "Advanced ME Omni Tool settings."
    })
    public static OmniTool omniTool = new OmniTool();

    @Config.Name("SmartPattern")
    @Config.Comment({
        "Smart Pattern Interface settings.",
        "Controls recipe query limits, blacklist, and overload protection."
    })
    public static SmartPattern smartPattern = new SmartPattern();

    @Config.Name("CentralInterface")
    @Config.Comment({
        "Central ME Interface settings."
    })
    public static CentralInterface centralInterface = new CentralInterface();

    @Config.Name("MemoryCard")
    @Config.Comment({
        "Universal Memory Card settings.",
        "Controls network binding behavior and vanilla container support."
    })
    public static MemoryCard memoryCard = new MemoryCard();

    @Config.Name("Thaumcraft")
    @Config.Comment({
        "Thaumcraft automation settings for the Central ME Interface."
    })
    public static Thaumcraft thaumcraft = new Thaumcraft();

    @Config.Name("Collector")
    @Config.Comment({
        "Advanced ME Collector settings."
    })
    public static Collector collector = new Collector();

    @Config.Name("Recycler")
    @Config.Comment({
        "ME Network Recycler settings."
    })
    public static Recycler recycler = new Recycler();

    @Config.Name("Energy")
    @Config.Comment({
        "RF energy bridge settings.",
        "Controls the behavior of RF Access Node when adjacent to creative energy sources."
    })
    public static Energy energy = new Energy();

    @Config.Name("Mana")
    @Config.Comment({
        "Botania Mana bridge settings for Mana Access Node."
    })
    public static Mana mana = new Mana();

    @Config.Name("Starlight")
    @Config.Comment({
        "Astral Sorcery Starlight bridge settings for Starlight Access Node."
    })
    public static Starlight starlight = new Starlight();

    @Config.Name("EMCInterface")
    @Config.Comment({
        "ProjectE EMC Interface settings."
    })
    public static EMCInterface emcInterface = new EMCInterface();

    @Config.Name("PersonalDimension")
    @Config.Comment({
        "Personal dimension settings."
    })
    public static PersonalDimension personalDimension = new PersonalDimension();

    @Config.Name("NetworkLinkRing")
    @Config.Comment({
        "Advanced Network Link Ring settings.",
        "All RF costs are charged from the bound ME network first,",
        "then from the ring's internal RF buffer."
    })
    public static Ring ring = new Ring();

    public static class Ring {

        @Config.Comment({
            "RF cost multiplier per tier. All ring energy costs are multiplied",
            "by the multiplier of the ring's tier (lower tiers are less efficient).",
            "Default: Tier I = 3.0, Tier II = 2.0, Tier III = 1.5, Ascended = 1.0"
        })
        @Config.RangeDouble(min = 0.1, max = 100.0)
        public double tier1CostMultiplier = 3.0;
        @Config.RangeDouble(min = 0.1, max = 100.0)
        public double tier2CostMultiplier = 2.0;
        @Config.RangeDouble(min = 0.1, max = 100.0)
        public double tier3CostMultiplier = 1.5;
        @Config.RangeDouble(min = 0.1, max = 100.0)
        public double ascendedCostMultiplier = 1.0;

        @Config.Comment({
            "Cooldown (ticks) after a Tier III ring blocks a lethal hit.",
            "During the cooldown the ring cannot block lethal damage again.",
            "Ascended rings have no cooldown. 20 ticks = 1 second.",
            "Range: 0 ~ 72000, Default: 1200 (60s)"
        })
        @Config.RangeInt(min = 0, max = 72000)
        public int deathBlockCooldownTicks = 1200;

        @Config.Comment({
            "Enable the tier upgrade recipes (Tier I -> II -> III using late-game",
            "mod materials). Disable to gate progression via other means.",
            "Default: true"
        })
        public boolean enableTierRecipes = true;

        @Config.Comment({
            "Internal RF buffer size of the ring.",
            "Range: 1000000 ~ 2147483647, Default: 2100000000 (2.1G)"
        })
        @Config.RangeInt(min = 1000000, max = Integer.MAX_VALUE)
        public int internalBufferSize = 2100000000;

        @Config.Comment({
            "RF pulled from the bound network per tick to recharge the internal buffer.",
            "Range: 0 ~ 2147483647, Default: 100000"
        })
        @Config.RangeInt(min = 0, max = Integer.MAX_VALUE)
        public int networkRechargePerTick = 100000;

        @Config.Comment({
            "RF per tick while flight is active.",
            "Range: 0 ~ 10000000, Default: 500"
        })
        @Config.RangeInt(min = 0, max = 10000000)
        public int flightCostPerTick = 500;

        @Config.Comment({
            "RF per tick while force flight (ascended) is active.",
            "Range: 0 ~ 10000000, Default: 2000"
        })
        @Config.RangeInt(min = 0, max = 10000000)
        public int forceFlightCostPerTick = 2000;

        @Config.Comment({
            "RF per tick while wall phasing (no-clip) is active.",
            "Range: 0 ~ 10000000, Default: 1000"
        })
        @Config.RangeInt(min = 0, max = 10000000)
        public int wallPhaseCostPerTick = 1000;

        @Config.Comment({
            "RF per tick while night vision is active.",
            "Range: 0 ~ 1000000, Default: 10"
        })
        @Config.RangeInt(min = 0, max = 1000000)
        public int nightVisionCostPerTick = 10;

        @Config.Comment({
            "RF per tick for permanent saturation (ascended).",
            "Range: 0 ~ 1000000, Default: 50"
        })
        @Config.RangeInt(min = 0, max = 1000000)
        public int saturationCostPerTick = 50;

        @Config.Comment({
            "RF cost per 1 HP (half heart) healed.",
            "Range: 1 ~ 2147483647, Default: 10000"
        })
        @Config.RangeInt(min = 1, max = Integer.MAX_VALUE)
        public int healCostPerPoint = 10000;

        @Config.Comment({
            "Maximum HP healed per tick in auto-heal mode.",
            "Range: 1 ~ 1000, Default: 10"
        })
        @Config.RangeInt(min = 1, max = 1000)
        public int healMaxPerTick = 10;

        @Config.Comment({
            "RF cost per potion effect removed.",
            "Range: 0 ~ 2147483647, Default: 5000"
        })
        @Config.RangeInt(min = 0, max = Integer.MAX_VALUE)
        public int potionRemoveCost = 5000;

        @Config.Comment({
            "RF cost per point of lethal overflow damage blocked (base ring).",
            "Range: 1 ~ 2147483647, Default: 1000"
        })
        @Config.RangeInt(min = 1, max = Integer.MAX_VALUE)
        public int blockCostPerOverflowPoint = 1000;

        @Config.Comment({
            "RF cost per point of damage blocked by the ascended ring's",
            "100% physical/magic resistance.",
            "Range: 0 ~ 2147483647, Default: 100"
        })
        @Config.RangeInt(min = 0, max = Integer.MAX_VALUE)
        public int ascendedBlockCostPerPoint = 100;

        @Config.Comment({
            "RF cost for each blocked force-kill-level interception",
            "(event-bypassing damage / direct health write / forced death).",
            "If the ring cannot pay, the interception fails and the player dies.",
            "Range: 0 ~ 2147483647, Default: 1000000"
        })
        @Config.RangeInt(min = 0, max = Integer.MAX_VALUE)
        public int strongKillBlockCost = 1000000;

        @Config.Comment({
            "Per-second RF consumption cap for healing (protection for the player's",
            "energy storage). Above the cap, healing CONTINUES but no further RF",
            "is charged. Default: 2147483647 (effectively unlimited)."
        })
        public int healMaxRfPerSecond = Integer.MAX_VALUE;

        @Config.Comment({
            "Per-second RF consumption cap for damage blocking. Above the cap,",
            "blocking CONTINUES but no further RF is charged.",
            "Default: 2147483647 (effectively unlimited)."
        })
        public int blockMaxRfPerSecond = Integer.MAX_VALUE;

        @Config.Comment({
            "Maximum reach distance configurable on the ring (blocks).",
            "Range: 5.0 ~ 64.0, Default: 32.0"
        })
        @Config.RangeDouble(min = 5.0, max = 64.0)
        public double maxReachDistance = 32.0;

        @Config.Comment({
            "Maximum walk/fly speed percentage configurable on the ring",
            "(100 = vanilla default).",
            "Range: 100 ~ 4000, Default: 800"
        })
        @Config.RangeInt(min = 100, max = 4000)
        public int maxSpeedPercent = 800;

        @Config.Comment({
            "Maximum jump height percentage configurable on the ring.",
            "Range: 100 ~ 2000, Default: 500"
        })
        @Config.RangeInt(min = 100, max = 2000)
        public int maxJumpPercent = 500;

        @Config.Comment({
            "Enable the ring ascension recipe (ring + permanent constrained",
            "micro singularity, repeat 16 times).",
            "Default: true"
        })
        public boolean enableAscendRecipe = true;
    }

    public static class PersonalDimension {
        @Config.Comment({
            "Path to the floor preset file.",
            "Can be an absolute file path, a path relative to the config folder,",
            "or an asset path like assets/ae2enhanced/presets/personal_dimension_floor.json."
        })
        public String presetPath = "ae2enhanced/personal_dimension_floor.json";

        @Config.Comment({
            "Y level of the floor in the personal dimension.",
            "Range: 1 ~ 250, Default: 64"
        })
        @Config.RangeInt(min = 1, max = 250)
        public int floorY = 64;

        @Config.Comment({
            "Y level where players enter the personal dimension.",
            "Range: 2 ~ 255, Default: 65"
        })
        @Config.RangeInt(min = 2, max = 255)
        public int entryY = 65;

        @Config.Comment({
            "Radius in chunks around the entry point for a floor repaint task.",
            "Unloaded chunks resume when loaded instead of being force-loaded.",
            "Range: 0 ~ 64, Default: 16"
        })
        @Config.RangeInt(min = 0, max = 64)
        public int repaintRadiusChunks = 16;

        @Config.Comment({
            "Maximum loaded chunks repainted per server tick and per dimension.",
            "All world and lighting writes run on the server main thread.",
            "Range: 1 ~ 16, Default: 2"
        })
        @Config.RangeInt(min = 1, max = 16)
        public int repaintChunksPerTick = 2;
    }

    public static class Storage {
        @Config.Comment({
            "Auto-flush interval for the external .dat storage file (seconds).",
            "Lower values reduce data loss risk on crash but increase disk I/O.",
            "Higher values improve performance but may lose up to this many seconds of changes.",
            "WARNING: Extremely high values (e.g. > 3600) may result in significant",
            "data loss if the server crashes before the next flush.",
            "Range: 1 ~ 86400, Default: 5"
        })
        @Config.RangeInt(min = 1, max = 86400)
        public int flushIntervalSeconds = 5;

        @Config.Comment({
            "Full-scan interval for the AE2 NetworkMonitor cache reconciliation (ticks).",
            "The Hyperdimensional Storage Nexus uses postAlterationOfStoredItems() for",
            "real-time incremental updates. This full scan is ONLY a safety net to correct",
            "any cache drift that may occur under extreme edge cases (e.g. chunk load/unload",
            "races, network splits, or AE2-UEL internal inconsistencies).",
            "",
            "Set to 0 to disable the safety-net scan entirely. If you observe ME terminals",
            "showing stale or incorrect item counts, try lowering this value. If performance",
            "is critical and terminals remain accurate, raise it or set to 0.",
            "",
            "WARNING: Values below 100 (5 seconds) defeat the purpose and may reintroduce",
            "the lag caused by excessive forceUpdate() calls. The default of 200 ticks",
            "(10 seconds) provides a reasonable balance between correctness and performance.",
            "Range: 0 ~ 72000, Default: 200 (10 seconds)"
        })
        @Config.RangeInt(min = 0, max = 72000)
        public int monitorFullScanIntervalTicks = 200;

        @Config.Comment({
            "Idle time (seconds) before a dirty storage section is checkpointed into its",
            "base snapshot file. Changes are always written to the WAL immediately (every",
            "tick); the checkpoint only compacts the WAL into the base snapshot when the",
            "section has been quiet for this long.",
            "Range: 1 ~ 86400, Default: 5"
        })
        @Config.RangeInt(min = 1, max = 86400)
        public int checkpointIdleSeconds = 5;

        @Config.Comment({
            "WAL size threshold (bytes) that forces a checkpoint even while the section",
            "is busy. Prevents unbounded WAL growth under continuous automation load.",
            "Range: 1048576 ~ 1073741824, Default: 33554432 (32 MB)"
        })
        @Config.RangeInt(min = 1048576, max = 1073741824)
        public int walCheckpointThresholdBytes = 33554432;

        @Config.Comment({
            "How long (seconds) an idle Hyperdimensional Storage session (file + adapters",
            "+ search indexes) stays resident after its chunk unloads. Resident sessions make",
            "re-entering the area free (no disk reload, no index rebuild); idle sessions past",
            "this timeout are flushed to disk and closed to free memory.",
            "NOTE: On HDD installs, frequent close/reopen cycles cause noticeable stalls;",
            "a larger value (e.g. 1800) keeps sessions resident longer and avoids reloads.",
            "Range: 10 ~ 86400, Default: 1800"
        })
        @Config.RangeInt(min = 10, max = 86400)
        public int sessionIdleCloseSeconds = 1800;
    }

    public static class Render {
        @Config.Comment({
            "Enable the holographic tesseract renderer above the Hyperdimensional Controller.",
            "If false, the spinning wireframe cube, rings, and core are completely skipped.",
            "Useful for low-end GPUs or when many controllers are visible.",
            "Default: true"
        })
        public boolean enableHyperdimensionalRenderer = true;

        @Config.Comment({
            "Maximum camera-to-structure distance (in blocks) at which the hologram is drawn.",
            "Beyond this distance the TESR returns early, saving FPS.",
            "WARNING: Very high values may cause FPS drops when many controllers",
            "are loaded, as the TESR will render at extreme distances.",
            "Range: 8 ~ 2147483647, Default: 64"
        })
        @Config.RangeInt(min = 8, max = Integer.MAX_VALUE)
        public int renderDistance = 64;

        @Config.Comment({
            "Enable the custom GLSL shader path for black hole rendering",
            "(assembly hub and micro singularity).",
            "If disabled, or if the shader fails to compile, or if OptiFine",
            "is detected, rendering falls back to the fixed-function halo style.",
            "Default: true"
        })
        public boolean enableBlackHoleShader = true;

        @Config.Comment({
            "Force compatibility mode: never use custom shaders even if available.",
            "Use this if you experience rendering glitches with other mods.",
            "Default: false"
        })
        public boolean forceCompatibilityMode = false;

        @Config.Comment({
            "Dynamic intensity multiplier for the black hole shader effect",
            "(accretion disk brightness, jet length, shell glow).",
            "Range: 0.1 ~ 2.0, Default: 1.0"
        })
        @Config.RangeDouble(min = 0.1, max = 2.0)
        public double blackHoleShaderIntensity = 1.0;
    }

    public static class Chamber {

        @Config.Comment({
            "Total FE consumed per recipe batch. Per-tick draw = energyPerBatch x batches / job ticks,",
            "so capacity cards (8x job time) dilute the per-tick cost.",
            "Range: 1 ~ 2147483647, Default: 16384"
        })
        @Config.RangeInt(min = 1, max = Integer.MAX_VALUE)
        public int energyPerBatch = 16384;

        @Config.Comment({
            "Whether the Singularity Processing Chamber requires an ME channel",
            "to inject outputs into the network. Disable for channel-less operation.",
            "Default: true"
        })
        public boolean requireChannel = true;
    }

    public static class AssemblyHub {

        @Config.Comment({
            "FE billed per settled crafting operation (one craft).",
            "Per-tick demand = crafts settled that tick x energyPerCraft.",
            "Each Energy Optimization Module halves it; a full stack (5) makes it free.",
            "Payments come from the FE stored in the ME network (energy channel) first,",
            "then from the AE energy grid at 1 AE = 2 FE.",
            "Range: 1 ~ 2147483647, Default: 1"
        })
        @Config.RangeInt(min = 1, max = Integer.MAX_VALUE)
        public int energyPerCraft = 1;

        @Config.Comment({
            "Rated power ceiling of the hub (FE per tick, 2.1G = 2147483647).",
            "Demand never exceeds this: crafts beyond the ceiling are not charged extra,",
            "so infinite parallel cards cannot drain unbounded energy per tick.",
            "Range: 1 ~ 2147483647, Default: 2147483647"
        })
        @Config.RangeInt(min = 1, max = Integer.MAX_VALUE)
        public int energyCapPerTick = Integer.MAX_VALUE;
    }

    /** DAG 计划引擎模式(kill-switch). */
    public enum DagPlannerMode {
        /** 关闭:原生递归 + 特殊求解器. */
        OFF,
        /** 旧配置名的读取兼容；行为同 DEFAULT，不再先跑原生或自动回落。 */
        @Deprecated
        FALLBACK,
        /** 默认:一切非特殊根请求直接走 DAG 引擎,其内部按需回落原生. */
        DEFAULT
    }

    public static class Cpu {
        @Config.Comment("UNLIMITED ignores native byte capacity on submission; VANILLA restores it.")
        public String capacityMode = "UNLIMITED";
        @Config.Comment("UNLIMITED ignores coprocessor and usedOps quotas; VANILLA restores them.")
        public String speedMode = "UNLIMITED";
        @Config.Comment("BATCHED enables aggregate dispatch and failure cooldown; VANILLA restores direct dispatch.")
        public String dispatchMode = "BATCHED";
    }

    public static class Crafting {
        @Config.Comment({
            "Maximum parallel crafting limit for the Computation Core.",
            "The actual limit is the smaller of this value and the structure-derived limit.",
            "WARNING: Extremely high values may cause lag, memory pressure, or",
            "integer overflow in internal calculations. Use with caution.",
            "Range: 1 ~ 2147483647, Default: 16384"
        })
        @Config.RangeInt(min = 1, max = Integer.MAX_VALUE)
        public int maxParallel = 16384;

        @Config.Comment({
            "Maximum number of concurrently active crafting orders.",
            "Each order consumes parallel from the pool; excess orders queue.",
            "WARNING: Very high values increase memory usage and scheduling overhead.",
            "Range: 1 ~ 2147483647, Default: 8"
        })
        @Config.RangeInt(min = 1, max = Integer.MAX_VALUE)
        public int maxActiveOrders = 8;

        @Config.Comment({
            "Enable special crafting plan support (self-referencing and cyclic",
            "productive recipes such as A+2B -> 2A or A -> 2B, B -> A).",
            "Uses a closed-form solver instead of the vanilla per-craft expansion",
            "that would hang on such recipes. Plans are executed exclusively on",
            "Supercausal Computation Core CPUs.",
            "Toggle at runtime with: /ae2e specialcrafting <enable|disable|status>",
            "Default: true"
        })
        public boolean specialCrafting = true;

        @Config.Comment({
            "DAG crafting plan engine mode:",
            "OFF = vanilla recursive tree + special solver only;",
            "FALLBACK = vanilla first, DAG re-computes when vanilla reports missing;",
            "DEFAULT = all non-special requests go through the DAG engine;",
            "failures are UNRESOLVED and never fall back to vanilla automatically.",
            "Default: DEFAULT"
        })
        public DagPlannerMode dagPlannerMode = DagPlannerMode.DEFAULT;

        @Config.Comment({
            "Time budget (milliseconds) for the special-recipe detector, which runs",
            "on the SERVER THREAD when a crafting job is requested. If cycle analysis",
            "exceeds this budget, that request conservatively skips special routing and",
            "falls back to the DAG/vanilla path (same behavior as a non-special request,",
            "never wrong). Prevents server watchdog timeouts on networks with very",
            "large cyclic recipe components (analysis is O(n^3) big-integer math).",
            "Range: 10 ~ 60000, Default: 1000"
        })
        @Config.RangeInt(min = 10, max = 60000)
        public int specialDetectorBudgetMs = 1000;

        @Config.Comment({
            "Time budget (milliseconds) for the VANILLA fallback crafting calculation",
            "when the DAG/special planners decline a request. Vanilla recursive",
            "calculation on pathological plans (tens of thousands of nodes times large",
            "amounts) can grind indefinitely, and mods like RandomComplement block the",
            "server thread on the calculation future - together this triggers the",
            "server watchdog. On budget expiry the calculation is aborted and the plan",
            "is pinned to simulation state (cannot be submitted).",
            "Set below your server watchdog max-tick-time.",
            "Range: 1000 ~ 600000, Default: 30000"
        })
        @Config.RangeInt(min = 1000, max = 600000)
        public int nativeCalcBudgetMs = 30000;

        @Config.Comment({
            "Wall-clock budget (milliseconds) for solving ONE cycle boundary inside a",
            "DAG plan. Vanilla batch simulation degrades to a per-unit loop with a full",
            "inventory snapshot per unit on multi-producer subtrees; on pathological",
            "modpack webs a single boundary solve can burn the entire job budget",
            "(observed 20-35s). On expiry the boundary is treated as unsolvable and the",
            "plan is recompiled cycle-blind (truthful missing-materials report).",
            "Range: 200 ~ 30000, Default: 1500"
        })
        @Config.RangeInt(min = 200, max = 30000)
        public int cycleBoundarySolveBudgetMs = 1500;

        @Config.Comment({
            "Maximum number of DAG plan graph nodes before the DAG planner declines",
            "and falls back to vanilla calculation. Large modpack autocrafting orders",
            "can legitimately exceed 100k distinct items; the planner is linear in",
            "graph size (~1s per 100k nodes on the calculation thread).",
            "Range: 10000 ~ 2000000, Default: 300000"
        })
        @Config.RangeInt(min = 10000, max = 2000000)
        public int dagMaxNodes = 300000;
    }

    public static class CraftingDisplay {

        @Config.Comment({
            "Sort mode of the craft confirm (plan) GUI item list.",
            "Valid values: MISSING_FIRST, TOTAL_DESC, TO_CRAFT_DESC, SPECIAL_FIRST.",
            "Default: MISSING_FIRST"
        })
        public String confirmSortMode = "MISSING_FIRST";

        @Config.Comment({
            "Sort mode of the crafting CPU status GUI item list.",
            "Valid values: ACTIVE_FIRST, DURATION_DESC, TOTAL_DESC.",
            "Default: ACTIVE_FIRST"
        })
        public String cpuSortMode = "ACTIVE_FIRST";
    }

    public static class Terminal {
        /** repo 模块允许的最小/最大列数（与客户端 {@code RepoPanel} 的钳制范围一致）。 */
        public static final int REPO_MIN_COLUMNS = 9;
        public static final int REPO_MAX_COLUMNS = 26;

        @Config.Comment({
            "Maximum number of stored item types before disabling fuzzy @ mod search.",
            "When the network stores more than this many distinct item types,",
            "@ prefix search will only match exact modId instead of scanning",
            "all modIds with contains(). This prevents severe lag on huge networks.",
            "Set to 0 to always allow fuzzy @ search regardless of size.",
            "Range: 0 ~ 2147483647, Default: 5000"
        })
        @Config.RangeInt(min = 0, max = Integer.MAX_VALUE)
        public int modSearchFuzzyThreshold = 5000;

        @Config.Comment({
            "GUI sync flood control: when a terminal / crafting-CPU status GUI has",
            "more than this many pending changed item types, the per-tick inventory",
            "update packet flush is throttled to once every guiSyncFloodIntervalTicks",
            "ticks. During huge crafting orders thousands of item types change per",
            "tick and the vanilla per-tick flush floods the network connection,",
            "starving movement packets (player position rubber-banding).",
            "Marks accumulate while throttled so no data is lost.",
            "Set to 0 to disable throttling (vanilla behavior).",
            "Range: 0 ~ 2147483647, Default: 512"
        })
        @Config.RangeInt(min = 0, max = Integer.MAX_VALUE)
        public int guiSyncFloodThreshold = 512;

        @Config.Comment({
            "Flush interval (in ticks) used while GUI sync flood control is active.",
            "Range: 2 ~ 100, Default: 5"
        })
        @Config.RangeInt(min = 2, max = 100)
        public int guiSyncFloodIntervalTicks = 5;

        @Config.Comment({
            "Debounce (milliseconds) for full rebuilds of the server-side sorted item",
            "list used by the Omni Terminal. Under heavy automation the list is marked",
            "dirty every tick; without debounce every page flip triggers a full O(N log N)",
            "rebuild on the server thread. Within the window the previous list is reused",
            "(display-only staleness; counts are always read live).",
            "Set to 0 to disable debounce (always rebuild).",
            "Range: 0 ~ 60000, Default: 200"
        })
        @Config.RangeInt(min = 0, max = 60000)
        public int terminalRebuildDebounceMs = 200;

        @Config.Comment({
            "Maximum column count of the storage repo module in the spliced terminal.",
            "The repo module derives its column count from its own content width",
            "(one column per 18 pixels, clamped to [9, maxRepoColumns]), so resizing the",
            "panel changes how many items are shown per row.",
            "Higher values mean wider panels and larger paged requests.",
            "Range: 9 ~ 26, Default: 26"
        })
        @Config.RangeInt(min = REPO_MIN_COLUMNS, max = REPO_MAX_COLUMNS)
        public int maxRepoColumns = REPO_MAX_COLUMNS;

        @Config.Comment({
            "DEV ONLY: spliced terminal (GUI 15) self-check harness.",
            "When enabled on a client that hosts its own world (single player /",
            "integrated server), logging in makes the harness",
            "  1) place a 4-block AE2 network next to the player",
            "     (creative energy cell, ME drive with a 64k cell, security station,",
            "      wireless access point) and fill the cell with test items,",
            "  2) give the player a charged + linked Omni Wireless Terminal and a",
            "     charged + linked deprecated Omni Wireless Terminal,",
            "  3) open the spliced terminal GUI through the real right-click path,",
            "  4) type 'iron' into the search box, scroll the repo and cycle the sort",
            "     order, then write SPLICED_TERM_HARNESS_DONE to the log.",
            "It writes blocks and inventory contents into whatever world you log",
            "into, so keep it disabled outside development. Default: false",
            "(The player used for the run is the one who logs in first.)"
        })
        public boolean splicedTerminalTestHarness = false;

        @Config.Comment({
            "DEV ONLY: auto-join an integrated (single player) world for the spliced",
            "terminal harness (A table). Needs splicedTerminalTestHarness = true as well.",
            "After a few seconds on the main menu the client calls",
            "Minecraft.launchIntegratedServer for the 'New World' save (folder",
            "'New World-'; if that folder is missing the world is created as",
            "creative + cheats from the same WorldSettings), so the A table can run",
            "without any OS-level mouse input. While this switch is on, the",
            "dedicated-server auto-connect is skipped: the two are the A and E",
            "entries and cannot both apply. A missing/unreadable/occupied save is",
            "logged and skipped instead of failing the main menu. Default: false"
        })
        public boolean splicedTerminalHarnessAutoWorld = false;
    }

    public static class OmniTool {
        @Config.Comment({
            "Enable the Chaos Core upgrade recipe for the Advanced ME Omni Tool.",
            "Requires Draconic Evolution to be loaded. When disabled, the recipe",
            "is not registered and players cannot craft the Chaos Core upgrade.",
            "Default: true"
        })
        public boolean enableChaosCoreUpgrade = true;

        @Config.Comment({
            "Enable the Bedrock Breaker upgrade recipe for the Advanced ME Omni Tool.",
            "When enabled, players can craft the Omni Tool with Bedrock to break",
            "all unbreakable blocks (block hardness < 0).",
            "Default: true"
        })
        public boolean enableBedrockBreakerUpgrade = true;

        @Config.Comment({
            "Maximum blink (teleport) distance in blocks for Travel Mode.",
            "Players can configure a shorter distance in-game, but cannot exceed this value.",
            "Range: 1 ~ 1000, Default: 256"
        })
        @Config.RangeInt(min = 1, max = 1000)
        public int maxBlinkDistance = 256;

        @Config.Comment({
            "Maximum break cooldown in ticks for Universal Mode.",
            "Players can configure a shorter cooldown in-game, but cannot exceed this value.",
            "Range: 0 ~ 200, Default: 5"
        })
        @Config.RangeInt(min = 0, max = 200)
        public int maxBreakCooldown = 5;

        @Config.Comment({
            "Base attack damage dealt by the Omni Tool in normal mode.",
            "This bypasses armor and damage events (true damage).",
            "Range: 0.0 ~ 10000.0, Default: 6.0"
        })
        @Config.RangeDouble(min = 0.0, max = 10000.0)
        public double baseAttackDamage = 6.0;

        @Config.Comment({
            "Allow blink (teleport) to phase through walls in Travel Mode.",
            "When disabled, the player stops at the first solid block hit.",
            "Default: true"
        })
        public boolean enableWallPhase = true;

        @Config.Comment({
            "Blacklist of block registry names that the Advanced ME Omni Tool cannot break.",
            "Format: modid:blockname (e.g. minecraft:bedrock).",
            "Default: empty (all blocks are breakable by default)."
        })
        public String[] breakableBlacklist = {};

        @Config.Comment({
            "Maximum enchantment level that can be configured on the Advanced ME Omni Tool.",
            "Applies to enchantments imported from enchanted books.",
            "Range: 1 ~ 32767, Default: 255"
        })
        @Config.RangeInt(min = 1, max = Short.MAX_VALUE)
        public int maxEnchantmentLevel = 255;

        @Config.Comment({
            "Ticks a force-killed living target stays in the termination window.",
            "The window re-asserts the terminal state when another mod cancels the death",
            "event or restores health. Range: 1 ~ 200, Default: 40 (2 seconds)."
        })
        @Config.RangeInt(min = 1, max = 200)
        public int forceKillReassertTicks = 40;

        @Config.Comment({
            "Maximum number of concurrent termination records. The oldest record is",
            "dropped when the limit is reached. Range: 1 ~ 1024, Default: 64."
        })
        @Config.RangeInt(min = 1, max = 1024)
        public int forceKillMaxPending = 64;

        @Config.Comment({
            "Maximum termination records processed per server tick.",
            "Range: 1 ~ 256, Default: 8."
        })
        @Config.RangeInt(min = 1, max = 256)
        public int forceKillTickBudget = 8;

        @Config.Comment({
            "Block entities of the same runtime class spawning near a terminated",
            "target for a short window (death-time substitute guard).",
            "Default: true"
        })
        public boolean forceKillSubstituteGuard = true;

        @Config.Comment({
            "Radius in blocks for the death-time substitute guard.",
            "Range: 0.0 ~ 64.0, Default: 8.0"
        })
        @Config.RangeDouble(min = 0.0, max = 64.0)
        public double forceKillSubstituteRadius = 8.0;

        @Config.Comment({
            "Ticks the death-time substitute guard stays active.",
            "Range: 0 ~ 200, Default: 20 (1 second)."
        })
        @Config.RangeInt(min = 0, max = 200)
        public int forceKillSubstituteWindowTicks = 20;

        @Config.Comment({
            "Health re-assert attempts for force-killed players. Players cannot be",
            "removed through the isDead flag, so the window retries the terminal",
            "health write a bounded number of times. Range: 0 ~ 20, Default: 5."
        })
        @Config.RangeInt(min = 0, max = 20)
        public int forceKillPlayerReasserts = 5;

        @Config.Comment({
            "Allow force-kill effects to terminate players. Disable on servers where",
            "player termination must remain a normal vanilla death. Default: true"
        })
        public boolean forceKillPlayers = true;
    }

    public static class WirelessChannel {
        @Config.Comment({
            "Allow wireless channel transmitters to connect across dimensions.",
            "If false, transmitters and receivers must be in the same dimension.",
            "Default: true"
        })
        public boolean crossDimension = true;

        @Config.Comment({
            "Maximum range (in blocks) between a transmitter and receiver.",
            "Set to 0 for infinite range (same dimension only).",
            "WARNING: Extremely large ranges may cause chunk loading issues",
            "or unexpected behavior with cross-dimension connections.",
            "Range: 0 ~ 2147483647, Default: 0"
        })
        @Config.RangeInt(min = 0, max = Integer.MAX_VALUE)
        public int maxRange = 0;

        @Config.Comment({
            "Power draw (AE/t) for an active wireless channel transmitter.",
            "WARNING: Very high power draw may exceed your network generation",
            "capacity and cause devices to shut down.",
            "Range: 1 ~ 2147483647, Default: 512"
        })
        @Config.RangeInt(min = 1, max = Integer.MAX_VALUE)
        public int transmitterPower = 512;

        @Config.Comment({
            "Extra upgrade slots added to all AE2 devices (Parts and Tiles).",
            "This compensates for the channel receiver card occupying a slot.",
            "WARNING: Excessive values may cause GUI overflow or rendering",
            "issues since upgrade slot positions are fixed in AE2 GUIs.",
            "Range: 0 ~ 2147483647, Default: 2"
        })
        @Config.RangeInt(min = 0, max = Integer.MAX_VALUE)
        public int extraUpgradeSlots = 2;

        @Config.Comment({
            "Interval (in ticks) for automatic wireless channel connection validation.",
            "The system scans all cached wireless connections and destroys stale ones.",
            "Stale connections are then rebuilt on the next valid event (inventory change,",
            "chunk load, or world reload). Lower values improve recovery speed but add tick overhead.",
            "Set to 0 to disable automatic validation entirely (connections are only checked",
            "during inventory changes and world reloads).",
            "Range: 0 ~ 72000, Default: 100 (5 seconds)"
        })
        @Config.RangeInt(min = 0, max = 72000)
        public int reconnectIntervalTicks = 100;
    }

    public static class ChannelPathing {
        @Config.Comment({
            "Enable the experimental O(N) channel pathing algorithm ported from AE2 PR #8285.",
            "When true, controller-based ME networks use hierarchical BFS + iterative DFS",
            "instead of the original PathSegment-based multi-tick BFS.",
            "Use /ae2e fastpathing to toggle at runtime.",
            "Default: false"
        })
        public boolean fastPathing = false;

        @Config.Comment({
            "Skip channel recalculation when the Channels feature is disabled (infinite",
            "channels). In this situation usedChannels never affects device activity, so",
            "the vanilla channel assignment BFS, the per-node channel-changed events and",
            "the booting countdown are pure overhead. Controller state detection and",
            "controller visuals are unaffected.",
            "Greatly reduces lag when breaking a device in large networks.",
            "Default: true"
        })
        public boolean skipRecalcWhenChannelsDisabled = true;
    }

    public static class SmartPattern {
        @Config.Comment({
            "Maximum number of recipes a Smart Pattern can hold.",
            "If the target machine has more recipes than this limit,",
            "only the first N recipes will be included (truncation).",
            "Range: 1 ~ 4096, Default: 256"
        })
        @Config.RangeInt(min = 1, max = 4096)
        public int maxRecipes = 256;

        @Config.Comment({
            "Blacklist of block registry names that cannot be bound to the Smart Pattern Interface.",
            "Format: modid:blockname (e.g. minecraft:furnace)",
            "Default: [minecraft:furnace, extendedcrafting:crafting_table_base]"
        })
        public String[] blacklist = {
            "minecraft:furnace",
            "extendedcrafting:crafting_table_base"
        };
    }

    public static class BlackHole {
        public enum DamageMode {
            ALL,
            NON_CREATIVE,
            NONE
        }

        private static DamageMode parseDamageMode(String raw) {
            if (raw == null) return DamageMode.ALL;
            try {
                return DamageMode.valueOf(raw.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                return DamageMode.ALL;
            }
        }

        @Config.Comment({
            "Damage dealt by the Micro Singularity event horizon.",
            "  ALL          - All living entities are instantly killed, including creative-mode players.",
            "  NON_CREATIVE - Only non-creative entities are killed; creative players are immune.",
            "  NONE         - No damage is dealt; the black hole only decays after its lifetime expires.",
            "Default: ALL"
        })
        public String damageMode = "ALL";

        public DamageMode getDamageMode() {
            return parseDamageMode(damageMode);
        }
    }

    public static class Energy {
        @Config.Comment({
            "When enabled, RF Access Node adjacent to a Draconic Evolution Creative RF Source",
            "will directly inject energy into the ME network as long, bypassing the int limit",
            "of Forge Energy API (2.147B per tick).",
            "Default: true"
        })
        public boolean creativeRfSourceBoostEnabled = true;

        @Config.Comment({
            "Amount of RF to inject per operation when adjacent to a creative RF source.",
            "Supports scientific notation (e.g. '1.0E12' for 1 trillion, '2.5E9' for 2.5 billion).",
            "Default: 1.0E12"
        })
        public String creativeRfSourceBoostAmount = "1.0E12";

        public long getParsedBoostAmount() {
            try {
                double val = Double.parseDouble(creativeRfSourceBoostAmount.trim());
                if (val <= 0) return 0;
                if (val >= Long.MAX_VALUE) return Long.MAX_VALUE;
                return (long) val;
            } catch (NumberFormatException e) {
                return 1_000_000_000_000L;
            }
        }

        @Config.Comment({
            "Maximum RF transfer per tick for RF Access Node in output mode.",
            "Also limits how much external devices can push into the node per tick in input mode.",
            "Range: 1 ~ 2147483647, Default: 2147483647"
        })
        @Config.RangeInt(min = 1, max = Integer.MAX_VALUE)
        public int rfAccessNodeMaxTransfer = Integer.MAX_VALUE;
    }

    public static class Mana {
        @Config.Comment({
            "Maximum Mana transfer per tick for Mana Access Node when NOT adjacent to a Mana Pool.",
            "When adjacent to a Mana Pool, the node bypasses this limit and exchanges mana directly.",
            "Range: 1 ~ 2147483647, Default: 10000"
        })
        @Config.RangeInt(min = 1, max = Integer.MAX_VALUE)
        public int manaAccessNodeMaxTransfer = 10_000;
    }

    public static class Starlight {
        @Config.Comment({
            "Maximum Starlight the node can collect into the ME network per tick.",
            "This is a hard cap to prevent players from stockpiling huge amounts of starlight too quickly.",
            "Range: 1 ~ 2147483647, Default: 100"
        })
        @Config.RangeInt(min = 1, max = Integer.MAX_VALUE)
        public int starlightAccessNodeMaxInput = 100;

        @Config.Comment({
            "Maximum Starlight the node can output from the ME network per tick.",
            "Range: 1 ~ 2147483647, Default: 1000"
        })
        @Config.RangeInt(min = 1, max = Integer.MAX_VALUE)
        public int starlightAccessNodeMaxOutput = 1_000;
    }

    public static class EMCInterface {
        @Config.Comment({
            "Enable the ProjectE EMC Interface block.",
            "Default: true"
        })
        public boolean enabled = true;

        @Config.Comment({
            "Idle AE power draw per EMC Interface (AE/t).",
            "Range: 0 ~ 1000, Default: 5"
        })
        @Config.RangeInt(min = 0, max = 1000)
        public int idlePower = 5;

        @Config.Comment({
            "Minimum interval (ticks) between ProjectE knowledge syncs triggered by EMC extraction.",
            "Extraction only changes the EMC balance, not the knowledge list, so syncs are",
            "coalesced: the transmutation table GUI EMC value may lag by up to this many ticks.",
            "Range: 1 ~ 200, Default: 10"
        })
        @Config.RangeInt(min = 1, max = 200)
        public int syncIntervalTicks = 10;
    }

    public static class CentralInterface {
        @Config.Comment({
            "Timeout in ticks before a processing target is forcefully reset to IDLE.",
            "Increase this if you use slow machines (e.g. long GT recipes).",
            "Range: 20 ~ 72000, Default: 600 (30 seconds)"
        })
        @Config.RangeInt(min = 20, max = 72000)
        public int processingTimeoutTicks = 600;

        @Config.Comment({
            "Cooldown in ticks applied to a virtual crafting target after each batch.",
            "Prevents the same target from being spammed every tick.",
            "Range: 0 ~ 6000, Default: 20 (1 second)"
        })
        @Config.RangeInt(min = 0, max = 6000)
        public int virtualCooldownTargetTicks = 20;

        @Config.Comment({
            "Global cooldown in ticks after each pushPattern attempt that involves",
            "virtual parallel crafting. Applied whether the batch succeeded or failed.",
            "Range: 0 ~ 6000, Default: 20 (1 second)"
        })
        @Config.RangeInt(min = 0, max = 6000)
        public int virtualCooldownGlobalTicks = 20;

        @Config.Comment({
            "AE energy consumed per virtual parallel crafting operation.",
            "Total cost = actualVirtualParallel x this value.",
            "Range: 0.0 ~ 1000000.0, Default: 16.0"
        })
        @Config.RangeDouble(min = 0.0, max = 1000000.0)
        public double virtualParallelEnergyCost = 16.0;

        @Config.Comment({
            "Maximum number of virtual crafting targets that can simultaneously emit particles",
            "per Central Interface. Excess targets are dropped in FIFO order.",
            "Range: 1 ~ 256, Default: 32"
        })
        @Config.RangeInt(min = 1, max = 256)
        public int virtualParticleMaxTargets = 32;

        @Config.Comment({
            "Number of particles spawned per target per tick during virtual crafting.",
            "Range: 1 ~ 64, Default: 16"
        })
        @Config.RangeInt(min = 1, max = 64)
        public int virtualParticleCountPerTick = 16;

        @Config.Comment({
            "Maximum distance (in blocks) at which virtual crafting particles are rendered.",
            "Range: 8 ~ 128, Default: 32"
        })
        @Config.RangeInt(min = 8, max = 128)
        public int virtualParticleRenderDistance = 32;

        @Config.Comment({
            "Duration (in ticks) that virtual crafting particles continue after a batch completes.",
            "Range: 1 ~ 200, Default: 30"
        })
        @Config.RangeInt(min = 1, max = 200)
        public int virtualParticleDurationTicks = 30;
    }

    public static class Thaumcraft {
        @Config.Comment({
            "Clear crucible aspects and remaining water after each craft to prevent",
            "cross-contamination between different recipes.",
            "Default: true"
        })
        public boolean clearAfterCraft = true;
    }

    public static class Collector {
        @Config.Comment({
            "Default collection range radius (in blocks). The actual cubic area is",
            "(2*range+1)^3. Default 2 means a 5x5x5 cube."
        })
        @Config.RangeInt(min = 0, max = 7)
        public int defaultRange = 2;

        @Config.Comment({
            "Maximum collection range radius (in blocks). The actual cubic area is",
            "(2*maxRange+1)^3. Default 7 means a 15x15x15 cube.",
            "Also caps the per-axis extent of the collection region."
        })
        @Config.RangeInt(min = 1, max = 15)
        public int maxRange = 7;

        @Config.Comment({
            "Maximum offset (in blocks, per axis) of the collection region center",
            "relative to the collector block. Default: 16."
        })
        @Config.RangeInt(min = 0, max = 64)
        public int maxCenterOffset = 16;

        @Config.Comment({
            "Idle power draw (AE/t) for an active Advanced ME Collector.",
            "Default: 16.0"
        })
        @Config.RangeDouble(min = 0.0, max = 1000000.0)
        public double idlePower = 16.0;
    }

    public static class MemoryCard {
        @Config.Comment({
            "Allow copying/pasting vanilla container (chest, hopper, furnace, etc.) contents",
            "with the Universal Memory Card. Paste pulls missing items from the bound AE network",
            "(via a bound Security Terminal) into the container, topping up to the snapshot.",
            "Default: true"
        })
        public boolean vanillaContainerCopy = true;
    }

    public static class Recycler {
        @Config.Comment({
            "Force all recycled items to be injected directly into the Hyperdimensional Storage Nexus.",
            "If true, the recycler will only work when a Hyperdimensional Controller is present on the same ME network.",
            "This bypasses AE2 handler priority traversal and provides the best performance.",
            "Default: true"
        })
        public boolean forceHyperdimensionalStorage = true;

        @Config.Comment({
            "If true, machines bound to a recycler will redirect their output directly into the ME network",
            "at the moment the output is produced, bypassing the machine's output slot entirely.",
            "Default: true"
        })
        public boolean machineOutputRedirect = true;

        @Config.Comment({
            "If true, machine output redirect only works when a Hyperdimensional Controller is present on the same ME network.",
            "If false, output falls back to normal ME storage when hyper storage is unavailable.",
            "Default: true"
        })
        public boolean requireHyperStorageForRedirect = true;

        @Config.Comment({
            "Maximum number of recycling targets that can be bound to a single node.",
            "Range: 1 ~ 65536, Default: 1024"
        })
        @Config.RangeInt(min = 1, max = 65536)
        public int maxTargets = 1024;

        @Config.Comment({
            "Heartbeat interval in ticks for scanning bound targets when no immediate events occur.",
            "Range: 1 ~ 1200, Default: 20"
        })
        @Config.RangeInt(min = 1, max = 1200)
        public int heartbeatIntervalTicks = 20;

        @Config.Comment({
            "Idle power draw (AE/t) for an active ME Network Recycler.",
            "Range: 0.0 ~ 1000000.0, Default: 32.0"
        })
        @Config.RangeDouble(min = 0.0, max = 1000000.0)
        public double idlePower = 32.0;

        @Config.Comment({
            "Full target re-scan interval in ticks to correct index drift.",
            "Set to 0 to disable (not recommended).",
            "Range: 0 ~ 72000, Default: 600"
        })
        @Config.RangeInt(min = 0, max = 72000)
        public int fullScanIntervalTicks = 600;
    }

    @Mod.EventBusSubscriber(modid = AE2Enhanced.MOD_ID)
    public static class SyncHandler {
        @SubscribeEvent
        public static void onConfigChanged(ConfigChangedEvent.OnConfigChangedEvent event) {
            if (AE2Enhanced.MOD_ID.equals(event.getModID())) {
                ConfigManager.sync(AE2Enhanced.MOD_ID, Config.Type.INSTANCE);
                ServerConfig.publish();
                ClientPreferences.publish();
            }
        }
    }
}
