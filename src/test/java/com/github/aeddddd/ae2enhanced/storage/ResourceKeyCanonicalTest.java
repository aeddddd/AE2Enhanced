package com.github.aeddddd.ae2enhanced.storage;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLongArray;
import net.minecraft.nbt.NBTTagString;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ResourceKey} 规范化测试：同一 NBT 内容必须得到同一身份，
 * 不同内容、不同类型或不同 list 顺序必须保持区分。
 */
class ResourceKeyCanonicalTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static ItemStack iron(NBTTagCompound tag) {
        ItemStack stack = new ItemStack(Items.IRON_INGOT);
        if (tag != null) {
            stack.setTagCompound(tag);
        }
        return stack;
    }

    private static NBTTagCompound allTypes() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setByte("zb", (byte) -7);
        tag.setShort("zs", (short) 1234);
        tag.setInteger("zi", -42);
        tag.setLong("zl", 9000000000L);
        tag.setFloat("zf", 1.5f);
        tag.setDouble("zd", -2.25d);
        tag.setByteArray("zbytes", new byte[]{1, -2, 127});
        tag.setString("zstr", "va;l=ue");
        tag.setIntArray("zints", new int[]{-1, 0, 7});
        tag.setTag("zlongs", new NBTTagLongArray(new long[]{-5L, 6L}));

        NBTTagList list = new NBTTagList();
        list.appendTag(new NBTTagInt(3));
        list.appendTag(new net.minecraft.nbt.NBTTagInt(1));
        list.appendTag(new net.minecraft.nbt.NBTTagInt(2));
        tag.setTag("zlist", list);

        NBTTagCompound nested = new NBTTagCompound();
        nested.setString("k1", "v1");
        nested.setString("k2", "v2");
        tag.setTag("znested", nested);
        return tag;
    }

    private static NBTTagCompound allTypesReordered() {
        NBTTagCompound nested = new NBTTagCompound();
        nested.setString("k2", "v2");
        nested.setString("k1", "v1");

        NBTTagList list = new NBTTagList();
        list.appendTag(new NBTTagInt(3));
        list.appendTag(new net.minecraft.nbt.NBTTagInt(1));
        list.appendTag(new net.minecraft.nbt.NBTTagInt(2));

        NBTTagCompound tag = new NBTTagCompound();
        tag.setTag("znested", nested);
        tag.setTag("zlist", list);
        tag.setTag("zlongs", new NBTTagLongArray(new long[]{-5L, 6L}));
        tag.setIntArray("zints", new int[]{-1, 0, 7});
        tag.setString("zstr", "va;l=ue");
        tag.setByteArray("zbytes", new byte[]{1, -2, 127});
        tag.setDouble("zd", -2.25d);
        tag.setFloat("zf", 1.5f);
        tag.setLong("zl", 9000000000L);
        tag.setInteger("zi", -42);
        tag.setShort("zs", (short) 1234);
        tag.setByte("zb", (byte) -7);
        return tag;
    }

    @Test
    void sameContentDifferentInsertionOrderSharesIdentity() {
        NBTTagCompound first = allTypes();
        NBTTagCompound second = allTypesReordered();

        assertThat(NbtCanonicalizer.canonical(first)).isEqualTo(NbtCanonicalizer.canonical(second));

        ResourceKey keyA = ResourceKey.of(iron(first));
        ResourceKey keyB = ResourceKey.of(iron(second));
        assertThat(keyA).isEqualTo(keyB);
        assertThat(keyA.hashCode()).isEqualTo(keyB.hashCode());
        assertThat(keyA.compareTo(keyB)).isZero();
    }

    @Test
    void differentContentIsNotEqual() {
        NBTTagCompound base = new NBTTagCompound();
        base.setString("v", "a");
        NBTTagCompound other = new NBTTagCompound();
        other.setString("v", "b");

        ResourceKey keyA = ResourceKey.of(iron(base));
        ResourceKey keyB = ResourceKey.of(iron(other));
        assertThat(keyA).isNotEqualTo(keyB);
        assertThat(keyA.compareTo(keyB)).isNotZero();
        assertThat(keyA.canonicalForTest()).isNotEqualTo(keyB.canonicalForTest());

        NBTTagCompound bytesA = new NBTTagCompound();
        bytesA.setByteArray("v", new byte[]{1, 2, 3});
        NBTTagCompound bytesB = new NBTTagCompound();
        bytesB.setByteArray("v", new byte[]{1, 2, 4});
        assertThat(ResourceKey.of(iron(bytesA))).isNotEqualTo(ResourceKey.of(iron(bytesB)));

        NBTTagCompound longsA = new NBTTagCompound();
        longsA.setTag("v", new NBTTagLongArray(new long[]{1L, 2L}));
        NBTTagCompound longsB = new NBTTagCompound();
        longsB.setTag("v", new NBTTagLongArray(new long[]{1L, 3L}));
        assertThat(ResourceKey.of(iron(longsA))).isNotEqualTo(ResourceKey.of(iron(longsB)));
    }

    @Test
    void listOrderIsPartOfIdentity() {
        NBTTagCompound forward = new NBTTagCompound();
        NBTTagList forwardList = new NBTTagList();
        forwardList.appendTag(new NBTTagString("a"));
        forwardList.appendTag(new NBTTagString("b"));
        forward.setTag("v", forwardList);

        NBTTagCompound reversed = new NBTTagCompound();
        NBTTagList reversedList = new NBTTagList();
        reversedList.appendTag(new NBTTagString("b"));
        reversedList.appendTag(new NBTTagString("a"));
        reversed.setTag("v", reversedList);

        assertThat(NbtCanonicalizer.canonical(forward)).isNotEqualTo(NbtCanonicalizer.canonical(reversed));
        assertThat(ResourceKey.of(iron(forward))).isNotEqualTo(ResourceKey.of(iron(reversed)));
    }

    @Test
    void nullNbtIsEmptyAndDistinctFromEmptyCompound() {
        assertThat(NbtCanonicalizer.canonical(null)).isEmpty();
        assertThat(NbtCanonicalizer.canonical(new NBTTagCompound())).isEqualTo("{}");

        ResourceKey noTag = ResourceKey.of(iron(null));
        ResourceKey emptyTag = ResourceKey.of(iron(new NBTTagCompound()));
        assertThat(noTag.canonicalForTest()).isEqualTo("minecraft:iron_ingot@0#");
        assertThat(emptyTag.canonicalForTest()).isEqualTo("minecraft:iron_ingot@0#{}");
        assertThat(noTag).isNotEqualTo(emptyTag);
        assertThat(noTag).isEqualTo(ResourceKey.of(iron(null)));
    }

    @Test
    void canonicalTextIsSortedAndEscaped() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setInteger("b", 1);
        tag.setString("a", "x");
        assertThat(NbtCanonicalizer.canonical(tag)).isEqualTo("{Sa=x;ib=1}");

        NBTTagCompound escaped = new NBTTagCompound();
        escaped.setString("k", "a;b");
        assertThat(NbtCanonicalizer.canonical(escaped)).isEqualTo("{Sk=a\\;b}");
    }

    @Test
    void treeMapKeepsSingleEntryForEqualKeys() {
        Map<ResourceKey, String> map = new TreeMap<>();
        ResourceKey first = ResourceKey.of(iron(allTypes()));
        ResourceKey second = ResourceKey.of(iron(allTypesReordered()));
        map.put(first, "first");
        map.put(second, "second");

        assertThat(map).hasSize(1);
        assertThat(map.get(first)).isEqualTo("second");
    }

    @Test
    void descriptorAccessorExposesIdentity() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("kind", "water");
        ResourceKey key = ResourceKey.of(iron(tag));

        assertThat(key.descriptor().getItem()).isSameAs(Items.IRON_INGOT);
        assertThat(key.descriptor().getMeta()).isZero();
        assertThat(key.descriptor().getNbt()).isEqualTo(tag);
    }
}
