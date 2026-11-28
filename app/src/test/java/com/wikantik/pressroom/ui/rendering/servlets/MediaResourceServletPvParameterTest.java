package com.wikantik.pressroom.ui.rendering.servlets;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code ?pv=true} is not a media parameter: PDF previews were dropped (Sites
 * phase 4), so the parameter is ignored and the request is a plain request for
 * the original, under the same refusal rules (unknown, another weblog's, or a
 * private file for a reader: 404). A stray {@code <id>_pv} file on disk, left by
 * a build that briefly carried the dormant preview support, is never served.
 */
class MediaResourceServletPvParameterTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3};
    private static final byte[] PDF = "%PDF-1.4 not really a pdf".getBytes(StandardCharsets.US_ASCII);

    private User user;
    private Weblog weblog;
    private Weblog otherWeblog;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        user = TestUtils.setupUser("mediapvuser");
        weblog = TestUtils.setupWeblog("mediapvblog", user);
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

    /** A PDF row plus, when asked, a stray {@code _pv} sibling beside it. */
    private MediaFile document(String dir, boolean withStrayPreview) throws Exception {
        MediaFile doc = TestUtils.setupImageMediaFile(weblog, "guide.pdf", dir);
        MediaFile managed = TestUtils.weblogger().getMediaFileManager().getMediaFile(doc.getId());
        managed.setContentType("application/pdf");
        TestUtils.weblogger().getMediaFileManager().updateMediaFile(TestUtils.getManagedWebsite(weblog), managed,
                new ByteArrayInputStream(PDF));
        if (withStrayPreview) {
            TestUtils.weblogger().getFileContentManager().saveFileContent(TestUtils.getManagedWebsite(weblog),
                    doc.getId() + "_pv", new ByteArrayInputStream(JPEG));
        }
        TestUtils.endSession(true);
        return doc;
    }

    private static void markPrivate(MediaFile doc) throws Exception {
        TestUtils.weblogger().getMediaFileManager().getMediaFile(doc.getId()).getDirectory().setPrivate(true);
        TestUtils.endSession(true);
    }

    private static MockHttpServletRequest withPv(String handle, MediaFile doc) {
        MockHttpServletRequest request = RenderingTestSupport.anonymousGet(
                "/pressroom-ui/rendering/media-resources", "/" + handle + "/" + doc.getId());
        request.setParameter("pv", "true");
        return request;
    }

    private static MockHttpServletResponse run(MockHttpServletRequest request) throws Exception {
        return RenderingTestSupport.execute(RenderingTestSupport.mediaResourceServlet(), request);
    }

    private static void assertTheOriginal(MockHttpServletResponse response) throws Exception {
        assertEquals(200, response.getStatus());
        assertEquals("application/pdf", response.getContentType());
        assertArrayEquals(PDF, response.getContentAsByteArray());
    }

    @Test
    void pvOnADocumentServesTheOriginal() throws Exception {
        assertTheOriginal(run(withPv("mediapvblog", document(null, false))));
    }

    @Test
    void aStrayPreviewFileIsNeverServed() throws Exception {
        assertTheOriginal(run(withPv("mediapvblog", document(null, true))));
    }

    @Test
    void aPrivateFileWithPvIs404ForAReaderAndTheOriginalPrivateNoStoreForAnEditor() throws Exception {
        MediaFile doc = document("privatedir", true);
        markPrivate(doc);

        MockHttpServletResponse reader = run(withPv("mediapvblog", doc));
        assertEquals(404, reader.getStatus());
        assertEquals(0, reader.getContentAsByteArray().length);

        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(user.getUserName(), "n/a", "editor"));
        MockHttpServletResponse editor = run(withPv("mediapvblog", doc));
        assertTheOriginal(editor);
        assertEquals("private, no-store", editor.getHeader("Cache-Control"));
    }

    @Test
    void anotherWeblogsFileWithPvIs404() throws Exception {
        otherWeblog = TestUtils.setupWeblog("mediapvother", user);
        MediaFile doc = document(null, true);
        TestUtils.endSession(true);

        MockHttpServletResponse response = run(withPv("mediapvother", doc));

        assertEquals(404, response.getStatus());
        assertEquals(0, response.getContentAsByteArray().length);
    }
}
