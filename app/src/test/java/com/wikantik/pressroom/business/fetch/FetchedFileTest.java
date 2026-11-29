package com.wikantik.pressroom.business.fetch;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FetchedFileTest {

    @TempDir
    Path dir;

    @Test
    void closeDeletesTheFileAndOnlyTheFile() throws Exception {
        Path body = Files.writeString(dir.resolve("body.tmp"), "bytes");
        Path neighbour = Files.writeString(dir.resolve("other.tmp"), "kept");
        FetchedFile file = new FetchedFile("a.mp4", "video/mp4", body, 5, "00");

        file.close();

        assertFalse(Files.exists(body));
        assertTrue(Files.exists(neighbour));
        assertTrue(Files.isDirectory(dir));
    }

    /** A file already gone, or one that cannot be deleted, is not an error: close is cleanup, never a failure. */
    @Test
    void closeIsQuiet() throws Exception {
        FetchedFile gone = new FetchedFile("a.mp4", "video/mp4", dir.resolve("never-written.tmp"), 0, "00");
        assertDoesNotThrow(gone::close);
        assertDoesNotThrow(gone::close);

        Path busy = Files.createDirectory(dir.resolve("not-empty"));
        Files.writeString(busy.resolve("inside"), "x");
        FetchedFile undeletable = new FetchedFile("a.mp4", "video/mp4", busy, 0, "00");
        assertDoesNotThrow(undeletable::close);
        assertTrue(Files.exists(busy));
    }
}
