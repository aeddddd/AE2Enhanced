package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.crafting.ICraftingMedium;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.crafting.ICraftingProviderHelper;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.crafting.MECraftingInventory;
import appeng.items.misc.ItemEncodedPattern;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.crafting.AssemblyPatternIndex;
import com.github.aeddddd.ae2enhanced.crafting.AssemblyPatternRecord;
import com.github.aeddddd.ae2enhanced.crafting.AssemblyPatternStorageFile;
import com.github.aeddddd.ae2enhanced.crafting.CraftingCpuAdapter;
import com.github.aeddddd.ae2enhanced.crafting.CraftingCpuExecutionContext;
import com.github.aeddddd.ae2enhanced.crafting.ISpecialCpuAccess;
import com.github.aeddddd.ae2enhanced.tile.AssemblyBatchService;
import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import com.github.aeddddd.ae2enhanced.tile.TileAssemblyMeInterface;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.item.crafting.ShapelessRecipes;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.lang.reflect.Constructor;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AssemblyExecutionPerfVerifier extends AbstractPerfVerifier {
    public static final String REAL_ID = "assembly-real-perf";
    public static final String FLUID_ID = "assembly-fluid-perf";
    public static final String VIRTUAL_ID = "assembly-virtual-perf";
    public static final String PATTERN_SCALE_ID = "assembly-pattern-scale-perf";
    private static final String RECIPE_NAMESPACE = "ae2enhancedscenario";
    private static final ResourceLocation REAL_RECIPE = new ResourceLocation(RECIPE_NAMESPACE, "perf_real");
    private static final ResourceLocation FLUID_RECIPE = new ResourceLocation(RECIPE_NAMESPACE, "perf_fluid");

    private final String scenarioId;
    private final NanoSamples batchNanos = new NanoSamples();
    private final NanoSamples provideNanos = new NanoSamples();
    private PerfAssemblyController controller;
    private PerfAssemblyMedium medium;
    private ICraftingPatternDetails activePattern;
    private ItemEncodedPattern encodedPatternItem;
    private long batchCalls;
    private long completedOperations;
    private long claimedOperations;
    private long energyCharged;
    private long pendingOutputStacks;
    private long pendingOutputUnits;
    private long providedOptions;
    private long provideCalls;
    private int patternSlots;
    private int uniquePatterns;
    private long patternStoreLoadMs;
    private long checkpointMs;
    private long baseBytes;
    private long walBytes;

    public AssemblyExecutionPerfVerifier(String scenarioId, WorldServer world, Path workspace, String mode) {
        super(scenarioId, "core.central", world, workspace, mode);
        this.scenarioId = scenarioId;
    }

    public static void registerRecipes() {
        if (!ForgeRegistries.RECIPES.containsKey(REAL_RECIPE)) {
            ForgeRegistries.RECIPES.register(new ShapelessRecipes("", new ItemStack(Items.BREAD),
                    nonNullIngredients(new ItemStack(Items.WHEAT))).setRegistryName(REAL_RECIPE));
        }
        if (!ForgeRegistries.RECIPES.containsKey(FLUID_RECIPE)) {
            ForgeRegistries.RECIPES.register(new ShapelessRecipes("", new ItemStack(Items.BREAD),
                    nonNullIngredients(new ItemStack(Items.WATER_BUCKET))).setRegistryName(FLUID_RECIPE));
        }
    }

    private static net.minecraft.util.NonNullList<Ingredient> nonNullIngredients(ItemStack input) {
        net.minecraft.util.NonNullList<Ingredient> inputs = net.minecraft.util.NonNullList.create();
        inputs.add(Ingredient.fromStacks(input));
        return inputs;
    }

    @Override
    protected String logTag() {
        return scenarioId.toUpperCase(java.util.Locale.ROOT).replace('-', '_');
    }

    @Override
    protected String resultPrefix() {
        return scenarioId;
    }

    @Override
    protected void onStart() {
        controller = new PerfAssemblyController(scenarioId);
        ObfTile.place(controller, world, new net.minecraft.util.math.BlockPos(0, 64, 0));
        medium = new PerfAssemblyMedium(controller);
        encodedPatternItem = new ItemEncodedPattern();
        if (PATTERN_SCALE_ID.equals(scenarioId)) {
            buildPatternScaleFixture();
        } else {
            activePattern = buildExecutionPattern();
        }
    }

    private ICraftingPatternDetails buildExecutionPattern() {
        IAEItemStack input = stack(Items.WHEAT, 1L);
        IAEItemStack output = stack(Items.BREAD, 1L);
        if (FLUID_ID.equals(scenarioId)) {
            try {
                ItemStack encoded = new ItemStack(encodedPatternItem);
                NBTTagCompound root = new NBTTagCompound();
                root.setByte("crafting", (byte) 1);
                NBTTagList inputs = new NBTTagList();
                inputs.appendTag(new ItemStack(Items.WATER_BUCKET).writeToNBT(new NBTTagCompound()));
                root.setTag("in", inputs);
                encoded.setTagCompound(root);
                Class<?> type = Class.forName("com.glodblock.github.util.FluidCraftingPatternDetails");
                Constructor<?> constructor = type.getConstructor(ItemStack.class, World.class);
                return (ICraftingPatternDetails) constructor.newInstance(encoded, world);
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException("could not create real ae2fc fluid pattern", exception);
            }
        }
        return new PerfPattern(new ItemStack(encodedPatternItem),
                new IAEItemStack[]{input}, new IAEItemStack[]{output});
    }

    private void buildPatternScaleFixture() {
        controller.provideCrafting(new OptionCounter());
        AssemblyPatternIndex index = assemblyIndex(controller);
        index.setCapacity(TileAssemblyController.PATTERN_SLOTS_INFINITE);
        for (int i = 0; i < TileAssemblyController.PATTERN_SLOTS_INFINITE; i++) {
            IAEItemStack output = stack(Items.PAPER, 1L, "output", i);
            ICraftingPatternDetails details = new PerfPattern(patternStack(i),
                    new IAEItemStack[]{stack(Items.WHEAT, 1L)}, new IAEItemStack[]{output});
            if (i == 0) {
                activePattern = details;
            }
            AssemblyPatternRecord record = AssemblyPatternRecord.create(patternStack(i), details, true, false);
            if (!index.add(i, record)) {
                throw new IllegalStateException("could not populate Assembly pattern slot " + i);
            }
        }
        patternSlots = controller.getPatternCount();
        uniquePatterns = controller.getUniquePatternCount();
        if (patternSlots != TileAssemblyController.PATTERN_SLOTS_INFINITE
                || uniquePatterns != TileAssemblyController.PATTERN_SLOTS_INFINITE) {
            throw new IllegalStateException("Assembly pattern scale diverged: slots=" + patternSlots
                    + " unique=" + uniquePatterns);
        }
        UUID storeId = patternStoreId(controller);
        long checkpointStart = System.nanoTime();
        if (!AssemblyPatternStorageFile.save(world, storeId, index)) {
            throw new IllegalStateException("Assembly pattern checkpoint failed");
        }
        checkpointMs = (System.nanoTime() - checkpointStart) / 1_000_000L;
        long loadStart = System.nanoTime();
        AssemblyPatternIndex restored = AssemblyPatternStorageFile.load(world, storeId);
        patternStoreLoadMs = (System.nanoTime() - loadStart) / 1_000_000L;
        if (restored == null || restored.occupied() != patternSlots
                || restored.uniqueRecords().size() != uniquePatterns) {
            throw new IllegalStateException("Assembly pattern store did not restore the full fixture");
        }
        baseBytes = AssemblyPatternStorageFile.fileFor(world, storeId).length();
        walBytes = AssemblyPatternStorageFile.walFor(world, storeId).length();
    }

    private static AssemblyPatternIndex assemblyIndex(TileAssemblyController controller) {
        try {
            java.lang.reflect.Field field = TileAssemblyController.class.getDeclaredField("patterns");
            field.setAccessible(true);
            return (AssemblyPatternIndex) field.get(controller);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("could not access Assembly pattern index fixture", exception);
        }
    }

    private static UUID patternStoreId(TileAssemblyController controller) {
        try {
            java.lang.reflect.Field field = TileAssemblyController.class.getDeclaredField("patternStoreId");
            field.setAccessible(true);
            UUID value = (UUID) field.get(controller);
            if (value == null) {
                throw new IllegalStateException("Assembly pattern store was not initialized");
            }
            return value;
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("could not access Assembly pattern store id", exception);
        }
    }

    private ItemStack patternStack(int value) {
        ItemStack stack = new ItemStack(encodedPatternItem);
        stack.setTagInfo("perf", new NBTTagCompound());
        stack.getTagCompound().setInteger("value", value);
        return stack;
    }

    @Override
    protected void warmupOnce() {
        if (PATTERN_SCALE_ID.equals(scenarioId)) {
            provideOnce();
        }
        executeBatch();
    }

    @Override
    protected void warmupFinished() {
        batchNanos.clear();
        provideNanos.clear();
    }

    @Override
    protected void measureSample(int index) {
        for (int i = 0; i < iterations; i++) {
            checkDeadline();
            if (PATTERN_SCALE_ID.equals(scenarioId)) {
                provideOnce();
            }
            executeBatch();
        }
    }

    private void provideOnce() {
        OptionCounter counter = new OptionCounter();
        long start = System.nanoTime();
        controller.provideCrafting(counter);
        provideNanos.add(System.nanoTime() - start);
        provideCalls++;
        if (counter.count != patternSlots) {
            throw new IllegalStateException("provideCrafting registered " + counter.count
                    + " options, expected " + patternSlots);
        }
        providedOptions += counter.count;
    }

    private void executeBatch() {
        PerfCpuAccess access = new PerfCpuAccess(world, activePattern);
        CraftingCpuAdapter adapter = new CraftingCpuAdapter(access, access.context);
        long start = System.nanoTime();
        AssemblyBatchService.execute(adapter, access, new AssemblyBatchService.MediumAccess() {
            @Override
            public boolean hasAssemblyHub() {
                return true;
            }

            @Override
            public List<ICraftingMedium> mediums(ICraftingPatternDetails details) {
                return details == activePattern
                        ? Collections.<ICraftingMedium>singletonList(medium) : Collections.<ICraftingMedium>emptyList();
            }
        });
        batchNanos.add(System.nanoTime() - start);
        if (access.remaining != 0L) {
            throw new IllegalStateException("Assembly batch did not complete; remaining=" + access.remaining);
        }
        batchCalls++;
        completedOperations++;
        claimedOperations += controller.claimedOperations;
        energyCharged += controller.energyCharged;
        pendingOutputStacks += controller.pendingOutputStacks;
        pendingOutputUnits += controller.pendingOutputUnits;
        controller.resetCounters();
    }

    @Override
    protected void finishMeasurements() {
        boolean integrity = batchCalls > 0 && completedOperations == batchCalls
                && claimedOperations == completedOperations;
        if (PATTERN_SCALE_ID.equals(scenarioId)) {
            integrity &= provideCalls > 0 && providedOptions == provideCalls * (long) patternSlots
                    && patternSlots == TileAssemblyController.PATTERN_SLOTS_INFINITE;
        } else if (VIRTUAL_ID.equals(scenarioId)) {
            integrity &= pendingOutputUnits == 0L;
        } else {
            integrity &= pendingOutputUnits > 0L;
        }
        String expected = PATTERN_SCALE_ID.equals(scenarioId)
                ? "batches=provided windows; slots=" + TileAssemblyController.PATTERN_SLOTS_INFINITE
                : "completed=claimed=batchCalls";
        String actual = "batches=" + batchCalls + " completed=" + completedOperations
                + " claimed=" + claimedOperations + " provideCalls=" + provideCalls
                + " provided=" + providedOptions + " pendingUnits=" + pendingOutputUnits;
        assertions.add(integrity
                ? AssertionResult.pass(OP, "perf." + scenarioId + ".integrity", expected, actual)
                : AssertionResult.fail(OP, "perf." + scenarioId + ".integrity", expected, actual));
        List<Map<String, Object>> resultAssertions = new ArrayList<>();
        addRecordedAssertion(resultAssertions, "perf." + scenarioId + ".batch.p95Us",
                batchNanos.percentileUs(0.95));
        if (PATTERN_SCALE_ID.equals(scenarioId)) {
            addRecordedAssertion(resultAssertions, "perf." + scenarioId + ".provide.p95Us",
                    provideNanos.percentileUs(0.95));
        }
        addAllocAssertion(resultAssertions);
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("p50Ms", batchNanos.percentileUs(0.50) / 1000.0);
        metrics.put("p95Ms", batchNanos.percentileUs(0.95) / 1000.0);
        metrics.put("p99Ms", batchNanos.percentileUs(0.99) / 1000.0);
        metrics.put("maxMs", batchNanos.percentileUs(1.0) / 1000.0);
        metrics.put("allocBytes", allocBytes);
        metrics.put("throughputPerSec", batchNanos.throughputPerSec());
        metrics.put("batchCalls", batchCalls);
        metrics.put("completedOperations", completedOperations);
        metrics.put("claimedOperations", claimedOperations);
        metrics.put("energyCharged", energyCharged);
        metrics.put("pendingOutputStacks", pendingOutputStacks);
        metrics.put("pendingOutputUnits", pendingOutputUnits);
        metrics.put("patternSlots", patternSlots);
        metrics.put("uniquePatternCount", uniquePatterns);
        metrics.put("activePatterns", 1);
        metrics.put("provideCrafting.count", provideCalls);
        metrics.put("provideCrafting.options", providedOptions);
        metrics.put("provideCrafting.p95Us", provideNanos.percentileUs(0.95));
        metrics.put("patternStoreLoadMs", patternStoreLoadMs);
        metrics.put("checkpointMs", checkpointMs);
        metrics.put("baseBytes", baseBytes);
        metrics.put("walBytes", walBytes);
        Map<String, Object> operations = new LinkedHashMap<>();
        operations.put("batch", batchNanos.operation());
        if (PATTERN_SCALE_ID.equals(scenarioId)) {
            operations.put("provideCrafting", provideNanos.operation());
        }
        Map<String, Object> perf = basePerf();
        perf.put("metrics", metrics);
        perf.put("operations", operations);
        perf.put("budget", Collections.emptyMap());
        perf.put("assertions", resultAssertions);
        publishPerf(perf);
    }

    private static IAEItemStack stack(Item item, long count) {
        IAEItemStack stack = AEItemStack.fromItemStack(new ItemStack(item));
        if (stack == null) {
            throw new IllegalStateException("could not create Assembly AE stack");
        }
        stack.setStackSize(count);
        return stack;
    }

    private static IAEItemStack stack(Item item, long count, String key, int value) {
        ItemStack definition = new ItemStack(item);
        definition.setTagCompound(new NBTTagCompound());
        definition.getTagCompound().setInteger(key, value);
        IAEItemStack stack = AEItemStack.fromItemStack(definition);
        if (stack == null) {
            throw new IllegalStateException("could not create keyed Assembly AE stack");
        }
        stack.setStackSize(count);
        return stack;
    }

    private static final class OptionCounter implements ICraftingProviderHelper {
        private int count;

        @Override
        public void addCraftingOption(ICraftingMedium medium, ICraftingPatternDetails details) {
            if (medium == null || details == null) {
                throw new IllegalStateException("Assembly provided an empty crafting option");
            }
            count++;
        }

        @Override
        public void setEmitable(IAEItemStack stack) {
        }
    }

    private static final class PerfAssemblyMedium extends TileAssemblyMeInterface {
        private final TileAssemblyController owner;

        private PerfAssemblyMedium(TileAssemblyController owner) {
            this.owner = owner;
        }

        @Override
        public TileAssemblyController getController() {
            return owner;
        }
    }

    private static final class PerfAssemblyController extends TileAssemblyController {
        private final String track;
        private long claimedOperations;
        private long energyCharged;
        private long pendingOutputStacks;
        private long pendingOutputUnits;

        private PerfAssemblyController(String track) {
            this.track = track;
        }

        @Override
        public long allowanceFor(ICraftingPatternDetails pattern) {
            return 1L;
        }

        @Override
        public boolean isFluidPattern(ICraftingPatternDetails details) {
            return FLUID_ID.equals(track);
        }

        @Override
        public boolean isVirtualPattern(ICraftingPatternDetails details) {
            return VIRTUAL_ID.equals(track) || PATTERN_SCALE_ID.equals(track);
        }

        @Override
        public int getPatternSlotCount() {
            return PATTERN_SCALE_ID.equals(track) ? PATTERN_SLOTS_INFINITE : super.getPatternSlotCount();
        }

        @Override
        public PatternBatchInfo getPatternBatchInfo(ICraftingPatternDetails details,
                MECraftingInventory inventory, IActionSource source) {
            PatternBatchInfo info = new PatternBatchInfo();
            info.slotTemplates = details.getInputs();
            info.catalystSlots = new BitSet();
            info.transformSlots = new BitSet();
            info.recipe = ForgeRegistries.RECIPES.getValue(REAL_RECIPE);
            return info;
        }

        @Override
        public boolean canAcceptRealBatch(int stackCount) {
            return true;
        }

        @Override
        public boolean canAcceptPendingOutputs(Iterable<IAEItemStack> outputs) {
            return true;
        }

        @Override
        public boolean addPendingOutputs(Iterable<IAEItemStack> outputs) {
            for (IAEItemStack output : outputs) {
                if (output != null && output.getStackSize() > 0L) {
                    pendingOutputStacks++;
                    pendingOutputUnits += output.getStackSize();
                }
            }
            return true;
        }

        @Override
        public void chargeCraftEnergy(long ops) {
            energyCharged += ops;
        }

        @Override
        public void claimParallel(ICraftingPatternDetails pattern, long ops) {
            claimedOperations += ops;
        }

        private void resetCounters() {
            claimedOperations = 0L;
            energyCharged = 0L;
            pendingOutputStacks = 0L;
            pendingOutputUnits = 0L;
        }
    }

    private static final class PerfCpuAccess implements ISpecialCpuAccess, AssemblyBatchService.CpuOperations {
        private final CraftingCpuExecutionContext context = new CraftingCpuExecutionContext();
        private final Map<ICraftingPatternDetails, Object> tasks = new LinkedHashMap<>();
        private final MECraftingInventory inventory = new MECraftingInventory();
        private final IItemList<IAEItemStack> waitingFor = AEApi.instance().storage()
                .getStorageChannel(IItemStorageChannel.class).createList();
        private long remaining = 1L;

        private PerfCpuAccess(WorldServer world, ICraftingPatternDetails pattern) {
            tasks.put(pattern, this);
            for (IAEItemStack input : pattern.getCondensedInputs()) {
                if (input != null && input.getStackSize() > 0L) {
                    inventory.injectItems(stack(input.getItem(), 1_000_000L,
                            input.getDefinition().getTagCompound()), Actionable.MODULATE, null);
                }
            }
        }

        @Override
        public CraftingCpuExecutionContext ae2e$context() {
            return context;
        }

        @Override
        public Map<ICraftingPatternDetails, Object> ae2e$tasks() {
            return tasks;
        }

        @Override
        public IMEInventory<IAEItemStack> ae2e$inventory() {
            return inventory;
        }

        @Override
        public IActionSource ae2e$machineSource() {
            return null;
        }

        @Override
        public int ae2e$remainingOperations() {
            return 0;
        }

        @Override
        public void ae2e$setRemainingOperations(int value) {
        }

        @Override
        public long ae2e$taskValue(Object progress) {
            return remaining;
        }

        @Override
        public void ae2e$setTaskValue(Object progress, long value) {
            remaining = value;
        }

        @Override
        public Map<ICraftingPatternDetails, Long> ae2e$remainingSnapshot() {
            return Collections.emptyMap();
        }

        @Override
        public IItemList<IAEItemStack> ae2e$waitingFor() {
            return waitingFor;
        }

        @Override
        public IAEItemStack ae2e$finalOutput() {
            return null;
        }

        @Override
        public void ae2e$clearFinalOutput() {
        }

        @Override
        public boolean ae2e$isComplete() {
            return false;
        }

        @Override
        public net.minecraft.world.World ae2e$world() {
            return null;
        }

        @Override
        public appeng.api.networking.crafting.ICraftingLink ae2e$myLastLink() {
            return null;
        }

        @Override
        public void ae2e$postChange(IAEItemStack diff, IActionSource src) {
        }

        @Override
        public void ae2e$postCraftingStatusChange(IAEItemStack diff) {
        }

        @Override
        public void ae2e$updateRemainingItemCount(IAEItemStack stack) {
        }

        @Override
        public void ae2e$markDirtyCluster() {
        }

        @Override
        public void ae2e$updateCPU() {
        }

        @Override
        public void ae2e$completeJob() {
        }

        @Override
        public IActionSource actionSource() {
            return null;
        }

        @Override
        public IAEItemStack inject(IAEItemStack stack, Actionable mode, IActionSource source) {
            IAEItemStack expected = waitingFor.findPrecise(stack);
            if (expected == null || expected.getStackSize() < stack.getStackSize()) {
                return stack;
            }
            expected.decStackSize(stack.getStackSize());
            return null;
        }

        @Override
        public IAEItemStack fetchFromNetwork(IAEItemStack request, IActionSource source) {
            return null;
        }
    }

    private static IAEItemStack stack(Item item, long count, NBTTagCompound tag) {
        ItemStack definition = new ItemStack(item);
        definition.setTagCompound(tag == null ? null : tag.copy());
        IAEItemStack stack = AEItemStack.fromItemStack(definition);
        if (stack == null) {
            throw new IllegalStateException("could not copy Assembly AE stack");
        }
        stack.setStackSize(count);
        return stack;
    }
}
