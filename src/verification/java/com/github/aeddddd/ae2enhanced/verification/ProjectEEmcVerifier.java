package com.github.aeddddd.ae2enhanced.verification;

import appeng.api.config.Actionable;
import appeng.api.storage.data.IAEItemStack;
import appeng.me.helpers.PlayerSource;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.integration.projecte.ProjectEHelper;
import com.github.aeddddd.ae2enhanced.tile.EMCInventoryHandler;
import com.github.aeddddd.ae2enhanced.tile.TileEMCInterface;
import com.github.aeddddd.ae2enhanced.verification.scenario.AssertionResult;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioStatus;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioVerifier;
import com.mojang.authlib.GameProfile;
import moze_intel.projecte.utils.NBTWhitelist;
import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * ProjectE 离线接口的 EMC 提取状态机：真实 playerdata、离线 owner、另一请求者、
 * 债务落盘、缺失/写回失败恢复、换绑拒绝与超提防护。
 * 场景入口由 {@code run_verifier} 实例化；旧 serverSmoke 入口共用同一实现。
 */
public final class ProjectEEmcVerifier implements ScenarioVerifier {
    public static final String VERIFIER_ID = "projecte-emc";
    public static final String OP = "run_verifier";
    public static final String CONDITION_COMPLETE = "complete";
    public static final String CONDITION_EXTRACT_COMPLETE = "extract-complete";
    public static final String CONDITION_REUSE_COMPLETE = "reuse-complete";

    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedintegration");
    private static final long INITIAL_EMC = 100_000L;
    private static final long IRON_EMC = 256L;
    private static final int WHITELIST_SLOT = 0;
    private static final String OWNER_NAME = "OfflineOwner";
    private static final String REQUESTER_NAME = "Requester";
    private static final String OWNER_SEED = "ae2enhanced-projecte-emc-offline-owner";
    private static final String REQUESTER_SEED = "ae2enhanced-projecte-emc-offline-requester";

    public enum Mode {
        EXTRACT,
        REUSE,
        LEGACY;

        public static Mode from(String raw) {
            if ("extract".equalsIgnoreCase(raw) || "offline".equalsIgnoreCase(raw)) {
                return EXTRACT;
            }
            if ("reuse".equalsIgnoreCase(raw) || "restart".equalsIgnoreCase(raw)) {
                return REUSE;
            }
            throw new IllegalArgumentException("projecte verifier mode must be extract|reuse, got " + raw);
        }
    }

    private final Mode mode;
    private final WorldServer world;
    private final List<AssertionResult> assertions = new ArrayList<>();

    private UUID ownerUuid;
    private UUID requesterUuid;
    private File playerData;
    private BlockPos pos;
    private TileEMCInterface tile;
    private EMCInventoryHandler handler;
    private long itemEmc;
    private long finalBalance;
    private boolean started;
    private boolean done;
    private boolean passed;
    private String failure;
    private Throwable failureCause;

    public ProjectEEmcVerifier(Mode mode, WorldServer world, Path workspace) {
        this.mode = mode;
        this.world = world;
    }

    @Override
    public void start() {
        if (started) {
            throw new IllegalStateException("projecte verifier already started");
        }
        started = true;
        if (mode == Mode.LEGACY) {
            ownerUuid = UUID.randomUUID();
            requesterUuid = UUID.randomUUID();
        } else {
            ownerUuid = UUID.nameUUIDFromBytes(OWNER_SEED.getBytes(StandardCharsets.UTF_8));
            requesterUuid = UUID.nameUUIDFromBytes(REQUESTER_SEED.getBytes(StandardCharsets.UTF_8));
        }
        File saveRoot = world.getSaveHandler().getWorldDirectory();
        playerData = new File(new File(saveRoot, "playerdata"), ownerUuid + ".dat");
        pos = world.getSpawnPoint().add(3, 0, 3);
        LOGGER.info("PROJECTE_BEGIN: mode={} world={} owner={} requester={} pos={}",
                mode, world.getWorldInfo().getWorldName(), ownerUuid, requesterUuid, pos);
    }

