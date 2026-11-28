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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The {@code [timeline]} block. */
class TimelineShortcodeTest {

    private static final String SNIPPET = "[timeline]\n[event when=\"2020 to 2024\" title=\"Role\" place=\"Company\"]What you did.[/event]\n[/timeline]";

    private final TimelineShortcode timeline = new TimelineShortcode();

    private String render(String body) {
        return timeline.render(Map.of(), body, null);
    }

    @Test
    void rendersDocumentedMarkup() {
        assertEquals("\n\n<ol class=\"pb-timeline\">"
                + "<li class=\"pb-event\"><div class=\"pb-event-when\">2020 to 2024</div><div class=\"pb-event-body\">"
                + "<h3 class=\"pb-event-title\">Role</h3><p class=\"pb-event-place\">Company</p><p>What <em>you</em> did.</p></div></li>\n"
                + "<li class=\"pb-event\"><div class=\"pb-event-when\">Now</div><div class=\"pb-event-body\">"
                + "<h3 class=\"pb-event-title\">Next</h3></div></li></ol>\n\n",
                render("[event when=\"2020 to 2024\" title=Role place=Company]What *you* did.[/event]\n[event when=Now title=Next /]"));
    }

    @Test
    void snippetRendersABlock() {
        String html = new ShortcodeExpander(List.of(timeline)).expand(null, SNIPPET);

        assertTrue(html.startsWith("\n\n<ol class=\"pb-timeline\"><li class=\"pb-event\">"), html);
        assertTrue(html.contains("<p class=\"pb-event-place\">Company</p>"), html);
    }

    @Test
    void outputSurvivesTheSanitizer() {
        BlockAssertions.assertSurvivesSanitizer(render(
                "[event when=\"A <b>&</b>\" title=\"B <i>\" place=\"C & D\"]Some *text*\n\n- x\n- y[/event][event title=E/]"));
    }

    @Test
    void usesAnOrderedList() {
        String html = render("[event title=A/][event title=B/]");

        assertTrue(html.contains("<ol class=\"pb-timeline\">") && html.contains("</ol>"), html);
        assertEquals(2, html.split("<li class=\"pb-event\">", -1).length - 1, html);
        assertFalse(html.contains("<ul"), html);
    }

    @Test
    void eventWithoutWhenDropsOnlyTheDate() {
        String html = render("[event title=A place=P/][event when=\" \" title=B/]");

        assertFalse(html.contains("pb-event-when"), html);
        assertTrue(html.contains("<li class=\"pb-event\"><div class=\"pb-event-body\"><h3 class=\"pb-event-title\">A</h3>"
                + "<p class=\"pb-event-place\">P</p></div></li>"), html);
    }

    @Test
    void aChildWithoutATitleLeavesTheWholeBlockAsWritten() {
        assertNull(render("[event when=1999 title=A /][event when=2000]no title[/event]"));
        assertNull(render("[event title=\"\" /]"));
    }

    @Test
    void noChildrenLeavesTheBlockAsWritten() {
        assertNull(render(null));
        assertNull(render(" "));
        assertNull(render("just prose"));
    }

    @Test
    void childBodyMarkdownRendersLikeOutsideTheBlock() {
        String html = render("[event title=A]**bold** and [a link](https://example.com)\n\n- one\n- two[/event]");

        assertTrue(html.contains("</h3>" + BlockMarkup.body("**bold** and [a link](https://example.com)\n\n- one\n- two")
                + "</div></li>"), html);
    }

    @Test
    void titlesAndWhenAreEscaped() {
        String html = render("[event when='<script>1</script>' title='<script>2</script>' place='<b>x</b>' /]");

        assertTrue(html.contains("<div class=\"pb-event-when\">&lt;script&gt;1&lt;/script&gt;</div>"), html);
        assertTrue(html.contains("<h3 class=\"pb-event-title\">&lt;script&gt;2&lt;/script&gt;</h3>"), html);
        assertTrue(html.contains("<p class=\"pb-event-place\">&lt;b&gt;x&lt;/b&gt;</p>"), html);
        assertFalse(html.contains("<script>"), html);
    }

    @Test
    void theRegisteredNameIsTimeline() {
        assertEquals("timeline", timeline.getName());
        assertEquals("timeline", timeline.getCard().name());
    }
}
