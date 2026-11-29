package com.wikantik.pressroom.ui.restapi;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.ContentHashes;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.fetch.FetchRefusal;
import com.wikantik.pressroom.business.fetch.FetchedFile;
import com.wikantik.pressroom.business.fetch.FetchedImage;
import com.wikantik.pressroom.business.fetch.RemoteImageFetcher;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.controllers.MediaUploads;
import com.wikantik.pressroom.util.PressroomMessages;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One import from a public URL, shared by the media import endpoint
 * and the entry writes that import, so they cannot drift on what an import
 * is. The fetched bytes are stored through {@link MediaUploads#store}, the
 * path a browser upload takes, so every upload rule applies. Bytes already in
 * the target directory (matched by content hash) return that file instead of
 * a copy, which makes a retried or re-run publish cost a download, not a
 * duplicate. A file import arrives as a temp file and is streamed from it;
 * the temp file is deleted once the import is decided, whatever the outcome.
 *
 * <p>Each import commits ({@code weblogger.flush()}) before it returns:
 * creating a media file writes its bytes to disk at once, so an import that
 * did not commit would leave a file on disk with no row.
 */
public final class MediaImports {

    private static final Logger IMPORT_LOG = LoggerFactory.getLogger("pressroom.media.import");

    /** The file an import produced or matched; {@code created} is false for a match. */
    public record Imported(MediaFile file, boolean created) {
    }

    /** Why an import produced no file. The message is safe to show the caller. */
    public static final class ImportRefused extends Exception {
        private static final long serialVersionUID = 1L;
        private final String outcome;

        ImportRefused(String outcome, String detail, Throwable cause) {
            super(detail, cause);
            this.outcome = outcome;
        }

        /** The {@code outcome=} word the import log line carried. */
        public String outcome() {
            return outcome;
        }
    }

    private MediaImports() {
    }

    /**
     * Fetches {@code url} into {@code directory}. A file already there with
     * the same bytes is returned unchanged, except that a null alt text takes
     * {@code altText} ({@code ""} is a deliberate "decorative" and is kept).
     * One INFO line on {@code pressroom.media.import} either way. Images only:
     * what an entry write may import.
     */
    public static Imported importImage(Weblogger weblogger, RemoteImageFetcher fetcher, Weblog weblog,
                                       MediaFileDirectory directory, String url, String name, String altText)
            throws ImportRefused, WebloggerException {
        return run(weblogger, weblog, directory, url, altText,
                () -> new InMemory(fetcher.fetch(url, MediaUploads.maxFileBytes(), name)));
    }

    /**
     * {@link #importImage} for a file of any type: the upload rules (allowed
     * and forbidden extensions, quota, size) decide what is stored, exactly as
     * for a browser upload. The fetch is handed both limits, the video and
     * audio one and the per-file one, and the fetched bytes choose which
     * applies; the body streams to a temp file, never into memory.
     */
    public static Imported importFile(Weblogger weblogger, RemoteImageFetcher fetcher, Weblog weblog,
                                      MediaFileDirectory directory, String url, String name, String altText)
            throws ImportRefused, WebloggerException {
        return run(weblogger, weblog, directory, url, altText, () -> new OnDisk(
                fetcher.fetchMedia(url, MediaUploads.maxFileBytes(), MediaUploads.maxAvBytes(), name)));
    }

    /** Fetches the bytes of one import. */
    @FunctionalInterface
    private interface Fetch {
        Fetched get() throws FetchRefusal;
    }

    /** What one import fetched, ready to store; closing it releases whatever holds the bytes. */
    private interface Fetched extends AutoCloseable {
        long size();

        String sha256Hex();

        MediaUploads.Source source();

        @Override
        void close();
    }

    /** An image, already in memory under the per-file limit. */
    private record InMemory(FetchedImage image) implements Fetched {
        @Override
        public long size() {
            return image.size();
        }

        @Override
        public String sha256Hex() {
            return ContentHashes.sha256Hex(image.bytes());
        }

        @Override
        public MediaUploads.Source source() {
            return MediaUploads.Source.of(image.fileName(), image.kind().contentType(), image.bytes());
        }

        @Override
        public void close() {
            // nothing holds it but the array
        }
    }

    /**
     * A file in a temp file: hashed while it streamed there, stored by
     * streaming from it. Closing closes every stream the store opened on it
     * (the store hands a stream to the media file and does not close it), then
     * deletes it.
     */
    private static final class OnDisk implements Fetched {
        private final FetchedFile file;
        private final List<InputStream> opened = new ArrayList<>();

        OnDisk(FetchedFile file) {
            this.file = file;
        }

        @Override
        public long size() {
            return file.size();
        }

        @Override
        public String sha256Hex() {
            return file.sha256Hex();
        }

        @Override
        public MediaUploads.Source source() {
            MediaUploads.Source disk = MediaUploads.Source.of(file.fileName(), file.contentType(), file.path(),
                    file.size());
            return new MediaUploads.Source() {
                @Override
                public String fileName() {
                    return disk.fileName();
                }

                @Override
                public String contentType() {
                    return disk.contentType();
                }

                @Override
                public long size() {
                    return disk.size();
                }

                @Override
                public boolean isEmpty() {
                    return disk.isEmpty();
                }

                @Override
                public InputStream openStream() throws IOException {
                    InputStream in = disk.openStream();
                    opened.add(in);
                    return in;
                }
            };
        }

        // PMD reads the loop variable as a resource this method opened and leaves open; it is
        // closed right below, and the streams were opened (and handed to the store) by source().
        @SuppressWarnings("PMD.CloseResource")
        @Override
        public void close() {
            for (InputStream in : opened) {
                try {
                    in.close();
                } catch (IOException cleanup) {
                    // Cleanup only: the import is decided, and deleting the file below frees it anyway.
                    IMPORT_LOG.debug("Could not close a stream on an import's temp file", cleanup);
                }
            }
            file.close();
        }
    }

    private static Imported run(Weblogger weblogger, Weblog weblog, MediaFileDirectory directory, String url,
                                String altText, Fetch fetch) throws ImportRefused, WebloggerException {
        long started = System.nanoTime();
        String outcome = "error";
        long bytes = 0;
        try (Fetched fetched = fetch.get()) {
            bytes = fetched.size();
            MediaFileManager mfm = weblogger.getMediaFileManager();
            MediaFile existing = mfm.getMediaFileByContentHash(directory, fetched.sha256Hex());
            if (existing != null) {
                if (altText != null && existing.getAltText() == null) {
                    existing.setAltText(altText);
                    mfm.updateMediaFile(weblog, existing);
                }
                weblogger.flush();
                outcome = "matched";
                return new Imported(existing, false);
            }
            PressroomMessages messages = new PressroomMessages();
            MediaUploads.Result stored = MediaUploads.store(fetched.source(), weblog, directory, mfm, messages);
            if (stored.file() == null) {
                outcome = stored.status();
                throw new ImportRefused(stored.status(), stored.detail(), null);
            }
            MediaFile file = stored.file();
            if (altText != null) {
                file.setAltText(altText);
                mfm.updateMediaFile(weblog, file);
            }
            weblogger.flush();
            outcome = "created";
            return new Imported(file, true);
        } catch (FetchRefusal e) {
            outcome = "refused";
            throw new ImportRefused(outcome, e.getMessage(), e);
        } finally {
            log(weblog, url, outcome, bytes, started);
        }
    }

    /**
     * The import log line: weblog, host, outcome, bytes, ms. Never the path
     * or query, where a signed URL keeps its credentials.
     */
    public static void log(Weblog weblog, String url, String outcome, long bytes, long startedNanos) {
        IMPORT_LOG.info("weblog={} host={} outcome={} bytes={} ms={}", weblog.getHandle(), hostOf(url),
                outcome, bytes, (System.nanoTime() - startedNanos) / 1_000_000);
    }

    /** The URL's host only, lower-cased; "?" when it has none. URI parsing keeps it to hostname characters. */
    static String hostOf(String url) {
        if (StringUtils.isBlank(url)) {
            return "?";
        }
        try {
            String host = new URI(url.trim()).getHost();
            return host == null ? "?" : host.toLowerCase(Locale.ROOT);
        } catch (URISyntaxException e) {
            return "?";
        }
    }
}