    /** 第一次服务端 tick 原子执行整段流程；避免 TileEMCInterface 的节流 flush 打断 debt 断言。 */
    @Override
    public void tick() {
        if (!started || done) {
            return;
        }
        try {
            if (mode == Mode.REUSE) {
                verifyReuse();
            } else {
                verifyExtract();
            }
            finish();
        } catch (Throwable throwable) {
            fail("verification aborted: " + describe(throwable), throwable);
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
            case CONDITION_COMPLETE:
                return done;
            case CONDITION_EXTRACT_COMPLETE:
                return done && mode != Mode.REUSE;
            case CONDITION_REUSE_COMPLETE:
                return done && mode == Mode.REUSE;
            default:
                throw new IllegalArgumentException("unknown projecte verifier condition: " + name);
        }
    }

    @Override
    public List<AssertionResult> assertions() {
        return Collections.unmodifiableList(new ArrayList<>(assertions));
    }

    public long itemEmc() {
        return itemEmc;
    }

    public long finalBalance() {
        return finalBalance;
    }

    public String failureReason() {
        return failure;
    }

    public Throwable failureCause() {
        return failureCause;
    }

    private void verifyExtract() throws Exception {
        require(ProjectEHelper.isAvailable(), "projecte.available",
                "ProjectE reflection available", "unavailable",
                "ProjectE API reflection is unavailable");
        world.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
        placeInterface();
        EntityPlayerMP owner = FakePlayerFactory.get(world, new GameProfile(ownerUuid, OWNER_NAME));
        EntityPlayerMP requester = FakePlayerFactory.get(world, new GameProfile(requesterUuid, REQUESTER_NAME));
        require(!ownerUuid.equals(requesterUuid), "projecte.identity",
                "owner != requester", ownerUuid + " == " + requesterUuid,
                "owner and requester must differ");

        writeOwnerData(playerData, INITIAL_EMC, iron());
        tile.setOwner(owner);
        tile.setWhitelistSlot(WHITELIST_SLOT, iron());
        pass("projecte.seed", "offline owner playerdata seeded",
                "balance=" + INITIAL_EMC + " knowledge=iron_ingot",
                "balance=" + INITIAL_EMC + " knowledge=iron_ingot");
        require(!tile.isOwnerOnline(), "projecte.offline",
                "ownerOffline=true", "ownerOffline=" + tile.isOwnerOnline(),
                "owner must be offline for this verification");
        pass("projecte.identity", "owner and requester differ",
                "ownerOffline=true requesterDifferent=true", "ownerOffline=true requesterDifferent=true");

        itemEmc = ProjectEHelper.getEmcValue(iron());
        require(itemEmc == IRON_EMC, "projecte.item-emc",
                "itemEmc=" + IRON_EMC, "itemEmc=" + itemEmc,
                "iron ingot EMC must match the PE1.4.1 default");
        pass("projecte.item-emc", "ProjectE iron ingot EMC value",
                "itemEmc=" + IRON_EMC, "itemEmc=" + itemEmc);

        ItemStack nbtItem = iron();
        nbtItem.setTagCompound(new NBTTagCompound());
        NBTWhitelist.register(nbtItem);
        boolean nbtWhitelisted = ProjectEHelper.shouldDupeWithNBT(nbtItem);
        require(nbtWhitelisted, "projecte.nbt-whitelist",
                "nbtWhitelist=true", "nbtWhitelist=" + nbtWhitelisted,
                "NBT whitelist lookup failed for PE1.4.1 wildcard metadata");
        pass("projecte.nbt-whitelist", "ProjectE NBT whitelist wildcard lookup",
                "nbtWhitelist=true", "nbtWhitelist=true");

        extract(2, requester);
        long firstDebt = handler.getPendingOfflineEmc();
        require(firstDebt == itemEmc * 2, "projecte.debt-first",
                "debt=" + (itemEmc * 2), "debt=" + firstDebt,
                "offline debt was not accumulated");
        pass("projecte.extract-first", "offline extraction accumulated debt",
                "extracted=2 debt=" + (itemEmc * 2),
                "extracted=2 debt=" + firstDebt);
        handler.flushPendingOfflineEmc();
        require(handler.getPendingOfflineEmc() == 0L, "projecte.flush-first-debt",
                "debt=0", "debt=" + handler.getPendingOfflineEmc(),
                "offline debt was not cleared after a successful flush");
        long firstBalance = readBalance(playerData);
        long firstProvider = providerBalance();
        require(firstBalance == INITIAL_EMC - itemEmc * 2, "projecte.flush-first",
                "balance=" + (INITIAL_EMC - itemEmc * 2), "balance=" + firstBalance,
                "first playerdata deduction mismatch");
        require(firstProvider == firstBalance, "projecte.flush-first-provider",
                "provider=" + firstBalance, "provider=" + firstProvider,
                "cached provider revived the pre-deduction balance");
        pass("projecte.flush-first", "first offline flush persisted exactly once",
                "balance=" + (INITIAL_EMC - itemEmc * 2) + " provider=" + (INITIAL_EMC - itemEmc * 2)
                        + " debt=0",
                "balance=" + firstBalance + " provider=" + firstProvider + " debt=0");

        extract(1, requester);
        require(handler.getPendingOfflineEmc() == itemEmc, "projecte.debt-second",
                "debt=" + itemEmc, "debt=" + handler.getPendingOfflineEmc(),
                "second offline debt mismatch");
        handler.flushPendingOfflineEmc();
        long secondBalance = readBalance(playerData);
        long secondProvider = providerBalance();
        require(secondBalance == INITIAL_EMC - itemEmc * 3, "projecte.flush-second",
                "balance=" + (INITIAL_EMC - itemEmc * 3), "balance=" + secondBalance,
                "second playerdata deduction mismatch");
        require(secondProvider == secondBalance, "projecte.flush-second-provider",
                "provider=" + secondBalance, "provider=" + secondProvider,
                "second offline snapshot was not refreshed");
        require(handler.getPendingOfflineEmc() == 0L, "projecte.flush-second-debt",
                "debt=0", "debt=" + handler.getPendingOfflineEmc(),
                "offline debt was not cleared after second flush");
        pass("projecte.extract-second", "second offline extraction accumulated debt",
                "extracted=1 debt=" + itemEmc, "extracted=1 debt=" + itemEmc);
        pass("projecte.flush-second", "second offline flush persisted exactly once",
                "balance=" + (INITIAL_EMC - itemEmc * 3) + " provider=" + (INITIAL_EMC - itemEmc * 3)
                        + " debt=0",
                "balance=" + secondBalance + " provider=" + secondProvider + " debt=0");

        verifyMissingPlayerDataRecovery(requester, secondBalance);
        verifyTileNbt(INITIAL_EMC - itemEmc * 4);
        finalBalance = readBalance(playerData);
    }

