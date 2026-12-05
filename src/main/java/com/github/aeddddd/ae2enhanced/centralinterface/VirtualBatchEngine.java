package com.github.aeddddd.ae2enhanced.centralinterface;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.energy.IEnergySource;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.me.GridAccessException;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.centralinterface.packet.PacketVirtualCraftingParticles;
import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import com.github.aeddddd.ae2enhanced.observation.Observations;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 虚拟批量合成引擎.
 *
 * <p>安装虚拟并行卡后，对支持 {@link HandlerCapabilities#VIRTUAL_BATCH} 的目标
 * 直接从 AE2 存储体系扣除资源并返回产物，不占用物理设备。</p>
 *
 * <p>资源核算策略（双池模型）：
 * <ul>
 *   <li>物品：AE2 CPU 在 submitJob 时已把整单材料从网络预提到 CPU 内部缓存
 *       （MECraftingInventory），调用 pushPattern 前又提取 1 份到 InventoryCrafting。
 *       因此虚拟批量从 <b>CPU 内部缓存</b>核算并提取额外的 {@code parallel - 1} 份；
 *       不能从网络核算——网络已被任务预留掏空，从网络核算并行数会恒退化为 1。</li>
 *   <li>非物品（流体、能量、Mana、Starlight、气体、源质等）：CPU 不会预提取，
 *       因此从网络提取完整 {@code parallel} 份。</li>
 * </ul>
 * 催化剂/非消耗项由具体 handler 的 {@link IVirtualBatchCraftingHandler#getVirtualCost}
 * 决定是否排除。</p>
 */
public class VirtualBatchEngine {

    private static final int PARTICLE_MAX_TARGETS = 32;
    private static final int PARTICLE_DURATION_TICKS = 30;
    private static final int PARTICLE_COUNT_PER_TICK = 16;
    private static final int PARTICLE_RENDER_DISTANCE = 32;

    private final DualityCentralInterface owner;

    // 虚拟合成粒子效果：目标位置 + 剩余 tick
    private final List<VirtualParticleTarget> activeParticleTargets = new ArrayList<>();

    /**
     * 已就“返回空成本”告警过的 handler 类名。空成本 handler 无法用资源量约束并行，
     * 只告警一次以避免每次虚拟批都刷屏。
     */
    private static final Set<String> ZERO_COST_WARNED =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    public VirtualBatchEngine(DualityCentralInterface owner) {
        this.owner = owner;
    }

    /**
     * 对“{@link IVirtualBatchCraftingHandler#getVirtualCost} 返回空列表”的 handler 每类告警一次。
     */
    private static void warnZeroCostOnce(IVirtualBatchCraftingHandler handler) {
        if (ZERO_COST_WARNED.add(handler.getClass().getName())) {
            AE2Enhanced.LOGGER.warn("[AE2E] Virtual handler {} reports an empty cost for a craftable recipe; "
                            + "it will execute at the requested parallel. Return null instead if the recipe cannot be priced.",
                    handler.getClass().getName());
        }
    }

    /**
     * 是否仍有未播完的虚拟合成粒子（供 Duality 决定 tick 速率）。
     */
    boolean hasActiveParticles() {
        return !this.activeParticleTargets.isEmpty();
    }

    static class VirtualParticleTarget {
        final BlockPos pos;
        final int particleType;
        final int color;
        int remainingTicks;

        VirtualParticleTarget(BlockPos pos, int particleType, int color, int duration) {
            this.pos = pos;
            this.particleType = particleType;
            this.color = color;
            this.remainingTicks = duration;
        }
    }

    /**
     * 尝试对指定目标执行一次虚拟批量合成。
     *
     * @param grid        网格连接 seam
     * @param patternDetails 配方详情
     * @param originalTable 原始合成台（已包含 CPU 提取的第一份物品）
     * @param target      目标绑定
     * @param handler     批量虚拟合成 handler
     * @param maxParallel 卡片 tier 提供的最大并行数（Long.MAX_VALUE 表示无上限）
     * @return 实际完成的并行数，0 表示失败
     */
    public long execute(IGridConnection grid,
                        ICraftingPatternDetails patternDetails,
                        InventoryCrafting originalTable,
                        TargetBinding target,
                        IVirtualBatchCraftingHandler handler,
                        long maxParallel) {
        World world = owner.host.getTileEntity().getWorld();
        if (world.provider.getDimension() != target.dimension) {
            logFail(world, target, "dimension mismatch");
            return 0;
        }

        if (owner.isOnGlobalVirtualCooldown()) {
            logFail(world, target, "on global virtual cooldown");
            return 0;
        }
        if (owner.isOnVirtualCooldown(target)) {
            logFail(world, target, "on target virtual cooldown");
            return 0;
        }
        TargetSession session = owner.getOrCreateSession(target);
        if (!session.isIdle()) {
            logFail(world, target, "session not idle (" + session.getState() + ")");
            return 0;
        }

        // handler 反射可能抛出异常/Error（如 NoClassDefFoundError），必须隔离
        boolean validTarget;
        try {
            validTarget = handler.isValidTarget(world, target.pos);
        } catch (Throwable t) {
            AE2Enhanced.LOGGER.warn("[AE2E] Virtual isValidTarget threw for {} at {}: {}",
                    target.blockId, target.pos, t.toString());
            validTarget = false;
        }
        if (!validTarget) {
            session.setUnavailable();
            logFail(world, target, "invalid target");
            return 0;
        }

        if (!TargetOwnershipTracker.instance().tryAcquire(target, owner)) {
            logFail(world, target, "ownership already held");
            return 0;
        }

        boolean ownershipAcquired = true;
        IStorageGrid storage = null;
        IActionSource source = null;
        IMEInventory<IAEItemStack> itemSource = null;
        List<IAEStack> extracted = null;
        try {
            InventoryCrafting virtualTable = owner.copyInventoryCrafting(originalTable);
            IAEItemStack[] outputs = patternDetails.getOutputs();

            if (!handler.canCraftVirtually(world, target.pos, virtualTable, outputs, patternDetails)) {
                logFail(world, target, "canCraftVirtually returned false");
                return 0;
            }

            IEnergySource energy;
            try {
                storage = grid.storage();
                energy = grid.energy();
            } catch (GridAccessException e) {
                logFail(world, target, "grid access exception: " + e.getMessage());
                return 0;
            }

            // CPU 内部物品缓存：任务提交时整单材料已预提到此处，虚拟并行的额外物品
            // 必须从该缓存核算/提取。可能为 null（非 CPU 直推场景），此时回退到网络核算。
            itemSource = owner.getVirtualItemSource();

            // 单份成本在此只算一次：并行数判定与净提取清单都基于同一份 perCopy，
            // 不再为 count=1 向 handler 重复计价。
            VirtualCostQuote quote = computeActualParallel(storage, energy, handler, world, target,
                    virtualTable, outputs, maxParallel, patternDetails, itemSource);
            if (quote == null || quote.parallel <= 0) {
                logFail(world, target, "computeActualParallel returned 0");
                return 0;
            }
            long actualParallel = quote.parallel;

            if (!IVirtualBatchCraftingHandler.isOutputScalingSafe(outputs, actualParallel)) {
                logFail(world, target, "output scaling failed or overflowed for parallel=" + actualParallel);
                return 0;
            }

            source = NetworkAccess.machineSource(owner.host);
            List<IAEStack> netCosts = getNetCosts(handler, world, target, virtualTable,
                    outputs, actualParallel, patternDetails, quote.perCopy);
            if (netCosts == null) {
                logFail(world, target, "getNetCosts returned null for parallel=" + actualParallel);
                return 0;
            }

            if (!VirtualCostExtractor.simulateExtract(storage, netCosts, source, itemSource)) {
                logFailCosts(world, target, "simulateExtract failed for parallel=" + actualParallel,
                        "netCosts", netCosts);
                return 0;
            }

            double energyCost = ServerConfig.current().centralInterface.virtualParallelEnergyCost * (double) actualParallel;
            if (!VirtualCostExtractor.simulateExtractEnergy(energy, energyCost)) {
                logFail(world, target, "simulateExtractEnergy failed (need " + energyCost + " AE)");
                return 0;
            }

            extracted = VirtualCostExtractor.extractAll(storage, netCosts, source, itemSource);
            if (extracted == null) {
                logFailCosts(world, target, "extractAll failed", "netCosts", netCosts);
                return 0;
            }

            if (!VirtualCostExtractor.extractEnergy(energy, energyCost, source)) {
                rollbackVirtualCosts(storage, extracted, source, itemSource);
                logFail(world, target, "extractEnergy failed after resources extracted");
                return 0;
            }

            List<ItemStack> products = handler.virtualCraftBatch(world, target.pos, virtualTable,
                    outputs, actualParallel, source, patternDetails);
            if (products == null || products.isEmpty()) {
                rollbackVirtualCosts(storage, extracted, source, itemSource);
                logFail(world, target, "virtualCraftBatch returned no products");
                return 0;
            }

            products = mergeProducts(products);
            List<EnumParticleTypes> particleTypes = handler.getVirtualCraftingParticles(world, target.pos);
            int particleType = particleTypes.isEmpty()
                    ? EnumParticleTypes.PORTAL.getParticleID()
                    : particleTypes.get(world.rand.nextInt(particleTypes.size())).getParticleID();
            addParticleTarget(target.pos, particleType);

            if (actualParallel > 1 || !handler.skipCooldownOnSingleBatch()) {
                owner.virtualCooldowns.put(target, ServerConfig.current().centralInterface.virtualCooldownTicks);
            }
            owner.pendingProducts.addAll(products);
            extracted = null;
            owner.tryWakeTickDevice();
            return actualParallel;
        } catch (VirtualCostExtractor.RollbackException e) {
            owner.preserveVirtualRollback(e.getRemaining());
            AE2Enhanced.LOGGER.warn("[AE2E] Virtual cost rollback overflow preserved at {}: {}",
                    target.pos, e.toString());
            return 0;
        } catch (Throwable t) {
            if (extracted != null && !extracted.isEmpty()) {
                rollbackVirtualCosts(storage, extracted, source, itemSource);
            }
            // 必须捕获 Throwable：第三方 handler 的 canCraftVirtually/virtualCraftBatch/getVirtualCost
            // 可能抛出 NoClassDefFoundError/NoSuchMethodError 等 Error，逃逸至 AE2 CPU tick 会崩服
            AE2Enhanced.LOGGER.warn("[AE2E] Virtual batch dispatch error for {} at {}: {}",
                    target.blockId, target.pos, t.toString());
            return 0;
        } finally {
            if (ownershipAcquired) {
                TargetOwnershipTracker.instance().release(target, owner);
            }
        }
    }

    private void rollbackVirtualCosts(IStorageGrid storage, List<IAEStack> extracted,
                                      IActionSource source, IMEInventory<IAEItemStack> itemSource) {
        List<IAEStack> remaining = VirtualCostExtractor.rollbackExtracted(storage, extracted, source, itemSource);
        owner.preserveVirtualRollback(remaining);
    }

    /**
     * 处理虚拟产物的网络注入、粒子包发送、冷却递减。
     *
     * @return 是否在本 tick 中实际做了工作
     */
    public boolean tick(IGridConnection grid) {
        boolean didWork = false;
        World world = owner.host.getTileEntity().getWorld();

        if (!owner.pendingProducts.isEmpty()) {
            List<ItemStack> toInject = owner.pendingProducts.drainAll();
            List<ItemStack> remaining = owner.injectItemsToNetwork(grid, world, toInject);
            owner.stashItemsToStorage(world, remaining);
            didWork = true;
        }

        if (sendParticlePackets(world)) {
            didWork = true;
        }

        return didWork;
    }

    /**
     * 并行数判定的结果：实际可执行并行数，以及判定过程中已经算出的单份成本。
     *
     * <p>把 perCopy 带回调用方，是为了让随后的净成本推导复用同一次计价——
     * {@link #execute} 不再以 count=1 重新向 handler 计价。</p>
     */
    static final class VirtualCostQuote {
        final long parallel;
        final List<IAEStack> perCopy;

        VirtualCostQuote(long parallel, List<IAEStack> perCopy) {
            this.parallel = parallel;
            this.perCopy = perCopy;
        }
    }

    /**
     * 计算当前资源可支撑的最大虚拟并行数，并返回本次判定使用的单份成本。
     *
     * <p>直接按“单份成本 × 可用量”计算，因此对 Long.MAX_VALUE 级别的并行卡也没有性能问题。</p>
     *
     * <p>物品可用量取自 CPU 内部缓存（任务已预留整单材料），并额外加 1
     * （CPU 已预提取 1 份到 InventoryCrafting）；非物品可用量取自网络，
     * 不加 1，因为 CPU 不会预提取流体/能量/气体等。</p>
     *
     * @param itemSource CPU 内部物品缓存；为 null 时物品回退到网络核算
     * @return 并行数与单份成本；无法执行时返回 {@code null}（失败原因已写入诊断日志）
     */
    VirtualCostQuote computeActualParallel(IStorageGrid storage,
                                       IEnergySource energy,
                                       IVirtualBatchCraftingHandler handler,
                                       World world,
                                       TargetBinding target,
                                       InventoryCrafting virtualTable,
                                       IAEItemStack[] outputs,
                                       long maxParallel,
                                       ICraftingPatternDetails details,
                                       IMEInventory<IAEItemStack> itemSource) {
        IActionSource source = NetworkAccess.machineSource(owner.host);
        List<IAEStack> perCopy = handler.getVirtualCost(world, target.pos, virtualTable, outputs, 1, details);
        if (perCopy == null) {
            // 契约：null = 无法计价（例如目标 mod 的源质/魔力通道缺失），必须视为失败。
            logFail(world, target, "computeActualParallel returned 0: getVirtualCost returned null (cost unavailable)");
            return null;
        }
        if (perCopy.isEmpty()) {
            // 契约：空列表 = 该配方确实零消耗（仅限真正无投入的设备）。
            // 这类 handler 无法用资源量约束并行，只能受能量上限钳制；每个 handler 类只告警一次。
            warnZeroCostOnce(handler);
            long actual = maxParallel;
            double perOp = ServerConfig.current().centralInterface.virtualParallelEnergyCost;
            if (perOp > 0) {
                double availableEnergy = VirtualCostExtractor.queryAvailableEnergy(energy);
                long energySupported = (long) (availableEnergy / perOp);
                if (energySupported <= 0) {
                    logFail(world, target, "computeActualParallel returned 0: no resource cost, energy insufficient availableEnergy="
                            + availableEnergy + " AE, perOp=" + perOp + " AE");
                    return null;
                }
                actual = Math.min(actual, energySupported);
            }
            return actual > 0 ? new VirtualCostQuote(actual, perCopy) : null;
        }

        List<IAEStack> mergedCosts = mergeItemCosts(perCopy);

        long actual = maxParallel;
        for (IAEStack cost : mergedCosts) {
            if (cost == null || cost.getStackSize() <= 0) continue;
            long perCopySize = cost.getStackSize();
            long supported;
            long available;
            if (cost instanceof IAEItemStack) {
                // 物品：从 CPU 内部缓存核算（任务已预留整单材料）；
                // CPU 已预提取 1 份到 table，缓存只需支撑 parallel - 1 份
                available = VirtualCostExtractor.queryAvailable(storage, cost, source, itemSource);
                supported = available / perCopySize;
                if (supported < Long.MAX_VALUE) supported++;
            } else {
                // 非物品资源 CPU 不会预提取，网络需提供完整 parallel 份
                available = VirtualCostExtractor.queryAvailable(storage, cost, source, null);
                supported = available / perCopySize;
            }
            if (supported <= 0) {
                if (Observations.isEnabled("virtualbatch")) {
                    logFailCosts(world, target, "computeActualParallel returned 0: resource " + describeCost(cost)
                            + " perCopy=" + perCopySize + " available=" + available, "costs", mergedCosts);
                }
                return null;
            }
            if (supported >= Long.MAX_VALUE) supported = Long.MAX_VALUE;
            actual = Math.min(actual, supported);
            if (actual <= 0) {
                logFail(world, target, "computeActualParallel returned 0: clamped to 0 by " + describeCost(cost)
                        + " supported=" + supported);
                return null;
            }
        }

        double perOp = ServerConfig.current().centralInterface.virtualParallelEnergyCost;
        if (perOp > 0) {
            double availableEnergy = VirtualCostExtractor.queryAvailableEnergy(energy);
            long energySupported = (long) (availableEnergy / perOp);
            if (energySupported <= 0) {
                logFail(world, target, "computeActualParallel returned 0: energy insufficient availableEnergy="
                        + availableEnergy + " AE, perOp=" + perOp + " AE");
                return null;
            }
            actual = Math.min(actual, energySupported);
        }
        return actual > 0 ? new VirtualCostQuote(actual, perCopy) : null;
    }

    /**
     * 资源描述（用于失败日志）：物品显示名称+数量，其他类型显示类名+数量。
     */
    private static String describeCost(IAEStack stack) {
        if (stack instanceof IAEItemStack) {
            ItemStack is = ((IAEItemStack) stack).createItemStack();
            return is.isEmpty() ? String.valueOf(stack) : is.getDisplayName() + " x" + stack.getStackSize();
        }
        return stack.getClass().getSimpleName() + " x" + stack.getStackSize() + " [" + stack + "]";
    }

    private static String describeCosts(List<IAEStack> costs) {
        StringBuilder sb = new StringBuilder();
        for (IAEStack c : costs) {
            if (c == null) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(describeCost(c));
        }
        return sb.toString();
    }

    /**
     * 获取需要额外提取的资源清单（自行向 handler 取计价）。
     *
     * <p>保留这个入口供直接调用方使用；它内部以 count=1 单独计价，只适合没有
     * 已算好单份成本的场景。{@link #execute} 走带 {@code perCopy} 的重载，避免重复计价。</p>
     */
    List<IAEStack> getNetCosts(IVirtualBatchCraftingHandler handler,
                                       World world,
                                       TargetBinding target,
                                       InventoryCrafting virtualTable,
                                       IAEItemStack[] outputs,
                                       long parallel,
                                       ICraftingPatternDetails details) {
        return getNetCosts(handler, world, target, virtualTable, outputs, parallel, details, null);
    }

    /**
     * 获取需要额外提取的资源清单。
     *
     * <p>策略：物品成本减去 CPU 已预提取到 table 的第一份（其余份数由调用方从 CPU
     * 内部缓存提取）；非物品成本不减（CPU 不预提取，由网络全额提供）。</p>
     *
     * <p>契约要求 {@code getVirtualCost(count)} 返回 {@code count} 份的总成本，且所有在库
     * handler 的成本都按份线性，因此 {@code parallel} 份总成本可由单份成本直接乘出：
     * 净物品成本 = {@code perCopy × (parallel - 1)}，净非物品成本 = {@code perCopy × parallel}。
     * 这与“parallel 份总成本减去首份”逐值相同，但不再需要第二次调用 handler。</p>
     *
     * <p>{@code perCopy} 为空表示该配方零消耗（契约语义），净成本为空。只有在乘算溢出、
     * 无法由单份成本推导 total 时才回退到 {@code getVirtualCost(parallel)} 补算——
     * 该路径仍按物品身份对齐扣除首份，且复用传入的 {@code perCopy}，不再以 count=1 重新计价。</p>
     *
     * @param perCopy 调用方已经算好的单份成本；{@code null} 表示尚未计价，由本方法补取
     */
    List<IAEStack> getNetCosts(IVirtualBatchCraftingHandler handler,
                                       World world,
                                       TargetBinding target,
                                       InventoryCrafting virtualTable,
                                       IAEItemStack[] outputs,
                                       long parallel,
                                       ICraftingPatternDetails details,
                                       List<IAEStack> perCopy) {
        if (parallel <= 0) {
            return Collections.emptyList();
        }

        // handler 的 parallel 份总成本是权威值；perCopy 只用于扣除 CPU 已预提取的第一份。
        // 不能假设所有 handler 都严格线性（按批取整/一次性催化剂会破坏 perCopy×parallel）。
        List<IAEStack> fullCosts = handler.getVirtualCost(world, target.pos, virtualTable, outputs, parallel, details);
        if (fullCosts == null) {
            return null;
        }
        if (fullCosts.isEmpty()) {
            return Collections.emptyList();
        }
        if (perCopy == null) {
            perCopy = handler.getVirtualCost(world, target.pos, virtualTable, outputs, 1, details);
        }

        // 单份物品成本按物品类型聚合，用于扣除 CPU 已预提取的第一份
        Map<ItemCostKey, Long> perCopyByItem = new HashMap<>();
        if (perCopy != null) {
            for (IAEStack cost : mergeItemCosts(perCopy)) {
                if (cost instanceof IAEItemStack && cost.getStackSize() > 0) {
                    perCopyByItem.merge(new ItemCostKey(((IAEItemStack) cost).createItemStack()),
                            cost.getStackSize(), Long::sum);
                }
            }
        }

        List<IAEStack> net = new ArrayList<>();
        for (IAEStack full : mergeItemCosts(fullCosts)) {
            if (full == null || full.getStackSize() <= 0) continue;
            long extra;
            if (full instanceof IAEItemStack) {
                // 物品：CPU 已预提取 1 份，只需额外提取剩余份数
                Long perCopySize = perCopyByItem.get(new ItemCostKey(((IAEItemStack) full).createItemStack()));
                long firstCopy = perCopySize != null ? perCopySize : (full.getStackSize() / parallel);
                extra = full.getStackSize() - firstCopy;
            } else {
                // 非物品：CPU 未预提取，需全额提取
                extra = full.getStackSize();
            }
            if (extra > 0) {
                IAEStack extraStack = full.copy();
                extraStack.setStackSize(extra);
                net.add(extraStack);
            }
        }
        return net;
    }

    /**
     * 合并产物列表中可堆叠的相同物品。
     */
    List<ItemStack> mergeProducts(List<ItemStack> products) {
        if (products == null || products.size() <= 1) {
            return products;
        }
        List<ItemStack> merged = new ArrayList<>();
        for (ItemStack incoming : products) {
            if (incoming.isEmpty()) continue;
            boolean found = false;
            for (ItemStack existing : merged) {
                if (ItemStack.areItemsEqual(existing, incoming) && ItemStack.areItemStackTagsEqual(existing, incoming)) {
                    int canAdd = Math.min(incoming.getCount(), existing.getMaxStackSize() - existing.getCount());
                    existing.grow(canAdd);
                    if (canAdd < incoming.getCount()) {
                        ItemStack leftover = incoming.copy();
                        leftover.setCount(incoming.getCount() - canAdd);
                        merged.add(leftover);
                    }
                    found = true;
                    break;
                }
            }
            if (!found) {
                merged.add(incoming.copy());
            }
        }
        return merged;
    }

    /**
     * 记录虚拟合成失败原因。默认只在 virtualbatch 诊断开关开启时输出，避免刷屏。
     * 开关控制：/ae2e debug virtualbatch on|off。
     */
    private void logFail(World world, TargetBinding target, String reason) {
        if (!world.isRemote) {
            Observations.log("info", "virtualbatch", "[AE2E-VirtBatch] fail at {}: {}", target.pos, reason);
        }
    }

    /**
     * 记录带资源清单的虚拟合成失败原因。
     * 诊断开关关闭时提前返回，避免为必然被丢弃的日志拼接资源描述。
     */
    private void logFailCosts(World world, TargetBinding target, String reason,
                              String costsLabel, List<IAEStack> costs) {
        if (world.isRemote || !Observations.isEnabled("virtualbatch")) {
            return;
        }
        logFail(world, target, reason + " | " + costsLabel + "=[" + describeCosts(costs) + "]");
    }

    private void addParticleTarget(BlockPos pos, int particleType) {
        if (!ServerConfig.current().centralInterface.virtualParticles) {
            return;
        }
        int color = 0xFFFFFFFF;
        if (particleType == EnumParticleTypes.PORTAL.getParticleID()) color = 0xFFAA55FF;
        else if (particleType == EnumParticleTypes.ENCHANTMENT_TABLE.getParticleID()) color = 0xFF55AAFF;
        else if (particleType == EnumParticleTypes.SPELL_WITCH.getParticleID()) color = 0xFFFF55FF;
        else if (particleType == EnumParticleTypes.END_ROD.getParticleID()) color = 0xFFFFFFFF;

        if (this.activeParticleTargets.size() >= PARTICLE_MAX_TARGETS) {
            this.activeParticleTargets.remove(0);
        }
        this.activeParticleTargets.add(new VirtualParticleTarget(
                pos, particleType, color, PARTICLE_DURATION_TICKS));
    }

    private boolean sendParticlePackets(World world) {
        if (!ServerConfig.current().centralInterface.virtualParticles) {
            this.activeParticleTargets.clear();
            return false;
        }
        if (this.activeParticleTargets.isEmpty()) {
            return false;
        }
        if (world == null || world.isRemote) {
            return false;
        }

        int countPerTick = PARTICLE_COUNT_PER_TICK;
        int renderDistanceSq = PARTICLE_RENDER_DISTANCE * PARTICLE_RENDER_DISTANCE;

        List<PacketVirtualCraftingParticles.ParticleTarget> packetTargets = new ArrayList<>();
        Iterator<VirtualParticleTarget> it = this.activeParticleTargets.iterator();
        while (it.hasNext()) {
            VirtualParticleTarget target = it.next();
            target.remainingTicks--;
            if (target.remainingTicks <= 0) {
                it.remove();
                continue;
            }
            packetTargets.add(new PacketVirtualCraftingParticles.ParticleTarget(
                    target.pos, target.particleType, countPerTick, target.color));
        }

        if (packetTargets.isEmpty()) {
            return false;
        }

        PacketVirtualCraftingParticles packet = new PacketVirtualCraftingParticles(packetTargets);
        BlockPos interfacePos = owner.host.getTileEntity().getPos();
        for (net.minecraft.entity.player.EntityPlayerMP player : world.getPlayers(net.minecraft.entity.player.EntityPlayerMP.class,
                p -> p.getDistanceSq(interfacePos) <= renderDistanceSq)) {
            AE2Enhanced.network.sendTo(packet, player);
        }
        return true;
    }

    /**
     * 将 IAEStack 列表中的 IAEItemStack 按物品类型合并，
     * 避免同种物品分散在多个 crafting slot 时被重复计算并行数。
     */
    static List<IAEStack> mergeItemCosts(List<IAEStack> costs) {
        if (costs == null || costs.isEmpty()) {
            return Collections.emptyList();
        }
        Map<ItemCostKey, Long> itemSums = new HashMap<>();
        List<IAEStack> others = new ArrayList<>();
        for (IAEStack cost : costs) {
            if (cost == null || cost.getStackSize() <= 0) continue;
            if (cost instanceof IAEItemStack) {
                ItemCostKey key = new ItemCostKey(((IAEItemStack) cost).createItemStack());
                itemSums.merge(key, cost.getStackSize(), Long::sum);
            } else {
                others.add(cost);
            }
        }
        List<IAEStack> merged = new ArrayList<>(others);
        for (Map.Entry<ItemCostKey, Long> entry : itemSums.entrySet()) {
            IAEItemStack stack = AEItemStack.fromItemStack(entry.getKey().stack.copy());
            if (stack != null) {
                stack.setStackSize(entry.getValue());
                merged.add(stack);
            }
        }
        return merged;
    }

    private static final class ItemCostKey {
        private final ItemStack stack;

        ItemCostKey(ItemStack stack) {
            this.stack = stack.copy();
            this.stack.setCount(1);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ItemCostKey)) return false;
            ItemStack other = ((ItemCostKey) o).stack;
            return ItemStack.areItemsEqual(this.stack, other)
                    && ItemStack.areItemStackTagsEqual(this.stack, other);
        }

        @Override
        public int hashCode() {
            net.minecraft.util.ResourceLocation regName = this.stack.getItem().getRegistryName();
            int result = regName != null ? regName.hashCode() : System.identityHashCode(this.stack.getItem());
            result = 31 * result + this.stack.getMetadata();
            if (this.stack.hasTagCompound()) {
                result = 31 * result + this.stack.getTagCompound().hashCode();
            }
            return result;
        }
    }

}
