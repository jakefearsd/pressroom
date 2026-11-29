package com.wikantik.pressroom.ui.rendering.servlets;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.shortcodes.AudioShortcode;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.ui.controllers.MediaUploads;
import com.wikantik.pressroom.util.PressroomMessages;
import com.wikantik.pressroom.ui.core.PressroomContext;
import com.wikantik.pressroom.ui.core.security.sso.SsoLogCapture;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import org.apache.catalina.connector.ClientAbortException;
import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.AdditionalAnswers;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletConfig;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.NoSuchFileException;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Byte ranges on video and audio originals: seeking, and Safari's playback,
 * need 206 answers. Every refusal the servlet already makes stays first and
 * looks the same with or without a Range header, so a range cannot be used
 * to learn a refused file's length; and anything that is not a video or audio
 * original (images, documents, captions, thumbnails, renditions) is served
 * exactly as before, Range or not.
 */
class MediaResourceServletRangeTest {

    private static final int N = 3000;
    private static final byte[] BYTES = pattern(N);
    private static final String SERVLET = "/pressroom-ui/rendering/media-resources";

    private User user;
    private Weblog weblog;
    private Weblog otherWeblog;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        user = TestUtils.setupUser("mediarangeuser");
        weblog = TestUtils.setupWeblog("mediarangeblog", user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        SecurityContextHolder.clearContext();
        if (otherWeblog != null) {
            TestUtils.teardownWeblog(otherWeblog.getId());
            otherWeblog = null;
        }
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private static byte[] pattern(int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) {
            b[i] = (byte) (i * 31 + 7);
        }
        return b;
    }

    /** A stored file of {@code type} holding {@code bytes}, in {@code dir} (null: the default directory). */
    private MediaFile stored(String name, String type, byte[] bytes, String dir) throws Exception {
        MediaFile file = TestUtils.setupImageMediaFile(weblog, name, dir);
        MediaFileManager media = TestUtils.weblogger().getMediaFileManager();
        MediaFile managed = media.getMediaFile(file.getId());
        managed.setContentType(type);
        media.updateMediaFile(TestUtils.getManagedWebsite(weblog), managed, new ByteArrayInputStream(bytes));
        TestUtils.endSession(true);
        return file;
    }

    private MediaFile video() throws Exception {
        return stored("clip.mp4", "video/mp4", BYTES, null);
    }

    private MediaFile privateVideo() throws Exception {
        MediaFile file = stored("secret.mp4", "video/mp4", BYTES, "privatedir");
        TestUtils.weblogger().getMediaFileManager().getMediaFile(file.getId()).getDirectory().setPrivate(true);
        TestUtils.endSession(true);
        return file;
    }

    private static MockHttpServletRequest get(String handle, String id) {
        return RenderingTestSupport.anonymousGet(SERVLET, "/" + handle + "/" + id);
    }

    private MockHttpServletRequest get(MediaFile file) {
        return get("mediarangeblog", file.getId());
    }

    private static MockHttpServletRequest ranged(MockHttpServletRequest request, String range) {
        request.addHeader("Range", range);
        return request;
    }

    private static MockHttpServletResponse run(MockHttpServletRequest request) throws Exception {
        return RenderingTestSupport.execute(RenderingTestSupport.mediaResourceServlet(), request);
    }

    private static void assertSlice(MockHttpServletResponse response, int first, int last) throws Exception {
        assertEquals(206, response.getStatus());
        assertEquals("bytes " + first + "-" + last + "/" + N, response.getHeader("Content-Range"));
        assertEquals(String.valueOf(last - first + 1), response.getHeader("Content-Length"));
        assertEquals("bytes", response.getHeader("Accept-Ranges"));
        assertArrayEquals(Arrays.copyOfRange(BYTES, first, last + 1), response.getContentAsByteArray());
    }

    private static void assertFullAv(MockHttpServletResponse response) throws Exception {
        assertEquals(200, response.getStatus());
        assertNull(response.getHeader("Content-Range"));
        assertEquals("bytes", response.getHeader("Accept-Ranges"));
        assertEquals(String.valueOf(N), response.getHeader("Content-Length"));
        assertArrayEquals(BYTES, response.getContentAsByteArray());
    }