    private void verifyMissingPlayerDataRecovery(EntityPlayerMP requester, long balanceBefore)
            throws Exception {
        File backup = backupPlayerData();
        extract(1, requester);
        handler.flushPendingOfflineEmc();
        long missingDebt = handler.getPendingOfflineEmc();
        require(missingDebt == itemEmc, "projecte.missing-playerdata",
                "debt=" + itemEmc, "debt=" + missingDebt,
                "missing playerdata must retain offline debt");
        pass("projecte.missing-playerdata", "missing playerdata retained offline debt",
                "playerdataMissing=true debt=" + itemEmc + " flushRetained=true",
                "playerdataMissing=true debt=" + missingDebt + " flushRetained=true");

        UUID ownerBefore = tile.getOwnerUUID();
        tile.setOwner(FakePlayerFactory.get(world, new GameProfile(requesterUuid, REQUESTER_NAME)));
        require(ownerBefore.equals(tile.getOwnerUUID()), "projecte.rebind-refused",
                "owner=" + ownerBefore, "owner=" + tile.getOwnerUUID(),
                "unsettled offline debt allowed rebinding");
        pass("projecte.rebind-refused", "unsettled debt refused rebinding",
                "ownerUnchanged=true", "ownerUnchanged=true");

        NBTTagCompound saved = writeTileNbt(tile);
        world.removeTileEntity(pos);
        require(handler.getPendingOfflineEmc() == itemEmc, "projecte.unload-debt",
                "debt=" + itemEmc, "debt=" + handler.getPendingOfflineEmc(),
                "unload discarded unsettled offline debt");
        pass("projecte.unload-debt", "tile removal kept unsettled offline debt",
                "debtAfterUnload=" + itemEmc, "debtAfterUnload=" + handler.getPendingOfflineEmc());

        restorePlayerData(backup);
        TileEMCInterface restored = new TileEMCInterface();
        readTileNbt(restored, saved);
        world.setTileEntity(pos, restored);
        tile = restored;
        handler = handler(restored);
        require(handler.getPendingOfflineEmc() == itemEmc, "projecte.restore-tile",
                "restoredDebt=" + itemEmc, "restoredDebt=" + handler.getPendingOfflineEmc(),
                "offline debt was not restored from Tile NBT");
        pass("projecte.restore-tile", "offline debt restored from Tile NBT",
                "restoredDebt=" + itemEmc, "restoredDebt=" + handler.getPendingOfflineEmc());

        handler.flushPendingOfflineEmc();
        long recoveredBalance = readBalance(playerData);
        long recoveredProvider = providerBalance();
        require(handler.getPendingOfflineEmc() == 0L, "projecte.recovered-debt",
                "debt=0", "debt=" + handler.getPendingOfflineEmc(),
                "recovered offline debt was not settled");
        require(recoveredBalance == balanceBefore - itemEmc, "projecte.recovered-flush",
                "balance=" + (balanceBefore - itemEmc), "balance=" + recoveredBalance,
                "recovered deduction was not applied exactly once");
        require(recoveredProvider == recoveredBalance, "projecte.recovered-provider",
                "provider=" + recoveredBalance, "provider=" + recoveredProvider,
                "recovered provider balance is stale");
        pass("projecte.recovered-flush", "recovered offline debt flushed exactly once",
                "balance=" + (balanceBefore - itemEmc) + " provider=" + (balanceBefore - itemEmc)
                        + " debt=0",
                "balance=" + recoveredBalance + " provider=" + recoveredProvider + " debt=0");
    }

