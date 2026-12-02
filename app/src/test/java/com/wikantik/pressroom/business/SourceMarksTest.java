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

import java.util.List;

import com.wikantik.pressroom.business.shortcodes.SourceMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The two halves of a preview's source marks: {@link SourceMarks} writes and
 * removes the {@code pr-src-<offset>} class, and {@link SourceMap} turns an
 * offset of the expanded text back into one of the text as written.
 */
class SourceMarksTest {

    /** Fragments as handlers and Markdown write them, each with what marking it at 7 gives. */
    private static final List<List<String>> CASES = List.of(
            List.of("<div>x</div>", "<div class=\"pr-src-7\">x</div>"),
            List.of("<ol class=\"pb-timeline\"><li>a</li></ol>",
                    "<ol class=\"pr-src-7 pb-timeline\"><li>a</li></ol>"),
            List.of("plain text, no element", "plain text, no element"),
            List.of("\n\n<!-- lead -->\n<figure id=\"f\">y</figure>\n\n",
                    "\n\n<!-- lead -->\n<figure class=\"pr-src-7\" id=\"f\">y</figure>\n\n"),
            List.of("<p class='lead'>z</p>", "<p class='pr-src-7 lead'>z</p>"),
            List.of("<p class=\"\">empty</p>", "<p class=\"pr-src-7 \">empty</p>"),
            List.of("<hr />", "<hr class=\"pr-src-7\" />"));

    @Test
    void addsAClassToAnElementWithNone() {
        assertEquals("<div class=\"pr-src-7\">x</div>", SourceMarks.onFirstElement("<div>x</div>", 7));
    }

    @Test
    void joinsAnExistingClass() {
        assertEquals("<ol class=\"pr-src-7 pb-timeline\">", SourceMarks.onFirstElement("<ol class=\"pb-timeline\">", 7));
    }

    @Test
    void leavesTextWithNoElementAlone() {
        assertEquals("just words", SourceMarks.onFirstElement("just words", 7));
        assertEquals("", SourceMarks.onFirstElement("", 7));
        assertEquals("words then <b>bold</b>", SourceMarks.onFirstElement("words then <b>bold</b>", 7),
                "only an element the fragment starts with is its block");
        assertEquals("<!-- never closed", SourceMarks.onFirstElement("<!-- never closed", 7));
        assertEquals("<div title=\"never closed>", SourceMarks.onFirstElement("<div title=\"never closed>", 7));
        assertEquals("<div ", SourceMarks.onFirstElement("<div ", 7), "a tag that never ends");
        assertEquals("  ", SourceMarks.onFirstElement("  ", 7));
        assertEquals("< b>", SourceMarks.onFirstElement("< b>", 7));
        assertEquals("<", SourceMarks.onFirstElement("<", 7));
    }

    /** A class that is unquoted or has no value could not be taken out again exactly. */
    @Test
    void leavesAnElementWithAnUnquotedOrEmptyClassAlone() {
        assertEquals("<p class=bare>x</p>", SourceMarks.onFirstElement("<p class=bare>x</p>", 7));
        assertEquals("<p class>x</p>", SourceMarks.onFirstElement("<p class>x</p>", 7));
    }

    @Test
    void readsPastOtherAttributesToTheClass() {
        assertEquals("<video controls preload = 'none' class = \"pr-src-3 media\">",
                SourceMarks.onFirstElement("<video controls preload = 'none' class = \"media\">", 3));
        assertEquals("<a href=/x/y class=\"pr-src-3 link\">",
                SourceMarks.onFirstElement("<a href=/x/y class=\"link\">", 3));
    }

    @Test
    void skipsALeadingCommentOrWhitespace() {
        assertEquals("\n\n<!---->\n <section class=\"pr-src-12 pb-section\">",
                SourceMarks.onFirstElement("\n\n<!---->\n <section class=\"pb-section\">", 12));
    }

