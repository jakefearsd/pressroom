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
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.MultiWeblogURLStrategy;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.util.HTMLSanitizer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The {@code [video]} shortcode for an uploaded file ({@code id=}), and the
 * dispatch that keeps the embed form ({@code url=}) exactly as it was.
 */
class VideoMediaShortcodeTest {

    /** What {@code [video url="https://youtu.be/dQw4w9WgXcQ" caption="A & B"]} rendered before phase 5. */
    private static final String YOUTUBE_HTML = "<figure class=\"video-figure\"><div class=\"video-embed\" "
            + "data-provider=\"youtube\" data-video-id=\"dQw4w9WgXcQ\"><img src=\"https://i.ytimg.com/vi/dQw4w9WgXcQ/"
            + "hqdefault.jpg\" alt=\"\" loading=\"lazy\" decoding=\"async\"></div><figcaption>A &amp; B</figcaption>"
            + "</figure>";

    /** What {@code [video url="https://vimeo.com/123456789"]} rendered before phase 5. */
    private static final String VIMEO_HTML = "<figure class=\"video-figure\"><div class=\"video-embed\" "
            + "data-provider=\"vimeo\" data-video-id=\"123456789\"></div></figure>";

    private static final String PLAYER = "<video class=\"media-player\" controls=\"controls\" preload=\"metadata\" "
            + "playsinline=\"playsinline\"";

    private static final String MP4_SOURCE = "<source src=\"/blog/mediaresource/v-mp4\" type=\"video/mp4\">";

