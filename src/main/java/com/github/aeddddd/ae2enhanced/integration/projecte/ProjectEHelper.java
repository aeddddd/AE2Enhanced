package com.github.aeddddd.ae2enhanced.integration.projecte;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.Loader;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** ProjectE API 反射封装；所有第三方类型均延迟到集成启用后解析。 */
public final class ProjectEHelper {

    private static boolean initialized = false;
    private static boolean available = false;

    private static Class<?> projectEAPIClass;
    private static Method getEMCProxyMethod;
    private static Method getTransmutationProxyMethod;

    private static Class<?> emcProxyClass;
    private static Method emcGetValueMethod;

    private static Class<?> transmutationProxyClass;
    private static Method getKnowledgeProviderForMethod;

    private static Class<?> knowledgeProviderClass;
    private static Method hasKnowledgeMethod;
    private static Method getKnowledgeMethod;
    private static Method getEmcMethod;
    private static Method setEmcMethod;
    private static Method syncMethod;

    private static Class<?> playerKnowledgeChangeEventClass;
    private static Class<?> emcRemapEventClass;

    private static Method nbtWhitelistShouldDupeMethod;
    private static final String NBT_KNOWLEDGE_CAP = "projecte:knowledge";
    private static java.util.Set<Object> nbtWhitelistStacks;
    private static Constructor<?> simpleStackConstructor;
    private static Method simpleStackWithMetaMethod;
    private static Method transmutationOfflineClearMethod;
    private static Method transmutationOfflineCleanAllMethod;

    private ProjectEHelper() {}

    public static boolean isAvailable() {
        ensureInit();
        return available;
    }

    private static void ensureInit() {
        if (initialized) return;
        initialized = true;
        if (!Loader.isModLoaded("projecte")) {
            available = false;
            return;
        }
        try {
            projectEAPIClass = Class.forName("moze_intel.projecte.api.ProjectEAPI");
            getEMCProxyMethod = projectEAPIClass.getMethod("getEMCProxy");
            getTransmutationProxyMethod = projectEAPIClass.getMethod("getTransmutationProxy");

            emcProxyClass = Class.forName("moze_intel.projecte.api.proxy.IEMCProxy");
            emcGetValueMethod = emcProxyClass.getMethod("getValue", ItemStack.class);

            transmutationProxyClass = Class.forName("moze_intel.projecte.api.proxy.ITransmutationProxy");
            getKnowledgeProviderForMethod = transmutationProxyClass.getMethod("getKnowledgeProviderFor", UUID.class);

            knowledgeProviderClass = Class.forName("moze_intel.projecte.api.capabilities.IKnowledgeProvider");
            hasKnowledgeMethod = knowledgeProviderClass.getMethod("hasKnowledge", ItemStack.class);
            getKnowledgeMethod = knowledgeProviderClass.getMethod("getKnowledge");
            getEmcMethod = knowledgeProviderClass.getMethod("getEmc");
            setEmcMethod = knowledgeProviderClass.getMethod("setEmc", long.class);
            syncMethod = knowledgeProviderClass.getMethod("sync", net.minecraft.entity.player.EntityPlayerMP.class);

            playerKnowledgeChangeEventClass = Class.forName("moze_intel.projecte.api.event.PlayerKnowledgeChangeEvent");
            emcRemapEventClass = Class.forName("moze_intel.projecte.api.event.EMCRemapEvent");

            Class<?> whitelist = Class.forName("moze_intel.projecte.utils.NBTWhitelist");
            nbtWhitelistShouldDupeMethod = whitelist.getMethod("shouldDupeWithNBT", ItemStack.class);
            Field stacks = whitelist.getDeclaredField("STACKS");
            stacks.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Set<Object> registeredStacks = (java.util.Set<Object>) stacks.get(null);
            nbtWhitelistStacks = registeredStacks;
            Class<?> simpleStack = Class.forName("moze_intel.projecte.emc.SimpleStack");
            simpleStackConstructor = simpleStack.getConstructor(ItemStack.class);
            simpleStackWithMetaMethod = simpleStack.getMethod("withMeta", int.class);
            Class<?> offline = Class.forName("moze_intel.projecte.impl.TransmutationOffline");
            transmutationOfflineClearMethod = offline.getMethod("clear", UUID.class);
            transmutationOfflineCleanAllMethod = offline.getMethod("cleanAll");

            available = true;
        } catch (Exception e) {
            AE2Enhanced.LOGGER.error("[AE2E] Failed to initialize ProjectE reflection helper", e);
            available = false;
        }
    }

    public static long getEmcValue(@Nonnull ItemStack stack) {
        if (!isAvailable() || stack.isEmpty()) return 0;
        try {
            Object proxy = getEMCProxyMethod.invoke(null);
            Object result = emcGetValueMethod.invoke(proxy, stack);
            return result instanceof Long ? (Long) result : 0L;
        } catch (Exception e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to get EMC value for {}", stack, e);
            return 0;
        }
    }

    @Nullable
    public static Object getKnowledgeProvider(@Nullable UUID uuid) {
        if (!isAvailable() || uuid == null) return null;
        try {
            Object proxy = getTransmutationProxyMethod.invoke(null);
            return getKnowledgeProviderForMethod.invoke(proxy, uuid);
        } catch (Exception e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to get knowledge provider for {}", uuid, e);
            return null;
        }
    }

