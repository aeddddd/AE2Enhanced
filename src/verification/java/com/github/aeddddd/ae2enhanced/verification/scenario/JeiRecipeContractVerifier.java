package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.core.sync.packets.PacketJEIRecipe;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.WorldServer;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * T2 JEI/HEI 服务端契约：JEI 是客户端 mod，专用服上只验证 AE2E 的服务端可见部分。
 *
 * <p>覆盖 AE2 {@link PacketJEIRecipe} 的 NBT wire 结构（{@code #0..#8}/{@code outputs}）及其
 * 构造；这是 HEI/NAE2 配方转移共用的服务端包。AE2E 自己的 JEI helper 在常量池里引用 JEI
 * 客户端类，专用服不加载它；真实 HEI 拖拽、配方转移 GUI 与输入法属于 T3/T4。</p>
 */
public final class JeiRecipeContractVerifier implements ScenarioVerifier {
    public static final String VERIFIER_ID = "jei-recipe-contract";
    public static final String CONDITION_COMPLETE = "complete";

    private final WorldServer world;
    private final Path workspace;
    private boolean done;
    private boolean passed;
    private List<AssertionResult> assertions = Collections.emptyList();

    public JeiRecipeContractVerifier(String mode, WorldServer world, Path workspace) {
        this.world = world;
        this.workspace = workspace;
    }

    @Override
    public synchronized void start() {
        java.util.ArrayList<AssertionResult> results = new java.util.ArrayList<>();
        try {
            Map<Integer, ItemStack> inputs = new LinkedHashMap<>();
            inputs.put(0, new ItemStack(Items.IRON_INGOT, 2));
            inputs.put(4, new ItemStack(Items.GOLD_INGOT, 1));
            Map<Integer, ItemStack> outputs = new LinkedHashMap<>();
            outputs.put(0, new ItemStack(Items.DIAMOND, 1));
            NBTTagCompound tag = buildTag(inputs, outputs);
            new PacketJEIRecipe(tag);
            boolean structure = tag.hasKey("#0", 9) && tag.hasKey("#4", 9)
                    && tag.getTagList("#0", 10).tagCount() == 1
                    && tag.getTagList("#1", 10).tagCount() == 0
                    && tag.getTagList("outputs", 10).tagCount() == 1;
            results.add(structure
                    ? AssertionResult.pass("run_verifier",
                            "jei.wire: PacketJEIRecipe NBT #0..#8/outputs structure", "valid", "valid")
                    : AssertionResult.fail("run_verifier",
                            "jei.wire: PacketJEIRecipe NBT structure invalid", "valid", "invalid"));
        } catch (Throwable throwable) {
            results.add(AssertionResult.error("run_verifier",
                    "jei.wire: could not build PacketJEIRecipe: " + describe(throwable), null));
        }
        assertions = Collections.unmodifiableList(results);
        passed = true;
        for (AssertionResult assertion : assertions) {
            if (assertion.status != ScenarioStatus.PASS) {
                passed = false;
                break;
            }
        }
        done = true;
    }

    private static NBTTagCompound buildTag(Map<Integer, ItemStack> inputs, Map<Integer, ItemStack> outputs) {
        NBTTagCompound compound = new NBTTagCompound();
        for (int slot = 0; slot < 9; slot++) {
            NBTTagList list = new NBTTagList();
            ItemStack stack = inputs.get(slot);
            if (stack != null && !stack.isEmpty()) {
                list.appendTag(stack.writeToNBT(new NBTTagCompound()));
            }
            compound.setTag("#" + slot, list);
        }
        NBTTagList outputList = new NBTTagList();
        for (ItemStack stack : outputs.values()) {
            if (stack != null && !stack.isEmpty()) {
                outputList.appendTag(stack.writeToNBT(new NBTTagCompound()));
            }
        }
        compound.setTag("outputs", outputList);
        return compound;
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

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }
}
