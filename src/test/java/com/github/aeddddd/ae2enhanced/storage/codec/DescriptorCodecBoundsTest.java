package com.github.aeddddd.ae2enhanced.storage.codec;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DescriptorCodecBoundsTest {
    @Test
    void everyIdentifierCodecRejectsHugeLengthAsIOException() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new DataOutputStream(bytes).writeInt(Integer.MAX_VALUE);

        assertThatThrownBy(() -> ItemDescriptorCodec.INSTANCE.read(input(bytes.toByteArray())))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> FluidDescriptorCodec.INSTANCE.read(input(bytes.toByteArray())))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> GasDescriptorCodec.INSTANCE.read(input(bytes.toByteArray())))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> EssentiaDescriptorCodec.INSTANCE.read(input(bytes.toByteArray())))
                .isInstanceOf(IOException.class);
    }

    @Test
    void truncatedIdentifierIsReportedAsIOException() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeInt(8);
        output.write(new byte[] {1, 2});

        assertThatThrownBy(() -> ItemDescriptorCodec.INSTANCE.read(input(bytes.toByteArray())))
                .isInstanceOf(IOException.class);
    }

    private static DataInputStream input(byte[] bytes) {
        return new DataInputStream(new ByteArrayInputStream(bytes));
    }
}
