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
package com.wikantik.pressroom.ui.rendering.servlets;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.EntryRenderer;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.PreviewRendering;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The owner's preview of a custom-domain blog runs on the main address, where the domain's media
 * route ({@code /mediaresource/<id>}) is nobody's: there the players' source, poster and caption
 * track come from the preview's own media route, {@code /pressroom-ui/authoring/preview/<handle>/
 * mediaresource/<id>}, which hands the owner the file. The published page keeps the domain's route,
 * and a preview leaves nothing of its own in the render caches.
 */
class CustomDomainPreviewMediaTest {

    private static final String HANDLE = "avpreviewblog";
    private static final String PLAIN_HANDLE = "avpreviewplain";
    private static final String PREVIEW_SERVLET = "/pressroom-ui/authoring/preview";

    private User owner;
    private User stranger;
    private Weblog site;
    private Weblog plain;
    private String video;
    private String poster;
    private String captions;
    private String plainVideo;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        owner = TestUtils.setupUser("avpreviewowner");
        stranger = TestUtils.setupUser("avpreviewstranger");
        site = TestUtils.setupWeblog(HANDLE, owner);
        plain = TestUtils.setupWeblog(PLAIN_HANDLE, owner);
        TestUtils.endSession(true);
        Weblog managed = TestUtils.getManagedWebsite(site);
        managed.setCustomDomain("avpreview.example.com");
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.endSession(true);

        video = stored(site, "harbour.mp4", "video/mp4", new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p'});
        poster = TestUtils.setupImageMediaFile(site, "poster.jpg").getId();
        TestUtils.endSession(true);
        captions = stored(site, "en.vtt", "text/vtt",
                "WEBVTT\n\n00:00.000 --> 00:01.000\nHello\n".getBytes(StandardCharsets.UTF_8));
        String text = "[video id=\"" + video + "\" poster=\"" + poster + "\" captions=\"" + captions
                + "\"]The harbour at dawn[/video]";
        entryWithText(site, "media-post", text);
        savePage(site, "players", text);

        plainVideo = stored(plain, "plain.mp4", "video/mp4", new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p'});
        entryWithText(plain, "plain-post", "[video id=\"" + plainVideo + "\"][/video]");
        RenderingTestSupport.signInAs(owner.getUserName());
    }

    @AfterEach
    void tearDown() throws Exception {
        RenderingTestSupport.signOut();
        TestUtils.teardownWeblog(site.getId());
        TestUtils.teardownWeblog(plain.getId());
        TestUtils.teardownUser(owner.getUserName());
        TestUtils.teardownUser(stranger.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void theOwnersPreviewOfAPostPlaysFromThePreviewsMediaRoute() throws Exception {
        String body = preview("/" + HANDLE + "/entry/media-post");

        assertPreviewPlayer(body);
    }

    /**
     * A page is previewed only in the editor's pane, which the page preview route fills with the page
     * rendered as the owner's preview (as {@code PagesApi} renders it; the preview servlet has no page
     * view); rendered for anything else it keeps the domain's route.
     */
    @Test
    void aPageRenderedForThePreviewPlaysFromThePreviewsMediaRoute() throws Exception {
        EntryRenderer renderer = TestUtils.weblogger().getEntryRenderer();
        WeblogPage page = TestUtils.weblogger().getWeblogPageManager()
                .getPageBySlug(TestUtils.getManagedWebsite(site), "players");

        assertPreviewPlayer(PreviewRendering.render(() -> renderer.pageContent(page)));
        String published = renderer.pageContent(page);
        assertTrue(published.contains("<source src=\"" + liveUrl(video) + "\""), published);
    }

    @Test
    void aBlogWithoutACustomDomainPreviewsWithItsOwnMediaRoute() throws Exception {
        String body = preview("/" + PLAIN_HANDLE + "/entry/plain-post");

        String url = TestUtils.weblogger().getUrlStrategy()
                .getMediaFileURL(TestUtils.getManagedWebsite(plain), plainVideo, false);
        assertTrue(url.endsWith("/" + PLAIN_HANDLE + "/mediaresource/" + plainVideo), url);
        assertTrue(body.contains("<source src=\"" + url + "\" type=\"video/mp4\""), body);
    }

    /** The published page keeps the domain's route, before a preview and after one. */
    @Test
    void thePublishedPageKeepsTheDomainsMediaRoute() throws Exception {
        assertTrue(published().contains("<source src=\"" + liveUrl(video) + "\""));
        preview("/" + HANDLE + "/entry/media-post");
        String after = published();
        assertTrue(after.contains("<source src=\"" + liveUrl(video) + "\""), after);
        assertFalse(after.contains("authoring/preview"), after);
    }

    /**
     * The entry cache is the one render cache a preview's own render passes: a post rendered for a
     * preview is neither read from it nor left in it, in either order.
     */
    @Test
    void aPreviewNeitherReadsNorWritesTheEntryCache() throws Exception {
        EntryRenderer renderer = TestUtils.weblogger().getEntryRenderer();
        WeblogEntry entry = managedEntry("media-post");

        String previewed = PreviewRendering.render(() -> renderer.cachedTransformedText(entry));
        assertTrue(previewed.contains(previewUrl(video)), previewed);
        String live = renderer.cachedTransformedText(entry);
        assertTrue(live.contains("<source src=\"" + liveUrl(video) + "\""), live);
        assertFalse(live.contains("authoring/preview"), live);
        String previewedAgain = PreviewRendering.render(() -> renderer.cachedTransformedText(entry));
        assertTrue(previewedAgain.contains(previewUrl(video)), previewedAgain);
        assertEquals(live, renderer.cachedTransformedText(entry));
        assertFalse(PreviewRendering.active());
    }

    @Test
    void thePreviewsMediaRouteHandsTheOwnerTheFile() throws Exception {
        for (String id : new String[] {video, poster, captions}) {
            MockHttpServletRequest request = RenderingTestSupport.anonymousGet(PREVIEW_SERVLET,
                    "/" + HANDLE + "/mediaresource/" + id);
            request.addHeader("Range", "bytes=0-3");

            MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.previewServlet(),
                    request);

            assertEquals("/pressroom-ui/rendering/media-resources/" + HANDLE + "/" + id, response.getForwardedUrl());
        }
    }

    @Test
    void thePreviewsMediaRouteIsA404ToAnyoneElse() throws Exception {
        RenderingTestSupport.signOut();
        assertNotFound("/" + HANDLE + "/mediaresource/" + video);
        RenderingTestSupport.signInAs(stranger.getUserName());
        assertNotFound("/" + HANDLE + "/mediaresource/" + video);
        RenderingTestSupport.signInAs(owner.getUserName());
        assertNotFound("/nosuchblog/mediaresource/" + video);
        assertNotFound("/" + HANDLE + "/mediaresource/" + video + "/more");
        assertNotFound("/" + HANDLE + "/mediaresource/not_an_id");
    }

    // ---------------------------------------------------------------- fixture

    private void assertPreviewPlayer(String body) throws Exception {
        assertTrue(body.contains("<source src=\"" + previewUrl(video) + "\" type=\"video/mp4\""), body);
        assertTrue(body.contains(" poster=\"" + previewUrl(poster) + "?w&#61;960\""), body);
        assertTrue(body.contains("<track kind=\"captions\" src=\"" + previewUrl(captions) + "\""), body);
        assertFalse(body.contains(liveUrl(video)), "still names the domain's route:\n" + body);
    }

    private void assertNotFound(String pathInfo) throws Exception {
        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.previewServlet(),
                RenderingTestSupport.anonymousGet(PREVIEW_SERVLET, pathInfo));
        assertEquals(404, response.getStatus(), pathInfo);
        assertNull(response.getForwardedUrl(), pathInfo);
    }

    /** Where the preview's players fetch a file of the site: the preview's media route. */
    private String previewUrl(String id) throws Exception {
        String url = TestUtils.weblogger().getUrlStrategy().getPreviewURLStrategy(null)
                .getMediaFileURL(TestUtils.getManagedWebsite(site), id, false);
        assertTrue(url.endsWith("/pressroom-ui/authoring/preview/" + HANDLE + "/mediaresource/" + id), url);
        return url;
    }

    /** Where the published page's players fetch it: the domain's own media route, no handle. */
    private String liveUrl(String id) throws Exception {
        String url = TestUtils.weblogger().getUrlStrategy()
                .getMediaFileURL(TestUtils.getManagedWebsite(site), id, false);
        assertTrue(url.endsWith("/mediaresource/" + id) && !url.contains(HANDLE), url);
        return url;
    }

    private String preview(String pathInfo) throws Exception {
        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.previewServlet(),
                RenderingTestSupport.anonymousGet(PREVIEW_SERVLET, pathInfo));
        String body = response.getContentAsString();
        assertEquals(200, response.getStatus(), pathInfo + ":\n" + body);
        TestUtils.endSession(true);
        return body;
    }

