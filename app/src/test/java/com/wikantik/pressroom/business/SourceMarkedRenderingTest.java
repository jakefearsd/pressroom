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
package com.wikantik.pressroom.business;

import java.io.InputStream;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.wikantik.pressroom.business.plugins.PluginManager;
import com.wikantik.pressroom.business.shortcodes.ShortcodeCard;
import com.wikantik.pressroom.business.shortcodes.ShortcodeContext;
import com.wikantik.pressroom.business.shortcodes.ShortcodeReads;
import com.wikantik.pressroom.business.shortcodes.ShortcodeExpander;
import com.wikantik.pressroom.business.shortcodes.ShortcodeHandler;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.util.HTMLSanitizer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The preview's marked rendering ({@link EntryRenderer#renderMarked}): each
 * top-level block carries {@code pr-src-<offset>}, the offset of its source in
 * the text as submitted, and taking the marks out again gives exactly what the
 * unmarked pipeline renders, with the sanitizer off and on. The expander and
 * the sanitizer are the real ones, over a mocked tier as {@link EntryRendererTest}
 * builds it.
 */
class SourceMarkedRenderingTest {

    private static final Pattern MARK = Pattern.compile("pr-src-(\\d+)");

    /** A player's own file for each media field of a {@code [video]} or {@code [audio]} fixture. */
    private static final Map<String, String> PLAYER_FILES = Map.of("video.id", "v-1", "video.captions", "c-1",
            "audio.id", "a-1");

    private static final List<String> PROSE = List.of(
            "# Heading\n\nA paragraph with **bold** and a [link](https://example.com).\n",
            "- one\n- two\n\n  loose\n",
            "1. first\n2. second\n",
            "> quoted\n> lines\n\n> [!NOTE]\n> An alert.\n",
            "| a | b |\n| - | - |\n| 1 | 2 |\n",
            "```java\nint x = 1;\n```\n\n    indented code\n",
            "<div class=\"raw\">\n<p>Raw HTML</p>\n</div>\n\nAfter the HTML.\n",
            "![A hawk](/blog/mediaresource/mf-1)\n\n[image id=\"mf-1\" caption=\"Hawk\"]\n",
            "Text\n\n---\n\nMore *text* with an inline [image id=\"mf-1\"] in it.\n",
            "# One\r\n\r\nCRLF [cta href=\"https://example.com\" label=\"Go\"] text\r\n\r\n- a\r\n- b\r\n",
            "[[timeline]] is how a timeline starts; [[/timeline]] ends it.\n\nAfter.\n",
            "```\n[timeline]\n[event title=\"a\"]x[/event]\n[/timeline]\n```\n\nUse `[image id=\"mf-1\"]` inline.\n",
            "[section]\n## Inside\n\n[timeline]\n[event title=\"a\"]x[/event]\n[/timeline]\n[/section]\n",
            "<!-- [image id=\"mf-1\"] -->\n\nA comment held a tag.\n",
            "[faq]\n[q]Why?[/q]\n[a]Because.[/a]\n[/faq]\n\n[unknown x=1] stays.\n",
            "",
            "   \n");

    private Weblog weblog;
    private WeblogEntry entry;
    private Weblogger weblogger;
    private PluginManager pluginManager;
    private EntryRenderer renderer;
    private Boolean savedXssEnabled;

    @BeforeEach
    void setUp() throws Exception {
        savedXssEnabled = HTMLSanitizer.xssEnabled;
        weblog = new Weblog();
        weblog.setHandle("blog");
        weblog.setLocale("en_US");
        entry = new WeblogEntry();
        entry.setWebsite(weblog);
        entry.setAnchor("marked");

        MediaFileManager media = mock(MediaFileManager.class);
        addFile(media, "mf-1", "hawk.jpg", "image/jpeg");
        addFile(media, "v-1", "clip.mp4", "video/mp4");
        addFile(media, "c-1", "de.vtt", "text/vtt");
        addFile(media, "a-1", "song.mp3", "audio/mpeg");
        URLStrategy urls = mock(URLStrategy.class);
        when(urls.getMediaFileURL(eq(weblog), anyString(), anyBoolean()))
                .thenAnswer(call -> "/blog/mediaresource/" + call.getArgument(1));
        WeblogPage about = new WeblogPage();
        about.setWeblog(weblog);
        about.setSlug("about");
        about.setStatus(WeblogPage.PubStatus.PUBLISHED);
        WeblogPageManager pages = mock(WeblogPageManager.class);
        when(pages.getPageBySlug(weblog, "about")).thenReturn(about);
        when(urls.getWeblogStaticPageURL(weblog, about, true)).thenReturn("/blog/page/about");
        WeblogEntry post = new WeblogEntry();
        post.setWebsite(weblog);
        post.setAnchor("hello");
        post.setTitle("Hello world");
        post.setStatus(PubStatus.PUBLISHED);
        post.setPubTime(new Timestamp(1_700_000_000_000L));
        WeblogEntryManager entries = mock(WeblogEntryManager.class);
        when(entries.getWeblogEntries(any())).thenReturn(List.of(post));
        when(urls.getWeblogEntryURL(any(Weblog.class), any(), any(), any(Boolean.class))).thenReturn("/blog/entry/hello");

        weblogger = mock(Weblogger.class);
        when(weblogger.getMediaFileManager()).thenReturn(media);
        when(weblogger.getUrlStrategy()).thenReturn(urls);
        when(weblogger.getWeblogPageManager()).thenReturn(pages);
        when(weblogger.getWeblogEntryManager()).thenReturn(entries);
        pluginManager = mock(PluginManager.class);
        renderer = new EntryRenderer(ShortcodeExpander.builtIn(weblogger, media), pluginManager);
    }

