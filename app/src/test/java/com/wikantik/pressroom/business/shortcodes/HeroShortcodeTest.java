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
package com.wikantik.pressroom.business.shortcodes;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.wikantik.pressroom.business.EntryRenderer;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.plugins.PluginManager;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.MarkdownRenderer;
import com.wikantik.pressroom.util.HTMLSanitizer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** {@code [hero]}: documented markup (Task 2's CSS contract), media and action resolution. */
class HeroShortcodeTest {

    private static final String PHOTO_URL = "http://example.com/blog/mediaresource/mf-1";
    private static final String CV_URL = "http://example.com/blog/mediaresource/cv-1";
    private static final String PAGE_URL = "http://example.com/blog/page/about";

    private Weblog weblog;
    private WeblogEntry entry;
    private Weblogger weblogger;
    private MediaFileManager mediaFiles;
    private HeroShortcode hero;
    private final List<Weblog> reads = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        weblog = new Weblog();
        weblog.setHandle("blog");
        weblog.setLocale("en_US");
        entry = new WeblogEntry();
        entry.setWebsite(weblog);

        mediaFiles = mock(MediaFileManager.class);
        URLStrategy urls = mock(URLStrategy.class);
        MediaFile photo = file("mf-1", "image/jpeg", "hawk.jpg", weblog);
        photo.setWidth(1200);
        photo.setHeight(800);
        when(mediaFiles.getMediaFile("mf-1")).thenReturn(photo);
        when(urls.getMediaFileURL(weblog, "mf-1", true)).thenReturn(PHOTO_URL);
        when(mediaFiles.getMediaFile("cv-1")).thenReturn(file("cv-1", "application/pdf", "cv.pdf", weblog));
        when(urls.getMediaFileURL(weblog, "cv-1", true)).thenReturn(CV_URL);
        MediaFile hidden = file("hid", "image/jpeg", "h.jpg", weblog);
        hidden.setDirectory(privateDirectory());
        when(mediaFiles.getMediaFile("hid")).thenReturn(hidden);
        Weblog other = new Weblog();
        other.setHandle("other");
        when(mediaFiles.getMediaFile("foreign")).thenReturn(file("foreign", "image/jpeg", "f.jpg", other));

        WeblogPage about = new WeblogPage();
        about.setSlug("about");
        about.setStatus(WeblogPage.PubStatus.PUBLISHED);
        WeblogPageManager manager = mock(WeblogPageManager.class);
        when(manager.getPageBySlug(weblog, "about")).thenReturn(about);
        when(urls.getWeblogStaticPageURL(weblog, about, true)).thenReturn(PAGE_URL);

        weblogger = mock(Weblogger.class);
        when(weblogger.getMediaFileManager()).thenReturn(mediaFiles);
        when(weblogger.getUrlStrategy()).thenReturn(urls);
        when(weblogger.getWeblogPageManager()).thenReturn(manager);
        hero = new HeroShortcode(weblogger);
    }

    private MediaFileDirectory privateDirectory() {
        MediaFileDirectory directory = new MediaFileDirectory(weblog, "drafts", null);
        directory.setPrivate(true);
        return directory;
    }

    private static MediaFile file(String id, String type, String name, Weblog owner) {
        MediaFile file = new MediaFile();
        file.setId(id);
        file.setWeblog(owner);
        file.setName(name);
        file.setContentType(type);
        return file;
    }

    private String render(Map<String, String> attributes, String body) {
        return hero.render(attributes, body, entry, reads::add);
    }

    @Test
    void rendersDocumentedMarkupWithImageBodyAndAction() {
        String html = render(Map.of("image", "mf-1", "action", "Book now", "href", "about"), "Hello *there*");

        assertTrue(html.startsWith("\n\n<div class=\"pb-hero pb-hero-right\">"), html);
        assertTrue(html.contains("<div class=\"pb-hero-body\"><p>Hello <em>there</em></p>"
                + "<div class=\"pb-hero-actions\"><a class=\"pb-button\" href=\"" + PAGE_URL + "\">Book now</a></div></div>"), html);
        assertTrue(html.contains("<div class=\"pb-hero-media\"><picture>"), html);
        assertTrue(html.indexOf("pb-hero-body") < html.indexOf("pb-hero-media"), "media follows the body");
        assertTrue(html.contains("sizes=\"(min-width: 48rem) 50vw, 100vw\""), html);
        assertTrue(html.endsWith("</div></div>\n\n"), html);
        assertEquals(List.of(weblog), reads);
    }

    @Test
    void leftAndBehindSidesChangeTheClassAndSizes() {
        String left = render(Map.of("image", "mf-1", "side", "LEFT"), "x");
        assertTrue(left.contains("pb-hero pb-hero-left\""), left);
        assertTrue(left.contains("sizes=\"(min-width: 48rem) 50vw, 100vw\""), left);

        String behind = render(Map.of("image", "mf-1", "side", "behind"), "x");
        assertTrue(behind.contains("pb-hero pb-hero-behind\""), behind);
        assertTrue(behind.contains("sizes=\"100vw\""), behind);
        assertFalse(behind.contains("50vw"), behind);
    }

    /** Behind the text the picture is decoration (the text says what the hero says); beside it, it keeps its alt. */
    @Test
    void theBehindPictureIsDecorativeAndTheBesideOneKeepsItsAlt() {
        assertTrue(render(Map.of("image", "mf-1", "side", "behind"), "x").contains(" alt=\"\" "));
        assertTrue(render(Map.of("image", "mf-1", "side", "left"), "x").contains(" alt=\"hawk\" "));
        assertTrue(render(Map.of("image", "mf-1"), "x").contains(" alt=\"hawk\" "));
    }

    /** The hero is the top of the page: its picture is loaded at once, never lazily. */
    @Test
    void theHeroPictureLoadsEagerly() {
        for (String side : new String[] {"right", "left", "behind"}) {
            String html = render(Map.of("image", "mf-1", "side", side), "x");
            assertTrue(html.contains(" loading=\"eager\" "), html);
            assertFalse(html.contains("lazy"), html);
        }
    }

    @Test
    void anUnknownSideIsRight() {
        assertTrue(render(Map.of("side", "up\" onclick=\"x"), "x").contains("\"pb-hero pb-hero-right\""));
        assertTrue(render(Map.of(), "x").contains("\"pb-hero pb-hero-right\""));
    }

    @Test
    void aMissingOrForeignOrPrivateImageRendersWithoutTheMediaDivAndReportsTheRead() {
        for (String id : new String[] {"nope", "foreign", "hid", " "}) {
            reads.clear();
            String html = render(Map.of("image", id), "Body");
            assertFalse(html.contains("pb-hero-media"), html);
            assertTrue(html.contains("<p>Body</p>"), html);
            if ("foreign".equals(id) || "hid".equals(id)) {
                assertFalse(reads.isEmpty(), id);
            }
        }
        assertFalse(render(Map.of(), "Body").contains("pb-hero-media"));
    }

    @Test
    void actionWithHrefToAPublishedPageSlug() {
        assertTrue(render(Map.of("action", "About", "href", "about"), "x")
                .contains("<a class=\"pb-button\" href=\"" + PAGE_URL + "\">About</a>"));
        assertTrue(render(Map.of("action", "Go", "href", "https://example.org/a"), "x")
                .contains("href=\"https://example.org/a\">Go</a>"));
    }

    @Test
    void actionWithFileLinksTheMediaPermalink() {
        String html = render(Map.of("action", "Download r\u00e9sum\u00e9", "file", "cv-1"), "x");

        assertTrue(html.contains("<div class=\"pb-hero-actions\"><a class=\"pb-button\" href=\"" + CV_URL
                + "\">Download r\u00e9sum\u00e9</a></div>"), html);
    }

    @Test
    void actionWithoutATargetDropsOnlyTheButton() {
        for (Map<String, String> attributes : List.of(
                Map.of("action", "Go"),
                Map.of("action", "Go", "href", "nonesuch"),
                Map.of("action", "Go", "file", "foreign"),
                Map.of("href", "about"))) {
            String html = render(attributes, "Body");
            assertFalse(html.contains("pb-hero-actions"), html);
            assertTrue(html.contains("<p>Body</p>"), html);
        }
    }

    @Test
    void anUnresolvedHrefFallsBackToFile() {
        assertTrue(render(Map.of("action", "Go", "href", "nonesuch", "file", "cv-1"), "x").contains(CV_URL));
    }

    @Test
    void aJavascriptHrefDropsTheButton() {
        assertFalse(render(Map.of("action", "Go", "href", "javascript:alert(1)"), "x").contains("pb-button"));
    }

    @Test
    void aBlankBodyIsLeftAsWritten() {
        assertNull(render(Map.of("image", "mf-1"), null));
        assertNull(render(Map.of("image", "mf-1"), "  \n "));
    }

    @Test
    void noWeblogMeansNoImageAndNoLinkButStillRenders() {
        String html = hero.render(Map.of("image", "mf-1", "action", "Go", "href", "about"), "Body", null);

        assertEquals("\n\n<div class=\"pb-hero pb-hero-right\"><div class=\"pb-hero-body\"><p>Body</p></div></div>\n\n", html);
        assertEquals("<div class=\"pb-hero pb-hero-right\"><div class=\"pb-hero-body\"><p>Body</p></div></div>",
                hero.render(Map.of(), "Body", null).strip());
    }

    @Test
    void theThreeArgumentFormRendersToo() {
        assertTrue(hero.render(Map.of(), "Body", entry).contains("pb-hero-body"));
    }

    @Test
    void bodyMarkdownRendersLikeOutsideTheBlock() throws WebloggerException {
        String markdown = "A [link](https://example.org) and *emphasis*.\n\n- one\n- two";
        EntryRenderer renderer = new EntryRenderer(ShortcodeExpander.builtIn(weblogger, mediaFiles), mock(PluginManager.class));
        entry.setText("[hero]\n" + markdown + "\n[/hero]");

        String page = renderer.transformedText(entry);

        String expected = HTMLSanitizer.sanitize(MarkdownRenderer.render(markdown)).strip();
        assertTrue(page.contains("<div class=\"pb-hero-body\">" + expected + "</div>"), page);
        assertTrue(page.contains("<li>two</li>"), page);
    }

    @Test
    void outputSurvivesTheSanitizer() {
        BlockAssertions.assertSurvivesSanitizer(
                render(Map.of("image", "mf-1", "action", "Go", "href", "about", "side", "left"), "Hello *there*\n\n- a"));
        BlockAssertions.assertSurvivesSanitizer(render(Map.of("image", "mf-1", "side", "behind"), "x"));
    }

    @Test
    void anActionLabelWithMarkupIsEscaped() {
        String html = render(Map.of("action", "<script>x</script> \"q\"", "href", "about"), "x");

        assertFalse(html.contains("<script>"), html);
        assertTrue(html.contains("&lt;script&gt;"), html);
    }
}
