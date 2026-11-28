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

import com.wikantik.pressroom.pojos.Weblog;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The container skeleton [features], [cards] and [timeline] share. */
class ChildListShortcodeTest {

    /** A test-only container: {@code [items tone=..][item title=..]body[/item][/items]}. */
    private static class ItemList extends ChildListShortcode {
        ItemList() {
            super("items", "item");
        }

        @Override
        public ShortcodeCard getCard() {
            return ShortcodeCard.snippet("items", "shortcode.items.label", "[items][item title=\"A\"][/item][/items]");
        }

        @Override
        String wrapperClass(Map<String, String> attributes) {
            return "pb-items pb-items-" + attributes.getOrDefault("tone", "plain");
        }

        @Override
        String renderChild(BlockChildren.Child child, Map<String, String> parentAttributes,
                           ShortcodeContext content, ShortcodeReads reads) {
            String title = child.attributes().get("title");
            if (title == null) {
                return null;
            }
            if (child.attributes().containsKey("read")) {
                reads.readFrom(null);
            }
            return BlockMarkup.tag("div", "pb-item",
                    BlockMarkup.tag("h3", "pb-item-title", BlockMarkup.esc(title)) + BlockMarkup.body(child.body()));
        }
    }

    private static final ItemList ITEMS = new ItemList();

    private static String render(Map<String, String> attributes, String body) {
        return ITEMS.render(attributes, body, null);
    }

    @Test
    void outputBeginsWithADivAndIsWrappedInBlankLines() {
        String html = render(Map.of("tone", "soft"), "\n[item title=\"One\"]First *body*[/item]\n[item title=Two /]\n");

        assertEquals("\n\n<div class=\"pb-items pb-items-soft\">"
                + "<div class=\"pb-item\"><h3 class=\"pb-item-title\">One</h3><p>First <em>body</em></p></div>\n"
                + "<div class=\"pb-item\"><h3 class=\"pb-item-title\">Two</h3></div>"
                + "</div>\n\n", html);
    }

    @Test
    void theWrapperTagIsOverridable() {
        ItemList ordered = new ItemList() {
            @Override
            String wrapperTag() {
                return "ol";
            }

            @Override
            String renderChild(BlockChildren.Child child, Map<String, String> parentAttributes,
                               ShortcodeContext content, ShortcodeReads reads) {
                return BlockMarkup.tag("li", null, BlockMarkup.esc(child.attributes().get("title")));
            }
        };

        assertEquals("\n\n<ol class=\"pb-items pb-items-plain\"><li>a</li>\n<li>b</li></ol>\n\n",
                ordered.render(Map.of(), "[item title=a/][item title=b/]", null));
    }

    @Test
    void nullWhenThereAreNoChildren() {
        assertNull(render(Map.of(), null));
        assertNull(render(Map.of(), ""));
        assertNull(render(Map.of(), " \n "));
    }

    @Test
    void nullWhenAnyChildIsMalformed() {
        assertNull(render(Map.of(), "[item title=a]x[/item][item]no title[/item]"));
        assertNull(render(Map.of(), "[item title=a]x[/item] prose"));
        assertNull(render(Map.of(), "[item title=a]never closed"));
    }

    @Test
    void aHundredChildrenRender() {
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            body.append("[item title=\"Item ").append(i).append("\"]Body ").append(i).append("[/item]\n");
        }

        String html = render(Map.of(), body.toString());

        assertEquals(100, html.split("<div class=\"pb-item\">", -1).length - 1, html);
        assertTrue(html.contains("<h3 class=\"pb-item-title\">Item 99</h3><p>Body 99</p>"), html);
    }

    @Test
    void throughTheExpanderReadsReachTheChildAndTheResultIsOneHtmlBlock() {
        List<Weblog> reads = new ArrayList<>();
        String expanded = new ShortcodeExpander(List.of(ITEMS)).expand(null,
                "Before [items][item title=a read=yes]x[/item][/items] after", reads::add);

        List<Weblog> expected = new ArrayList<>();
        expected.add(null);
        assertEquals(expected, reads);
        assertEquals("Before \n\n<div class=\"pb-items pb-items-plain\"><div class=\"pb-item\">"
                + "<h3 class=\"pb-item-title\">a</h3><p>x</p></div></div>\n\n after", expanded);
        assertEquals("items", ITEMS.getName());
    }

    @Test
    void theOutputSurvivesTheSanitizer() {
        BlockAssertions.assertSurvivesSanitizer(render(Map.of(), "[item title=\"A <b>&</b>\"]Some *text*\n\n- x\n- y[/item]"));
    }
}
