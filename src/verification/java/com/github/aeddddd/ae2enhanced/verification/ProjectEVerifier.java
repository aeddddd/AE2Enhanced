package com.github.aeddddd.ae2enhanced.verification;

import appeng.api.config.Actionable;
import appeng.api.storage.data.IAEItemStack;
import appeng.me.helpers.PlayerSource;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.integration.projecte.ProjectEHelper;
import com.github.aeddddd.ae2enhanced.tile.EMCInventoryHandler;
import com.github.aeddddd.ae2enhanced.tile.TileEMCInterface;
import com.mojang.authlib.GameProfile;
import moze_intel.projecte.utils.NBTWhitelist;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayerFactory;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** 真实 ProjectE 离线玩家与另一请求者的提取/落盘验收。 */
@net.minecraftforge.fml.common.Mod.EventBusSubscriber(modid = ServerSmokeMod.MOD_ID)
public final class ProjectEVerifier {
    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedintegration");
    private static final long INITIAL_EMC = 100_000L;
    private static final AtomicBoolean AWAITING = new AtomicBoolean();
    private static WorldServer verificationWorld;

    private ProjectEVerifier() {
    }

    public static void start(WorldServer world) {
        AWAITING.set(true);
        verificationWorld = world;
    }

    @net.minecraftforge.fml.common.eventhandler.SubscribeEvent
    public static void onServerTick(net.minecraftforge.fml.common.gameevent.TickEvent.ServerTickEvent event) {
        if (event.phase != net.minecraftforge.fml.common.gameevent.TickEvent.Phase.END
                || verificationWorld == null) return;
        WorldServer world = verificationWorld;
        verificationWorld = null;
        try {
            verify(world);
            AWAITING.set(false);
            if (!MMCEDispatchVerifier.awaiting() && !FTBVerifier.awaiting()) {
                ServerSmokeMod.requestShutdown();
            }
        } catch (Throwable throwable) {
            AWAITING.set(false);
            ServerSmokeMod.fail("deferred ProjectE verification failed: " + throwable, throwable);
        }
    }

    public static boolean awaiting() {
        return AWAITING.get();
    }

    private static void verify(WorldServer world) throws Exception {
        UUID owner = UUID.randomUUID();
        UUID requester = UUID.randomUUID();
        require(!owner.equals(requester), "owner and requester must differ");
        File data = new File(new File(world.getSaveHandler().getWorldDirectory(), "playerdata"), owner + ".dat");
        writeOwnerData(data, INITIAL_EMC, new ItemStack(Items.IRON_INGOT));

        EntityPlayerMP ownerPlayer = FakePlayerFactory.get(world, new GameProfile(owner, "OfflineOwner"));
        EntityPlayerMP requesterPlayer = FakePlayerFactory.get(world, new GameProfile(requester, "Requester"));
        BlockPos pos = world.getSpawnPoint().add(3, 2, 3);
        TileEMCInterface tile = new TileEMCInterface();
        tile.setOwner(ownerPlayer);
        tile.setWhitelistSlot(0, new ItemStack(Items.IRON_INGOT));
        world.setTileEntity(pos, tile);
        try {
            require(!tile.isOwnerOnline(), "owner must be offline for this verification");
            require(ProjectEHelper.isAvailable(), "ProjectE reflection is unavailable");
            long itemEmc = ProjectEHelper.getEmcValue(new ItemStack(Items.IRON_INGOT));
            require(itemEmc > 0, "iron ingot has no real ProjectE EMC value");

            ItemStack nbtItem = new ItemStack(Items.IRON_INGOT);
            nbtItem.setTagCompound(new NBTTagCompound());
            NBTWhitelist.register(nbtItem);
            require(ProjectEHelper.shouldDupeWithNBT(nbtItem),
                    "NBT whitelist lookup failed for PE1.4.1 wildcard metadata");

            EMCInventoryHandler handler = handler(tile);
            extract(handler, 2, requesterPlayer);
            require(handler.getPendingOfflineEmc() == itemEmc * 2, "offline debt was not accumulated");
            handler.flushPendingOfflineEmc();
            require(readBalance(data) == INITIAL_EMC - itemEmc * 2, "first playerdata deduction mismatch");
            require(ProjectEHelper.getEmc(tile.getKnowledgeProvider()) == INITIAL_EMC - itemEmc * 2,
                    "cached provider revived the pre-deduction balance");

            extract(handler, 1, requesterPlayer);
            handler.flushPendingOfflineEmc();
            require(readBalance(data) == INITIAL_EMC - itemEmc * 3, "second playerdata deduction mismatch");
            require(ProjectEHelper.getEmc(tile.getKnowledgeProvider()) == INITIAL_EMC - itemEmc * 3,
                    "second offline snapshot was not refreshed");
            require(handler.getPendingOfflineEmc() == 0L, "offline debt was not cleared after success");
            verifyFailureRecovery(world, tile, handler, data, pos, requesterPlayer, itemEmc);
            LOGGER.info("PROJECTE_PASS: ownerOffline=true requesterDifferent=true itemEmc={} finalEmc={}",
                    itemEmc, INITIAL_EMC - itemEmc * 4);
        } finally {
            world.removeTileEntity(pos);
        }
    }

