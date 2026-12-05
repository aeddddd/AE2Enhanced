package com.github.aeddddd.ae2enhanced.tile;

import appeng.items.misc.ItemEncodedPattern;
import appeng.me.helpers.AENetworkProxy;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.storage.ISaveHandler;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 旧存档 items 里 Slot >= UPGRADE_SLOTS 的样板在 onLoad 时迁移进样板索引.
 *
 * <p>走成功路径：样板用可解码的 processing 编码（NBT 含 {@code in}/{@code out} 物品列表，
 * {@code crafting=false}），{@code ItemEncodedPattern.getPatternForItem} 会构造
 * {@code PatternHelper}；processing 样板不查工作台配方，因此无头环境可解码。迁移成功后
 * legacy 槽清空且不再写回 items；解码失败的兜底语义（legacy 槽保留并随 serializeNBT 往返）
 * 由 {@code PatternItemHandler.serializeNBT} 保证，本测试通过前置断言确认输入确实是 legacy 槽。</p>
 */
class AssemblyLegacyMigrationTest {

    private static final int LEGACY_SLOT_A = TileAssemblyController.UPGRADE_SLOTS;
    private static final int LEGACY_SLOT_B = TileAssemblyController.UPGRADE_SLOTS + 1;

    private static ItemEncodedPattern patternItem;

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
        if (TileEntity.getKey(TileAssemblyController.class) == null) {
            TileEntity.register("ae2enhanced:assembly_controller", TileAssemblyController.class);
        }
        patternItem = registerPatternItem();
    }

    /** ItemStack NBT 只按注册名落盘，未注册的 ItemEncodedPattern 会写成 minecraft:air. */
    private static ItemEncodedPattern registerPatternItem() {
        ResourceLocation id = new ResourceLocation("ae2enhanced", "test_encoded_pattern");
        Item existing = ForgeRegistries.ITEMS.getValue(id);
        if (existing instanceof ItemEncodedPattern) {
            return (ItemEncodedPattern) existing;
        }
        ItemEncodedPattern item = new ItemEncodedPattern();
        item.setRegistryName(id);
        ForgeRegistries.ITEMS.register(item);
        return item;
    }

    @TempDir
    Path worldDir;

    @Test
    void onLoadMovesLegacyItemsSlotsIntoThePatternIndex() {
        TileAssemblyController tile = new TileAssemblyController();
        tile.readFromNBT(legacySave(encodedPattern(Items.IRON_INGOT, Items.DIAMOND),
                encodedPattern(Items.GOLD_INGOT, Items.EMERALD)));

        // 迁移前：两个样板确实落在 legacy 槽 6/7，索引仍为空.
        assertThat(tile.getItemHandler().legacyPattern(LEGACY_SLOT_A).getItem())
                .isInstanceOf(ItemEncodedPattern.class);
        assertThat(tile.getItemHandler().legacyPattern(LEGACY_SLOT_B).getItem())
                .isInstanceOf(ItemEncodedPattern.class);
        // getPatternSlotStack 在迁移期会回退到 legacy 槽，无法区分；用索引占用数确认尚未迁移.
        assertThat(tile.getPatternCount()).isZero();

        attachWorld(tile);
        tile.onLoad();

        assertThat(tile.getPatternSlotStack(0).getItem()).isInstanceOf(ItemEncodedPattern.class);
        assertThat(tile.getPatternSlotStack(1).getItem()).isInstanceOf(ItemEncodedPattern.class);
        assertThat(tile.getItemHandler().legacyPattern(LEGACY_SLOT_A).isEmpty()).isTrue();
        assertThat(tile.getItemHandler().legacyPattern(LEGACY_SLOT_B).isEmpty()).isTrue();
        assertThat(tile.getPatternCount()).isEqualTo(2);

        NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
        NBTTagList items = saved.getCompoundTag("items").getTagList("Items", 10);
        for (int i = 0; i < items.tagCount(); i++) {
            NBTTagCompound entry = items.getCompoundTagAt(i);
            assertThat(slotOf(entry)).isLessThan(TileAssemblyController.UPGRADE_SLOTS);
        }
    }

    @Test
    void legacyPatternsBeyondTheCardCurveGrowTheIndexOnMigration() {
        int highIndex = 600;
        TileAssemblyController tile = new TileAssemblyController();
        tile.readFromNBT(legacySaveAt(TileAssemblyController.UPGRADE_SLOTS + highIndex,
                encodedPattern(Items.IRON_INGOT, Items.DIAMOND)));

        attachWorld(tile);
        tile.onLoad();

        // 旧存档 0 张卡（新曲线 510 槽），样板在索引 600：迁移必须扩容量而不是丢弃
        assertThat(tile.getPatternSlotCount()).isGreaterThanOrEqualTo(highIndex + 1);
        assertThat(tile.getPatternSlotStack(highIndex).getItem())
                .isInstanceOf(ItemEncodedPattern.class);
        assertThat(tile.getItemHandler().legacyPattern(
                TileAssemblyController.UPGRADE_SLOTS + highIndex).isEmpty()).isTrue();
        assertThat(tile.getPatternCount()).isEqualTo(1);
    }

    private void attachWorld(TileAssemblyController tile) {
        World world = mock(World.class);
        ISaveHandler saveHandler = mock(ISaveHandler.class);
        when(saveHandler.getWorldDirectory()).thenReturn(worldDir.toFile());
        when(world.getSaveHandler()).thenReturn(saveHandler);
        when(world.getBlockState(any())).thenReturn(Blocks.STONE.getDefaultState());
        tile.setWorld(world);
        tile.setPos(new BlockPos(1, 2, 3));
        tile.proxy = mock(AENetworkProxy.class);
    }

    /** 旧存档 items：Slot=6/7 放样板，Size 小于当前基础容量，覆盖 readFromNBT 的扩容分支. */
    private static NBTTagCompound legacySave(ItemStack first, ItemStack second) {
        NBTTagList list = new NBTTagList();
        list.appendTag(withSlot(first, LEGACY_SLOT_A));
        list.appendTag(withSlot(second, LEGACY_SLOT_B));

        NBTTagCompound items = new NBTTagCompound();
        items.setTag("Items", list);
        items.setInteger("Size", LEGACY_SLOT_B + 1);

        NBTTagCompound root = new NBTTagCompound();
        root.setTag("items", items);
        return root;
    }

    /** 任意槽位一条样板的旧存档 items. */
    private static NBTTagCompound legacySaveAt(int slot, ItemStack pattern) {
        NBTTagList list = new NBTTagList();
        list.appendTag(withSlot(pattern, slot));

        NBTTagCompound items = new NBTTagCompound();
        items.setTag("Items", list);
        items.setInteger("Size", slot + 1);

        NBTTagCompound root = new NBTTagCompound();
        root.setTag("items", items);
        return root;
    }

    private static NBTTagCompound withSlot(ItemStack stack, int slot) {
        NBTTagCompound tag = stack.writeToNBT(new NBTTagCompound());
        tag.setInteger("Count", stack.getCount());
        if (slot <= 255) {
            tag.setByte("Slot", (byte) slot);
        } else {
            tag.setInteger("Slot", slot);
        }
        return tag;
    }

    private static int slotOf(NBTTagCompound tag) {
        return tag.getTagId("Slot") == Constants.NBT.TAG_INT
                ? tag.getInteger("Slot")
                : tag.getByte("Slot") & 0xFF;
    }

    /** processing 编码样板：PatternHelper 只读取 in/out 与 crafting 标志. */
    private static ItemStack encodedPattern(net.minecraft.item.Item input, net.minecraft.item.Item output) {
        NBTTagList in = new NBTTagList();
        in.appendTag(new ItemStack(input, 1).writeToNBT(new NBTTagCompound()));

        NBTTagList out = new NBTTagList();
        out.appendTag(new ItemStack(output, 1).writeToNBT(new NBTTagCompound()));

        NBTTagCompound tag = new NBTTagCompound();
        tag.setBoolean("crafting", false);
        tag.setTag("in", in);
        tag.setTag("out", out);

        ItemStack stack = new ItemStack(patternItem);
        stack.setTagCompound(tag);
        return stack;
    }
}