    private void verifyReuse() throws Exception {
        require(ProjectEHelper.isAvailable(), "projecte.available",
                "ProjectE reflection available", "unavailable",
                "ProjectE API reflection is unavailable");
        world.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
        TileEntity entity = world.getTileEntity(pos);
        require(entity instanceof TileEMCInterface, "projecte.restart-tile",
                "TileEMCInterface at " + pos,
                entity == null ? "missing" : entity.getClass().getName(),
                "reused world did not restore the EMC interface tile");
        tile = (TileEMCInterface) entity;
        handler = handler(tile);
        itemEmc = ProjectEHelper.getEmcValue(iron());
        require(itemEmc == IRON_EMC, "projecte.item-emc",
                "itemEmc=" + IRON_EMC, "itemEmc=" + itemEmc,
                "iron ingot EMC must match the PE1.4.1 default");

        require(playerData.isFile(), "projecte.restart-playerdata",
                "playerdata exists", "missing at " + playerData,
                "reused world has no owner playerdata");
        require(ownerUuid.equals(tile.getOwnerUUID()), "projecte.restart-owner",
                "owner=" + ownerUuid,
                "owner=" + tile.getOwnerUUID(),
                "restored tile owner mismatch");
        require(!tile.isOwnerOnline(), "projecte.restart-offline",
                "ownerOffline=true", "ownerOffline=false",
                "owner must still be offline after restart");
        require(tile.isWhitelisted(iron()), "projecte.restart-whitelist",
                "whitelist=iron_ingot", "whitelist=missing",
                "restored tile whitelist is missing iron ingot");
        require(handler.getPendingOfflineEmc() == 0L, "projecte.restart-debt",
                "debt=0", "debt=" + handler.getPendingOfflineEmc(),
                "restored tile still has pending offline debt");
        long restartBalance = readBalance(playerData);
        long restartProvider = providerBalance();
        require(restartBalance == INITIAL_EMC - itemEmc * 4, "projecte.restart-balance",
                "balance=" + (INITIAL_EMC - itemEmc * 4), "balance=" + restartBalance,
                "playerdata balance did not survive restart");
        require(restartProvider == restartBalance, "projecte.restart-provider",
                "provider=" + restartBalance, "provider=" + restartProvider,
                "provider balance did not survive restart");
        pass("projecte.restart-load", "restart restored owner, whitelist and balances",
                "balance=" + (INITIAL_EMC - itemEmc * 4) + " provider=" + (INITIAL_EMC - itemEmc * 4)
                        + " debt=0 whitelist=iron_ingot ownerOffline=true",
                "balance=" + restartBalance + " provider=" + restartProvider
                        + " debt=0 whitelist=iron_ingot ownerOffline=true");
        verifyTileNbt(restartBalance);

        verifyReuseMissingPlayerData(restartBalance);
        verifyReuseWriteFailure(restartBalance - itemEmc);
        verifyNoOverdraw();
    }