    /** A refusal: 404, no body, and nothing that tells the file's length or that ranges exist. */
    private static void assertRefused(MockHttpServletResponse response) {
        assertEquals(404, response.getStatus());
        assertEquals(0, response.getContentAsByteArray().length);
        assertNull(response.getHeader("Content-Range"));
        assertNull(response.getHeader("Accept-Ranges"));
        assertNotEquals(String.valueOf(N), response.getHeader("Content-Length"));
    }

    /** Status, headers and body: what "served exactly as today" compares. */
    private static Map<String, Object> shape(MockHttpServletResponse response) {
        Map<String, Object> shape = new TreeMap<>();
        shape.put("status", response.getStatus());
        for (String name : response.getHeaderNames()) {
            shape.put(name, response.getHeaders(name));
        }
        shape.put("body", Arrays.toString(response.getContentAsByteArray()));
        return shape;
    }

    // ---- 206

    @Test
    void rangeAnswers206WithContentRange() throws Exception {
        MockHttpServletResponse response = run(ranged(get(video()), "bytes=0-99"));

        assertSlice(response, 0, 99);
        assertEquals("video/mp4", response.getContentType());
        assertNotNull(response.getHeader("Last-Modified"));
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
        assertNull(response.getHeader("Content-Disposition"));
    }

    @Test
    void fullGetCarriesAcceptRangesAndContentLength() throws Exception {
        MockHttpServletResponse response = run(get(video()));

        assertFullAv(response);
        assertEquals("video/mp4", response.getContentType());
    }

    @Test
    void openEndedSuffixLastByteClamped() throws Exception {
        MediaFile video = video();

        assertSlice(run(ranged(get(video), "bytes=2900-")), 2900, 2999);
        assertSlice(run(ranged(get(video), "bytes=-10")), 2990, 2999);
        assertSlice(run(ranged(get(video), "bytes=2999-2999")), 2999, 2999);
        assertSlice(run(ranged(get(video), "bytes=0-0")), 0, 0);
        assertSlice(run(ranged(get(video), "bytes=100-99999")), 100, 2999);
        assertSlice(run(ranged(get(video), "bytes=1000-1999")), 1000, 1999);
    }

    // ---- 416

    @Test
    void rangePastEndIs416WithStarSlashLength() throws Exception {
        MockHttpServletResponse response = run(ranged(get(video()), "bytes=3000-"));

        assertEquals(416, response.getStatus());
        assertEquals("bytes */" + N, response.getHeader("Content-Range"));
        assertEquals(0, response.getContentAsByteArray().length);
    }

    @Test
    void emptyFile416() throws Exception {
        MediaFile empty = stored("empty.mp3", "audio/mpeg", new byte[0], null);

        MockHttpServletResponse response = run(ranged(get(empty), "bytes=0-"));

        assertEquals(416, response.getStatus());
        assertEquals("bytes */0", response.getHeader("Content-Range"));
        assertEquals(0, response.getContentAsByteArray().length);
    }

    // ---- ignored ranges

    @Test
    void multiRangeIsFull200() throws Exception {
        assertFullAv(run(ranged(get(video()), "bytes=0-1,5-9")));
    }

    /** Two Range header lines are a multi-range request however they are split: the whole file. */
    @Test
    void repeatedRangeHeadersAreFull200() throws Exception {
        MockHttpServletRequest request = get(video());
        request.addHeader("Range", "bytes=0-1");
        request.addHeader("Range", "bytes=5-9");

        assertFullAv(run(request));
    }

    @Test
    void malformedIsFull200() throws Exception {
        MediaFile video = video();

        assertFullAv(run(ranged(get(video), "bytes=abc")));
        assertFullAv(run(ranged(get(video), "items=0-1")));
        assertFullAv(run(ranged(get(video), "bytes=5-3")));
        assertFullAv(run(ranged(get(video), "bytes=0-99999999999999999999")));
    }

    // ---- If-Range

    @Test
    void ifRangeMatchIsPartial() throws Exception {
        MediaFile video = video();
        String lastModified = run(get(video)).getHeader("Last-Modified");

        MockHttpServletRequest request = ranged(get(video), "bytes=10-19");
        request.addHeader("If-Range", lastModified);

        assertSlice(run(request), 10, 19);
    }

