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

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The {@code [features]} block. */
class FeaturesShortcodeTest {

    private static final String SNIPPET = "[features columns=\"3\"]\n[feature icon=\"star\" title=\"First\"]Describe it.[/feature]\n"
            + "[feature icon=\"heart\" title=\"Second\"]Describe it.[/feature]\n[/features]";

    private ChildBlockFixture fixture;
    private FeaturesShortcode features;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new ChildBlockFixture();
        features = new FeaturesShortcode(fixture.weblogger);
    }

    private String render(Map<String, String> attributes, String body) {
        return features.render(attributes, body, fixture.context, fixture.reads::add);
    }

    @Test
    void rendersDocumentedMarkup() {
        assertEquals("\n\n<div class=\"pb-features pb-cols-2\">"
                + "<div class=\"pb-feature\"><span class=\"pb-icon pb-icon-star\"></span><h3 class=\"pb-feature-title\">First</h3>"
                + "<div class=\"pb-feature-body\"><p>Describe <em>it</em>.</p></div></div>\n"
                + "<div class=\"pb-feature\"><div class=\"pb-feature-media\">" + ChildBlockFixture.PHOTO_HTML + "</div>"
                + "<h3 class=\"pb-feature-title\">Second</h3></div></div>\n\n",
                render(Map.of("columns", "2"),
                        "[feature icon=star title=First]Describe *it*.[/feature]\n[feature image=mf-1 title=Second /]"));
    }

    @Test
    void snippetRendersABlock() {
        String html = new ShortcodeExpander(List.of(features)).expand(fixture.context, SNIPPET);

        assertTrue(html.startsWith("\n\n<div class=\"pb-features pb-cols-3\">"), html);
        assertEquals(2, html.split("class=\"pb-feature\"", -1).length - 1, html);
    }

    @Test
    void outputSurvivesTheSanitizer() {
        BlockAssertions.assertSurvivesSanitizer(render(Map.of(),
                "[feature icon=star title=\"A <b>&</b>\"]Some *text*\n\n- x\n- y[/feature][feature image=mf-1 title=B/]"));
    }

    @Test
    void aChildWithoutATitleLeavesTheWholeBlockAsWritten() {
        assertNull(render(Map.of(), "[feature title=A /][feature icon=star]no title[/feature]"));
        assertNull(render(Map.of(), "[feature title=\" \" /]"));
    }

    @Test
    void noChildrenLeavesTheBlockAsWritten() {
        assertNull(render(Map.of(), null));
        assertNull(render(Map.of(), " "));
        assertNull(render(Map.of(), "just prose"));
    }

    @Test
    void childBodyMarkdownRendersLikeOutsideTheBlock() {
        String html = render(Map.of(), "[feature title=A]**bold** and [a link](https://example.com)\n\n- one\n- two[/feature]");

        assertTrue(html.contains("<div class=\"pb-feature-body\">" + BlockMarkup.body(
                "**bold** and [a link](https://example.com)\n\n- one\n- two") + "</div>"), html);
    }

    @Test
    void titlesAreEscaped() {
        String html = render(Map.of(), "[feature title='<script>alert(1)</script>' /]");

        assertTrue(html.contains("<h3 class=\"pb-feature-title\">&lt;script&gt;alert(1)&lt;/script&gt;</h3>"), html);
        assertFalse(html.contains("<script>"), html);
    }

    @Test
    void aMissingForeignOrPrivateImageDropsOnlyTheImageAndReportsTheRead() {
        String html = render(Map.of(), "[feature image=nope icon=star title=A /][feature image=mf-private title=B /]"
                + "[feature image=mf-foreign title=C /]");

        assertFalse(html.contains("pb-feature-media"), html);
        assertFalse(html.contains("<picture>"), html);
        assertEquals(3, html.split("class=\"pb-feature-title\"", -1).length - 1, html);
        // the unknown id reports nothing; the private one its own weblog; the foreign one the other weblog
        assertEquals(2, fixture.reads.size());
        assertEquals("blog", fixture.reads.get(0).getHandle());
        assertEquals("other", fixture.reads.get(1).getHandle());
        assertTrue(html.contains("<span class=\"pb-icon pb-icon-star\"></span><h3"), "the icon stays: " + html);
    }

    @Test
    void columnsClampToTheListedValues() {
        for (String columns : new String[] {"1", "5", "x", "", "3\" onclick=\"x", null}) {
            Map<String, String> attributes = new java.util.HashMap<>();
            attributes.put("columns", columns);
            assertTrue(render(attributes, "[feature title=A/]").contains("<div class=\"pb-features pb-cols-3\">"), columns);
        }
        assertTrue(render(Map.of("columns", " 4 "), "[feature title=A/]").contains("pb-cols-4"));
        assertTrue(render(Map.of("columns", "2"), "[feature title=A/]").contains("pb-cols-2"));
    }

    @Test
    void anUnknownIconRendersNoIconAndAnImageWinsOverAnIcon() {
        String unknown = render(Map.of(), "[feature icon=\"nope\" title=A/][feature icon=\"<b>\" title=B/]");
        assertFalse(unknown.contains("pb-icon"), unknown);

        String both = render(Map.of(), "[feature icon=star image=mf-1 title=A/]");
        assertTrue(both.contains("pb-feature-media"), both);
        assertFalse(both.contains("pb-icon"), both);
    }

    @Test
    void theRegisteredNameIsFeatures() {
        assertEquals("features", features.getName());
        assertEquals("features", features.getCard().name());
    }

    @Test
    void aContextWithoutAWeblogStillRendersWithoutImages() {
        String html = features.render(Map.of(), "[feature image=mf-1 title=A/]", null, fixture.reads::add);

        assertTrue(html.contains("<h3 class=\"pb-feature-title\">A</h3>"), html);
        assertFalse(html.contains("<picture>"), html);
    }
}