    private void verifyReuseMissingPlayerData(long balanceBefore) throws Exception {
        File backup = backupPlayerData();
        extract(1, requester());
        handler.flushPendingOfflineEmc();
        long missingDebt = handler.getPendingOfflineEmc();
        require(missingDebt == itemEmc, "projecte.missing-playerdata",
                "debt=" + itemEmc, "debt=" + missingDebt,
                "missing playerdata must retain offline debt");
        pass("projecte.missing-playerdata", "missing playerdata retained offline debt",
                "playerdataMissing=true debt=" + itemEmc + " flushRetained=true",
                "playerdataMissing=true debt=" + missingDebt + " flushRetained=true");

        UUID ownerBefore = tile.getOwnerUUID();
        tile.setOwner(FakePlayerFactory.get(world, new GameProfile(requesterUuid, REQUESTER_NAME)));
        require(ownerBefore.equals(tile.getOwnerUUID()), "projecte.missing-rebind-refused",
                "owner=" + ownerBefore, "owner=" + tile.getOwnerUUID(),
                "unsettled offline debt allowed rebinding");
        pass("projecte.missing-rebind-refused", "unsettled debt refused rebinding",
                "ownerUnchanged=true", "ownerUnchanged=true");

        NBTTagCompound saved = writeTileNbt(tile);
        world.removeTileEntity(pos);
        TileEMCInterface restored = new TileEMCInterface();
        readTileNbt(restored, saved);
        world.setTileEntity(pos, restored);
        tile = restored;
        handler = handler(restored);
        require(handler.getPendingOfflineEmc() == itemEmc, "projecte.missing-restore",
                "restoredDebt=" + itemEmc, "restoredDebt=" + handler.getPendingOfflineEmc(),
                "offline debt was not restored from Tile NBT");
        handler.flushPendingOfflineEmc();
        require(handler.getPendingOfflineEmc() == itemEmc, "projecte.missing-flush-retained",
                "debt=" + itemEmc, "debt=" + handler.getPendingOfflineEmc(),
                "missing playerdata flush must retain debt");
        pass("projecte.missing-restore", "missing playerdata debt restored and retained",
                "restoredDebt=" + itemEmc + " flushRetained=true",
                "restoredDebt=" + handler.getPendingOfflineEmc() + " flushRetained=true");

        restorePlayerData(backup);
        handler.flushPendingOfflineEmc();
        long restoredBalance = readBalance(playerData);
        long restoredProvider = providerBalance();
        require(handler.getPendingOfflineEmc() == 0L, "projecte.missing-recovered-debt",
                "debt=0", "debt=" + handler.getPendingOfflineEmc(),
                "recovered missing-playerdata debt was not settled");
        require(restoredBalance == balanceBefore - itemEmc, "projecte.missing-recovered",
                "balance=" + (balanceBefore - itemEmc), "balance=" + restoredBalance,
                "missing playerdata deduction was not applied exactly once");
        require(restoredProvider == restoredBalance, "projecte.missing-recovered-provider",
                "provider=" + restoredBalance, "provider=" + restoredProvider,
                "recovered provider balance is stale");
        pass("projecte.missing-recovered", "missing playerdata debt flushed exactly once",
                "balance=" + (balanceBefore - itemEmc) + " provider=" + (balanceBefore - itemEmc)
                        + " debt=0",
                "balance=" + restoredBalance + " provider=" + restoredProvider + " debt=0");
    }