    private static void verifyFailureRecovery(WorldServer world, TileEMCInterface tile,
            EMCInventoryHandler handler, File data, BlockPos pos, EntityPlayerMP requester, long itemEmc)
            throws Exception {
        UUID owner = tile.getOwnerUUID();
        long beforeFailure = INITIAL_EMC - itemEmc * 3;
        File backup = new File(data.getParentFile(), owner + ".dat.backup");
        java.nio.file.Files.move(data.toPath(), backup.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        NBTTagCompound saved;
        try {
            extract(handler, 1, requester);
            handler.flushPendingOfflineEmc();
            require(handler.getPendingOfflineEmc() == itemEmc, "missing playerdata must retain offline debt");
            tile.setOwner(requester);
            require(owner.equals(tile.getOwnerUUID()), "unsettled offline debt allowed rebinding");
            saved = (NBTTagCompound) tile.getClass()
                    .getMethod("func_189515_b", NBTTagCompound.class)
                    .invoke(tile, new NBTTagCompound());
            world.removeTileEntity(pos);
            require(handler.getPendingOfflineEmc() == itemEmc, "unload discarded unsettled offline debt");
        } finally {
            java.nio.file.Files.move(backup.toPath(), data.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }

        TileEMCInterface restored = new TileEMCInterface();
        restored.getClass().getMethod("func_145839_a", NBTTagCompound.class).invoke(restored, saved);
        world.setTileEntity(pos, restored);
        EMCInventoryHandler restoredHandler = handler(restored);
        require(restoredHandler.getPendingOfflineEmc() == itemEmc, "offline debt was not restored from Tile NBT");
        restoredHandler.flushPendingOfflineEmc();
        require(restoredHandler.getPendingOfflineEmc() == 0L, "recovered offline debt was not settled");
        require(readBalance(data) == beforeFailure - itemEmc, "recovered deduction was not applied exactly once");
        require(ProjectEHelper.getEmc(restored.getKnowledgeProvider()) == beforeFailure - itemEmc,
                "recovered provider balance is stale");
    }

    private static void extract(EMCInventoryHandler handler, int count, EntityPlayerMP requester) {
        IAEItemStack request = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        require(request != null, "failed to create AE request");
        request.setStackSize(count);
        IAEItemStack extracted = handler.extractItems(request, Actionable.MODULATE, new PlayerSource(requester, null));
        require(extracted != null && extracted.getStackSize() == count,
                "offline owner extraction did not deliver the requested count");
    }

    private static EMCInventoryHandler handler(TileEMCInterface tile) throws Exception {
        Field field = TileEMCInterface.class.getDeclaredField("handler");
        field.setAccessible(true);
        return (EMCInventoryHandler) field.get(tile);
    }

    private static void writeOwnerData(File file, long balance, ItemStack known) throws Exception {
        File parent = file.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) {
            throw new IllegalStateException("cannot create playerdata directory " + parent);
        }
        NBTTagCompound knowledge = new NBTTagCompound();
        knowledge.setLong("transmutationEmc", balance);
        NBTTagList knowledgeList = new NBTTagList();
        knowledgeList.appendTag(known.writeToNBT(new NBTTagCompound()));
        knowledge.setTag("knowledge", knowledgeList);
        knowledge.setTag("inputlock", new NBTTagList());
        NBTTagCompound caps = new NBTTagCompound();
        caps.setTag("projecte:knowledge", knowledge);
        NBTTagCompound player = new NBTTagCompound();
        player.setTag("ForgeCaps", caps);
        try (FileOutputStream output = new FileOutputStream(file)) {
            CompressedStreamTools.writeCompressed(player, output);
        }
    }

    private static long readBalance(File file) throws Exception {
        try (FileInputStream input = new FileInputStream(file)) {
            NBTTagCompound player = CompressedStreamTools.readCompressed(input);
            return player.getCompoundTag("ForgeCaps").getCompoundTag("projecte:knowledge")
                    .getLong("transmutationEmc");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException("PROJECTE_FAIL: " + message);
        }
    }
}
