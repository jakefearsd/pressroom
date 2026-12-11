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
package com.wikantik.pressroom.util;

import java.util.Locale;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The edges of {@link Excerpts}: where an opening stops, where text is cut,
 * what counts as prose, and the length at which a description is "a run of
 * the post". Found by a mutation run that changed these comparisons and saw
 * no test notice. Every expected value here is worked out from the rules in
 * the class's javadoc, not read back from the code.
 */
class ExcerptsEdgesTest {

    private static final String S1 = "Alpha bravo charlie delta echo foxtrot.";
    private static final String S2 = "Golf hotel india juliet kilo lima mike.";
    private static final String S3 = "November oscar papa quebec romeo sierra.";
    private static final String S4 = "Tango uniform victor whiskey xray yankee.";

    private static String sentence(char first, int length) {
        return first + "z".repeat(length - 2) + ".";
    }

    // ------------------------------------------------------------ opening

    @Test
    void anOpeningTakesSentencesUntilItHasTwoAndAtLeastAHundredCharacters() {
        // 39 + 1 + 39 = 79 chars after two sentences: not yet enough, so a third is taken (119)
        String html = "<p>" + S1 + " " + S2 + " " + S3 + " " + S4 + "</p>";

        assertEquals(S1 + " " + S2 + " " + S3, Excerpts.opening(html, Locale.ENGLISH));
    }

    @Test
    void anOpeningOfExactlyAHundredCharactersIsEnough() {
        String first = sentence('A', 49);
        String second = sentence('B', 50);

        String html = "<p>" + first + " " + second + " Ccc.</p>";

        assertEquals(first + " " + second, Excerpts.opening(html, Locale.ENGLISH));
    }

    @Test
    void anOpeningMayFillTheLimitExactly() {
        String first = sentence('A', 150);
        String second = sentence('B', 149);

        String html = "<p>" + first + " " + second + " Ccc.</p>";

        String opening = Excerpts.opening(html, Locale.ENGLISH);
        assertEquals(300, opening.length());
        assertEquals(first + " " + second, opening);
    }

    @Test
    void aSentenceThatWouldOverrunEndsAnOpeningThatAlreadySaysEnough() {
        String first = sentence('A', 150);
        String second = sentence('B', 150);

        assertEquals(first, Excerpts.opening("<p>" + first + " " + second + "</p>", Locale.ENGLISH));
    }

    @Test
    void aShortOpeningRunsIntoALongSentenceAndIsCutAtAWord() {
        String longSentence = "Word" + " word".repeat(79) + ".";

        String opening = Excerpts.opening("<p>Short one. " + longSentence + "</p>", Locale.ENGLISH);

        // room = 300 - 10 - 1; the ellipsis takes one; the last space at or before that is index 284
        assertEquals("Short one. Word" + " word".repeat(56) + "\u2026", opening);
        assertEquals(296, opening.length());
    }

    @Test
    void aFirstSentenceOverTheLimitIsCutAtTheLastWordThatFits() {
        String opening = Excerpts.opening("<p>" + "word ".repeat(100).trim() + ".</p>", Locale.ENGLISH);

        assertTrue(opening.endsWith("word…"), opening);
        assertEquals(300, opening.length(), "60 words (299 characters) and the ellipsis");
    }

    @Test
    void aCutNeverSplitsASurrogatePair() {
        String text = "a".repeat(298) + "😀" + "b".repeat(50) + ".";

        assertEquals("a".repeat(298) + "…", Excerpts.opening("<p>" + text + "</p>", null));
    }

    @Test
    void aWordlessLongSentenceIsCutAtTheLimit() {
        String opening = Excerpts.opening("<p>" + "a".repeat(400) + "</p>", Locale.ENGLISH);

        assertEquals("a".repeat(299) + "…", opening);
    }

    @Test
    void headingsQuotationsAsidesAndClassedDivsAreNotTheOpening() {
        String html = "<h1>Title</h1><p>Body one here.</p>"
                + "<blockquote><p>Quoted words.</p></blockquote>"
                + "<div class=\"gallery\"><p>Caption words.</p></div>"
                + "<pre>code here</pre><p>Body two.</p>";

        assertEquals("Body one here. Body two.", Excerpts.opening(html, Locale.ENGLISH));
    }

    @Test
    void aParagraphInAnUnclassedDivStillCounts() {
        assertEquals("Plain div paragraph.",
                Excerpts.opening("<div><p>Plain div paragraph.</p></div>", Locale.ENGLISH));
    }

    @Test
    void aPostOfOnlyAHeadingHasNoOpeningButLooseTextIsTheFallback() {
        assertNull(Excerpts.opening("<h2>Only a heading</h2>", Locale.ENGLISH));
        assertEquals("loose text", Excerpts.opening("<div>loose text</div>", Locale.ENGLISH));
        assertEquals("one item", Excerpts.opening("<ul><li>one item</li></ul>", Locale.ENGLISH),
                "a list is an aside, not skipped: it is the fallback when nothing else is prose");
    }

    @Test
    void blankMarkupHasNoOpening() {
        assertNull(Excerpts.opening(null, Locale.ENGLISH));
        assertNull(Excerpts.opening("  \n ", Locale.ENGLISH));
        assertNull(Excerpts.opening("<p></p>", Locale.ENGLISH));
        assertNull(Excerpts.opening("<p> </p><p> </p>", Locale.ENGLISH));
    }

