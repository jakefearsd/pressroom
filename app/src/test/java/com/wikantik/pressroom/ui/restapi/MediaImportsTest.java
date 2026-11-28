/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.  For additional information regarding
 * copyright in this work, please see the NOTICE file in the top level
 * directory of this distribution.
 */
package com.wikantik.pressroom.ui.restapi;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import javax.imageio.ImageIO;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.CwebpEncoder;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.fetch.FetchRefusal;
import com.wikantik.pressroom.business.fetch.FetchedDocument;
import com.wikantik.pressroom.business.fetch.FetchedImage;
import com.wikantik.pressroom.business.fetch.ImageKind;
import com.wikantik.pressroom.business.fetch.RemoteImageFetcher;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.RuntimeConfigProperty;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport;
import org.springframework.mock.web.MockHttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Importing identical bytes twice keeps one file (criterion 13), against the real database. */
public class MediaImportsTest {

    private User user;
    private Weblog weblog;
    private MediaFileManager mfMgr;
    private MediaFileDirectory rootDirectory;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.setupWeblogger();
        // Force the deterministic ImageIO-only path, as MediaFileCropTest does.
        CwebpEncoder.setAvailableForTesting(false);

        Map<String, RuntimeConfigProperty> config = TestUtils.weblogger()
                .getPropertiesManager().getProperties();
        config.get("uploads.enabled").setValue("true");

        user = TestUtils.setupUser("mediaImportsTestUser");
        weblog = TestUtils.setupWeblog("mediaImportsTestWeblog", user);
        mfMgr = TestUtils.weblogger().getMediaFileManager();
        rootDirectory = mfMgr.getDefaultMediaFileDirectory(weblog);
        TestUtils.endSession(true);

