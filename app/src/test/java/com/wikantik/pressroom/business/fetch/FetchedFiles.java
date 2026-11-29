package com.wikantik.pressroom.business.fetch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import com.wikantik.pressroom.business.ContentHashes;
import org.mockito.stubbing.Answer;

/**
 * {@link FetchedFile}s for tests that mock {@link RemoteImageFetcher#fetchMedia}: each holds its bytes in a
 * fresh temp file, as a real fetch does, because an import deletes the file once it is stored.
 */
public final class FetchedFiles {

    private FetchedFiles() {
    }

    public static FetchedFile of(String fileName, String contentType, byte[] bytes) throws IOException {
        Path file = Files.createTempFile("pressroom-test-fetched-", ".tmp");
        Files.write(file, bytes);
        return new FetchedFile(fileName, contentType, file, bytes.length, ContentHashes.sha256Hex(bytes));
    }

    /** An answer that hands each call its own file, so a mock can serve the same bytes to repeated imports. */
    public static Answer<FetchedFile> serving(String fileName, String contentType, byte[] bytes) {
        return invocation -> of(fileName, contentType, bytes);
    }
}