    @AfterEach
    void tearDown() {
        HTMLSanitizer.xssEnabled = savedXssEnabled;
    }

    private void addFile(MediaFileManager media, String id, String name, String contentType) throws Exception {
        MediaFile file = new MediaFile();
        file.setId(id);
        file.setWeblog(weblog);
        file.setName(name);
        file.setContentType(contentType);
        when(media.getMediaFile(id)).thenReturn(file);
    }

    /** Every mark's offset, in document order. */
    private static List<Integer> marks(String html) {
        List<Integer> offsets = new ArrayList<>();
        Matcher matcher = MARK.matcher(html);
        while (matcher.find()) {
            offsets.add(Integer.valueOf(matcher.group(1)));
        }
        return offsets;
    }

    private static List<JsonNode> fixtures(String resource) throws Exception {
        try (InputStream in = SourceMarkedRenderingTest.class.getResourceAsStream(resource)) {
            JsonNode root = new ObjectMapper().readTree(in);
            List<JsonNode> list = new ArrayList<>();
            (root.has("cases") ? root.get("cases") : root).forEach(list::add);
            return list;
        }
    }

    /** A block-form fixture's text, its media ids made the tier's files as {@code BlockFormFixturesTest} does. */
    private static String blockFormText(JsonNode fixture) {
        String block = fixture.get("block").asString();
        String text = fixture.get("text").asString();
        for (Map.Entry<String, String> player : PLAYER_FILES.entrySet()) {
            String[] field = player.getKey().split("\\.");
            if (field[0].equals(block)) {
                text = text.replaceAll(field[1] + "=\"m[0-9]\"", field[1] + "=\"" + player.getValue() + "\"");
            }
        }
        return text.replaceAll("\"m[0-9]\"", "\"mf-1\"");
    }

    /**
     * A renderer whose only shortcodes are a parser fixture's names: each
     * renders its body in an element, one with a class of its own and one
     * without, so marks are both joined and added.
     */
    private static EntryRenderer echoing(JsonNode fixture, PluginManager plugins) {
        List<ShortcodeHandler> handlers = new ArrayList<>();
        for (JsonNode name : fixture.get("names")) {
            handlers.add(new Echo(name.asString()));
        }
        return new EntryRenderer(new ShortcodeExpander(handlers), plugins);
    }

    private record Echo(String name) implements ShortcodeHandler {
        @Override
        public String getName() {
            return name;
        }

        @Override
        public ShortcodeCard getCard() {
            return new ShortcodeCard(name, name, "[" + name + "]", false);
        }