    private void verifyReuseWriteFailure(long balanceBefore) throws Exception {
        long cachedProvider = providerBalance();
        require(cachedProvider == balanceBefore, "projecte.write-failure-provider",
                "provider=" + balanceBefore, "provider=" + cachedProvider,
                "provider snapshot mismatch before write-failure test");

        File backup = backupPlayerData();
        Files.createDirectory(playerData.toPath());
        require(playerData.isDirectory(), "projecte.write-failure-setup",
                "playerdata path is a directory", "not a directory",
                "could not simulate playerdata write failure");
        extract(1, requester());
        handler.flushPendingOfflineEmc();
        long debt = handler.getPendingOfflineEmc();
        require(debt == itemEmc, "projecte.write-failure",
                "debt=" + itemEmc, "debt=" + debt,
                "failed playerdata write must retain offline debt");
        pass("projecte.write-failure", "playerdata write failure retained offline debt",
                "fileIsDirectory=true debt=" + itemEmc + " flushRetained=true",
                "fileIsDirectory=true debt=" + debt + " flushRetained=true");

        UUID ownerBefore = tile.getOwnerUUID();
        tile.setOwner(FakePlayerFactory.get(world, new GameProfile(requesterUuid, REQUESTER_NAME)));
        require(ownerBefore.equals(tile.getOwnerUUID()), "projecte.write-failure-rebind-refused",
                "owner=" + ownerBefore, "owner=" + tile.getOwnerUUID(),
                "failed write allowed rebinding");
        pass("projecte.write-failure-rebind-refused", "failed write refused rebinding",
                "ownerUnchanged=true", "ownerUnchanged=true");

        Files.delete(playerData.toPath());
        restorePlayerData(backup);
        handler.flushPendingOfflineEmc();
        long recoveredBalance = readBalance(playerData);
        long recoveredProvider = providerBalance();
        require(handler.getPendingOfflineEmc() == 0L, "projecte.write-failure-recovered-debt",
                "debt=0", "debt=" + handler.getPendingOfflineEmc(),
                "write-failure debt was not settled after restore");
        require(recoveredBalance == balanceBefore - itemEmc, "projecte.write-failure-recovered",
                "balance=" + (balanceBefore - itemEmc), "balance=" + recoveredBalance,
                "write-failure deduction was not applied exactly once");
        require(recoveredProvider == recoveredBalance, "projecte.write-failure-provider-after",
                "provider=" + recoveredBalance, "provider=" + recoveredProvider,
                "write-failure provider balance is stale");
        pass("projecte.write-failure-recovered", "write-failure debt flushed exactly once",
                "balance=" + (balanceBefore - itemEmc) + " provider=" + (balanceBefore - itemEmc)
                        + " debt=0",
                "balance=" + recoveredBalance + " provider=" + recoveredProvider + " debt=0");

        handler.flushPendingOfflineEmc();
        long idempotentBalance = readBalance(playerData);
        require(idempotentBalance == recoveredBalance, "projecte.idempotent-flush",
                "balance=" + recoveredBalance, "balance=" + idempotentBalance,
                "a second flush deducted twice");
        pass("projecte.idempotent-flush", "repeated flush did not deduct twice",
                "balance=" + recoveredBalance + " debt=0 unchanged=true",
                "balance=" + idempotentBalance + " debt=0 unchanged=true");
    }

    private void verifyNoOverdraw() throws Exception {
        long balance = readBalance(playerData);
        long affordable = balance / itemEmc;
        long requested = affordable + 7L;
        require(affordable > 0L, "projecte.no-overdraw-setup",
                "affordable>0", "affordable=" + affordable,
                "no affordable extraction remains");

        IAEItemStack extracted = extractUpTo(requested, requester());
        long actual = extracted == null ? 0L : extracted.getStackSize();
        require(actual == affordable, "projecte.no-overdraw",
                "extracted=" + affordable, "extracted=" + actual,
                "extraction exceeded the affordable amount");
        pass("projecte.no-overdraw", "oversized request was capped at the affordable amount",
                "requested=" + requested + " extracted=" + affordable,
                "requested=" + requested + " extracted=" + actual + " balanceBefore=" + balance);

        long debt = handler.getPendingOfflineEmc();
        require(debt == affordable * itemEmc, "projecte.no-overdraw-debt",
                "debt=" + (affordable * itemEmc), "debt=" + debt,
                "capped extraction accumulated the wrong debt");
        handler.flushPendingOfflineEmc();
        long finalPlayerBalance = readBalance(playerData);
        long finalProvider = providerBalance();
        require(finalPlayerBalance >= 0L, "projecte.no-negative",
                "balance>=0", "balance=" + finalPlayerBalance,
                "offline balance became negative");
        require(finalPlayerBalance == balance - affordable * itemEmc, "projecte.no-overdraw-final",
                "balance=" + (balance - affordable * itemEmc), "balance=" + finalPlayerBalance,
                "capped extraction final balance mismatch");
        require(finalProvider == finalPlayerBalance, "projecte.no-overdraw-provider",
                "provider=" + finalPlayerBalance, "provider=" + finalProvider,
                "capped extraction provider mismatch");
        require(handler.getPendingOfflineEmc() == 0L, "projecte.no-overdraw-flush",
                "debt=0", "debt=" + handler.getPendingOfflineEmc(),
                "capped extraction debt was not flushed");
        IAEItemStack again = extractUpTo(1L, requester());
        long againCount = again == null ? 0L : again.getStackSize();
        require(againCount == 0L, "projecte.no-overdraw-exhausted",
                "extracted=0", "extracted=" + againCount,
                "an unaffordable extraction was still delivered");
        pass("projecte.no-negative", "final offline balance is non-negative and fully settled",
                "balance=" + finalPlayerBalance + " provider=" + finalPlayerBalance
                        + " debt=0 negative=false",
                "balance=" + finalPlayerBalance + " provider=" + finalProvider
                        + " debt=0 negative=false");
        finalBalance = finalPlayerBalance;
    }

