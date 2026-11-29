package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AssemblyPatternIndexTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static ItemStack stack(int count) {
        return new ItemStack(Items.REDSTONE, count);
    }

    private static IAEItemStack ae(ItemStack stack) {
        IAEItemStack result = AEItemStack.fromItemStack(stack);
        assertThat(result).isNotNull();
        return result;
    }

    private static ICraftingPatternDetails details(IAEItemStack input, IAEItemStack output) {
        ICraftingPatternDetails details = mock(ICraftingPatternDetails.class);
        IAEItemStack[] inputs = { input };
        IAEItemStack[] outputs = { output };
        when(details.getInputs()).thenReturn(inputs);
        when(details.getOutputs()).thenReturn(outputs);
        when(details.getCondensedInputs()).thenReturn(inputs);
        when(details.getCondensedOutputs()).thenReturn(outputs);
        when(details.isCraftable()).thenReturn(true);
        when(details.canSubstitute()).thenReturn(false);
        return details;
    }

    private static AssemblyPatternRecord record(ItemStack pattern, IAEItemStack input,
                                                IAEItemStack output) {
        return AssemblyPatternRecord.create(pattern, details(input, output), true, false);
    }

    private static AssemblyPatternRecord record(IAEItemStack input, IAEItemStack output) {
        return record(stack(1), input, output);
    }

    @Test
    void nbtOrderDoesNotChangeSemanticKey() {
        NBTTagCompound first = new NBTTagCompound();
        first.setInteger("a", 1);
        first.setString("b", "x");

        NBTTagCompound second = new NBTTagCompound();
        second.setString("b", "x");
        second.setInteger("a", 1);

        ItemStack firstInput = stack(1);
        firstInput.setTagCompound(first);
        ItemStack secondInput = stack(1);
        secondInput.setTagCompound(second);

        AssemblyPatternRecord a = record(ae(firstInput), ae(stack(1)));
        AssemblyPatternRecord b = record(ae(secondInput), ae(stack(1)));

        assertThat(a.keyHigh()).isEqualTo(b.keyHigh());
        assertThat(a.keyLow()).isEqualTo(b.keyLow());
    }

    @Test
    void identicalPatternSharesOneUniqueRecord() {
        AssemblyPatternIndex index = new AssemblyPatternIndex(8);
        IAEItemStack input = ae(stack(2));
        IAEItemStack output = ae(stack(1));

        assertThat(index.add(0, record(input, output))).isTrue();
        assertThat(index.add(1, record(input, output))).isTrue();

        assertThat(index.occupied()).isEqualTo(2);
        assertThat(index.uniqueRecords()).hasSize(1);
        assertThat(index.recordAt(0)).isSameAs(index.recordAt(1));
    }

    @Test
    void sameSemanticsDifferentPatternNbtStaysSeparateButIndexedOnce() {
        AssemblyPatternIndex index = new AssemblyPatternIndex(8);
        IAEItemStack input = ae(stack(2));
        IAEItemStack output = ae(stack(1));

        ItemStack patternA = stack(1);
        NBTTagCompound tagA = new NBTTagCompound();
        tagA.setString("encoding", "a");
        patternA.setTagCompound(tagA);

        ItemStack patternB = stack(1);
        NBTTagCompound tagB = new NBTTagCompound();
        tagB.setString("encoding", "b");
        patternB.setTagCompound(tagB);

        assertThat(index.add(0, record(patternA, input, output))).isTrue();
        assertThat(index.add(1, record(patternB, input, output))).isTrue();

        assertThat(index.occupied()).isEqualTo(2);
        assertThat(index.uniqueRecords()).hasSize(1);
        assertThat(index.recordAt(0)).isNotSameAs(index.recordAt(1));

        // 删除代表记录后，key 表必须重新指向同 key 的另一份记录。
        index.remove(0);
        assertThat(index.uniqueRecords()).hasSize(1);
        assertThat(index.recordAt(1)).isNotNull();
    }

    @Test
    void removeReturnsPatternAndKeepsSharedRecordAlive() {
        AssemblyPatternIndex index = new AssemblyPatternIndex(8);
        IAEItemStack input = ae(stack(2));
        IAEItemStack output = ae(stack(1));
        AssemblyPatternRecord shared = record(input, output);

        index.add(0, shared);
        index.add(1, shared);

        ItemStack removed = index.remove(0);
        assertThat(removed.isEmpty()).isFalse();
        assertThat(index.occupied()).isEqualTo(1);
        assertThat(index.uniqueRecords()).hasSize(1);
        assertThat(index.recordAt(1)).isSameAs(shared);
    }

    @Test
    void optimizeKeepsLowestSlotAndReturnsDuplicates() {
        AssemblyPatternIndex index = new AssemblyPatternIndex(8);
        IAEItemStack input = ae(stack(2));
        IAEItemStack output = ae(stack(1));

        index.add(0, record(input, output));
        index.add(2, record(input, output));
        index.add(4, record(input, output));

        List<ItemStack> returned = new ArrayList<>();
        int removed = index.optimize(returned::add);

        assertThat(removed).isEqualTo(2);
        assertThat(returned).hasSize(2);
        assertThat(index.occupied()).isEqualTo(1);
        assertThat(index.recordAt(0)).isNotNull();
        assertThat(index.recordAt(1)).isNull();
        assertThat(index.recordAt(2)).isNull();
    }

    @Test
    void manyUniquePatternsGrowKeyTable() {
        AssemblyPatternIndex index = new AssemblyPatternIndex(256);
        IAEItemStack input = ae(stack(2));
        for (int i = 0; i < 200; i++) {
            IAEItemStack output = ae(stack(i + 1));
            assertThat(index.add(i, record(input, output))).isTrue();
        }
        assertThat(index.uniqueRecords()).hasSize(200);
        assertThat(index.occupied()).isEqualTo(200);
    }

    @Test
    void capacityIsEnforcedAndExpandable() {
        AssemblyPatternIndex index = new AssemblyPatternIndex(1);
        IAEItemStack input = ae(stack(2));
        IAEItemStack output = ae(stack(1));

        assertThat(index.add(0, record(input, output))).isTrue();
        assertThat(index.add(1, record(input, output))).isFalse();

        index.setCapacity(2);
        assertThat(index.add(1, record(input, output))).isTrue();
        assertThat(index.occupied()).isEqualTo(2);
    }
}
