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
import java.util.Set;
import java.util.function.UnaryOperator;

import com.wikantik.pressroom.business.MarkdownRenderer;
import com.wikantik.pressroom.util.HTMLSanitizer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The block shortcodes' markup helpers. The pipeline is expand, then
 * Markdown, then the sanitizer: a block renders its own body and returns one
 * HTML block that the outer Markdown pass leaves alone.
 */
class BlockMarkupTest {

    /** A registered test block: its render function, applied to the body. */
    private record TestBlock(String name, UnaryOperator<String> renderer) implements ShortcodeHandler {
        @Override
        public String getName() {
            return name;
        }

        @Override
        public ShortcodeCard getCard() {
            return ShortcodeCard.snippet(name, "shortcode.test.label", "[" + name + "]");
        }

        @Override
        public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                             ShortcodeReads reads) {
            return renderer.apply(body);
        }
    }

    private static String pipeline(ShortcodeHandler handler, String text) {
        String expanded = new ShortcodeExpander(List.of(handler)).expand(null, text);
        return HTMLSanitizer.sanitize(MarkdownRenderer.render(expanded));
    }

    @Test
    void escEncodesQuotesAndAnglesAndNullIsEmpty() {
        assertEquals("a&quot;b&#39;&lt;c&gt;", BlockMarkup.esc("a\"b'<c>"));
        assertEquals("", BlockMarkup.esc(null));
    }

    @Test
    void bodyRendersExactlyLikeTheSameTextOutsideTheBlock() {
        List<String> bodies = List.of(
                "[a link](https://example.com), *emphasis*",
                "- one\n- two",
                "1. a\n2. b",
                "| a | b |\n|---|---|\n| 1 | 2 |",
                "> [!NOTE]\n> Mind the gap.");
        for (String body : bodies) {
            assertEquals(MarkdownRenderer.render(body).trim(), BlockMarkup.body(body), body);
        }
    }

    @Test
    void bodyDropsLeadingBlankLinesAndTrailingWhitespaceButKeepsTheFirstLinesIndent() {
        assertEquals(MarkdownRenderer.render("# Title\n\ntext").trim(), BlockMarkup.body("\n  \n# Title\n\ntext  \n\n"));
        assertEquals("<pre><code>code\n</code></pre>", BlockMarkup.body("\r\n\t \r    code\n"));
    }

    @Test
    void aBlankBodyIsEmpty() {
        assertEquals("", BlockMarkup.body(null));
        assertEquals("", BlockMarkup.body(" \n\t\n"));
    }

    @Test
    void tagWrapsInnerHtmlInAnElementWithAnEscapedClass() {
        assertEquals("<div class=\"pb-x\"><p>a</p></div>", BlockMarkup.tag("div", "pb-x", "<p>a</p>"));
        assertEquals("<p>x</p>", BlockMarkup.tag("p", null, "x"));
        assertEquals("<h3>x</h3>", BlockMarkup.tag("h3", " ", "x"));
        assertEquals("<span class=\"pb-a pb-b\"></span>", BlockMarkup.tag("span", " pb-a\tpb-b ", null));
    }

    /** A class token is lower-case letters, digits and hyphens; anything else is dropped, never escaped through. */
    @Test
    void classTokensOutsideLettersDigitsAndHyphensAreDropped() {
        assertEquals("<span class=\"pb-x\"></span>", BlockMarkup.tag("span", "pb-x Pb-Y a\"b <c> pb_z", ""));
        assertEquals("<span></span>", BlockMarkup.tag("span", "a\"b", null));
        assertEquals("<a class=\"pb-a\" href=\"https://example.com\">x</a>",
                BlockMarkup.link("pb-a \" onclick=\"x", "https://example.com", "x"));
    }

    /** Every author-derived class suffix goes through choice: only a listed token comes back. */
    @Test
    void choiceReturnsOnlyAListedToken() {
        Set<String> sides = Set.of("right", "left", "behind");
        assertEquals("left", BlockMarkup.choice(" Left ", sides, "right"));
        assertEquals("right", BlockMarkup.choice("left pb-hero", sides, "right"));
        assertEquals("right", BlockMarkup.choice("unknown", sides, "right"));
        assertEquals("right", BlockMarkup.choice(null, sides, "right"));
        assertEquals("3", BlockMarkup.choice("3\"", Set.of("2", "3", "4"), "3"));
        assertNull(BlockMarkup.choice("loud", Set.of("soft", "strong", "accent"), null));
    }

    /** {@code tag} writes no attribute but the class, so a link or an image never goes through it. */
    @Test
    void tagRefusesAnElementOutsideTheBlockAllowList() {
        for (String name : List.of("script", "a", "img", "section", "DIV", "div onclick=x")) {
            assertThrows(IllegalArgumentException.class, () -> BlockMarkup.tag(name, null, "x"), name);
        }
    }

    @Test
    void linkEscapesItsHrefAndClass() {
        assertEquals("<a class=\"pb-button\" href=\"https://x.example/?q=&quot;b&quot;\">Go</a>",
                BlockMarkup.link("pb-button", "https://x.example/?q=\"b\"", "Go"));
        assertEquals("<a href=\"mailto:a@example.com\">Mail</a>", BlockMarkup.link(null, "mailto:a@example.com", "Mail"));
        assertEquals("<a href=\"\"></a>", BlockMarkup.link("", null, null));
    }

    @Test
    void finishMakesTheResultItsOwnHtmlBlock() {
        String html = pipeline(new TestBlock("x", body -> BlockMarkup.finish("<div class=\"pb-t\"><p>a</p></div>")),
                "intro\n[x]\nafter");

        assertTrue(html.contains("<div class=\"pb-t\"><p>a</p></div>"), html);
        assertTrue(html.contains("<p>after</p>"), html);
        assertTrue(html.contains("<p>intro</p>"), html);
    }

    @Test
    void finishReplacesEveryBlankLineWithAnEmptyCommentWhateverTheLineEndings() {
        assertEquals("\n\n<div>\n<pre>a\n<!---->\n  <!---->\n<!---->\nb</pre>\n</div>\n\n",
                BlockMarkup.finish("\n<div>\r\n<pre>a\r\n\r\n  \r\rb</pre>\n</div>\n\n"));
        assertEquals("", BlockMarkup.finish(null));
        assertEquals("", BlockMarkup.finish(" \r\n "));
    }

    /** Review Focus 1: a Windows paste, and a fenced block with blank lines, inside a block body. */
    @Test
    void crlfBodyAndBlankLinesInsideACodeFenceStayInsideTheBlock() {
        TestBlock block = new TestBlock("t", body -> BlockMarkup.finish(BlockMarkup.tag("div", "pb-t", BlockMarkup.body(body))));
        String html = pipeline(block, "Intro\r\n\r\n[t]First paragraph.\r\n\r\n```\r\nline one\r\n\r\n\r\nline four\r\n```"
                + "\r\n\r\nAfter the blank line.\r\n[/t]\r\n\r\nOutside.");

        int open = html.indexOf("<div class=\"pb-t\">");
        int close = html.indexOf("</div>", open);
        assertTrue(open >= 0 && close > open, html);
        String inside = html.substring(open, close);
        assertTrue(inside.contains("<p>First paragraph.</p>"), html);
        assertTrue(inside.contains("<p>After the blank line.</p>"), html);
        assertTrue(inside.contains("<pre><code>line one\n\n\nline four\n</code></pre>"), html);
        assertTrue(html.indexOf("<p>Outside.</p>") > close, html);
        assertFalse(html.contains("<!--"), html);
        assertFalse(html.contains("\r"), html);
    }

    @Test
    void nestedBlocksPassThroughTheOuterMarkdownPassVerbatim() {
        String inner = BlockMarkup.finish(BlockMarkup.tag("div", "pb-inner",
                BlockMarkup.body("Inner *text*\n\n```\na\n\nb\n```")));
        String outer = BlockMarkup.body("Before\n" + inner + "\nAfter *too*");

        assertTrue(outer.contains(inner.strip()), outer);
        assertTrue(outer.startsWith("<p>Before</p>"), outer);
        assertTrue(outer.endsWith("<p>After <em>too</em></p>"), outer);
    }

    @Test
    void finishedMarkupSurvivesTheSanitizer() {
        BlockAssertions.assertSurvivesSanitizer(BlockMarkup.finish(BlockMarkup.tag("div", "pb-t",
                BlockMarkup.body("Hello *there*\n\n```\na\n\nb\n```") + BlockMarkup.link("pb-button", "https://example.com/", "Go"))));
    }

    @Test
    void inlineBodyUnwrapsOneParagraphAndKeepsTwo() {
        assertEquals("<strong>Yes</strong>, in June.", BlockMarkup.inlineBody("**Yes**, in June."));
        assertEquals("<p>One.</p>\n<p>Two.</p>", BlockMarkup.inlineBody("One.\n\nTwo."));
        assertEquals("", BlockMarkup.inlineBody(" "));
    }

    @Test
    void inlineBodyKeepsAParagraphFollowedByAList() {
        String html = BlockMarkup.inlineBody("Take:\n\n- a\n- b");
        assertTrue(html.startsWith("<p>Take:</p>"), html);
        assertTrue(html.contains("<li>a</li>"), html);
    }

    @Test
    void inlineKeepsOneParagraphInlineAndEverythingElseAsWritten() {
        assertEquals("1. How do I get there?", BlockMarkup.inline("1. How do I get there?"));
        assertEquals("# Tip", BlockMarkup.inline("# Tip"));
        assertEquals("Is it <em>ok</em>?", BlockMarkup.inline("Is it *ok*?"));
        assertEquals("a &lt; b", BlockMarkup.inline("a < b"));
        assertEquals("", BlockMarkup.inline("  "));
    }
}