    public static boolean hasKnowledge(@Nullable Object provider, @Nonnull ItemStack stack) {
        if (!isAvailable() || provider == null || stack.isEmpty()) return false;
        try {
            Object result = hasKnowledgeMethod.invoke(provider, stack);
            return result instanceof Boolean && (Boolean) result;
        } catch (Exception e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to check knowledge", e);
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    @Nonnull
    public static List<ItemStack> getKnowledge(@Nullable Object provider) {
        if (!isAvailable() || provider == null) return Collections.emptyList();
        try {
            Object result = getKnowledgeMethod.invoke(provider);
            if (result instanceof List) {
                return (List<ItemStack>) result;
            }
        } catch (Exception e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to get knowledge list", e);
        }
        return Collections.emptyList();
    }

    public static long getEmc(@Nullable Object provider) {
        if (!isAvailable() || provider == null) return 0;
        try {
            Object result = getEmcMethod.invoke(provider);
            return result instanceof Long ? (Long) result : 0L;
        } catch (Exception e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to get player EMC", e);
            return 0;
        }
    }

    public static void setEmc(@Nullable Object provider, long emc) {
        if (!isAvailable() || provider == null) return;
        try {
            setEmcMethod.invoke(provider, emc);
        } catch (Exception e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to set player EMC", e);
        }
    }

    public static void subtractEmc(@Nullable Object provider, long value) {
        if (!isAvailable() || provider == null || value <= 0) return;
        long current = getEmc(provider);
        setEmc(provider, current <= value ? 0L : current - value);
    }

    public static void sync(@Nullable Object provider, @Nullable net.minecraft.entity.player.EntityPlayerMP player) {
        if (!isAvailable() || provider == null || player == null) return;
        try {
            syncMethod.invoke(provider, player);
        } catch (Exception e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to sync knowledge provider", e);
        }
    }

    /**
     * 直接修改离线玩家的原生 long 余额，随后清理 ProjectE 的离线快照。
     * 调用方保证玩家离线且只通过服务端主线程进入；失败保留待冲刷债务。
     */
    public static boolean subtractEmcOffline(@Nullable UUID uuid, long cost) {
        if (!isAvailable() || uuid == null || cost <= 0) return false;
        File saveRoot = DimensionManager.getCurrentSaveRootDirectory();
        if (saveRoot == null) return false;
        File playerDataDir = new File(saveRoot, "playerdata");
        File datFile = new File(playerDataDir, uuid.toString() + ".dat");
        if (!datFile.isFile()) return false;
        try {
            NBTTagCompound playerDat;
            try (FileInputStream in = new FileInputStream(datFile)) {
                playerDat = CompressedStreamTools.readCompressed(in);
            }
            NBTTagCompound forgeCaps = playerDat.getCompoundTag("ForgeCaps");
            if (!forgeCaps.hasKey(NBT_KNOWLEDGE_CAP, Constants.NBT.TAG_COMPOUND)) return false;
            NBTTagCompound knowledge = forgeCaps.getCompoundTag(NBT_KNOWLEDGE_CAP);

            long current = knowledge.getLong("transmutationEmc");
            long updated = current <= cost ? 0L : current - cost;
            knowledge.setLong("transmutationEmc", updated);
            forgeCaps.setTag(NBT_KNOWLEDGE_CAP, knowledge);
            playerDat.setTag("ForgeCaps", forgeCaps);

            File tmpFile = new File(playerDataDir, uuid.toString() + ".dat.tmp");
            try (FileOutputStream out = new FileOutputStream(tmpFile)) {
                CompressedStreamTools.writeCompressed(playerDat, out);
            }
            try {
                Files.move(tmpFile.toPath(), datFile.toPath(), StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmpFile.toPath(), datFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }

            clearOfflineCache(uuid);
            return true;
        } catch (Exception e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to deduct offline EMC for {}", uuid, e);
            return false;
        }
    }

    private static void clearOfflineCache(@Nonnull UUID uuid) {
        try {
            transmutationOfflineClearMethod.invoke(null, uuid);
        } catch (Exception e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to clear ProjectE offline cache for {}", uuid, e);
            try {
                transmutationOfflineCleanAllMethod.invoke(null);
            } catch (Exception fallback) {
                AE2Enhanced.LOGGER.error("[AE2E] Failed to reset ProjectE offline cache", fallback);
            }
        }
    }

    public static boolean shouldDupeWithNBT(@Nonnull ItemStack stack) {
        if (!isAvailable() || stack.isEmpty()) return false;
        try {
            Object result = nbtWhitelistShouldDupeMethod.invoke(null, stack);
            if (result instanceof Boolean && (Boolean) result) return true;
            // PE1.4.1 通配 equals 与普通 metadata 的 hashCode 不一致，改以通配键只读查询。
            Object wildcard = simpleStackWithMetaMethod.invoke(simpleStackConstructor.newInstance(stack),
                    (int) Short.MAX_VALUE);
            return nbtWhitelistStacks.contains(wildcard);
        } catch (Exception e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to check NBT whitelist for {}", stack, e);
            return false;
        }
    }

    @Nullable
    public static Class<?> getPlayerKnowledgeChangeEventClass() {
        ensureInit();
        return playerKnowledgeChangeEventClass;
    }

    @Nullable
    public static Class<?> getEmcRemapEventClass() {
        ensureInit();
        return emcRemapEventClass;
    }

    @Nullable
    public static UUID getPlayerUUIDFromKnowledgeEvent(@Nullable Object event) {
        if (event == null || playerKnowledgeChangeEventClass == null
                || !playerKnowledgeChangeEventClass.isInstance(event)) {
            return null;
        }
        try {
            Method method = playerKnowledgeChangeEventClass.getMethod("getPlayerUUID");
            Object result = method.invoke(event);
            return result instanceof UUID ? (UUID) result : null;
        } catch (Exception e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to get player UUID from knowledge event", e);
            return null;
        }
    }
}
