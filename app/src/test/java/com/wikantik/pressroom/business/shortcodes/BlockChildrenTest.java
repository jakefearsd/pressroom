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
import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The child tags of a container block ({@code [card]} in {@code [cards]}):
 * unregistered, so the expander leaves them as written for the container to
 * parse out of its already-expanded body.
 */
class BlockChildrenTest {

    private static List<BlockChildren.Child> children(String body) {
        Optional<List<BlockChildren.Child>> parsed = BlockChildren.parse(body, "card");
        assertTrue(parsed.isPresent(), "expected a valid child list: " + body);
        return parsed.get();
    }

    private static void assertInvalid(String body) {
        assertTrue(BlockChildren.parse(body, "card").isEmpty(), "expected an invalid child list: " + body);
    }

    @Test
    void parsesChildrenInOrderWithAttributesAndBodies() {
        List<BlockChildren.Child> cards = children(
                "\n[card title=\"One\" HREF=about]First *body*[/card]\r\n\r\n  [card title='Two [2]']\nSecond\n[/card]\n");

        assertEquals(2, cards.size());
        assertEquals(Map.of("title", "One", "href", "about"), cards.get(0).attributes());
        assertEquals(List.of("title", "href"), List.copyOf(cards.get(0).attributes().keySet()));
        assertEquals("First *body*", cards.get(0).body());
        assertEquals(Map.of("title", "Two [2]"), cards.get(1).attributes());
        assertEquals("\nSecond\n", cards.get(1).body());
    }

    @Test
    void childNamesMatchCaseInsensitively() {
        List<BlockChildren.Child> cards = children("[CARD title=a]x[/Card]");
        assertEquals("x", cards.get(0).body());
    }

    @Test
    void selfClosingChildHasNullBody() {
        List<BlockChildren.Child> cards = children("[card title=\"One\" /] [card title=Two/][card/]");

        assertEquals(3, cards.size());
        assertNull(cards.get(0).body());
        assertEquals(Map.of("title", "One"), cards.get(0).attributes());
        assertEquals(Map.of("title", "Two"), cards.get(1).attributes());
        assertEquals(Map.of(), cards.get(2).attributes());
        assertNull(cards.get(2).body());
    }

    @Test
    void proseBetweenChildrenMakesTheListInvalid() {
        assertInvalid("[card title=a]x[/card] stray words [card title=b]y[/card]");
        assertInvalid("intro [card title=a]x[/card]");
        assertInvalid("[card title=a]x[/card] outro");
        assertInvalid("[card title=a]x[/card]<p>markup</p>");
    }

    @Test
    void aDifferentOrEscapedTagIsNotAChild() {
        assertInvalid("[feature title=a]x[/feature]");
        assertInvalid("[[card title=a]]");
        assertInvalid("[cards title=a]x[/cards]");
    }

    @Test
    void unclosedChildMakesTheListInvalid() {
        assertInvalid("[card title=a]x");
        assertInvalid("[card title=a]x[/card][card title=b]y");
        assertInvalid("[card title=\"never closes]x[/card]");
    }

    @Test
    void aChildBodyKeepsNestedSameNameChildren() {
        List<BlockChildren.Child> cards = children("[card title=a]outer [card title=b]inner[/card] more[/card]");

        assertEquals(1, cards.size());
        assertEquals("outer [card title=b]inner[/card] more", cards.get(0).body());
    }

    @Test
    void escapedChildTagsInABodyAreUnescapedNotParsed() {
        List<BlockChildren.Child> cards = children(
                "[card title=a]Write [[card title=\"x [y]\"]] then [[/CARD]], not [[cards]].[/card][card title=b]z[/card]");

        assertEquals(2, cards.size());
        assertEquals("Write [card title=\"x [y]\"] then [/CARD], not [[cards]].", cards.get(0).body());
        assertEquals("z", cards.get(1).body());
    }

    @Test
    void anEscapedChildWithoutItsSecondBracketIsLeftAlone() {
        assertEquals("a [[card title=x] b [[/card] c", children("[card]a [[card title=x] b [[/card] c[/card]").get(0).body());
        assertEquals("a [[card title=x]", children("[card]a [[card title=x][/card]").get(0).body());
        assertEquals("ends [/card]", children("[card]ends [[/card]][/card]").get(0).body());
    }

    @Test
    void noChildrenIsAnEmptyListNotAnInvalidOne() {
        assertEquals(List.of(), children(""));
        assertEquals(List.of(), children(" \r\n\t"));
        assertEquals(Optional.of(List.of()), BlockChildren.parse(null, "card"));
    }
}
