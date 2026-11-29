package com.wikantik.pressroom.business.fetch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A fetched file of any type, held in a temp file rather than in memory: the name to store it under, its
 * content type (null when unknown), the temp file, its size and the SHA-256 of its bytes (lower-case hex,
 * as media files record it), taken while it streamed to disk. Closing it deletes the temp file; the
 * caller closes it once the bytes are stored or refused.
 */
public record FetchedFile(String fileName, String contentType, Path path, long size, String sha256Hex)
        implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(FetchedFile.class);

    /** Deletes the temp file, quietly: a file already gone, or one that cannot be deleted, is not an error. */
    @Override
    public void close() {
        try {
            Files.deleteIfExists(path);
        } catch (IOException cleanup) {
            // Cleanup only; the import's outcome is already decided.
            LOG.debug("Could not delete fetched temp file {}", path, cleanup);
        }
    }
}
