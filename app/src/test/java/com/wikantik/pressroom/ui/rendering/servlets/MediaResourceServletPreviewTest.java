package com.wikantik.pressroom.ui.rendering.servlets;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.PreviewFiles;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@code ?pv=true}: a document's derived {@code _pv} JPEG, served as an image
 * and never as the original. A file with no preview answers 404, so an
 * {@code <img>} is never handed a PDF.
 */
class MediaResourceServletPreviewTest {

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

    /** A document row plus, when asked, its {@code _pv} sibling. */
    private MediaFile document(String dir, boolean withPreview) throws Exception {
        MediaFile doc = TestUtils.setupImageMediaFile(weblog, "guide.pdf", dir);
        MediaFile managed = TestUtils.weblogger().getMediaFileManager().getMediaFile(doc.getId());
        managed.setContentType("application/pdf");
        TestUtils.weblogger().getMediaFileManager().updateMediaFile(TestUtils.getManagedWebsite(weblog), managed,
                new java.io.ByteArrayInputStream(PDF));
        if (withPreview) {
            PreviewFiles.write(TestUtils.weblogger().getFileContentManager(),
                    TestUtils.getManagedWebsite(weblog), doc.getId(), JPEG);
        }
        TestUtils.endSession(true);
        return doc;
    }

    private static void markPrivate(MediaFile doc) throws Exception {
        TestUtils.weblogger().getMediaFileManager().getMediaFile(doc.getId()).getDirectory().setPrivate(true);
        TestUtils.endSession(true);
    }

    private static MockHttpServletRequest preview(String handle, MediaFile doc) {
        MockHttpServletRequest request = RenderingTestSupport.anonymousGet(
                "/pressroom-ui/rendering/media-resources", "/" + handle + "/" + doc.getId());
        request.setParameter("pv", "true");
        return request;
    }

    private static MockHttpServletResponse run(MockHttpServletRequest request) throws Exception {
        return RenderingTestSupport.execute(RenderingTestSupport.mediaResourceServlet(), request);
    }

    @Test
    void servesTheJpegPreviewWithNosniffAndInlineHeaders() throws Exception {
        MediaFile doc = document(null, true);

        MockHttpServletResponse response = run(preview("mediapvblog", doc));

        assertEquals(200, response.getStatus());
        assertEquals("image/jpeg", response.getContentType());
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
        assertNull(response.getHeader("Content-Disposition"));
        assertArrayEquals(JPEG, response.getContentAsByteArray());
    }

    @Test
    void noPreviewAnswers404NotTheOriginal() throws Exception {
        MediaFile doc = document(null, false);

        MockHttpServletResponse response = run(preview("mediapvblog", doc));

        assertEquals(404, response.getStatus());
        assertEquals(0, response.getContentAsByteArray().length, "the PDF must never answer ?pv=true");
    }

    @Test
    void aPrivateDirectoryPreviewIs404ForAReaderAndServedPrivateNoStoreToAnEditor() throws Exception {
        MediaFile doc = document("privatedir", true);
        markPrivate(doc);

        MockHttpServletResponse reader = run(preview("mediapvblog", doc));
        assertEquals(404, reader.getStatus());
        assertEquals(0, reader.getContentAsByteArray().length);

        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(user.getUserName(), "n/a", "editor"));
        MockHttpServletResponse editor = run(preview("mediapvblog", doc));
        assertEquals(200, editor.getStatus());
        assertEquals("image/jpeg", editor.getContentType());
        assertEquals("private, no-store", editor.getHeader("Cache-Control"));
        assertArrayEquals(JPEG, editor.getContentAsByteArray());
    }

    @Test
    void anotherWeblogsFilePreviewIs404() throws Exception {
        otherWeblog = TestUtils.setupWeblog("mediapvother", user);
        MediaFile doc = document(null, true);
        TestUtils.endSession(true);

        MockHttpServletResponse response = run(preview("mediapvother", doc));

        assertEquals(404, response.getStatus());
        assertEquals(0, response.getContentAsByteArray().length);
    }

    @Test
    void previewRespectsLastModifiedAnd304() throws Exception {
        MediaFile doc = document(null, true);
        MockHttpServletResponse first = run(preview("mediapvblog", doc));
        String lastModified = first.getHeader("Last-Modified");
        assertNotNull(lastModified);

        MockHttpServletRequest again = preview("mediapvblog", doc);
        again.addHeader("If-Modified-Since", lastModified);
        MockHttpServletResponse second = run(again);

        assertEquals(304, second.getStatus());
        assertEquals(0, second.getContentAsByteArray().length);
    }

    @Test
    void thumbnailAndPreviewTogetherAreTheThumbnailRequest() throws Exception {
        MediaFile doc = document(null, true);
        MockHttpServletRequest both = preview("mediapvblog", doc);
        both.setParameter("t", "true");

        MockHttpServletResponse response = run(both);

        // a PDF has no thumbnail, so ?t=true serves the original: pv does not win
        assertEquals(200, response.getStatus());
        assertEquals("application/pdf", response.getContentType());
    }
}