    @Test
    void ifRangeMismatchIsFull() throws Exception {
        MediaFile video = video();
        MockHttpServletRequest request = ranged(get(video), "bytes=10-19");
        request.addHeader("If-Range", "Tue, 14 Nov 2023 22:13:20 GMT");

        assertFullAv(run(request));
    }

    @Test
    void ifRangeEtagIsFull() throws Exception {
        MediaFile video = video();
        MockHttpServletRequest request = ranged(get(video), "bytes=10-19");
        request.addHeader("If-Range", "\"abc\"");

        assertFullAv(run(request));
    }

    @Test
    void notModifiedStillWinsOverRange() throws Exception {
        MediaFile video = video();
        String lastModified = run(get(video)).getHeader("Last-Modified");

        MockHttpServletRequest request = ranged(get(video), "bytes=0-99");
        request.addHeader("If-Modified-Since", lastModified);
        MockHttpServletResponse response = run(request);

        assertEquals(304, response.getStatus());
        assertNull(response.getHeader("Content-Range"));
        assertEquals(0, response.getContentAsByteArray().length);
    }

    // ---- refusals come first

    /** Characterisation: the refusal runs before Range; this passed against the code before Range existed. */
    @Test
    void privateDirectoryAnonymousIs404WithAndWithoutRange() throws Exception {
        MediaFile secret = privateVideo();

        assertRefused(run(get(secret)));
        assertRefused(run(ranged(get(secret), "bytes=0-99")));
        assertRefused(run(ranged(get(secret), "bytes=999999-")));
        assertRefused(run(ranged(get(secret), "bytes=-1")));
    }

    @Test
    void privateDirectoryEditorGets206WithPrivateNoStore() throws Exception {
        MediaFile secret = privateVideo();
        RenderingTestSupport.signInAs(user.getUserName());

        MockHttpServletResponse response = run(ranged(get(secret), "bytes=0-99"));

        assertSlice(response, 0, 99);
        assertEquals("private, no-store", response.getHeader("Cache-Control"));
    }

    /** Characterisation: the refusal runs before Range; this passed against the code before Range existed. */
    @Test
    void foreignWeblogIdIs404WithRange() throws Exception {
        otherWeblog = TestUtils.setupWeblog("mediarangeother", user);
        MediaFile video = video();

        assertRefused(run(ranged(get("mediarangeother", video.getId()), "bytes=0-99")));
        assertRefused(run(ranged(get("mediarangeother", video.getId()), "bytes=999999-")));
    }

    /** Characterisation: the refusal runs before Range; this passed against the code before Range existed. */
    @Test
    void unknownIdIs404WithRange() throws Exception {
        assertRefused(run(ranged(get("mediarangeblog", "no-such-id"), "bytes=0-99")));
        assertRefused(run(ranged(get("mediarangeblog", "no-such-id"), "bytes=999999-")));
    }

    // ---- not a video or audio original: exactly as before

    @Test
    void imageIgnoresRange() throws Exception {
        MediaFile image = TestUtils.setupImageMediaFile(weblog, "photo.jpg");
        TestUtils.endSession(true);

        MockHttpServletResponse plain = run(get(image));
        MockHttpServletResponse withRange = run(ranged(get(image), "bytes=0-99"));

        assertEquals(200, withRange.getStatus());
        assertNull(withRange.getHeader("Accept-Ranges"));
        assertNull(withRange.getHeader("Content-Range"));
        assertEquals(shape(plain), shape(withRange));
    }

