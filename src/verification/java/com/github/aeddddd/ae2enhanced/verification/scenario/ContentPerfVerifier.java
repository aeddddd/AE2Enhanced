package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.github.aeddddd.ae2enhanced.drop.DropDestination;
import com.github.aeddddd.ae2enhanced.drop.DropRoute;
import com.github.aeddddd.ae2enhanced.drop.DropRouter;
import com.github.aeddddd.ae2enhanced.drop.DropSession;
import com.github.aeddddd.ae2enhanced.drop.DropSessions;
import com.github.aeddddd.ae2enhanced.item.ItemEnergyDrop;
import com.github.aeddddd.ae2enhanced.item.ItemRegistry;
import com.github.aeddddd.ae2enhanced.storage.NbtCanonicalizer;
import com.mojang.authlib.GameProfile;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayerFactory;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * T5 core.content 服务端热路径基准：掉落路由、物品 NBT 往返和注册名解析。
 *
 * <p>三条路径都取自内容层的真实调用点，且不放置方块、不生成实体：</p>
 * <ul>
 *   <li><b>drop</b>：{@link DropRouter#route} 经 {@link DropSessions#actionSession} 的 AE 会话把
 *       一批 {@link ItemEnergyDrop} 栈投递给计数 {@link DropDestination}。fake player 只提供会话
 *       需要的 UUID，不加入服务器玩家列表。</li>
 *   <li><b>nbt</b>：{@code ItemStack.writeToNBT} / {@code new ItemStack(tag)} 往返，再用
 *       {@link ItemEnergyDrop#getAmount} 读回数量；持久化和掉落物品都使用同一组 NBT 键。</li>
 *   <li><b>registry</b>：对排序后的注册表键执行 {@code Item.REGISTRY.getObject(ResourceLocation)}，
 *       并逐项比较返回实例与启动时捕获的实例。</li>
 * </ul>
 *
 * <p><b>不测量</b>方块放置/破坏、实体生成、玩家背包插入、客户端渲染或合成。批次大小固定，
 * 不读取 {@code research/} 快照或随机数据。</p>
 */
public final class ContentPerfVerifier extends AbstractPerfVerifier {
    public static final String VERIFIER_ID = "content-perf";

    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedperf");

    private static final int DROP_BATCH = 256;
    private static final int NBT_BATCH = 256;
    private static final int REGISTRY_CAP = 1024;
    private static final UUID PERF_PLAYER_ID = UUID.fromString("6f0c7d0e-2a9b-4c1d-8e3f-5a6b7c8d9e0f");
    private static final String PERF_PLAYER_NAME = "ae2e-perf";

    private final List<ItemStack> dropBatch = new ArrayList<>();
    private final List<Map<String, Object>> perfAssertions = new ArrayList<>();

    private ItemStack[] nbtBatch = new ItemStack[0];
    private long[] nbtAmounts = new long[0];
    private String[] nbtCanonical = new String[0];
    private ResourceLocation[] registryNames = new ResourceLocation[0];
    private Item[] registryItems = new Item[0];
    private DropSession dropSession;

    private long[] dropNanos = new long[0];
    private long[] nbtNanos = new long[0];
    private long[] registryNanos = new long[0];
    private int dropCount;
    private int nbtCount;
    private int registryCount;

    private int dropCursor;
    private long dropDelivered;
    private long dropRejected;
    private long dropMismatch;
    private long nbtRoundTrips;
    private long nbtAmountMismatch;
    private long registryChecks;
    private long registryMismatch;

    public ContentPerfVerifier(String mode, WorldServer world, Path workspace) {
        super(VERIFIER_ID, "core.content", world, workspace, mode);
    }

    @Override
    protected void onStart() {
        buildWorkload();
        int measured = samples * iterations;
        dropNanos = new long[measured];
        nbtNanos = new long[measured];
        registryNanos = new long[measured];
    }

    @Override
    protected String logTag() {
        return "CONTENT_PERF";
    }

    @Override
    protected String resultPrefix() {
        return "content";
    }

    @Override
    protected void warmupOnce() {
        dropPass();
        nbtPass();
        registryPass();
        checkDeadline();
    }

    @Override
    protected void warmupFinished() {
        dropCursor = 0;
        dropDelivered = 0L;
        dropRejected = 0L;
        dropMismatch = 0L;
        nbtRoundTrips = 0L;
        nbtAmountMismatch = 0L;
        registryChecks = 0L;
        registryMismatch = 0L;
    }

    @Override
    protected void measureSample(int index) {
        for (int i = 0; i < iterations; i++) {
            checkDeadline();
            long start = System.nanoTime();
            dropPass();
            dropNanos[dropCount++] = System.nanoTime() - start;
        }
        for (int i = 0; i < iterations; i++) {
            checkDeadline();
            long start = System.nanoTime();
            nbtPass();
            nbtNanos[nbtCount++] = System.nanoTime() - start;
        }
        for (int i = 0; i < iterations; i++) {
            checkDeadline();
            long start = System.nanoTime();
            registryPass();
            registryNanos[registryCount++] = System.nanoTime() - start;
        }
    }

    @Override
    protected void finishMeasurements() {
        double dropP50 = percentileUs(dropNanos, dropCount, 0.50);
        double dropP95 = percentileUs(dropNanos, dropCount, 0.95);
        double dropP99 = percentileUs(dropNanos, dropCount, 0.99);
        double dropMax = percentileUs(dropNanos, dropCount, 1.0);
        double nbtP50 = percentileUs(nbtNanos, nbtCount, 0.50);
        double nbtP95 = percentileUs(nbtNanos, nbtCount, 0.95);
        double nbtP99 = percentileUs(nbtNanos, nbtCount, 0.99);
        double nbtMax = percentileUs(nbtNanos, nbtCount, 1.0);
        double registryP50 = percentileUs(registryNanos, registryCount, 0.50);
        double registryP95 = percentileUs(registryNanos, registryCount, 0.95);
        double registryP99 = percentileUs(registryNanos, registryCount, 0.99);
        double registryMax = percentileUs(registryNanos, registryCount, 1.0);

        addBudgetedAssertion(perfAssertions, "perf.content.drop.p95Us", dropP95);
        addBudgetedAssertion(perfAssertions, "perf.content.nbt.p95Us", nbtP95);
        addBudgetedAssertion(perfAssertions, "perf.content.registry.p95Us", registryP95);
        addRecordedAssertion(perfAssertions, "perf.content.drop.p99Us", dropP99);
        addRecordedAssertion(perfAssertions, "perf.content.nbt.p99Us", nbtP99);
        addRecordedAssertion(perfAssertions, "perf.content.registry.p99Us", registryP99);
        addAllocAssertion(perfAssertions);
        addIntegrityAssertion(perfAssertions);

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("p50Ms", dropP50 / 1000.0);
        metrics.put("p95Ms", dropP95 / 1000.0);
        metrics.put("p99Ms", dropP99 / 1000.0);
        metrics.put("maxMs", dropMax / 1000.0);
        metrics.put("allocBytes", allocBytes);
        metrics.put("drop.p50Us", dropP50);
        metrics.put("drop.p95Us", dropP95);
        metrics.put("drop.p99Us", dropP99);
        metrics.put("drop.maxUs", dropMax);
        metrics.put("drop.count", dropCount);
        metrics.put("drop.batch", DROP_BATCH);
        metrics.put("nbt.p50Us", nbtP50);
        metrics.put("nbt.p95Us", nbtP95);
        metrics.put("nbt.p99Us", nbtP99);
        metrics.put("nbt.maxUs", nbtMax);
        metrics.put("nbt.count", nbtCount);
        metrics.put("nbt.batch", NBT_BATCH);
        metrics.put("registry.p50Us", registryP50);
        metrics.put("registry.p95Us", registryP95);
        metrics.put("registry.p99Us", registryP99);
        metrics.put("registry.maxUs", registryMax);
        metrics.put("registry.count", registryCount);
        metrics.put("registry.targets", registryNames.length);
        metrics.put("throughputPerSec", throughput(dropNanos, dropCount));

        Map<String, Object> operations = new LinkedHashMap<>();
        operations.put("drop", operation(dropP50, dropP95, dropP99, dropMax, dropCount));
        operations.put("nbt", operation(nbtP50, nbtP95, nbtP99, nbtMax, nbtCount));
        operations.put("registry", operation(registryP50, registryP95, registryP99, registryMax,
                registryCount));

        Map<String, Object> budget = new LinkedHashMap<>();
        if (budgetP95Us > 0.0) {
            budget.put("p95Ms", budgetP95Us / 1000.0);
        }

        Map<String, Object> perf = basePerf();
        perf.put("metrics", metrics);
        perf.put("operations", operations);
        perf.put("budget", budget);
        perf.put("assertions", perfAssertions);
        publishPerf(perf);

        LOGGER.info("CONTENT_PERF_DONE dropP95Us={} nbtP95Us={} registryP95Us={} allocBytes={} passed={}",
                dropP95, nbtP95, registryP95, allocBytes, isPassed());
    }

    private void buildWorkload() {
        if (ItemRegistry.ENERGY_DROP == null) {
            throw new IllegalStateException("content-perf requires the registered energy drop item");
        }
        for (int i = 0; i < DROP_BATCH; i++) {
            dropBatch.add(ItemEnergyDrop.createStack(1000L + i * 104729L));
        }
        DropDestination sink = (targetWorld, stack) -> {
            ItemStack expected = dropBatch.get(dropCursor % DROP_BATCH);
            dropCursor++;
            dropDelivered++;
            if (stack.getItem() != expected.getItem()
                    || stack.getMetadata() != expected.getMetadata()
                    || stack.getCount() != expected.getCount()
                    || !Objects.equals(stack.getTagCompound(), expected.getTagCompound())) {
                dropMismatch++;
            }
            return ItemStack.EMPTY;
        };
        EntityPlayerMP player = FakePlayerFactory.get(world,
                new GameProfile(PERF_PLAYER_ID, PERF_PLAYER_NAME));
        dropSession = DropSessions.actionSession(player, DropRoute.AE, sink, world, 0.5D, 64.0D, 0.5D);
        if (dropSession == null) {
            throw new IllegalStateException("content-perf could not open an AE drop session");
        }

        nbtBatch = new ItemStack[NBT_BATCH];
        nbtAmounts = new long[NBT_BATCH];
        nbtCanonical = new String[NBT_BATCH];
        for (int i = 0; i < NBT_BATCH; i++) {
            long amount = i % 16 == 0 ? Long.MAX_VALUE - i : 1000L + i * 104729L;
            ItemStack stack = ItemEnergyDrop.createStack(amount);
            nbtBatch[i] = stack;
            nbtAmounts[i] = amount;
            nbtCanonical[i] = NbtCanonicalizer.canonical(stack.getTagCompound());
        }

        List<ResourceLocation> keys = new ArrayList<>(Item.REGISTRY.getKeys());
        Collections.sort(keys, Comparator.comparing(ResourceLocation::toString));
        int targets = Math.min(keys.size(), REGISTRY_CAP);
        registryNames = new ResourceLocation[targets];
        registryItems = new Item[targets];
        for (int i = 0; i < targets; i++) {
            registryNames[i] = keys.get(i);
            registryItems[i] = Item.REGISTRY.getObject(keys.get(i));
            if (registryItems[i] == null) {
                throw new IllegalStateException("content-perf registry key did not resolve: " + keys.get(i));
            }
        }
        LOGGER.info("CONTENT_PERF_WORKLOAD dropBatch={} nbtBatch={} registryTargets={}",
                DROP_BATCH, NBT_BATCH, targets);
    }

    private void dropPass() {
        for (ItemStack stack : dropBatch) {
            ItemStack remaining = DropRouter.route(world, dropSession, stack);
            if (!remaining.isEmpty()) {
                dropRejected++;
            }
        }
    }

    private void nbtPass() {
        for (int i = 0; i < nbtBatch.length; i++) {
            NBTTagCompound tag = new NBTTagCompound();
            nbtBatch[i].writeToNBT(tag);
            ItemStack restored = new ItemStack(tag);
            nbtRoundTrips++;
            if (ItemEnergyDrop.getAmount(restored) != nbtAmounts[i]) {
                nbtAmountMismatch++;
            }
        }
    }

    private void registryPass() {
        for (int i = 0; i < registryNames.length; i++) {
            registryChecks++;
            if (Item.REGISTRY.getObject(registryNames[i]) != registryItems[i]) {
                registryMismatch++;
            }
        }
    }

    private void addIntegrityAssertion(List<Map<String, Object>> assertionsOut) {
        long expectedDropDeliveries = (long) samples * (long) iterations * (long) DROP_BATCH;
        long expectedNbtRoundTrips = (long) samples * (long) iterations * (long) NBT_BATCH;
        long expectedRegistryChecks = (long) samples * (long) iterations * (long) registryNames.length;
        int canonicalMismatch = 0;
        for (int i = 0; i < nbtBatch.length; i++) {
            NBTTagCompound tag = new NBTTagCompound();
            nbtBatch[i].writeToNBT(tag);
            ItemStack restored = new ItemStack(tag);
            if (!nbtCanonical[i].equals(NbtCanonicalizer.canonical(restored.getTagCompound()))
                    || ItemEnergyDrop.getAmount(restored) != nbtAmounts[i]) {
                canonicalMismatch++;
            }
        }
        boolean dropOk = dropDelivered == expectedDropDeliveries
                && dropRejected == 0L && dropMismatch == 0L;
        boolean nbtOk = nbtRoundTrips == expectedNbtRoundTrips
                && nbtAmountMismatch == 0L && canonicalMismatch == 0;
        boolean registryOk = registryChecks == expectedRegistryChecks
                && registryMismatch == 0L && registryNames.length > 0;
        boolean ok = dropOk && nbtOk && registryOk;
        String expectedText = "dropDeliveries=" + expectedDropDeliveries
                + ", nbtRoundTrips=" + expectedNbtRoundTrips
                + ", registryChecks=" + expectedRegistryChecks;
        String actualText = "dropDelivered=" + dropDelivered + ", dropRejected=" + dropRejected
                + ", dropMismatch=" + dropMismatch + ", nbtRoundTrips=" + nbtRoundTrips
                + ", nbtAmountMismatch=" + nbtAmountMismatch
                + ", nbtCanonicalMismatch=" + canonicalMismatch
                + ", registryChecks=" + registryChecks + ", registryMismatch=" + registryMismatch;
        String message = ok
                ? "perf.content.integrity: drops, NBT round-trip and registry lookups match workload"
                : "perf.content.integrity: content workload diverged";
        assertions.add(ok
                ? AssertionResult.pass(OP, message, expectedText, actualText)
                : AssertionResult.fail(OP, message, expectedText, actualText));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", "perf.content.integrity");
        entry.put("status", ok ? ScenarioStatus.PASS.name() : ScenarioStatus.FAIL.name());
        entry.put("value", actualText);
        entry.put("expected", expectedText);
        assertionsOut.add(entry);
    }
}