        weblog = TestUtils.getManagedWebsite(weblog);
        rootDirectory = mfMgr.getMediaFileDirectory(rootDirectory.getId());
    }

    @AfterEach
    public void tearDown() throws Exception {
        CwebpEncoder.setAvailableForTesting(null);
        TestUtils.endSession(true);
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private static byte[] generatedJpeg(int width, int height) throws Exception {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "jpg", baos);
        return baos.toByteArray();
    }

    @Test
    void theSameBytesImportedTwiceAre201Then200AndOneFile() throws Exception {
        byte[] bytes = generatedJpeg(40, 30);
        RemoteImageFetcher fetcher = mock(RemoteImageFetcher.class);
        when(fetcher.fetch(eq("https://img.example.com/a.jpg"), anyLong(), any()))
                .thenReturn(new FetchedImage("a.jpg", ImageKind.JPEG, bytes));
        Weblogger weblogger = TestUtils.weblogger();

        MediaImports.Imported first = MediaImports.importImage(weblogger, fetcher,
                TestUtils.getManagedWebsite(weblog), mfMgr.getMediaFileDirectory(rootDirectory.getId()),
                "https://img.example.com/a.jpg", null, null);
        TestUtils.endSession(true);
        MediaImports.Imported second = MediaImports.importImage(weblogger, fetcher,
                TestUtils.getManagedWebsite(weblog), mfMgr.getMediaFileDirectory(rootDirectory.getId()),
                "https://img.example.com/a.jpg", null, "Later alt");
        TestUtils.endSession(true);

        assertTrue(first.created());
        assertFalse(second.created());
        assertEquals(first.file().getId(), second.file().getId());
        assertEquals(1, mfMgr.getMediaFileDirectory(rootDirectory.getId()).getMediaFiles().size());
        assertEquals("Later alt", mfMgr.getMediaFile(first.file().getId()).getAltText());
    }

    // -- importFile: any allowed type, by URL ----------------------------------------------

    private static final byte[] PDF = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n".getBytes(StandardCharsets.US_ASCII);
    private static final String PDF_URL = "https://files.example.com/guide.pdf";

    private RemoteImageFetcher serving(String url, String name, String contentType, byte[] bytes) throws Exception {
        RemoteImageFetcher fetcher = mock(RemoteImageFetcher.class);
        when(fetcher.fetchFile(eq(url), anyLong(), any())).thenReturn(new FetchedDocument(name, contentType, bytes));
        return fetcher;
    }

    private MediaImports.Imported importFile(RemoteImageFetcher fetcher, String url, String alt) throws Exception {
        MediaImports.Imported imported = MediaImports.importFile(TestUtils.weblogger(), fetcher,
                TestUtils.getManagedWebsite(weblog), mfMgr.getMediaFileDirectory(rootDirectory.getId()),
                url, null, alt);
        TestUtils.endSession(true);
        return imported;
    }

    private void setConfig(String name, String value) throws Exception {
        TestUtils.weblogger().getPropertiesManager().getProperties().get(name).setValue(value);
        TestUtils.endSession(true);
    }

    private String config(String name) throws Exception {
        return TestUtils.weblogger().getPropertiesManager().getProperties().get(name).getValue();
    }

    @Test
    void importFileStoresAPdfAndReturnsItsRow() throws Exception {
        MediaImports.Imported imported = importFile(serving(PDF_URL, "guide.pdf", "application/pdf", PDF),
                PDF_URL, "The guide");

        assertTrue(imported.created());
        com.wikantik.pressroom.pojos.MediaFile row = mfMgr.getMediaFile(imported.file().getId());
        assertEquals("guide.pdf", row.getName());
        assertEquals("application/pdf", row.getContentType());
        assertEquals(PDF.length, row.getLength());
        assertEquals("The guide", row.getAltText());
        assertEquals(1, mfMgr.getMediaFileDirectory(rootDirectory.getId()).getMediaFiles().size());
    }

    /**
     * The Office types are longer than the 50 characters the column first allowed (a .pptx's is
     * 73): a document import, like an upload, stores them whole (V062 widens the column).
     */
    @Test
    void importFileStoresAnOfficeDocumentWithItsFullContentType() throws Exception {
        String pptx = "application/vnd.openxmlformats-officedocument.presentationml.presentation";
        String url = "https://files.example.com/deck.pptx";
        MediaImports.Imported imported = importFile(serving(url, "deck.pptx", pptx,
                "PK slides".getBytes(StandardCharsets.US_ASCII)), url, null);

        assertTrue(imported.created());
        assertEquals(pptx, mfMgr.getMediaFile(imported.file().getId()).getContentType());
    }

    @Test
    void importOfTheSameBytesReturnsTheExistingFile() throws Exception {
        RemoteImageFetcher fetcher = serving(PDF_URL, "guide.pdf", "application/pdf", PDF);
        MediaImports.Imported first = importFile(fetcher, PDF_URL, null);
        MediaImports.Imported second = importFile(fetcher, PDF_URL, null);

        assertTrue(first.created());
        assertFalse(second.created());
        assertEquals(first.file().getId(), second.file().getId());
        assertEquals(1, mfMgr.getMediaFileDirectory(rootDirectory.getId()).getMediaFiles().size());
    }

    @Test
    void importRefusesAForbiddenExtension() throws Exception {
        byte[] exe = "MZ not a program".getBytes(StandardCharsets.US_ASCII);
        RemoteImageFetcher fetcher = serving("https://files.example.com/setup.exe", "setup.exe",
                "application/x-msdownload", exe);

        MediaImports.ImportRefused refused = assertThrows(MediaImports.ImportRefused.class,
                () -> importFile(fetcher, "https://files.example.com/setup.exe", null));

        assertEquals("forbidden_extension", refused.outcome());
        assertEquals(0, mfMgr.getMediaFileDirectory(rootDirectory.getId()).getMediaFiles().size());
    }

    /** No sniffed type, no header, no known extension: stored as the generic type, which is only ever an attachment. */
    @Test
    void importOfAFileWithNoKnownTypeIsStoredAsOctetStream() throws Exception {
        RemoteImageFetcher fetcher = serving("https://files.example.com/blob", "blob", null,
                "opaque".getBytes(StandardCharsets.US_ASCII));

        MediaImports.Imported imported = importFile(fetcher, "https://files.example.com/blob", null);

        assertEquals("application/octet-stream", mfMgr.getMediaFile(imported.file().getId()).getContentType());
    }

    /**
     * An HTML body is stored only when the install's forbidden list lets it
     * through (the default list is just exe, so it does here), and then the
     * public servlet still serves it as a sandboxed attachment.
     */
    @Test
    void importOfHtmlStoresAsAttachmentOnlyWhenAllowed() throws Exception {
        byte[] html = "<!doctype html><script>alert(1)</script>".getBytes(StandardCharsets.US_ASCII);
        String url = "https://files.example.com/page.html";
        RemoteImageFetcher fetcher = serving(url, "page.html", "text/html", html);
        String forbid = config("uploads.types.forbid");
        try {
            setConfig("uploads.types.forbid", "html,exe");
            assertThrows(MediaImports.ImportRefused.class, () -> importFile(fetcher, url, null));
            assertEquals(0, mfMgr.getMediaFileDirectory(rootDirectory.getId()).getMediaFiles().size());

            setConfig("uploads.types.forbid", "exe");
            MediaImports.Imported imported = importFile(fetcher, url, null);
            assertTrue(imported.created());

            RenderingTestSupport.ensureRenderingRuntime();
            MockHttpServletResponse served = RenderingTestSupport.execute(RenderingTestSupport.mediaResourceServlet(),
                    RenderingTestSupport.anonymousGet("/pressroom-ui/rendering/media-resources",
                            "/mediaImportsTestWeblog/" + imported.file().getId()));
            assertEquals(200, served.getStatus());
            assertEquals("attachment", served.getHeader("Content-Disposition"));
            assertEquals("sandbox", served.getHeader("Content-Security-Policy"));
        } finally {
            setConfig("uploads.types.forbid", forbid);
        }
    }

    /** The cap handed to the fetcher is the per-file limit; a fetcher honouring it refuses a body one byte over. */
    @Test
    void importRefusesOverTheFileLimit() throws Exception {
        String maxsize = config("uploads.file.maxsize");
        try {
            setConfig("uploads.file.maxsize", "25.00");
            long limit = 25L * 1024 * 1024;
            RemoteImageFetcher fetcher = mock(RemoteImageFetcher.class);
            when(fetcher.fetchFile(eq(PDF_URL), anyLong(), any())).thenAnswer(inv -> {
                long cap = inv.getArgument(1);
                if (limit + 1 > cap) {
                    throw new FetchRefusal("Larger than this site's 25.00 MB per-file limit.");
                }
                return new FetchedDocument("guide.pdf", "application/pdf", PDF);
            });

            MediaImports.ImportRefused refused = assertThrows(MediaImports.ImportRefused.class,
                    () -> importFile(fetcher, PDF_URL, null));

            assertEquals("refused", refused.outcome());
            verify(fetcher).fetchFile(PDF_URL, limit, null);
        } finally {
            setConfig("uploads.file.maxsize", maxsize);
        }
    }

    /** An entry write's import stays images only: it never asks for another file type. */
    @Test
    void importImageStillGoesThroughTheImageOnlyFetch() throws Exception {
        RemoteImageFetcher fetcher = mock(RemoteImageFetcher.class);
        when(fetcher.fetch(eq(PDF_URL), anyLong(), any())).thenThrow(new FetchRefusal("Not a JPEG, PNG, GIF or WebP image."));

        MediaImports.ImportRefused refused = assertThrows(MediaImports.ImportRefused.class,
                () -> MediaImports.importImage(TestUtils.weblogger(), fetcher, TestUtils.getManagedWebsite(weblog),
                        mfMgr.getMediaFileDirectory(rootDirectory.getId()), PDF_URL, null, null));

        assertEquals("Not a JPEG, PNG, GIF or WebP image.", refused.getMessage());
        verify(fetcher, never()).fetchFile(any(), anyLong(), any());
    }
}
