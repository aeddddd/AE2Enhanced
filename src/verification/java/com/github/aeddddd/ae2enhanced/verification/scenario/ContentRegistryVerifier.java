package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.registry.content.ContentDefinition;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.IForgeRegistry;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * T2 core.content 服务端语义场景：验证 Forge 注册表确实包含
 * {@link ContentDefinition} 声明的方块/物品/方块物品/Tile，声明本身没有重复或孤儿，
 * 并通过真实 ItemStack NBT 往返证明内容类可以在专用服上实例化和持久化。
 *
 * <p>不覆盖客户端模型、渲染或材质；这些属于 T3/T4。</p>
 */
public final class ContentRegistryVerifier implements ScenarioVerifier {
    public static final String VERIFIER_ID = "content-registry";
    public static final String CONDITION_COMPLETE = "complete";

    private static final String OP = "run_verifier";

    private static final String[][] REPRESENTATIVE_BLOCKS = {
            {"assembly_controller", "com.github.aeddddd.ae2enhanced.block.BlockAssemblyController"},
            {"network_access_node", "com.github.aeddddd.ae2enhanced.block.BlockNetworkAccessNode"},
            {"display_panel", "com.github.aeddddd.ae2enhanced.block.BlockDisplayPanel"},
            {"personal_dimension_manager", "com.github.aeddddd.ae2enhanced.dimension.BlockPersonalDimensionManager"}
    };
    private static final String[][] REPRESENTATIVE_ITEMS = {
            {"upgrade_card", "com.github.aeddddd.ae2enhanced.item.ItemUpgradeCard"},
            {"me_omni_tool", "com.github.aeddddd.ae2enhanced.omnitool.ItemAdvancedMEOmniTool"},
            {"smart_pattern", "com.github.aeddddd.ae2enhanced.item.ItemSmartPattern"},
            {"omni_wireless_terminal_ii", "com.github.aeddddd.ae2enhanced.item.ItemOmniWirelessTerminalV2"},
            {"guide_book", "com.github.aeddddd.ae2enhanced.guide.item.ItemGuideBook"}
    };
    private static final String[][] REPRESENTATIVE_TILES = {
            {"assembly_controller", "com.github.aeddddd.ae2enhanced.tile.TileAssemblyController"},
            {"network_access_node", "com.github.aeddddd.ae2enhanced.tile.TileNetworkAccessNode"},
            {"display_panel", "com.github.aeddddd.ae2enhanced.tile.TileDisplayPanel"}
    };

    private final WorldServer world;
    private final Path workspace;
    private boolean done;
    private boolean passed;
    private List<AssertionResult> assertions = Collections.emptyList();

    public ContentRegistryVerifier(String mode, WorldServer world, Path workspace) {
        this.world = world;
        this.workspace = workspace;
    }