    private void placeInterface() {
        Block block = ForgeRegistries.BLOCKS.getValue(
                new ResourceLocation("ae2enhanced", "emc_interface"));
        require(block != null, "projecte.block",
                "ae2enhanced:emc_interface registered", "missing",
                "EMC interface block is not registered");
        require(world.setBlockState(pos, block.getDefaultState(), 3), "projecte.block-place",
                "block placed at " + pos, "placement failed",
                "failed to place ae2enhanced:emc_interface");
        TileEntity entity = world.getTileEntity(pos);
        require(entity instanceof TileEMCInterface, "projecte.tile",
                "TileEMCInterface at " + pos,
                entity == null ? "missing" : entity.getClass().getName(),
                "placed block did not create TileEMCInterface");
        tile = (TileEMCInterface) entity;
        handler = handler(tile);
    }

    private EntityPlayerMP requester() {
        return FakePlayerFactory.get(world, new GameProfile(requesterUuid, REQUESTER_NAME));
    }

    private void extract(long count, EntityPlayerMP requester) {
        IAEItemStack extracted = extractUpTo(count, requester);
        long actual = extracted == null ? 0L : extracted.getStackSize();
        require(actual == count, "projecte.extract",
                "extracted=" + count, "extracted=" + actual,
                "offline owner extraction did not deliver the requested count");
    }

    private IAEItemStack extractUpTo(long count, EntityPlayerMP requester) {
        IAEItemStack request = AEItemStack.fromItemStack(iron());
        require(request != null, "projecte.request",
                "AE request created", "null", "failed to create AE request");
        request.setStackSize(count);
        return handler.extractItems(request, Actionable.MODULATE, new PlayerSource(requester, null));
    }

    private long providerBalance() {
        return ProjectEHelper.getEmc(tile.getKnowledgeProvider());
    }

    private void verifyTileNbt(long expectedBalance) throws Exception {
        NBTTagCompound data = writeTileNbt(tile);
        boolean pending = data.hasKey("PendingOfflineEmc");
        boolean ownerMatches = data.hasUniqueId("OwnerUUID")
                && ownerUuid.equals(data.getUniqueId("OwnerUUID"));
        boolean whitelisted = nbtWhitelistContainsIron(data);
        require(!pending, "projecte.tile-nbt-pending",
                "pendingEmc=absent", "pendingEmc=present",
                "tile NBT still carries pending offline EMC");
        require(ownerMatches, "projecte.tile-nbt-owner",
                "owner=" + ownerUuid,
                data.hasUniqueId("OwnerUUID") ? "owner=" + data.getUniqueId("OwnerUUID") : "owner=missing",
                "tile NBT owner mismatch");
        require(whitelisted, "projecte.tile-nbt-whitelist",
                "whitelist=iron_ingot", "whitelist=missing",
                "tile NBT whitelist is missing iron ingot");
        require(readBalance(playerData) == expectedBalance, "projecte.tile-nbt-balance",
                "balance=" + expectedBalance, "balance=" + readBalance(playerData),
                "tile NBT was written with a stale balance");
        pass("projecte.tile-nbt", "tile NBT persisted owner, whitelist and zero debt",
                "owner=" + ownerUuid + " whitelist=iron_ingot pendingEmc=absent balance="
                        + expectedBalance,
                "owner=" + (ownerMatches ? ownerUuid : "mismatch")
                        + " whitelist=" + (whitelisted ? "iron_ingot" : "missing")
                        + " pendingEmc=" + (pending ? "present" : "absent")
                        + " balance=" + expectedBalance);
    }

