package com.wikantik.pressroom.business;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ContentHashesTest {

    @Test
    void theEmptyInputHasTheKnownDigest() throws IOException {
        String empty = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
        assertEquals(empty, ContentHashes.sha256Hex(new byte[0]));
        assertEquals(empty, ContentHashes.sha256Hex(InputStream.nullInputStream()));
    }

    /** A stream hashes as its bytes do, past any one buffer's worth. */
    @Test
    void aStreamHashesAsItsBytesDo() throws IOException {
        byte[] bytes = new byte[100_003];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (i * 7);
        }
        assertEquals(ContentHashes.sha256Hex(bytes), ContentHashes.sha256Hex(new ByteArrayInputStream(bytes)));
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                ContentHashes.sha256Hex(new ByteArrayInputStream("abc".getBytes(StandardCharsets.US_ASCII))));
    }

    @Test
    void aFailingStreamIsAnErrorNotADigest() {
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("gone");
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                throw new IOException("gone");
            }
        };
        assertThrows(IOException.class, () -> ContentHashes.sha256Hex(broken));
    }
}
