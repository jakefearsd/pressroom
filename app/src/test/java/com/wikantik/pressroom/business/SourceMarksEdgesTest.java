/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * How {@link SourceMarks} reads start tags that are odd, truncated or
 * unusually written: marking must add only a class token or attribute where
 * one can be taken out again exactly, and never throw on markup that stops
 * mid-tag (the text of a post is whatever an author typed).
 */
class SourceMarksEdgesTest {

    private static String mark(String html) {
        return SourceMarks.onFirstElement(html, 5);
    }

    @Test
    void anElementWithoutAClassGetsOneStraightAfterItsName() {
        assertEquals("<div class=\"pr-src-5\">x</div>", mark("<div>x</div>"));
        assertEquals("<br class=\"pr-src-5\"/>", mark("<br/>"));
        assertEquals("<div class=\"pr-src-5\" data-class=\"x\">", mark("<div data-class=\"x\">"),
                "an attribute merely ending in class is not the class attribute");
    }

    @Test
    void anExistingQuotedClassGetsTheMarkAtItsFront() {
        assertEquals("<div class=\"pr-src-5 a b\">x", mark("<div class=\"a b\">x"));
        assertEquals("<div class='pr-src-5 a'>x", mark("<div class='a'>x"));
        assertEquals("<div CLASS=\"pr-src-5 x\">", mark("<div CLASS=\"x\">"), "attribute names are case-blind");
        assertEquals("<div class = \"pr-src-5 x\" >", mark("<div class = \"x\" >"));
        assertEquals("<div title=\"a>b\" class=\"pr-src-5 x\">", mark("<div title=\"a>b\" class=\"x\">"),
                "a > inside a quoted value does not end the tag");
        assertEquals("<div class=\"pr-src-5 a\" class=\"b\">", mark("<div class=\"a\" class=\"b\">"),
                "the first class attribute is the one that counts");
    }

    @Test
    void aClassThatCannotBeTakenOutAgainExactlyIsLeftUnmarked() {
        assertEquals("<div class=a>x", mark("<div class=a>x"), "unquoted");
        assertEquals("<div class>x", mark("<div class>x"), "no value");
    }

    @Test
    void theFirstElementIsFoundPastWhitespaceAndCommentsOnly() {
        assertEquals("  <!-- c --> <p class=\"pr-src-5\">x</p>", mark("  <!-- c --> <p>x</p>"));
        assertEquals("<!-- never closed <p>", mark("<!-- never closed <p>"));
        assertEquals("text <p>x</p>", mark("text <p>x</p>"), "a fragment that starts with text is not a block");
        for (String notAnElement : List.of("", " ", "<", "< p>", "<3 hearts>", "</p>", "<!DOCTYPE html>")) {
            assertEquals(notAnElement, mark(notAnElement));
        }
    }

    @Test
    void aTagThatNeverClosesIsLeftAlone() {
        for (String cut : List.of("<div", "<div ", "<div class", "<div class=", "<div class=\"a", "<div class='a",
                "<div class=a", "<div data-x=\"1\" class=\"b\"", "<div data-x", "<div data-x=")) {
            assertSame(cut, mark(cut), cut);
        }
    }

    @Test
    void stripTakesOutExactlyTheMarksMarkingAdded() {
        assertEquals("<div>x</div>", SourceMarks.strip("<div class=\"pr-src-5\">x</div>"));
        assertEquals("<div class=\"a b\">", SourceMarks.strip("<div class=\"pr-src-5 a b\">"));
        assertEquals("<div><p class=\"k\">t</p></div>",
                SourceMarks.strip("<div class=\"pr-src-1\"><p class=\"pr-src-2 k\">t</p></div>"));
        assertEquals("<br/>", SourceMarks.strip("<br class=\"pr-src-5\"/>"));
    }

    @Test
    void stripLeavesWhatIsNotAMark() {
        for (String untouched : List.of(
                "<p class=\"pr-src-x a\">", "<p class=\"xpr-src-1\">", "<p class=\"pr-src-12abc\">",
                "<p title=\"pr-src-1\">", "<div class=\"pr-src-1\"", "no marks at all", "a pr-src-1 b", "")) {
            assertEquals(untouched, SourceMarks.strip(untouched), untouched);
        }
        assertNull(SourceMarks.strip(null));
        assertEquals("1 < 2 <p>", SourceMarks.strip("1 < 2 <p class=\"pr-src-3\">"));
    }

    @Test
    void stripAndMarkRoundTripExactly() {
        for (String html : List.of("<div>x</div>", "<div class=\"a b\">x</div>", "<div class=\"\">x</div>",
                "<div class=a>x</div>", "<img src=x/>", "<p CLASS='k'>x</p>", " <!-- c --> <section id=s>x</section>",
                "<div title=\"a>b\" class=\"x\">y</div>")) {
            assertEquals(html, SourceMarks.strip(mark(html)), html);
        }
    }
}