    @Test
    void thumbnailAndRenditionIgnoreRange() throws Exception {
        MediaFile video = video();
        MediaFile image = TestUtils.setupImageMediaFile(weblog, "wide.jpg");
        TestUtils.endSession(true);

        for (MediaFile file : List.of(video, image)) {
            for (String[] parameter : List.of(new String[] {"t", "true"}, new String[] {"w", "480"})) {
                MockHttpServletRequest plainRequest = get(file);
                plainRequest.setParameter(parameter[0], parameter[1]);
                MockHttpServletRequest rangedRequest = ranged(get(file), "bytes=0-99");
                rangedRequest.setParameter(parameter[0], parameter[1]);

                MockHttpServletResponse plain = run(plainRequest);
                MockHttpServletResponse withRange = run(rangedRequest);

                String what = file.getName() + " ?" + parameter[0];
                assertEquals(200, withRange.getStatus(), what);
                assertNull(withRange.getHeader("Accept-Ranges"), what);
                assertNull(withRange.getHeader("Content-Range"), what);
                assertNull(withRange.getHeader("Content-Length"), what + ": no header today's response lacks");
                assertEquals(shape(plain), shape(withRange), what);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"guide.pdf, application/pdf", "notes.txt, text/plain", "bundle.zip, application/zip",
            "page.html, text/html"})
    void pdfAndOtherFilesIgnoreRange(String name, String type) throws Exception {
        MediaFile file = stored(name, type, BYTES, null);

        MockHttpServletResponse response = run(ranged(get(file), "bytes=0-99"));

        assertEquals(200, response.getStatus());
        assertNull(response.getHeader("Accept-Ranges"));
        assertNull(response.getHeader("Content-Range"));
        assertNull(response.getHeader("Content-Length"));
        assertArrayEquals(BYTES, response.getContentAsByteArray());
    }

    /** Range eligibility is the stored type's alone: a page named like a video is still a page. */
    @ParameterizedTest
    @CsvSource({"clip.mp4, text/html", "clip.mp4, application/pdf", "song.mp3, application/octet-stream"})
    void aNameThatLooksLikeMediaIsNotEnough(String name, String type) throws Exception {
        MediaFile file = stored(name, type, BYTES, null);

        MockHttpServletResponse plain = run(get(file));
        MockHttpServletResponse withRange = run(ranged(get(file), "bytes=0-99"));

        assertEquals(200, withRange.getStatus());
        assertNull(withRange.getHeader("Accept-Ranges"));
        assertNull(withRange.getHeader("Content-Range"));
        assertEquals(shape(plain), shape(withRange));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"a.mp4|video/mp4", "a.webm|video/webm", "a.mp3|audio/mpeg",
            "a.m4a|audio/mp4", "a.ogg|audio/ogg", "b.opus|AUDIO/OGG; codecs=opus", "c.m4a|audio/x-m4a"})
    void audioAndVideoAreRangeable(String name, String type) throws Exception {
        MediaFile file = stored(name, type, BYTES, null);

        MockHttpServletResponse response = run(ranged(get(file), "bytes=5-9"));

        assertSlice(response, 5, 9);
        assertEquals(type, response.getContentType());
    }

    /**
     * The whole path for an Ogg file a browser sends as application/ogg: the upload stores it as audio/ogg,
     * so the audio player renders for it and seeking gets a 206 (stored as sent, neither would happen:
     * both read the stored type alone).
     */
    @Test
    void anApplicationOggUploadIsStoredAsAudioOggThatPlaysAndSeeks() throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        MediaFileManager media = TestUtils.weblogger().getMediaFileManager();
        MediaUploads.Result stored = MediaUploads.store(
                MediaUploads.Source.of("birds.ogg", "application/ogg", BYTES), managed,
                MediaUploads.defaultDirectory(managed, media), media, new PressroomMessages());
        TestUtils.endSession(true);
        assertEquals("created", stored.status(), stored.detail());
        String id = stored.file().getId();
        assertEquals("audio/ogg", media.getMediaFile(id).getContentType());

        WeblogEntry entry = new WeblogEntry();
        entry.setWebsite(TestUtils.getManagedWebsite(weblog));
        String player = new AudioShortcode(TestUtils.weblogger()).render(Map.of("id", id), null, entry);
        assertTrue(player.contains("/mediarangeblog/mediaresource/" + id + "\" type=\"audio/ogg\">"),
                player);