        @Override
        public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                             ShortcodeReads reads) {
            String inner = body == null ? "" : body;
            return attributes.isEmpty() ? "<span class=\"t-" + name + "\">" + inner + "</span>"
                    : "<b>" + inner + "</b>";
        }
    }

    private static void assertStripsToUnmarked(EntryRenderer with, ShortcodeContext context, String name,
                                               String text) {
        for (Boolean sanitized : List.of(Boolean.FALSE, Boolean.TRUE)) {
            HTMLSanitizer.xssEnabled = sanitized;
            String marked = with.renderMarked(context, text);
            assertEquals(with.render(context, text), SourceMarks.strip(marked),
                    name + " (sanitizer " + sanitized + "):\n" + text + "\nmarked:\n" + marked);
        }
    }

    // ------------------------------------------------------------------ criterion 6

    @Test
    void strippedMarkedHtmlEqualsUnmarkedHtml() throws Exception {
        int index = 0;
        for (JsonNode fixture : fixtures("/shortcodes/block-forms.json")) {
            assertStripsToUnmarked(renderer, entry, "block form " + index++, blockFormText(fixture));
        }
        for (JsonNode fixture : fixtures("/shortcodes/parser-fixtures.json")) {
            assertStripsToUnmarked(echoing(fixture, pluginManager), entry, fixture.get("name").asString(),
                    fixture.get("text").asString());
        }
        for (String text : PROSE) {
            assertStripsToUnmarked(renderer, entry, "prose", text);
        }
    }

    @Test
    void theFixturesAreMarkedAtAll() throws Exception {
        for (JsonNode fixture : fixtures("/shortcodes/block-forms.json")) {
            String text = blockFormText(fixture);
            assertTrue(marks(renderer.renderMarked(entry, text)).contains(0),
                    "a block form's block starts its text:\n" + text);
        }
    }

    // ------------------------------------------------------------------ offsets

    @Test
    void eachTopLevelBlockCarriesItsOffset() {
        String text = "# One\n\n[timeline]\n[event title=\"a\"]x[/event]\n[/timeline]\n\nTwo\n";

        String html = renderer.renderMarked(entry, text);

        assertTrue(html.contains("<h1 id=\"one\" class=\"pr-src-0\">One</h1>"), html);
        assertTrue(html.contains("class=\"pr-src-7 pb-timeline\""), html);
        assertTrue(html.contains("<p class=\"pr-src-" + text.indexOf("Two") + "\">Two</p>"), html);
        assertEquals(List.of(0, 7, text.indexOf("Two")), marks(html));
    }

    @Test
    void crlfOffsetsCountBothCharacters() {
        String text = "# One\r\n\r\n[timeline]\r\n[event title=\"a\"]x[/event]\r\n[/timeline]\r\n\r\nTwo\r\n\r\n- a\r\n";

        String html = renderer.renderMarked(entry, text);

        assertEquals(List.of(0, text.indexOf("[timeline]"), text.indexOf("Two"), text.indexOf("- a")), marks(html),
                html);
    }

    @Test
    void anOffsetCountsUtf16CodeUnits() {
        String text = "Café 📷\n\nNext\n";

        assertEquals(List.of(0, text.indexOf("Next")), marks(renderer.renderMarked(entry, text)));
    }

    @Test
    void aTagInsideACodeFenceGetsNoMark() {
        String text = "Intro\n\n```\n[timeline]\n[event title=\"a\"]x[/event]\n[/timeline]\n```\n\n"
                + "Use `[image id=\"mf-1\"]` inline.\n";

        String html = renderer.renderMarked(entry, text);

        assertEquals(List.of(0, text.indexOf("```"), text.indexOf("Use")), marks(html), html);
        assertTrue(html.contains("pb-timeline"), "the fenced tag still expands, as it does today:\n" + html);
    }

    @Test
    void anEscapedTagGetsNoMark() {
        String text = "[[timeline]] starts one and [[/timeline]] ends it.\n\n[timeline]\n[event title=\"a\"]x[/event]\n"
                + "[/timeline]\n\nAfter.\n";

        String html = renderer.renderMarked(entry, text);

        assertTrue(html.contains("<p class=\"pr-src-0\">[timeline] starts one and [/timeline] ends it.</p>"), html);
        assertEquals(List.of(0, text.indexOf("[timeline]\n"), text.indexOf("After")), marks(html), html);
    }

    @Test
    void aTagInsideAParagraphIsMarkedBesideTheParagraph() {
        String text = "See [cta href=\"https://example.com\" label=\"Go\"] now.\n";

        assertEquals(List.of(0, text.indexOf("[cta")), marks(renderer.renderMarked(entry, text)));
    }

    @Test
    void aNestedBlockInsideASectionIsMarkedToo() {
        String text = "Lead\n\n[section]\n## Inside\n\n[timeline]\n[event title=\"a\"]x[/event]\n[/timeline]\n[/section]\n";

        String html = renderer.renderMarked(entry, text);

        assertTrue(html.contains("class=\"pr-src-" + text.indexOf("[section]") + " pb-section"), html);
        assertTrue(html.contains("class=\"pr-src-" + text.indexOf("[timeline]") + " pb-timeline\""), html);
        assertEquals(List.of(0, text.indexOf("[section]"), text.indexOf("[timeline]")), marks(html), html);
    }

    // ------------------------------------------------------------------ the cache

    @Test
    void theMarkedPathLeavesTheEntryCacheUntouched() {
        EntryHtmlCache cache = mock(EntryHtmlCache.class);
        URLStrategy urls = weblogger.getUrlStrategy();
        EntryRenderer cached = new EntryRenderer(ShortcodeExpander.builtIn(weblogger, weblogger.getMediaFileManager()),
                pluginManager, urls, cache);
        weblog.setLastModified(new Date(1_000_000L));
        entry.setId("e-1");
        entry.setStatus(PubStatus.PUBLISHED);
        entry.setUpdateTime(new Timestamp(500_000L));
        entry.setText("# Published\n\n[timeline]\n[event title=\"a\"]x[/event]\n[/timeline]\n");
        WeblogPage page = new WeblogPage();
        page.setWeblog(weblog);
        page.setContent("A page\n");

        assertEquals(List.of(0, 13), marks(cached.renderMarked(entry, entry.getText())));
        assertEquals("<p class=\"pr-src-0\">A page</p>\n", cached.pageContentMarked(page));
        assertNull(cached.renderMarked(entry, null));
        verifyNoInteractions(cache);
    }
}
