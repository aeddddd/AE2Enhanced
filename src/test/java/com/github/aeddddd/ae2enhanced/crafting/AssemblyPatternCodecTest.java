package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AssemblyPatternCodecTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void rejectsAnUnsupportedArrayVersion() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(2);
        out.flush();

        assertThatThrownBy(() -> AssemblyPatternCodec.decodeArrays(bytes.toByteArray()))
                .isInstanceOf(IllegalStateException.class)
                .hasStackTraceContaining("version");
    }

    @Test
    void rejectsANegativeStackArrayLength() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(1);
        out.writeInt(-1);
        out.flush();

        assertThatThrownBy(() -> AssemblyPatternCodec.decodeArrays(bytes.toByteArray()))
                .isInstanceOf(IllegalStateException.class)
                .hasStackTraceContaining("length");
    }

    @Test
    void roundTripsLargeStackCountAndEmptySubstituteTable() {
        IAEItemStack stack = AEItemStack.fromItemStack(new ItemStack(Items.REDSTONE));
        stack.setStackSize(4_000_000_000L);

        byte[] encoded = AssemblyPatternCodec.encodeArrays(
                new IAEItemStack[]{stack},
                new IAEItemStack[0],
                new IAEItemStack[0],
                new IAEItemStack[0],
                null);
        AssemblyPatternCodec.ArraysData decoded = AssemblyPatternCodec.decodeArrays(encoded);

        assertThat(decoded.inputs).hasSize(1);
        assertThat(decoded.inputs[0].getStackSize()).isEqualTo(4_000_000_000L);
        assertThat(decoded.inputs[0].getDefinition().getItem()).isEqualTo(Items.REDSTONE);
        assertThat(decoded.outputs).isEmpty();
        assertThat(decoded.substitutes).isEmpty();
    }
}
