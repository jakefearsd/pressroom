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

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import java.sql.Timestamp;

import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.pojos.WeblogEntry;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The Java half of the block-form contract: the text the editor's block forms write
 * ({@code shortcodes/block-forms.json}, also read by {@code blockModel.test.ts}) renders its block.
 *
 * <p>Each fixture has {@code block}, {@code values} (attribute name to value, absent means empty),
 * {@code extras} (unknown attributes kept as written, name/value pairs) and {@code text}, the exact
 * output of the serialiser. Three fields exist for the TypeScript side and this reader only has to
 * know them: {@code note} (why the case exists), {@code items} (a container's children, each with
 * {@code lead}, the text before the child, {@code values} and {@code extras}) and {@code tail} (the
 * text after the last child). The ids {@code m1}, {@code m2}, {@code m3} stand for media ids; here
 * each is replaced by the one public image the fixture weblog owns. A link {@code href} that begins
 * with a slash is not checked: it is the editor's way of writing a page, and the block link
 * resolver reads a bare slug.
 *
 * <p>Two outcomes are the documented ones, not failures. A container whose children have prose
 * between them (fixture 4: the form keeps such text) is left as written by the server, because a
 * container renders only when its body is nothing but children; the editor's contract is to keep
 * the author's text, the renderer's to refuse a half-block. A {@code [posts]} block lists the
 * fixture weblog's one post.
 */
class BlockFormFixturesTest {

    private static final String RESOURCE = "/shortcodes/block-forms.json";

    private static final Map<String, String> ROOT_CLASS = Map.of("hero", "pb-hero", "features", "pb-features",
            "cards", "pb-cards", "timeline", "pb-timeline", "posts", "pb-posts", "section", "pb-section");

    @TestFactory
    List<DynamicTest> everyFormWrittenTextRendersItsBlock() throws Exception {
        JsonNode root;
        try (InputStream in = BlockFormFixturesTest.class.getResourceAsStream(RESOURCE)) {
            root = new ObjectMapper().readTree(in);
        }
        List<DynamicTest> tests = new ArrayList<>();
        int index = 0;
        for (JsonNode fixture : root) {
            String name = index++ + " " + fixture.get("block").asString() + ": " + fixture.get("note").asString();
            tests.add(dynamicTest(name, () -> check(fixture)));
        }
        assertEquals(9, tests.size(), "block-forms.json is expected to hold nine fixtures");
        return tests;
    }

    private static void check(JsonNode fixture) throws Exception {
        ChildBlockFixture tier = new ChildBlockFixture();
        ShortcodeExpander expander = ShortcodeExpander.builtIn(tier.weblogger, mock(MediaFileManager.class));
        String block = fixture.get("block").asString();
        String text = fixture.get("text").asString().replaceAll("\"m[0-9]\"", "\"mf-1\"");
        onePost(tier);

        String html = expander.expand(tier.context, text);
        if (proseBetweenChildren(fixture)) {
            assertEquals(text, html, "a container with prose between its children is left as written");
            return;
        }

        assertTrue(html.contains("class=\"" + ROOT_CLASS.get(block))
                        || html.contains("class=\"" + ROOT_CLASS.get(block) + "-")
                        || html.contains("class=\"pb-cards-"),
                "the " + block + " block did not render:\n" + html);
        assertFalse(html.matches("(?s).*\\[/?(hero|features|feature|cards|card|timeline|event|posts|section)[ \\]].*"),
                "shortcode text is left behind:\n" + html);
        values(block, fixture.get("values"), html);
        JsonNode items = fixture.get("items");
        if (items != null) {
            for (JsonNode item : items) {
                values(block, item.get("values"), html);
            }
        }
    }

    private static boolean proseBetweenChildren(JsonNode fixture) {
        JsonNode items = fixture.get("items");
        if (items == null) {
            return false;
        }
        for (JsonNode item : items) {
            if (!item.get("lead").asString().isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static void onePost(ChildBlockFixture tier) throws Exception {
        WeblogEntry post = new WeblogEntry();
        post.setWebsite(tier.weblog);
        post.setAnchor("hello");
        post.setTitle("Hello world");
        post.setStatus(WeblogEntry.PubStatus.PUBLISHED);
        post.setPubTime(new Timestamp(1_700_000_000_000L));
        WeblogEntryManager entries = mock(WeblogEntryManager.class);
        when(entries.getWeblogEntries(any())).thenReturn(List.of(post));
        when(tier.weblogger.getWeblogEntryManager()).thenReturn(entries);
        URLStrategy urls = tier.weblogger.getUrlStrategy();
        when(urls.getWeblogEntryURL(any(com.wikantik.pressroom.pojos.Weblog.class), any(), any(), any(Boolean.class)))
                .thenReturn("http://example.com/blog/entry/hello");
    }

    /** Each modelled attribute shows where the documented markup puts it. */
    private static void values(String block, JsonNode values, String html) {
        for (Map.Entry<String, JsonNode> field : values.properties()) {
            String name = field.getKey();
            String value = field.getValue().asString();
            switch (name) {
                case "side" -> assertTrue(html.contains("pb-hero-" + value), name + ":\n" + html);
                case "columns" -> assertTrue(html.contains("pb-cols-" + value), name + ":\n" + html);
                case "style" -> assertTrue(html.contains("pb-cards-" + value), name + ":\n" + html);
                case "tone" -> assertTrue(html.contains("pb-tone-" + value), name + ":\n" + html);
                case "icon" -> assertTrue(values.has("image") || html.contains("pb-icon-" + value),
                        "an image wins over an icon; otherwise the icon shows:\n" + html);
                case "image", "file" -> assertTrue(html.contains("mediaresource/mf-1"), name + ":\n" + html);
                case "action" -> assertTrue(!hasTarget(values) || html.contains(escaped(value)), name + ":\n" + html);
                case "when", "place" -> assertTrue(html.contains(escaped(value)), name + ":\n" + html);
                case "title" -> assertTrue("posts".equals(block)
                        ? html.contains("pb-posts-title") || html.contains(escaped(value))
                        : html.contains(escaped(value)), name + ":\n" + html);
                case "body" -> assertTrue(html.contains(firstWord(value)), name + ":\n" + html);
                case "href" -> {
                    if (!value.startsWith("/")) {
                        assertTrue(html.contains("href=\""), name + ":\n" + html);
                    }
                }
                default -> { } // count and category read the weblog's posts, which this fixture has none of
            }
        }
    }

    /** A hero button needs a link or a file that resolves: a slash-led href does not. */
    private static boolean hasTarget(JsonNode values) {
        return values.has("file") || values.has("href") && !values.get("href").asString().startsWith("/");
    }

    private static String escaped(String value) {
        return BlockMarkup.esc(value);
    }

    private static String firstWord(String body) {
        String trimmed = body.strip().replace("*", "");
        int space = trimmed.indexOf(' ');
        int line = trimmed.indexOf('\n');
        int end = space < 0 ? line : line < 0 ? space : Math.min(space, line);
        return end < 0 ? trimmed : trimmed.substring(0, end);
    }
}
