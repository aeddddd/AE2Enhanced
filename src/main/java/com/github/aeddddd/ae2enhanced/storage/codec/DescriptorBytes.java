package com.github.aeddddd.ae2enhanced.storage.codec;

import java.io.DataInput;
import java.io.IOException;

final class DescriptorBytes {
    private static final int MAX_IDENTIFIER_BYTES = 64 * 1024;

    private DescriptorBytes() {
    }

    static byte[] readIdentifier(DataInput in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > MAX_IDENTIFIER_BYTES) {
            throw new IOException("Invalid descriptor identifier length: " + length);
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return bytes;
    }
}