    /**
     * The post as a reader gets it (the page servlet, which the domain's requests reach), rendered
     * afresh, so its text comes through the entry cache, never the page cache.
     */
    private String published() throws Exception {
        MockHttpServletRequest request = RenderingTestSupport.anonymousGet("/pressroom-ui/rendering/page",
                "/" + HANDLE + "/entry/media-post");
        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request);
        assertEquals(200, response.getStatus());
        return response.getContentAsString();
    }

    private WeblogEntry managedEntry(String anchor) throws Exception {
        return TestUtils.weblogger().getWeblogEntryManager()
                .getWeblogEntryByAnchor(TestUtils.getManagedWebsite(site), anchor);
    }

    /** A file of {@code type} holding {@code bytes} in the default directory; its id. */
    private static String stored(Weblog weblog, String name, String type, byte[] bytes) throws Exception {
        MediaFile file = TestUtils.setupImageMediaFile(weblog, name);
        MediaFileManager media = TestUtils.weblogger().getMediaFileManager();
        MediaFile managed = media.getMediaFile(file.getId());
        managed.setContentType(type);
        media.updateMediaFile(TestUtils.getManagedWebsite(weblog), managed, new ByteArrayInputStream(bytes));
        TestUtils.endSession(true);
        return file.getId();
    }

    private static void savePage(Weblog weblog, String slug, String content) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(weblog));
        page.setSlug(slug);
        page.setTitle("Players");
        page.setContent(content);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        TestUtils.weblogger().getWeblogPageManager().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private void entryWithText(Weblog weblog, String anchor, String text) throws Exception {
        WeblogEntry entry = TestUtils.setupWeblogEntry(anchor, weblog, owner);
        WeblogEntryManager mgr = TestUtils.weblogger().getWeblogEntryManager();
        WeblogEntry managed = mgr.getWeblogEntry(entry.getId());
        managed.setText(text);
        mgr.saveWeblogEntry(managed);
        TestUtils.endSession(true);
    }
}