    private boolean nbtWhitelistContainsIron(NBTTagCompound data) {
        NBTTagList list = data.getTagList("Whitelist", Constants.NBT.TAG_COMPOUND);
        for (int index = 0; index < list.tagCount(); index++) {
            ItemStack stack = new ItemStack(list.getCompoundTagAt(index));
            if (!stack.isEmpty() && stack.getItem() == Items.IRON_INGOT) {
                return true;
            }
        }
        return false;
    }

    private File backupPlayerData() throws Exception {
        require(playerData.isFile(), "projecte.playerdata-present",
                "playerdata file", "missing at " + playerData,
                "owner playerdata is missing before the failure test");
        File backup = new File(playerData.getParentFile(), ownerUuid + ".dat.backup");
        Files.move(playerData.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
        return backup;
    }

    private void restorePlayerData(File backup) throws Exception {
        Files.move(backup.toPath(), playerData.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static EMCInventoryHandler handler(TileEMCInterface tile) {
        try {
            Field field = TileEMCInterface.class.getDeclaredField("handler");
            field.setAccessible(true);
            return (EMCInventoryHandler) field.get(tile);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("failed to access EMC handler", exception);
        }
    }

    /** TileEMCInterface 继承的 MC NBT 方法不会在 verification reobf 中改写 owner，需走 SRG 反射。 */
    private static NBTTagCompound writeTileNbt(TileEMCInterface tile) throws Exception {
        NBTTagCompound compound = new NBTTagCompound();
        for (String name : new String[] {"func_189515_b", "writeToNBT"}) {
            try {
                TileEntity.class.getMethod(name, NBTTagCompound.class).invoke(tile, compound);
                return compound;
            } catch (NoSuchMethodException ignored) {
            }
        }
        throw new NoSuchMethodException("TileEntity NBT writer unavailable");
    }

    private static void readTileNbt(TileEMCInterface tile, NBTTagCompound compound) throws Exception {
        for (String name : new String[] {"func_145839_a", "readFromNBT"}) {
            try {
                TileEntity.class.getMethod(name, NBTTagCompound.class).invoke(tile, compound);
                return;
            } catch (NoSuchMethodException ignored) {
            }
        }
        throw new NoSuchMethodException("TileEntity NBT reader unavailable");
    }

    private static ItemStack iron() {
        return new ItemStack(Items.IRON_INGOT);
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

    private void finish() throws Exception {
        passed = !hasFailure();
        done = true;
        if (playerData != null && playerData.isFile()) {
            finalBalance = readBalance(playerData);
        }
        LOGGER.info("PROJECTE_DONE: mode={} passed={} assertions={} finalBalance={}",
                mode, passed, assertions.size(), finalBalance);
        if (mode == Mode.REUSE) {
            pass("projecte.complete", "offline EMC restart verification completed",
                    "mode=reuse", "mode=reuse assertions=" + assertions.size());
        } else {
            pass("projecte.complete", "offline EMC extraction verification completed",
                    "mode=" + (mode == Mode.LEGACY ? "legacy" : "extract"),
                    "mode=" + (mode == Mode.LEGACY ? "legacy" : "extract")
                            + " assertions=" + assertions.size());
        }
        passed = !hasFailure();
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

    private void fail(String message, Throwable throwable) {
        failure = message;
        failureCause = throwable;
        LOGGER.error("PROJECTE_FAIL: " + message, throwable);
        if (!hasFailure()) {
            assertions.add(AssertionResult.fail(OP, "projecte.failure: " + message,
                    "verification completes without exception",
                    throwable == null ? "unknown" : describe(throwable)));
        }
        passed = false;
        done = true;
    }

    private void require(boolean condition, String id, String expected, String actual, String message) {
        if (!condition) {
            assertions.add(AssertionResult.fail(OP, id + ": " + message,
                    expected, actual));
            throw new IllegalStateException(id + ": " + message
                    + " (expected " + expected + ", actual " + actual + ")");
        }
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }
}