        MockHttpServletResponse response = run(ranged(get("mediarangeblog", id), "bytes=5-9"));
        assertSlice(response, 5, 9);
        assertEquals("audio/ogg", response.getContentType());
    }

    @Test
    void vttIsServedWholeWithoutRange() throws Exception {
        MediaFile captions = stored("captions.vtt", "text/vtt", BYTES, null);

        MockHttpServletResponse response = run(ranged(get(captions), "bytes=0-99"));

        assertEquals(200, response.getStatus());
        assertEquals("text/vtt", response.getContentType());
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
        assertNull(response.getHeader("Content-Disposition"), "captions are inline, not a download");
        assertNull(response.getHeader("Content-Security-Policy"));
        assertNull(response.getHeader("Accept-Ranges"));
        assertNull(response.getHeader("Content-Range"));
        assertArrayEquals(BYTES, response.getContentAsByteArray());
    }

    // ---- HEAD, length, aborted readers

    /**
     * The base servlet does not override {@code doHead}, and Servlet 6's
     * {@code HttpServlet.doHead} hands HEAD to {@code doGet} (the container
     * drops the body), so HEAD reaches {@code serve} and carries GET's headers.
     */
    @Test
    void headMatchesGetHeaders() throws Exception {
        MediaFile video = video();
        for (String range : new String[] {null, "bytes=0-99", "bytes=5000-"}) {
            MockHttpServletRequest getRequest = get(video);
            MockHttpServletRequest headRequest = get(video);
            headRequest.setMethod("HEAD");
            if (range != null) {
                ranged(getRequest, range);
                ranged(headRequest, range);
            }

            Map<String, Object> getShape = shape(run(getRequest));
            Map<String, Object> headShape = shape(run(headRequest));
            getShape.remove("body");
            headShape.remove("body");

            assertEquals(getShape, headShape, String.valueOf(range));
        }
    }

    @Test
    void rangeUsesTheLengthOnDisk() throws Exception {
        MediaFile video = video();
        for (long rowLength : new long[] {5, 1_000_000}) {
            MediaFile managed = TestUtils.weblogger().getMediaFileManager().getMediaFile(video.getId());
            managed.setLength(rowLength);
            TestUtils.weblogger().getMediaFileManager().updateMediaFile(TestUtils.getManagedWebsite(weblog), managed);
            TestUtils.endSession(true);

            assertSlice(run(ranged(get(video), "bytes=0-99")), 0, 99);
            assertSlice(run(ranged(get(video), "bytes=-10")), 2990, 2999);
            assertFullAv(run(get(video)));
        }
    }

    @Test
    void readerGoingAwayMidSliceIsNotAnError() throws Exception {
        assertLeavingIsNotAnError("bytes=0-2000", false, 206);
    }

    @Test
    void readerGoingAwayAsTheReplyClosesIsNotAnError() throws Exception {
        assertLeavingIsNotAnError(null, true, 200);
    }

    private void assertLeavingIsNotAnError(String range, boolean atClose, int status) throws Exception {
        MediaFile video = video();
        MockHttpServletRequest request = get(video);
        if (range != null) {
            ranged(request, range);
        }
        AbandonedResponse response = new AbandonedResponse(atClose);

        try (SsoLogCapture capture = SsoLogCapture.everyLogger()) {
            try {
                RenderingTestSupport.mediaResourceServlet().service(request, response);
            } finally {
                TestUtils.endSession(false);
            }

            assertTrue(capture.lines(Level.ERROR).isEmpty(), "logged as an error: " + capture.lines(Level.ERROR));
            assertTrue(capture.lines(Level.WARN).isEmpty(), "logged as a warning: " + capture.lines(Level.WARN));
            assertTrue(capture.lines(Level.DEBUG).stream().anyMatch(line -> line.contains(video.getId())),
                    "the abandoned file is still named at DEBUG: " + capture.lines(Level.DEBUG));
        }
        assertEquals(status, response.getStatus(), "nothing is sent after the reader has gone");
    }

    // ---- a media store with no file on disk behind the row

    /** The servlet over a media manager answering {@code getMediaFile(id, true)} with {@code file}. */
    private MockHttpServletResponse servedFromRow(MediaFile file, String range) throws Exception {
        MediaFileManager media = mock(MediaFileManager.class);
        when(media.getMediaFile(anyString(), eq(true))).thenReturn(file);
        Weblogger weblogger = mock(Weblogger.class, AdditionalAnswers.delegatesTo(TestUtils.weblogger()));
        doReturn(media).when(weblogger).getMediaFileManager();
        MediaResourceServlet servlet = new MediaResourceServlet(weblogger);
        servlet.init(new MockServletConfig(PressroomContext.getServletContext()));
        MockHttpServletRequest request = get("mediarangeblog", "m1");
        if (range != null) {
            ranged(request, range);
        }
        return RenderingTestSupport.execute(servlet, request);
    }

    private MediaFile rowOnly(InputStream bytes, long length) throws Exception {
        return rowOnly(new MediaFile(), bytes, length);
    }

    private MediaFile rowOnly(MediaFile file, InputStream bytes, long length) throws Exception {
        file.setId("m1");
        file.setContentType("audio/mpeg");
        file.setLength(length);
        file.setLastUpdated(new Timestamp(1_700_000_000_000L));
        file.setDirectory(new MediaFileDirectory(TestUtils.getManagedWebsite(weblog), "d", null));
        file.setInputStream(bytes);
        return file;
    }

    @Test
    void withNoFileOnDiskTheRowLengthIsUsed() throws Exception {
        byte[] seven = {1, 2, 3, 4, 5, 6, 7};

        MockHttpServletResponse whole = servedFromRow(rowOnly(new ByteArrayInputStream(seven), 7), null);
        MockHttpServletResponse slice = servedFromRow(rowOnly(new ByteArrayInputStream(seven), 7), "bytes=2-3");

        assertEquals(200, whole.getStatus());
        assertEquals("7", whole.getHeader("Content-Length"));
        assertArrayEquals(seven, whole.getContentAsByteArray());
        assertEquals(206, slice.getStatus());
        assertEquals("bytes 2-3/7", slice.getHeader("Content-Range"));
        assertArrayEquals(new byte[] {3, 4}, slice.getContentAsByteArray());
    }

    @Test
    void aFileWithNoStoredTypeIgnoresRange() throws Exception {
        MediaFile untyped = rowOnly(new ByteArrayInputStream(new byte[] {1, 2, 3}), 3);
        untyped.setContentType(null);

        MockHttpServletResponse response = servedFromRow(untyped, "bytes=0-0");

        assertEquals(200, response.getStatus());
        assertNull(response.getHeader("Accept-Ranges"));
        assertArrayEquals(new byte[] {1, 2, 3}, response.getContentAsByteArray());
    }

    /** Bytes that cannot be read mid-slice are a 500, never a truncated 206. */
    @Test
    void aSliceThatCannotBeReadIs500() throws Exception {
        InputStream failing = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("disk error");
            }
        };

        assertEquals(500, servedFromRow(rowOnly(failing, 100), "bytes=0-9").getStatus());
    }

    /**
     * A file that vanishes between its length and its bytes (the stream cannot be opened) is a 500 with
     * nothing of the slice's headers, never a 206 that promises bytes and sends none.
     */
    @Test
    void aFileThatCannotBeOpenedIs500() throws Exception {
        for (String range : new String[] {"bytes=0-9", null}) {
            MediaFile vanished = rowOnly(new MediaFile() {
                @Override
                public InputStream getInputStream() {
                    throw new UncheckedIOException(new NoSuchFileException("m1"));
                }
            }, null, 100);

            MockHttpServletResponse response = servedFromRow(vanished, range);

            assertEquals(500, response.getStatus(), String.valueOf(range));
            assertNull(response.getHeader("Content-Range"));
            assertEquals(0, response.getContentAsByteArray().length);
        }
    }

    /** A response whose reader closed the connection once the first bytes went out, or as it closed. */
    private static final class AbandonedResponse extends MockHttpServletResponse {
        private final boolean atClose;

        AbandonedResponse(boolean atClose) {
            this.atClose = atClose;
        }

        private final ServletOutputStream gone = new ServletOutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw abort();
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                if (!atClose) {
                    throw abort();
                }
            }

            @Override
            public void close() throws IOException {
                throw abort();
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setWriteListener(WriteListener listener) {
                // not asynchronous
            }
        };

        private IOException abort() {
            setCommitted(true);
            return new ClientAbortException(new IOException("Broken pipe"));
        }

        @Override
        public ServletOutputStream getOutputStream() {
            return gone;
        }
    }
}