    private ChildBlockFixture fixture;
    private VideoShortcode video;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new ChildBlockFixture();
        fixture.weblog.setLocale("en");
        fixture.addFile("v-mp4", "Sunset_over-the bay.mp4", "video/mp4", false, false);
        fixture.addFile("v-webm", "clip.webm", "video/webm", false, false);
        fixture.addFile("v-m4v", "clip.m4v", "video/x-m4v", false, false);
        fixture.addFile("v-private", "secret.mp4", "video/mp4", false, true);
        fixture.addFile("v-foreign", "theirs.mp4", "video/mp4", true, false);
        fixture.addFile("v-untyped", "named.mp4", null, false, false);
        fixture.addFile("v-html", "named.mp4", "text/html", false, false);
        fixture.addFile("p-1", "poster.jpg", "image/jpeg", false, false);
        fixture.addFile("p-private", "poster.jpg", "image/jpeg", false, true);
        fixture.addFile("p-foreign", "poster.jpg", "image/jpeg", true, false);
        fixture.addFile("c-de", "de.vtt", "text/vtt", false, false);
        fixture.addFile("c-private", "de.vtt", "text/vtt", false, true);
        fixture.addFile("c-foreign", "de.vtt", "text/vtt", true, false);
        fixture.addFile("c-untyped", "de.vtt", null, false, false);
        fixture.addFile("a-mp3", "song.mp3", "audio/mpeg", false, false);
        video = new VideoShortcode(fixture.weblogger);
    }

    private String render(Map<String, String> attributes) {
        return render(attributes, null);
    }

    private String render(Map<String, String> attributes, String body) {
        return video.render(attributes, body, fixture.context, fixture.reads::add);
    }

    private static String figure(String playerAttributes, String inside, String caption) {
        return "\n\n<figure class=\"media media-video\">" + PLAYER + playerAttributes + ">" + inside
                + "<a class=\"media-fallback\" href=\"/blog/mediaresource/v-mp4\">Download the video</a></video>"
                + caption + "</figure>\n\n";
    }

    @Test
    void mp4RendersTheFigure() {
        assertEquals(figure(" title=\"Sunset over the bay\"", MP4_SOURCE, ""), render(Map.of("id", "v-mp4")));
        assertEquals(List.of("blog"), fixture.reads.stream().map(Weblog::getHandle).toList());
    }

    @Test
    void webmRendersWithVideoWebmType() {
        String html = render(Map.of("id", "v-webm"));
        assertTrue(html.contains("<source src=\"/blog/mediaresource/v-webm\" type=\"video/webm\">"), html);
        assertTrue(html.contains("<figure class=\"media media-video\">"), html);
    }

    @Test
    void anAliasStoredTypeIsSentAsItsCanonicalType() {
        String html = render(Map.of("id", "v-m4v"));
        assertTrue(html.contains("<source src=\"/blog/mediaresource/v-m4v\" type=\"video/mp4\">"), html);
    }

    @Test
    void figureSurvivesTheSanitizerUnchanged() {
        String full = render(Map.of("id", "v-mp4", "poster", "p-1", "captions", "c-de", "lang", "de",
                "label", "Deutsch", "title", "A <b>&</b> \"quoted\" é"), "Filmed **at dawn**");
        assertTrue(full.contains("<track ") && full.contains("poster=") && full.contains("<figcaption"), full);
        BlockAssertions.assertSurvivesSanitizer(full);
        BlockAssertions.assertSurvivesSanitizer(render(Map.of("id", "v-webm")));
        // the sanitizer keeps every attribute in the order the handler wrote it, the long boolean form included
        String sanitized = HTMLSanitizer.sanitize(full);
        assertTrue(sanitized.contains(PLAYER), sanitized);
    }

    @Test
    void playerHasControlsPreloadMetadataPlaysinlineNeverAutoplay() {
        String html = render(Map.of("id", "v-mp4", "poster", "p-1", "captions", "c-de"));
        assertTrue(html.contains(PLAYER), html);
        for (String forbidden : List.of("autoplay", "loop", "muted", "preload=\"auto\"", "preload=\"none\"")) {
            assertFalse(html.contains(forbidden), forbidden + " in " + html);
        }
    }

    @Test
    void posterUsesThe960Rendition() {
        String html = render(Map.of("id", "v-mp4", "poster", "p-1"));
        assertEquals(figure(" title=\"Sunset over the bay\" poster=\"/blog/mediaresource/p-1?w=960\"", MP4_SOURCE, ""),
                html);
    }

    @ParameterizedTest
    @ValueSource(strings = {"nope", "p-private", "p-foreign", "v-webm", "c-de"})
    void unresolvablePosterDropsOnlyThePoster(String poster) {
        assertEquals(figure(" title=\"Sunset over the bay\"", MP4_SOURCE, ""),
                render(Map.of("id", "v-mp4", "poster", poster)));
    }

    @Test
    void captionsAddOneTrack() {
        String html = render(Map.of("id", "v-mp4", "captions", "c-de", "lang", "de", "label", "Deutsch"));
        assertEquals(figure(" title=\"Sunset over the bay\"", MP4_SOURCE
                + "<track kind=\"captions\" src=\"/blog/mediaresource/c-de\" srclang=\"de\" label=\"Deutsch\">", ""), html);
        assertEquals(1, html.split("<track ", -1).length - 1, html);
    }

    @ParameterizedTest
    @ValueSource(strings = {"nope", "c-private", "c-foreign", "a-mp3", "p-1", "v-webm", "c-untyped"})
    void badCaptionsIdDropsOnlyTheTrack(String captions) {
        assertEquals(figure(" title=\"Sunset over the bay\"", MP4_SOURCE, ""),
                render(Map.of("id", "v-mp4", "captions", captions, "lang", "de", "label", "Deutsch")));
    }

    @Test
    void langPatternElseWeblogLanguage() {
        assertTrue(track(Map.of("lang", "pt-BR")).contains("srclang=\"pt-BR\""));
        for (String bad : List.of("x y", "DE", "<b>", "deutschlandxx", "", "d")) {
            assertTrue(track(Map.of("lang", bad)).contains("srclang=\"en\""), bad);
        }
        assertTrue(track(Map.of()).contains("srclang=\"en\""));
        fixture.weblog.setLocale("en_US");
        assertTrue(track(Map.of("lang", "x y")).contains("srclang=\"en-US\""));
        fixture.weblog.setLocale("zh_CN");
        assertTrue(track(Map.of()).contains("srclang=\"zh-CN\""));
        // a locale whose tag carries an extension (ja_JP_JP is ja-JP-u-ca-japanese) keeps its language
        fixture.weblog.setLocale("ja_JP_JP");
        assertTrue(track(Map.of()).contains("srclang=\"ja\""), track(Map.of()));
        fixture.weblog.setLocale("th_TH_TH");
        assertTrue(track(Map.of()).contains("srclang=\"th\""), track(Map.of()));
        // a weblog locale that is no language tag at all falls to English
        fixture.weblog.setLocale("12_x");
        assertTrue(track(Map.of()).contains("srclang=\"en\""), track(Map.of()));
        fixture.weblog.setLocale(null);
        assertTrue(track(Map.of()).contains("srclang=\"en\""), track(Map.of()));
    }

    @Test
    void labelDefaultsFromMessageKeyInWeblogLocale() {
        assertTrue(track(Map.of()).contains("label=\"Captions\""), track(Map.of()));
        assertTrue(track(Map.of("label", "   ")).contains("label=\"Captions\""));
        fixture.weblog.setLocale("de");
        String german = track(Map.of());
        assertTrue(german.contains("srclang=\"de\" label=\"Untertitel\""), german);
        assertTrue(render(Map.of("id", "v-mp4")).contains(">Video herunterladen</a>"));
    }

    @Test
    void labelLongerThan40IsTruncatedOrDefaulted() {
        String forty = "A".repeat(39) + "😀";
        String html = render(Map.of("id", "v-mp4", "captions", "c-de", "label", forty + "B"));
        assertTrue(html.contains("label=\"" + forty + "\""), "truncated at 40 code points: " + html);
        BlockAssertions.assertSurvivesSanitizer(html);
        assertTrue(track(Map.of("label", "  Deutsch  ")).contains("label=\"Deutsch\""));
        String hostile = track(Map.of("label", "\"><script>x</script>"));
        assertFalse(hostile.contains("<script>"), hostile);
        assertTrue(hostile.contains("label=\"&quot;&gt;&lt;script&gt;x&lt;/script&gt;\""), hostile);
    }

    @Test
    void titleDefaultsToFileNameAsWords() {
        assertTrue(render(Map.of("id", "v-mp4")).contains(" title=\"Sunset over the bay\">"));
        assertTrue(render(Map.of("id", "v-mp4", "title", "  ")).contains(" title=\"Sunset over the bay\">"));
        assertTrue(render(Map.of("id", "v-mp4", "title", " Evening ")).contains(" title=\"Evening\">"));
    }

    @Test
    void aFileWithNoNameAndNoTitleHasNoTitleAttribute() throws Exception {
        fixture.addFile("v-nameless", null, "video/mp4", false, false);
        String html = render(Map.of("id", "v-nameless"));
        assertTrue(html.contains("playsinline=\"playsinline\"><source"), html);
        BlockAssertions.assertSurvivesSanitizer(html);
    }

    @Test
    void titleIsEncodedOnce() {
        String html = render(Map.of("id", "v-mp4", "title", "<script>\"&' é"));
        assertTrue(html.contains(" title=\"&lt;script&gt;&quot;&&#39; é\""), html);
        assertFalse(html.contains("<script>"), html);
        assertFalse(html.contains("&amp;"), html);
        BlockAssertions.assertSurvivesSanitizer(html);
    }

    @Test
    void bodyIsTheCaption() {
        String html = render(Map.of("id", "v-mp4"), "Filmed **at dawn**");
        assertTrue(html.endsWith("</video><figcaption class=\"media-caption\"><p>Filmed <strong>at dawn</strong></p>"
                + "</figcaption></figure>\n\n"), html);
        assertFalse(render(Map.of("id", "v-mp4"), "  \n ").contains("figcaption"));
    }

    @Test
    void unknownIdRendersEmptyAndReportsTheRead() throws Exception {
        // an unknown id names no file and so no owner (as [image] and [file]); a lookup that fails reports null,
        // so the degraded render is never kept
        assertEquals("", render(Map.of("id", "nope")));
        assertEquals(List.of(), fixture.reads);

        MediaFileManager failing = mock(MediaFileManager.class);
        when(failing.getMediaFile("boom")).thenThrow(new WebloggerException("down"));
        when(fixture.weblogger.getMediaFileManager()).thenReturn(failing);
        List<Weblog> reported = new ArrayList<>();
        assertEquals("", video.render(Map.of("id", "boom"), null, fixture.context, reported::add));
        assertEquals(Collections.singletonList(null), reported);
    }

    @Test
    void aForeignPosterAndTrackAreDroppedAndReportTheirOwner() {
        // each foreign file is looked up (and so reported, for the render cache) even though only it is dropped
        assertEquals(figure(" title=\"Sunset over the bay\"", MP4_SOURCE, ""),
                render(Map.of("id", "v-mp4", "poster", "p-foreign", "captions", "c-foreign", "lang", "de")));
        assertEquals(2, fixture.reads.stream().filter((w) -> "other".equals(w.getHandle())).count(),
                fixture.reads.toString());
    }

    @Test
    void aStoredTextHtmlFileNamedMp4RendersNothingAndReports() {
        assertEquals("", render(Map.of("id", "v-html", "poster", "p-1")));
        assertEquals(List.of("blog"), fixture.reads.stream().map(Weblog::getHandle).toList());
    }

    @Test
    void privateIdRendersEmptyAndReports() {
        assertEquals("", render(Map.of("id", "v-private", "poster", "p-1")));
        assertEquals(List.of("blog"), fixture.reads.stream().map(Weblog::getHandle).toList());
    }

    @Test
    void foreignIdRendersEmptyAndReports() {
        assertEquals("", render(Map.of("id", "v-foreign")));
        assertEquals(List.of("other"), fixture.reads.stream().map(Weblog::getHandle).toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"a-mp3", "mf-1", "c-de", "v-untyped", "v-html"})
    void wrongKindRendersEmpty(String id) {
        // v-untyped is named .mp4 but has no stored type, v-html a stored text/html: the stored type decides, never the name
        assertEquals("", render(Map.of("id", id)));
        assertEquals(List.of("blog"), fixture.reads.stream().map(Weblog::getHandle).toList());
    }

    @Test
    void blankIdLeavesTextAsWritten() {
        assertNull(render(Map.of()));
        assertNull(render(Map.of("id", "  ")));
        assertNull(render(Map.of("id", "", "url", " ")));
        ShortcodeExpander expander = ShortcodeExpander.builtIn(fixture.weblogger, mock(MediaFileManager.class));
        assertEquals("See [video id=\"\"] here", expander.expand(fixture.context, "See [video id=\"\"] here"));
    }

    @Test
    void idWithNoWeblogContextRendersEmpty() {
        assertEquals("", video.render(Map.of("id", "v-mp4"), null, null, ShortcodeReads.IGNORED));
        assertEquals("", video.render(Map.of("id", "v-mp4"), null, new WeblogEntry(), ShortcodeReads.IGNORED));
        verify(fixture.weblogger, never()).getMediaFileManager();
        // the no-argument constructor has no media tier: an id alone is left as written
        assertNull(new VideoShortcode().render(Map.of("id", "v-mp4"), null, fixture.context, ShortcodeReads.IGNORED));
    }

    @Test
    void fixedAttributesCannotBeSetByTheAuthor() {
        Map<String, String> hostile = new HashMap<>(Map.of("id", "v-mp4", "autoplay", "", "loop", "loop",
                "muted", "true", "preload", "auto", "controls", "false"));
        hostile.put("playsinline", "false");
        hostile.put("onerror", "alert(1)");
        assertEquals(render(Map.of("id", "v-mp4")), render(hostile));
    }

    @Test
    void urlWithoutIdIsTheOldHandler() {
        assertEquals(YOUTUBE_HTML, render(Map.of("url", "https://youtu.be/dQw4w9WgXcQ", "caption", "A & B")));
        assertNull(render(Map.of("url", "https://example.com/v.mp4")));
        assertEquals(List.of(), fixture.reads);
    }

    @Test
    void urlWinsWhenBothGiven() {
        assertEquals(VIMEO_HTML, render(Map.of("url", "https://vimeo.com/123456789", "id", "v-mp4")));
        // the embed handler refuses an unknown host, and the id does not stand in for it
        assertNull(render(Map.of("url", "https://example.com/v.mp4", "id", "v-mp4")));
        assertEquals(List.of(), fixture.reads);
    }

    /** No subject tells a handler it renders for a feed or an email, so the URLs are root-relative everywhere. */
    @Test
    void rendersRootRelativeUrlsEverywhere() throws Exception {
        assertEquals(List.of("getWeblog", "getSlug", "getRawText"),
                Arrays.stream(ShortcodeContext.class.getMethods()).map(java.lang.reflect.Method::getName).sorted(
                        java.util.Comparator.comparingInt(List.of("getWeblog", "getSlug", "getRawText")::indexOf))
                        .toList(), "a feed flag on ShortcodeContext would let the handler emit the link alone");
        WeblogPage page = new WeblogPage();
        page.setWeblog(fixture.weblog);
        String onPage = video.render(Map.of("id", "v-mp4", "poster", "p-1", "captions", "c-de"), null, page,
                ShortcodeReads.IGNORED);
        assertEquals(render(Map.of("id", "v-mp4", "poster", "p-1", "captions", "c-de")), onPage);
        assertFalse(onPage.contains("http"), onPage);
        assertFalse(onPage.contains("=\"//"), onPage);
    }

    /** With the real URL strategy: a custom domain makes every URL root-relative, and the sanitizer keeps them. */
    @Test
    void customDomainUrlsStayRootRelativeAndSurvive() {
        String context = WebloggerRuntimeConfig.getRelativeContextURL();
        when(fixture.weblogger.getUrlStrategy()).thenReturn(new MultiWeblogURLStrategy());
        try {
            fixture.weblog.setCustomDomain("example.org");
            for (String prefix : List.of("", "/pressroom")) {
                WebloggerRuntimeConfig.setRelativeContextURL(prefix);
                String html = render(Map.of("id", "v-mp4", "poster", "p-1", "captions", "c-de"));
                assertTrue(html.contains("<source src=\"" + prefix + "/mediaresource/v-mp4\""), html);
                assertTrue(html.contains("poster=\"" + prefix + "/mediaresource/p-1?w=960\""), html);
                assertTrue(html.contains("<track kind=\"captions\" src=\"" + prefix + "/mediaresource/c-de\""), html);
                BlockAssertions.assertSurvivesSanitizer(html);
            }
            fixture.weblog.setCustomDomain(null);
            WebloggerRuntimeConfig.setRelativeContextURL("");
            String html = render(Map.of("id", "v-mp4"));
            assertTrue(html.contains("<source src=\"/blog/mediaresource/v-mp4\""), html);
        } finally {
            WebloggerRuntimeConfig.setRelativeContextURL(context);
        }
    }

    @Test
    void theCardOffersAFormWithTheVideoFields() {
        ShortcodeCard card = video.getCard();
        assertEquals("video", card.name());
        assertEquals("shortcode.video.label", card.labelKey());
        assertEquals(List.of("id", "poster", "captions", "lang", "label", "url", "caption", "body"),
                card.schema().fields().stream().map(BlockSchema.Field::name).toList());
        assertEquals(Boolean.TRUE, card.schema().fields().get(1).imagesOnly());
        assertFalse(card.schema().fields().get(0).required(), "an embed has a url and no id");
        assertEquals(card.snippet(), new VideoShortcode().getCard().snippet());
    }

    private String track(Map<String, String> extra) {
        Map<String, String> attributes = new HashMap<>(extra);
        attributes.put("id", "v-mp4");
        attributes.put("captions", "c-de");
        String html = render(attributes);
        int start = html.indexOf("<track ");
        return start < 0 ? html : html.substring(start, html.indexOf('>', start) + 1);
    }

    /**
     * Characterisation test: written before the {@code id=} path existed and passing against that
     * code; the literals are the embed output captured from it ({@code sites-p4}). The embed form
     * renders byte for byte what it did, through the handler (both render forms) and the expander.
     */
    @Test
    void youtubeOutputIsByteIdentical() {
        VideoShortcode old = new VideoShortcode();
        Map<String, String> youtube = Map.of("url", "https://youtu.be/dQw4w9WgXcQ", "caption", "A & B");
        List<Weblog> reads = new ArrayList<>();

        assertEquals(YOUTUBE_HTML, old.render(youtube, null, fixture.context));
        assertEquals(YOUTUBE_HTML, old.render(youtube, null, fixture.context, reads::add));
        assertEquals(VIMEO_HTML, old.render(Map.of("url", "https://vimeo.com/123456789"), null, null,
                ShortcodeReads.IGNORED));
        assertEquals("Before " + YOUTUBE_HTML + " after",
                ShortcodeExpander.builtIn(fixture.weblogger, mock(MediaFileManager.class)).expand(fixture.context,
                        "Before [video url=\"https://youtu.be/dQw4w9WgXcQ\" caption=\"A & B\"] after"));
        assertEquals(List.of(), reads, "an embed reads no media");
        assertEquals(YOUTUBE_HTML, video.render(youtube, null, fixture.context, reads::add));
    }
}
