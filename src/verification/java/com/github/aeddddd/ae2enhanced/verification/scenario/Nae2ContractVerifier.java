package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.integration.nae2.Nae2CraftIntegration;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * T2 integration.nae2 场景：在没有 NAE2 jar 的专用服上验证我方对 {@code PacketJEIRecipe}
 * wire format 的组装契约和回退门。
 *
 * <p>断言范围：{@link Nae2CraftIntegration#isAvailable()} 为 false；{@link
 * Nae2CraftIntegration#sendCraftRequest} 返回 false 且不抛异常；{@link
 * Nae2CraftIntegration#buildRecipeTag} 只写出提供的 {@code #0..#8} 槽位、{@code outputs}
 * 和 {@code nae2} 开关；生成的输入 NBT 能还原成同物品同数量同 NBT 的 {@link ItemStack}；
 * {@link Nae2CraftIntegration#hasCraftTagForTest} 接受完整 tag、拒绝缺少 {@code nae2}
 * 或 {@code craft=false} 的 tag。</p>
 *
 * <p>不覆盖 NAE2 自身的配方校验、合成确认 GUI 或网络收发；这些属于安装 NAE2 后的 T3。
 * 本场景证明的是“NAE2 缺席时我方回退、存在时发出的 tag 结构正确”。</p>
 */
public final class Nae2ContractVerifier implements ScenarioVerifier {
    public static final String VERIFIER_ID = "nae2-wire-contract";
    public static final String CONDITION_COMPLETE = "complete";

    private static final String OP = "run_verifier";
    private static final String MOD_ID = "nae2";
    private static final String SLOT_PREFIX = "#";
    private static final int SLOT_COUNT = 9;

    private final WorldServer world;
    private final Path workspace;
    private boolean done;
    private boolean passed;
    private List<AssertionResult> assertions = Collections.emptyList();

    public Nae2ContractVerifier(String mode, WorldServer world, Path workspace) {
        this.world = world;
        this.workspace = workspace;
    }

    @Override
    public synchronized void start() {
        List<AssertionResult> out = new ArrayList<>();
        try {
            Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(AE2Enhanced.MOD_ID, "smart_pattern"));
            if (item == null) {
                out.add(AssertionResult.error(OP,
                        "nae2.item: scenario item ae2enhanced:smart_pattern is not registered", "missing"));
            } else {
                checkFallbackGate(out, item);
                checkWireContract(out, item);
            }
        } catch (Throwable throwable) {
            out.add(AssertionResult.error(OP,
                    "nae2.failure: NAE2 contract checks aborted: " + describe(throwable), null));
        }
        assertions = out;
        passed = allPassed(out);
        done = true;
    }

    @Override
    public synchronized void tick() {
    }

    @Override
    public synchronized boolean isDone() {
        return done;
    }

    @Override
    public synchronized boolean isPassed() {
        return passed;
    }

    @Override
    public synchronized boolean condition(String name) {
        if (!CONDITION_COMPLETE.equals(name)) {
            throw new IllegalArgumentException("unknown " + VERIFIER_ID + " condition: " + name);
        }
        return done && passed;
    }

    @Override
    public synchronized List<AssertionResult> assertions() {
        return assertions;
    }

    private void checkFallbackGate(List<AssertionResult> out, Item item) {
        boolean loaderSaysLoaded = Loader.isModLoaded(MOD_ID);
        boolean available = Nae2CraftIntegration.isAvailable();
        out.add(assertion(!loaderSaysLoaded && !available, "nae2.gate.available",
                "NAE2 is absent, so isAvailable() reports the fallback path",
                "loaded=false available=false",
                "loaded=" + loaderSaysLoaded + " available=" + available));

        Map<Integer, List<ItemStack>> inputs = new LinkedHashMap<>();
        inputs.put(0, Collections.singletonList(new ItemStack(item, 2)));
        Map<Integer, ItemStack> outputs = new LinkedHashMap<>();
        outputs.put(0, new ItemStack(item, 1));

        boolean returned;
        String detail;
        try {
            returned = Nae2CraftIntegration.sendCraftRequest(inputs, outputs, true);
            detail = "returned=" + returned + " threw=false";
        } catch (Throwable throwable) {
            returned = true;
            detail = "returned=? threw=true error=" + describe(throwable);
        }
        out.add(assertion(!returned, "nae2.gate.send",
                "sendCraftRequest returns false without throwing when NAE2 is absent",
                "returned=false threw=false", detail));
    }

    private static void checkWireContract(List<AssertionResult> out, Item item) {
        ItemStack first = new ItemStack(item, 2);
        NBTTagCompound firstTag = new NBTTagCompound();
        firstTag.setString("scenario", VERIFIER_ID);
        firstTag.setInteger("marker", 0x4EA2);
        NBTTagCompound nested = new NBTTagCompound();
        nested.setLong("value", 7_000_000_123L);
        firstTag.setTag("nested", nested);
        first.setTagCompound(firstTag);
        ItemStack second = new ItemStack(item, 1);

        Map<Integer, List<ItemStack>> inputs = new LinkedHashMap<>();
        inputs.put(0, Collections.singletonList(first));
        inputs.put(4, Collections.singletonList(second));
        ItemStack outputA = new ItemStack(item, 3);
        ItemStack outputB = new ItemStack(item, 1);
        Map<Integer, ItemStack> outputs = new LinkedHashMap<>();
        outputs.put(0, outputA);
        outputs.put(1, outputB);

        NBTTagCompound built = Nae2CraftIntegration.buildRecipeTag(inputs, outputs, true);
        NBTTagCompound stopped = Nae2CraftIntegration.buildRecipeTag(inputs, outputs, false);

        List<String> slotProblems = new ArrayList<>();
        int populated = 0;
        for (int slot = 0; slot < SLOT_COUNT; slot++) {
            String key = SLOT_PREFIX + slot;
            if (!built.hasKey(key, Constants.NBT.TAG_LIST)) {
                slotProblems.add(key + "=missing-or-not-list");
                continue;
            }
            NBTTagList list = built.getTagList(key, Constants.NBT.TAG_COMPOUND);
            ItemStack supplied = inputs.containsKey(slot) ? inputs.get(slot).get(0) : null;
            boolean shouldExist = supplied != null && !supplied.isEmpty();
            if (shouldExist) {
                populated++;
                if (list.tagCount() != 1) {
                    slotProblems.add(key + "=entries:" + list.tagCount());
                } else if (!supplied.writeToNBT(new NBTTagCompound()).equals(list.getCompoundTagAt(0))) {
                    slotProblems.add(key + "=nbt-mismatch");
                }
            } else if (list.tagCount() != 0) {
                slotProblems.add(key + "=unexpected-entries:" + list.tagCount());
            }
        }
        for (String key : built.getKeySet()) {
            if (!key.startsWith(SLOT_PREFIX)) {
                continue;
            }
            try {
                int slot = Integer.parseInt(key.substring(SLOT_PREFIX.length()));
                if (slot < 0 || slot >= SLOT_COUNT) {
                    slotProblems.add(key + "=out-of-range");
                }
            } catch (NumberFormatException exception) {
                slotProblems.add(key + "=non-numeric");
            }
        }
        out.add(assertion(populated == inputs.size() && slotProblems.isEmpty(), "nae2.wire.slots",
                "recipe tag writes #0..#8 lists for exactly the supplied input slots",
                "slots=0,4 populated=" + inputs.size() + " otherSlots=empty",
                "populated=" + populated + " problems=" + slotProblems));

        List<String> outputProblems = new ArrayList<>();
        if (!built.hasKey("outputs", Constants.NBT.TAG_LIST)) {
            outputProblems.add("outputs=missing-or-not-list");
        } else {
            NBTTagList outputList = built.getTagList("outputs", Constants.NBT.TAG_COMPOUND);
            if (outputList.tagCount() != outputs.size()) {
                outputProblems.add("entries=" + outputList.tagCount());
            } else {
                int index = 0;
                for (ItemStack stack : outputs.values()) {
                    NBTTagCompound expected = stack.writeToNBT(new NBTTagCompound());
                    if (!expected.equals(outputList.getCompoundTagAt(index))) {
                        outputProblems.add("entry" + index + "=nbt-mismatch");
                    }
                    index++;
                }
            }
        }
        out.add(assertion(outputProblems.isEmpty(), "nae2.wire.outputs",
                "outputs list contains exactly the supplied output stacks",
                "entries=" + outputs.size(), "problems=" + outputProblems));

        List<String> compoundProblems = new ArrayList<>();
        if (!built.hasKey("nae2", Constants.NBT.TAG_COMPOUND)) {
            compoundProblems.add("nae2=missing-or-not-compound");
            compoundProblems.add("autoStart=true:missing");
        } else {
            NBTTagCompound nae2 = built.getCompoundTag("nae2");
            if (!nae2.getBoolean("craft")) {
                compoundProblems.add("craft=false");
            }
            if (!nae2.getBoolean("autoStart")) {
                compoundProblems.add("autoStart=true:false");
            }
        }
        if (!stopped.hasKey("nae2", Constants.NBT.TAG_COMPOUND)) {
            compoundProblems.add("autoStart=false:nae2-missing");
        } else {
            NBTTagCompound nae2 = stopped.getCompoundTag("nae2");
            if (!nae2.getBoolean("craft")) {
                compoundProblems.add("autoStart=false:craft=false");
            }
            if (nae2.getBoolean("autoStart")) {
                compoundProblems.add("autoStart=false:true");
            }
        }
        out.add(assertion(compoundProblems.isEmpty(), "nae2.wire.compound",
                "nae2 compound carries craft=true and the autoStart argument",
                "craft=true autoStart=true|false", "problems=" + compoundProblems));

        List<String> roundTripProblems = new ArrayList<>();
        if (!built.hasKey(SLOT_PREFIX + "0", Constants.NBT.TAG_LIST)
                || built.getTagList(SLOT_PREFIX + "0", Constants.NBT.TAG_COMPOUND).tagCount() != 1) {
            roundTripProblems.add("#0=no-entry");
        } else {
            NBTTagCompound written = built.getTagList(SLOT_PREFIX + "0", Constants.NBT.TAG_COMPOUND)
                    .getCompoundTagAt(0);
            ItemStack restored = new ItemStack(written);
            if (restored.getItem() != item) {
                roundTripProblems.add("item=" + String.valueOf(restored.getItem().getRegistryName()));
            }
            if (restored.getCount() != first.getCount()) {
                roundTripProblems.add("count=" + restored.getCount());
            }
            if (!firstTag.equals(restored.getTagCompound())) {
                roundTripProblems.add("nbt=mismatch");
            }
            if (!written.equals(restored.writeToNBT(new NBTTagCompound()))) {
                roundTripProblems.add("rewrite=mismatch");
            }
        }
        out.add(assertion(roundTripProblems.isEmpty(), "nae2.wire.roundtrip",
                "an input stack from the wire tag round-trips through ItemStack NBT",
                "item=ae2enhanced:smart_pattern count=" + first.getCount() + " nbt=round-trip",
                "problems=" + roundTripProblems));

        List<String> predicateProblems = new ArrayList<>();
        if (!Nae2CraftIntegration.hasCraftTagForTest(built)) {
            predicateProblems.add("complete-tag=false");
        }
        NBTTagCompound withoutNae2 = built.copy();
        withoutNae2.removeTag("nae2");
        if (Nae2CraftIntegration.hasCraftTagForTest(withoutNae2)) {
            predicateProblems.add("without-nae2=true");
        }
        NBTTagCompound disabled = built.copy();
        disabled.getCompoundTag("nae2").setBoolean("craft", false);
        if (Nae2CraftIntegration.hasCraftTagForTest(disabled)) {
            predicateProblems.add("craft-false=true");
        }
        if (Nae2CraftIntegration.hasCraftTagForTest(null)) {
            predicateProblems.add("null=true");
        }
        out.add(assertion(predicateProblems.isEmpty(), "nae2.wire.predicate",
                "craft-tag predicate accepts the built tag and rejects incomplete tags",
                "complete=true without-nae2=false craft-false=false null=false",
                "problems=" + predicateProblems));
    }

    private static AssertionResult assertion(boolean ok, String prefix, String message,
                                             String expected, String actual) {
        String text = prefix + ": " + message;
        return ok ? AssertionResult.pass(OP, text, expected, actual)
                : AssertionResult.fail(OP, text, expected, actual);
    }

    private static boolean allPassed(List<AssertionResult> results) {
        for (AssertionResult result : results) {
            if (result.status != ScenarioStatus.PASS) {
                return false;
            }
        }
        return !results.isEmpty();
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }
}