    @Override
    public synchronized void start() {
        List<AssertionResult> out = new ArrayList<>();
        try {
            checkBlockRegistry(out);
            checkItemRegistry(out);
            checkItemBlocks(out);
            checkDefinitionDuplicates(out);
            checkDefinitionOrphans(out);
            checkTileMapping(out);
            checkRepresentativeClasses(out);
            checkNbtRoundTrip(out);
        } catch (Throwable throwable) {
            out.add(AssertionResult.error(OP, "content verifier failed: " + describe(throwable), null));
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

    private static void checkBlockRegistry(List<AssertionResult> out) {
        IForgeRegistry<Block> registry = ForgeRegistries.BLOCKS;
        int declared = 0;
        List<String> missing = new ArrayList<>();
        List<String> namespaceMismatch = new ArrayList<>();
        List<String> getterMismatch = new ArrayList<>();
        for (ContentDefinition.BlockDefinition definition : ContentDefinition.BLOCKS) {
            if (!definition.condition.isEnabled()) {
                continue;
            }
            declared++;
            ResourceLocation key = new ResourceLocation(AE2Enhanced.MOD_ID, definition.registryName);
            Block block = registry.getValue(key);
            if (block == null) {
                missing.add(key.toString());
                continue;
            }
            if (block.getRegistryName() == null || !AE2Enhanced.MOD_ID.equals(block.getRegistryName().getNamespace())) {
                namespaceMismatch.add(definition.registryName + "->" + block.getRegistryName());
            }
            if (definition.getter.get() != block) {
                getterMismatch.add(definition.registryName);
            }
        }
        boolean ok = declared > 0 && missing.isEmpty() && namespaceMismatch.isEmpty() && getterMismatch.isEmpty();
        out.add(assertion(ok, "content.registry.blocks",
                "declared blocks are registered under " + AE2Enhanced.MOD_ID,
                "declared=" + declared + " missing=[] namespaceMismatch=[] getterMismatch=[]",
                "declared=" + declared + " missing=" + missing + " namespaceMismatch=" + namespaceMismatch
                        + " getterMismatch=" + getterMismatch));
    }

    private static void checkItemRegistry(List<AssertionResult> out) {
        IForgeRegistry<Item> registry = ForgeRegistries.ITEMS;
        int declared = 0;
        List<String> missing = new ArrayList<>();
        List<String> namespaceMismatch = new ArrayList<>();
        List<String> getterMismatch = new ArrayList<>();
        for (ContentDefinition.ItemDefinition definition : ContentDefinition.ITEMS) {
            if (!definition.condition.isEnabled()) {
                continue;
            }
            declared++;
            ResourceLocation key = new ResourceLocation(AE2Enhanced.MOD_ID, definition.registryName);
            Item item = registry.getValue(key);
            if (item == null) {
                missing.add(key.toString());
                continue;
            }
            if (item.getRegistryName() == null || !AE2Enhanced.MOD_ID.equals(item.getRegistryName().getNamespace())) {
                namespaceMismatch.add(definition.registryName + "->" + item.getRegistryName());
            }
            if (definition.getter.get() != item) {
                getterMismatch.add(definition.registryName);
            }
        }
        boolean ok = declared > 0 && missing.isEmpty() && namespaceMismatch.isEmpty() && getterMismatch.isEmpty();
        out.add(assertion(ok, "content.registry.items",
                "declared items are registered under " + AE2Enhanced.MOD_ID,
                "declared=" + declared + " missing=[] namespaceMismatch=[] getterMismatch=[]",
                "declared=" + declared + " missing=" + missing + " namespaceMismatch=" + namespaceMismatch
                        + " getterMismatch=" + getterMismatch));
    }

    private static void checkItemBlocks(List<AssertionResult> out) {
        int expected = 0;
        List<String> mismatch = new ArrayList<>();
        for (ContentDefinition.BlockDefinition definition : ContentDefinition.BLOCKS) {
            if (!definition.condition.isEnabled() || !definition.itemBlock) {
                continue;
            }
            expected++;
            ResourceLocation key = new ResourceLocation(AE2Enhanced.MOD_ID, definition.registryName);
            Block block = ForgeRegistries.BLOCKS.getValue(key);
            Item item = ForgeRegistries.ITEMS.getValue(key);
            if (block == null || !(item instanceof ItemBlock) || ((ItemBlock) item).getBlock() != block) {
                mismatch.add(definition.registryName);
            }
        }
        boolean ok = expected > 0 && mismatch.isEmpty();
        out.add(assertion(ok, "content.registry.item_blocks",
                "every item-bearing block has a matching ItemBlock entry",
                "itemBlocks=" + expected + " mismatch=[]",
                "itemBlocks=" + expected + " mismatch=" + mismatch));
    }

    private static void checkDefinitionDuplicates(List<AssertionResult> out) {
        List<String> duplicates = new ArrayList<>();
        duplicates.addAll(findDuplicates(blockNames()));
        duplicates.addAll(findDuplicates(itemNames()));
        duplicates.addAll(findDuplicates(tileNames()));
        boolean ok = duplicates.isEmpty();
        out.add(assertion(ok, "content.definition.duplicates",
                "ContentDefinition has no duplicate registry names",
                "duplicates=[]",
                "duplicates=" + duplicates));
    }

    private static void checkDefinitionOrphans(List<AssertionResult> out) {
        Set<String> blockNames = new LinkedHashSet<>(blockNames());
        List<String> orphans = new ArrayList<>();
        for (ContentDefinition.TileDefinition definition : ContentDefinition.TILES) {
            if (!definition.condition.isEnabled()) {
                continue;
            }
            String blockName;
            if (definition.block == null) {
                blockName = definition.registryName;
            } else {
                Block block = definition.block.get();
                if (block == null || block.getRegistryName() == null) {
                    orphans.add(definition.registryName + "->unbound-block");
                    continue;
                }
                blockName = block.getRegistryName().getPath();
            }
            if (!blockNames.contains(blockName)
                    || ForgeRegistries.BLOCKS.getValue(new ResourceLocation(AE2Enhanced.MOD_ID, blockName)) == null) {
                orphans.add(definition.registryName + "->" + blockName);
            }
        }
        boolean ok = orphans.isEmpty();
        out.add(assertion(ok, "content.definition.orphans",
                "every enabled tile declaration resolves to a declared and registered block",
                "orphans=[]",
                "orphans=" + orphans));
    }

    private static void checkTileMapping(List<AssertionResult> out) {
        int enabled = 0;
        List<String> mismatch = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        for (ContentDefinition.TileDefinition definition : ContentDefinition.TILES) {
            if (!definition.condition.isEnabled()) {
                continue;
            }
            enabled++;
            ResourceLocation expected = new ResourceLocation(AE2Enhanced.MOD_ID, definition.registryName);
            ResourceLocation actual = TileEntity.getKey(definition.tileClass);
            if (!expected.equals(actual)) {
                mismatch.add(definition.registryName + "->" + actual);
            } else if (!keys.add(actual.toString())) {
                mismatch.add(definition.registryName + "->duplicate-key");
            }
        }
        boolean ok = enabled > 0 && mismatch.isEmpty();
        out.add(assertion(ok, "content.tile.mapping",
                "TileEntity registry maps each declared tile class to its block registry name",
                "tiles=" + enabled + " mismatch=[]",
                "tiles=" + enabled + " mismatch=" + mismatch));
    }

    private static void checkRepresentativeClasses(List<AssertionResult> out) {
        List<String> blockMismatch = new ArrayList<>();
        for (String[] entry : REPRESENTATIVE_BLOCKS) {
            Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(AE2Enhanced.MOD_ID, entry[0]));
            if (block == null || !entry[1].equals(block.getClass().getName())) {
                blockMismatch.add(entry[0] + "->" + (block == null ? "missing" : block.getClass().getName()));
            }
        }
        List<String> itemMismatch = new ArrayList<>();
        for (String[] entry : REPRESENTATIVE_ITEMS) {
            Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(AE2Enhanced.MOD_ID, entry[0]));
            if (item == null || !entry[1].equals(item.getClass().getName())) {
                itemMismatch.add(entry[0] + "->" + (item == null ? "missing" : item.getClass().getName()));
            }
        }
        List<String> tileMismatch = new ArrayList<>();
        for (String[] entry : REPRESENTATIVE_TILES) {
            ResourceLocation key = new ResourceLocation(AE2Enhanced.MOD_ID, entry[0]);
            Class<? extends TileEntity> tileClass = null;
            for (ContentDefinition.TileDefinition definition : ContentDefinition.TILES) {
                if (definition.registryName.equals(entry[0])) {
                    tileClass = definition.tileClass;
                    break;
                }
            }
            if (tileClass == null || !entry[1].equals(tileClass.getName()) || !key.equals(TileEntity.getKey(tileClass))) {
                tileMismatch.add(entry[0] + "->" + (tileClass == null ? "missing" : tileClass.getName()));
            }
        }
        out.add(assertion(blockMismatch.isEmpty(), "content.classes.block",
                "representative block classes are loadable and match the registry",
                "mismatch=[]", "mismatch=" + blockMismatch));
        out.add(assertion(itemMismatch.isEmpty(), "content.classes.item",
                "representative item classes are loadable and match the registry",
                "mismatch=[]", "mismatch=" + itemMismatch));
        out.add(assertion(tileMismatch.isEmpty(), "content.classes.tile",
                "representative tile classes are loadable and registered",
                "mismatch=[]", "mismatch=" + tileMismatch));
    }

