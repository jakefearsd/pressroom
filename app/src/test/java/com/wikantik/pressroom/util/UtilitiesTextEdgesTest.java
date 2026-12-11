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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Text helpers on the entry-list and tag paths, pinned where a mutation run
 * found nothing watching: the one-argument {@code removeHTML}, truncation of
 * text with no usable word break, and the characters a tag may keep.
 */
class UtilitiesTextEdgesTest {

    @Test
    void removeHtmlWithoutAFlagPutsASpaceWhereATagWas() {
        assertEquals("a c", Utilities.removeHTML("a<b>c"));
        assertEquals("x", Utilities.removeHTML("<b>x"));
    }

    @Test
    void truncateNicelyCutsAtTheLimitWhenNoSpaceFallsInTheWindow() {
        // one long word: the last space is before "lower" (there is none), so cut at the limit
        assertEquals("abcdefghij...", Utilities.truncateNicely("abcdefghijklmnopqrstuvwxyz", 5, 10, "..."));
        // a space exists, but before "lower": still cut at the limit, not at the early space
        assertEquals("ab cdefghij...", Utilities.truncateNicely("ab cdefghijklmnopqrstuvwxyz", 5, 11, "..."));
    }

    @Test
    void truncateTextCutsAtTheLimitWhenNoSpaceFallsInTheWindow() {
        assertEquals("abcdefghij...", Utilities.truncateText("abcdefghijklmnopqrstuvwxyz", 5, 10, "..."));
        assertEquals("ab cdefghij...", Utilities.truncateText("ab cdefghijklmnopqrstuvwxyz", 5, 11, "..."));
    }

    @Test
    void aTagKeepsPrintableAsciiFromBangToTildeAndLettersOfAnyScript() {
        assertEquals("!~", Utilities.stripInvalidTagCharacters("! ~"), "33 and 126 are the ends of the kept range");
        assertEquals("café", Utilities.stripInvalidTagCharacters("café "));
        assertEquals("日本", Utilities.stripInvalidTagCharacters("日 本"));
        assertEquals("", Utilities.stripInvalidTagCharacters(" \"☃,"), "space, quote, comma and a symbol go");
    }

    @Test
    void thePngTypeIsKnownEvenWhenTheJdkTableLacksIt() {
        assertEquals("image/png", Utilities.getContentTypeFromFileName("photo.png"));
        assertEquals("image/png", Utilities.getContentTypeFromFileName("PHOTO.PNG"));
    }

    @Test
    void truncateNicelyDropsTheRestOfTheTextEvenWhenNoTagFollowsTheCut() {
        // the text after the cut holds no tag, so nothing is carried over: it must not be appended whole
        assertEquals("<b>bold</b> text...",
                Utilities.truncateNicely("<b>bold</b> text with several words here for truncation", 5, 12, "..."));
    }

    @Test
    void truncateNicelyCutsAWordThatMarkupSplitsAtTheRightPlace() {
        // "world" is not in the source as one piece: wor</b>ld
        assertEquals("<p>hello <b>wor</b>ld...</p>",
                Utilities.truncateNicely("<p>hello <b>wor</b>ld foo bar baz</p>", 5, 12, "..."));
    }

    @Test
    void truncateNicelyKeepsLeadingWhitespaceAndClosesWhatItCuts() {
        assertEquals("  <i>alpha beta...</i></div>",
                Utilities.truncateNicely("  <i>alpha beta gamma delta</i> epsilon</div>", 5, 12, "..."));
    }
}