    @Test
    void stripIsTheInverse() {
        for (List<String> pair : CASES) {
            String marked = SourceMarks.onFirstElement(pair.get(0), 7);
            assertEquals(pair.get(1), marked);
            assertEquals(pair.get(0), SourceMarks.strip(marked));
        }
        String twice = SourceMarks.onFirstElement(SourceMarks.onFirstElement("<div>x</div>", 9), 0);
        assertEquals("<div class=\"pr-src-0 pr-src-9\">x</div>", twice);
        assertEquals("<div>x</div>", SourceMarks.strip(twice), "a block whose first element is a nested one's");
        assertEquals("<p>a</p>\n<div>b</div>\n<!-- <img src=\"c\"> -->",
                SourceMarks.strip("<p class=\"pr-src-0\">a</p>\n<div class=\"pr-src-9\">b</div>\n"
                        + "<!-- <img class=\"pr-src-20\" src=\"c\"> -->"),
                "every mark in a document, a commented one too");
    }

    @Test
    void stripLeavesAnAuthorsOwnClassesAlone() {
        String authored = "<p class=\"lead note\">a</p><div class=\"\">b</div><span class=\"pr-src-x pr-src-\">c</span>"
                + "<i CLASS=bare>d</i> 5 > 3 and x<y class=\"pr-src-1\"";
        assertEquals(authored, SourceMarks.strip(authored));
        String nearMisses = "<p class=\"apr-src-1 pr-src-1x\">a</p>";
        assertEquals(nearMisses, SourceMarks.strip(nearMisses));
        assertNull(SourceMarks.strip(null));
        assertEquals("no marks", SourceMarks.strip("no marks"));
    }

    @Test
    void stripFindsTheClassPastOtherAttributes() {
        assertEquals("<video controls>", SourceMarks.strip("<video controls class=\"pr-src-3\">"));
        assertEquals("<a href=/x/y title='t'>", SourceMarks.strip("<a href=/x/y title='t' class=\"pr-src-3\">"));
    }

    // ------------------------------------------------------------------ SourceMap

    /** "ab[x]cd[long]ef" with [x] rendered as "XXXXX" (longer) and [long] as "L" (shorter). */
    private static SourceMap twoReplacements() {
        SourceMap map = new SourceMap();
        map.add(2, 5, 2, 7);
        map.add(7, 13, 9, 10);
        return map;
    }

    @Test
    void anOffsetBeforeAnyReplacementIsItself() {
        assertEquals(0, twoReplacements().toSource(0));
        assertEquals(1, twoReplacements().toSource(1));
        assertEquals(4, new SourceMap().toSource(4), "nothing replaced");
    }

    @Test
    void anOffsetInsideAReplacementIsItsTagsStart() {
        SourceMap map = twoReplacements();
        assertEquals(2, map.toSource(2));
        assertEquals(2, map.toSource(6));
        assertEquals(7, map.toSource(9));
    }

    @Test
    void anOffsetBetweenReplacementsShiftsByTheFirst() {
        SourceMap map = twoReplacements();
        assertEquals(5, map.toSource(7), "the c after [x]");
        assertEquals(6, map.toSource(8), "the d");
    }

    @Test
    void anOffsetAfterBothShiftsByBoth() {
        SourceMap map = twoReplacements();
        assertEquals(13, map.toSource(10), "the e after [long]");
        assertEquals(14, map.toSource(11));
    }

    @Test
    void aTagThatRenderedNothingMapsWhatFollowsItToTheTagsEnd() {
        SourceMap map = new SourceMap();
        map.add(3, 8, 3, 3);
        assertEquals(8, map.toSource(3));
        assertEquals(2, map.toSource(2));
    }

    @Test
    void codeIsNotMarked() {
        SourceMap map = new SourceMap();
        map.skip(4, 10);
        assertEquals(List.of(true, false, false, true),
                List.of(map.marks(3), map.marks(4), map.marks(9), map.marks(10)));
    }
}