    private static void checkNbtRoundTrip(List<AssertionResult> out) {
        ResourceLocation key = new ResourceLocation(AE2Enhanced.MOD_ID, "smart_pattern");
        Item item = ForgeRegistries.ITEMS.getValue(key);
        if (item == null) {
            out.add(assertion(false, "content.stack.nbt_roundtrip",
                    "registered item stack preserves item, count and NBT",
                    "item=" + key + " count=3 nbt=round-trip", "item missing"));
            return;
        }
        ItemStack original = new ItemStack(item, 3);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("ae2eScenario", "content-registration-smoke");
        tag.setInteger("marker", 0x5EED);
        NBTTagCompound nested = new NBTTagCompound();
        nested.setLong("value", 9_000_000_000L);
        tag.setTag("nested", nested);
        original.setTagCompound(tag);

        NBTTagCompound written = original.writeToNBT(new NBTTagCompound());
        ItemStack restored = new ItemStack(written);
        boolean itemMatches = restored.getItem() == item;
        boolean countMatches = restored.getCount() == 3;
        boolean tagMatches = tag.equals(restored.getTagCompound());
        boolean rewriteMatches = written.equals(restored.writeToNBT(new NBTTagCompound()));
        boolean ok = itemMatches && countMatches && tagMatches && rewriteMatches;
        out.add(assertion(ok, "content.stack.nbt_roundtrip",
                "registered item stack preserves item, count and NBT",
                "item=" + key + " count=3 nbt=round-trip",
                "item=" + (itemMatches ? "match" : "mismatch")
                        + " count=" + (countMatches ? "3" : String.valueOf(restored.getCount()))
                        + " tag=" + (tagMatches ? "round-trip" : "mismatch")
                        + " rewrite=" + rewriteMatches));
    }

    private static List<String> blockNames() {
        List<String> names = new ArrayList<>();
        for (ContentDefinition.BlockDefinition definition : ContentDefinition.BLOCKS) {
            names.add(definition.registryName);
        }
        return names;
    }

    private static List<String> itemNames() {
        List<String> names = new ArrayList<>();
        for (ContentDefinition.ItemDefinition definition : ContentDefinition.ITEMS) {
            names.add(definition.registryName);
        }
        return names;
    }

    private static List<String> tileNames() {
        List<String> names = new ArrayList<>();
        for (ContentDefinition.TileDefinition definition : ContentDefinition.TILES) {
            names.add(definition.registryName);
        }
        return names;
    }

    private static List<String> findDuplicates(List<String> names) {
        Set<String> seen = new HashSet<>();
        List<String> duplicates = new ArrayList<>();
        for (String name : names) {
            if (!seen.add(name)) {
                duplicates.add(name);
            }
        }
        return duplicates;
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
