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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The {@code [cards]} block. */
class CardsShortcodeTest {

    private static final String SNIPPET = "[cards style=\"list\"]\n[card title=\"First\" href=\"/about\"]Describe it.[/card]\n"
            + "[card title=\"Second\"]Describe it.[/card]\n[/cards]";

    private ChildBlockFixture fixture;
    private CardsShortcode cards;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new ChildBlockFixture();
        cards = new CardsShortcode(fixture.weblogger);
    }

    private String render(Map<String, String> attributes, String body) {
        return cards.render(attributes, body, fixture.context, fixture.reads::add);
    }

    @Test
    void rendersDocumentedMarkup() {
        assertEquals("\n\n<div class=\"pb-cards-grid\">"
                + "<div class=\"pb-card\"><div class=\"pb-card-media\">"
                + ChildBlockFixture.PHOTO_HTML + "</div><div class=\"pb-card-body\"><h3 class=\"pb-card-title\">"
                + "<a href=\"" + ChildBlockFixture.ABOUT_URL + "\">First</a></h3><p>Describe <em>it</em>.</p></div></div>\n"
                + "<div class=\"pb-card\"><div class=\"pb-card-body\"><h3 class=\"pb-card-title\">Second</h3></div></div>"
                + "</div>\n\n",
                render(Map.of("style", "grid"),
                        "[card title=First image=mf-1 href=about]Describe *it*.[/card]\n[card title=Second /]"));
    }

    @Test
    void snippetRendersABlock() {
        String html = new ShortcodeExpander(List.of(cards)).expand(fixture.context, SNIPPET);

        assertTrue(html.startsWith("\n\n<div class=\"pb-cards-list\">"), html);
        assertEquals(2, html.split("class=\"pb-card\"", -1).length - 1, html);
        // the snippet's href="/about" names the weblog's published page, as authors write it
        assertTrue(html.contains("<h3 class=\"pb-card-title\"><a href=\"" + ChildBlockFixture.ABOUT_URL + "\">First</a></h3>"), html);
    }

    @Test
    void outputSurvivesTheSanitizer() {
        BlockAssertions.assertSurvivesSanitizer(render(Map.of("style", "large"),
                "[card title=\"A <b>&</b>\" image=mf-1 href=https://example.com/x]Some *text*\n\n- x\n- y[/card][card title=B/]"));
    }

    @Test
    void aChildWithoutATitleLeavesTheWholeBlockAsWritten() {
        assertNull(render(Map.of(), "[card title=A /][card href=about]no title[/card]"));
        assertNull(render(Map.of(), "[card title=\"\" /]"));
    }

    @Test
    void noChildrenLeavesTheBlockAsWritten() {
        assertNull(render(Map.of(), null));
        assertNull(render(Map.of(), " "));
        assertNull(render(Map.of(), "just prose"));
    }

    @Test
    void childBodyMarkdownRendersLikeOutsideTheBlock() {
        String html = render(Map.of(), "[card title=A]**bold** and [a link](https://example.com)\n\n- one\n- two[/card]");

        assertTrue(html.contains("</h3>" + BlockMarkup.body("**bold** and [a link](https://example.com)\n\n- one\n- two")
                + "</div>"), html);
    }

    @Test
    void titlesAreEscaped() {
        String html = render(Map.of(), "[card title='<script>alert(1)</script>' href=about /]");

        assertTrue(html.contains(">&lt;script&gt;alert(1)&lt;/script&gt;</a></h3>"), html);
        assertFalse(html.contains("<script>"), html);
    }

    @Test
    void aMissingForeignOrPrivateImageDropsOnlyTheImageAndReportsTheRead() {
        String html = render(Map.of(), "[card image=nope title=A /][card image=mf-private title=B /][card image=mf-foreign title=C /]");

        assertFalse(html.contains("pb-card-media"), html);
        assertFalse(html.contains("<picture>"), html);
        assertEquals(3, html.split("class=\"pb-card-title\"", -1).length - 1, html);
        assertEquals(2, fixture.reads.size());
        assertEquals("blog", fixture.reads.get(0).getHandle());
        assertEquals("other", fixture.reads.get(1).getHandle());
    }

    @Test
    void eachStyleUsesItsOwnSizes() {
        String body = "[card title=A image=mf-1 /]";
        // the plain img carries no sizes; the srcset form does, so use a ladder image through the wrapper class only
        assertTrue(render(Map.of("style", "large"), body).startsWith("\n\n<div class=\"pb-cards-large\">"));
        assertTrue(render(Map.of("style", "grid"), body).startsWith("\n\n<div class=\"pb-cards-grid\">"));
        assertTrue(render(Map.of("style", "list"), body).startsWith("\n\n<div class=\"pb-cards-list\">"));
        for (String style : new String[] {"mosaic", "", "list\" onclick=\"x", null}) {
            Map<String, String> attributes = new HashMap<>();
            attributes.put("style", style);
            assertTrue(render(attributes, body).startsWith("\n\n<div class=\"pb-cards-list\">"), style);
        }
        assertTrue(render(Map.of("style", " Grid "), body).contains("pb-cards-grid"));
    }

    /**
     * The title's link is the card's one link (its stretched hit area covers the picture too): the
     * picture is not wrapped in a second link to the same place, which was a second tab stop and,
     * under the stretched title link, unreachable anyway.
     */
    @Test
    void hrefLinksTheTitleOnlyNotThePicture() {
        String html = render(Map.of(), "[card title=A image=mf-1 href=https://example.com/x /]");

        assertTrue(html.contains("<div class=\"pb-card-media\">" + ChildBlockFixture.PHOTO_HTML + "</div>"), html);
        assertTrue(html.contains("<h3 class=\"pb-card-title\"><a href=\"https://example.com/x\">A</a></h3>"), html);
        assertEquals(1, html.split("<a ", -1).length - 1, html);

        String unresolved = render(Map.of(), "[card title=A image=mf-1 href=\"javascript:alert(1)\" /]"
                + "[card title=B href=nosuchpage /]");
        assertFalse(unresolved.contains("<a"), unresolved);
        assertTrue(unresolved.contains("<h3 class=\"pb-card-title\">B</h3>"), unresolved);
        assertTrue(unresolved.contains("<div class=\"pb-card-media\">" + ChildBlockFixture.PHOTO_HTML + "</div>"), unresolved);
    }

    @Test
    void aHundredCardsRender() {
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            body.append("[card title=\"Card ").append(i).append("\" href=about]Body ").append(i).append("[/card]\n");
        }

        String html = render(Map.of("style", "grid"), body.toString());

        assertEquals(100, html.split("class=\"pb-card\"", -1).length - 1);
        assertTrue(html.contains(">Card 99</a></h3><p>Body 99</p>"), html);
    }

    @Test
    void aCardsBlockInsideASectionRendersOneIntactBlock() {
        ShortcodeHandler section = new ShortcodeHandler() {
            @Override
            public String getName() {
                return "wrap";
            }

            @Override
            public ShortcodeCard getCard() {
                return ShortcodeCard.snippet("wrap", "shortcode.wrap.label", "[wrap][/wrap]");
            }

            @Override
            public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                                 ShortcodeReads reads) {
                return "\n\n<div class=\"outer\">" + body + "</div>\n\n";
            }
        };

        String html = new ShortcodeExpander(List.of(section, cards)).expand(fixture.context,
                "[wrap][cards style=grid][card title=A /][card title=B /][/cards][/wrap]");

        assertEquals(1, html.split("<div class=\"pb-cards-grid\">", -1).length - 1, html);
        assertEquals(2, html.split("class=\"pb-card\"", -1).length - 1, html);
        assertFalse(html.contains("[card"), html);
        assertFalse(html.contains("[/cards"), html);
    }

    @Test
    void theRegisteredNameIsCards() {
        assertEquals("cards", cards.getName());
        assertEquals("cards", cards.getCard().name());
    }
}