    // ------------------------------------------------------------ plain text

    @Test
    void plainTextSeparatesBlocksAndBreaksButNotInlineMarkup() {
        assertEquals("one two", Excerpts.plainText("one<br>two"));
        assertEquals("one two", Excerpts.plainText("<p>one</p><p>two</p>"));
        assertEquals("words", Excerpts.plainText("wo<b>rd</b>s"));
        assertEquals("a b", Excerpts.plainText("a<img src=\"x.jpg\"> b"));
    }

    @Test
    void plainTextIncludesHeadingsAndKeepsASpaceAroundThem() {
        assertEquals("Title Body text.", Excerpts.plainText("<h1>Title</h1><p>Body text.</p>"));
    }

    @Test
    void plainTextOfNothingIsNull() {
        assertNull(Excerpts.plainText(null));
        assertNull(Excerpts.plainText(""));
        assertNull(Excerpts.plainText("<p> </p>"));
        assertNull(Excerpts.plainText("<img src=\"x.jpg\">"));
    }

    @Test
    void aStrayClosingTagAndUnclosedTagsAreHarmless() {
        assertEquals("ab", Excerpts.plainText("a</i>b"));
        assertEquals("xy", Excerpts.plainText("<p>x<b>y"));
    }

    // ------------------------------------------------------------ fit

    @Test
    void textThatFitsIsReturnedWholeAndSquashed() {
        assertEquals("abcde fghij", Excerpts.fit("abcde   fghij", 11));
        assertNull(Excerpts.fit("   ", 10));
        assertNull(Excerpts.fit(null, 10));
    }

    @Test
    void textThatDoesNotFitKeepsTheWholeSentencesThatDo() {
        assertEquals("One two.", Excerpts.fit("One two. Three four five six.", 12));
        assertEquals("Exactly ten.", Excerpts.fit("Exactly ten. Then more words follow.", 12),
                "a sentence of exactly max characters fits");
    }

    @Test
    void textWhoseFirstSentenceIsTooLongIsCutAtAWordWithAnEllipsis() {
        assertEquals("The quick brown…", Excerpts.fit("The quick brown fox jumps over the lazy dog.", 16));
    }

    // ------------------------------------------------------------ cut and clipped descriptions

    private static final String POST = "Twenty chars exactly and then the post carries on.";

    @Test
    void aDescriptionIsCutWhenItIsTheStartOfThePostWithAStoppedFullStop() {
        assertTrue(Excerpts.isCutFrom("Twenty chars exactly.", POST), "a run of exactly 20 characters counts");
        assertFalse(Excerpts.isCutFrom("Twenty chars exactl.", POST), "19 characters prove nothing");
        assertFalse(Excerpts.isCutFrom("Twenty chars exactly and then the post carries on.", POST),
                "the whole post is not a cut of it");
        assertFalse(Excerpts.isCutFrom("Twenty chars exactly.", "Twenty chars exactly"),
                "the post stops where the description does");
        assertFalse(Excerpts.isCutFrom("Twenty chars exactly..", POST), "an ellipsis is honest");
        assertFalse(Excerpts.isCutFrom("Twenty chars exactly", POST), "no full stop stuck on");
        assertFalse(Excerpts.isCutFrom("Words the post never contains at all.", POST));
        assertFalse(Excerpts.isCutFrom("", POST));
        assertFalse(Excerpts.isCutFrom("Twenty chars exactly.", " "));
    }

    @Test
    void aRunEndingAtASentenceEndOfThePostIsNotACut() {
        assertFalse(Excerpts.isCutFrom("Twenty chars exactly now.", "Twenty chars exactly now. Another one."));
        assertFalse(Excerpts.isCutFrom("Twenty chars exactly now.", "Twenty chars exactly now! Another one."));
    }

    @Test
    void aSummaryIsClippedWhenItStopsShortOfASentenceEndWhereThePostCarriesOn() {
        assertTrue(Excerpts.isClippedFrom("Twenty chars exactly", POST), "a run of exactly 20 characters counts");
        assertFalse(Excerpts.isClippedFrom("Twenty chars exactl", POST), "19 characters prove nothing");
        assertFalse(Excerpts.isClippedFrom("Twenty chars exactly.", POST), "it ends a sentence");
        assertFalse(Excerpts.isClippedFrom("Twenty chars exactly and then", "Twenty chars exactly and then"),
                "the summary is the whole post");
        assertFalse(Excerpts.isClippedFrom("Words the post never contains at all", POST));
        assertFalse(Excerpts.isClippedFrom(null, POST));
        assertFalse(Excerpts.isClippedFrom("Twenty chars exactly", ""));
    }

    @Test
    void squashCollapsesEveryKindOfWhitespaceIncludingNoBreakSpace() {
        assertEquals("a b c d", Excerpts.squash(" a \t\n b  c\f\r\u000B d "));
        assertEquals("", Excerpts.squash("    "));
        assertEquals("a b", Excerpts.squash("a b"), "only Java's \\s and the no-break space, as documented");
    }
}
