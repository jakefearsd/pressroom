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

import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code [section]}: a tone band holding Markdown prose and nested blocks. */
class SectionShortcodeTest {

    private static final SectionShortcode SECTION = new SectionShortcode();

    private static String render(Map<String, String> attributes, String body) {
        return SECTION.render(attributes, body, null);
    }

    @Test
    void rendersABandWithTone() {
        assertEquals("\n\n<div class=\"pb-section pb-tone-soft\"><div class=\"pb-section-inner\">"
                + "<p>Hi <em>you</em></p></div></div>\n\n", render(Map.of("tone", " Soft "), "Hi *you*"));
        assertTrue(render(Map.of("tone", "strong"), "x").contains("\"pb-section pb-tone-strong\""));
        assertTrue(render(Map.of("tone", "accent"), "x").contains("\"pb-section pb-tone-accent\""));
    }

    @Test
    void unknownToneIsPlain() {
        for (Map<String, String> attributes : java.util.List.of(Map.of("tone", "x\" onclick=\"y"), Map.of("tone", "contrast"), Map.<String, String>of())) {
            String html = render(attributes, "x");
            assertTrue(html.contains("<div class=\"pb-section\">"), html);
            assertFalse(html.contains("pb-tone"), html);
        }
    }

    @Test
    void holdsNestedBlocksAndProse() {
        ShortcodeExpander expander = BuiltInExpanders.withMocks();
        String html = expander.expand(null, "[section tone=\"soft\"]\nBefore *text*\n\n[hero]\nInside\n[/hero]\n\nAfter\n[/section]");

        assertTrue(html.contains("<div class=\"pb-section pb-tone-soft\">"), html);
        assertTrue(html.contains("<p>Before <em>text</em></p>"), html);
        assertTrue(html.contains("<div class=\"pb-hero pb-hero-right\"><div class=\"pb-hero-body\"><p>Inside</p></div></div>"), html);
        assertTrue(html.contains("<p>After</p>"), html);
        assertFalse(html.contains("[hero"), html);
        assertFalse(html.contains("<p><div"), html);
    }

    @Test
    void sectionsNestedPastTheDepthLimitLeaveTheInnerTextAsWritten() {
        StringBuilder text = new StringBuilder();
        int levels = 14;
        for (int i = 0; i < levels; i++) {
            text.append("[section]\n");
        }
        text.append("core");
        for (int i = 0; i < levels; i++) {
            text.append("\n[/section]");
        }

        String html = BuiltInExpanders.withMocks().expand(null, text.toString());

        assertTrue(html.contains("pb-section-inner"), "the outer levels render");
        assertTrue(html.contains("[section]"), "the inner levels stay as written");
        assertTrue(html.contains("core"), html);
    }

    @Test
    void blankBodyIsLeftAsWritten() {
        assertNull(render(Map.of("tone", "soft"), null));
        assertNull(render(Map.of(), " \n\t"));
    }

    @Test
    void outputSurvivesTheSanitizer() {
        BlockAssertions.assertSurvivesSanitizer(render(Map.of("tone", "accent"), "Hello *there*\n\n- a\n- b"));
        BlockAssertions.assertSurvivesSanitizer(render(Map.of(), "plain"));
    }

    @Test
    void snippetRendersABlock() {
        ShortcodeExpander expander = BuiltInExpanders.withMocks();

        String section = expander.expand(null, new SectionShortcode().getCard().snippet());
        assertTrue(section.contains("pb-section"), section);
        assertFalse(section.contains("[section"), section);

        String hero = expander.expand(null, new HeroShortcode(null).getCard().snippet());
        assertTrue(hero.contains("pb-hero"), hero);
        assertFalse(hero.contains("[hero"), hero);
    }
}
