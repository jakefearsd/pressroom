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
package com.wikantik.pressroom.business.search.lucene;

import java.util.ArrayList;
import java.util.List;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.en.EnglishAnalyzer;
import org.apache.lucene.queryparser.classic.MultiFieldQueryParser;
import org.apache.lucene.search.Query;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The reader-facing passage: escaped text with only {@code <mark>} markup. */
class SnippetsTest {

    private static final Analyzer ANALYZER = new EnglishAnalyzer();

    private static String html(String text, String words, int max) throws Exception {
        Query query = SearchOperation.parse(words, MultiFieldQueryParser.Operator.OR, ANALYZER);
        return Snippets.html(text, query, ANALYZER, max);
    }

    /**
     * The highlighter re-analysed the whole stored body for every hit; it now
     * reads at most the first {@link Snippets#MAX_ANALYSED_CHARS} characters,
     * so one request's work is bounded, and a match past them has no passage
     * (the hit shows its excerpt instead). Final review, C4.
     */
    @Test
    void onlyTheStartOfAVeryLongBodyIsAnalysed() throws Exception {
        String filler = "lorem ipsum dolor sit amet ".repeat(4000); // 108,000 characters
        assertTrue(filler.length() > Snippets.MAX_ANALYSED_CHARS);
        assertEquals("", html(filler + "quokkaword at the end", "quokkaword", 160),
                "a match past the analysed length has no passage");
        assertTrue(html("quokkaword at the start " + filler, "quokkaword", 160).contains("<mark>quokkaword</mark>"));
    }

    @Test
    void marksTheMatchedWords() throws Exception {
        String out = html("We said our kitchen remodel cost too much.", "kitchen remodel", 160);
        assertTrue(out.contains("<mark>kitchen</mark>"), out);
        assertTrue(out.contains("<mark>remodel</mark>"), out);
    }

    @Test
    void marksStemmedForms() throws Exception {
        assertTrue(html("The remodeling took a month.", "remodel", 160).contains("<mark>remodeling</mark>"));
    }

    @Test
    void escapesMarkupInTheText() throws Exception {
        String out = html("<script>alert(1)</script> remodel", "remodel", 160);
        assertTrue(out.contains("&lt;script&gt;"), out);
        assertFalse(out.contains("<script"), out);
        assertEquals("", out.replace("<mark>", "").replace("</mark>", "")
                .replaceAll("[^<>]", ""), "no markup other than mark survives");
    }

    @Test
    void escapesQuotesAndAmpersandOnce() throws Exception {
        String out = html("Fish & chips \"remodel\" it's", "remodel", 160);
        assertTrue(out.contains("Fish &amp; chips"), out);
        assertFalse(out.contains("&amp;amp;"), out);
        assertFalse(out.contains("\""), out);
        assertFalse(out.contains("'"), out);
    }

    @Test
    void staysNearTheLimit() throws Exception {
        String text = "alpha beta gamma delta ".repeat(100) + "remodel " + "epsilon zeta eta theta ".repeat(100);
        String out = html(text, "remodel", 160);
        String visible = out.replace("<mark>", "").replace("</mark>", "");
        assertTrue(visible.length() <= 200, "" + visible.length());
        assertTrue(out.contains("<mark>remodel</mark>"), out);
        assertEquals(visible.strip(), visible, "no ragged edges");
    }

    /** Captures what Snippets' own logger emits. */
    private static final class Capture extends AbstractAppender {
        private final List<LogEvent> events = new ArrayList<>();

        Capture() {
            super("snippets-test-appender", null, null, false, null);
        }

        @Override
        public void append(LogEvent event) {
            events.add(event.toImmutable());
        }
    }

    /** A post with no passage match is the ordinary excerpt-fallback case: empty, and nothing logged. */
    @Test
    void noMatchIsEmpty() throws Exception {
        Logger logger = (Logger) LogManager.getLogger(Snippets.class);
        Level previous = logger.getLevel();
        Capture capture = new Capture();
        capture.start();
        logger.addAppender(capture);
        logger.setLevel(Level.ALL);
        try {
            assertEquals("", html("nothing to see here", "remodel", 160));
            assertEquals("", html("", "remodel", 160));
            assertEquals("", html(null, "remodel", 160));
        } finally {
            logger.removeAppender(capture);
            logger.setLevel(previous);
            capture.stop();
        }
        assertEquals(List.of(), capture.events.stream()
                .filter(e -> e.getLevel().isMoreSpecificThan(Level.WARN))
                .map(e -> e.getMessage().getFormattedMessage() + " / " + e.getThrown()).toList());
    }

    /**
     * Characterisation, written before the highlighter stopped building a
     * throwaway index per hit: it passed against the old code too. A quoted
     * phrase marks the phrase, not a stray occurrence of one of its words.
     * (The old code put one mark around the whole phrase, the new one marks
     * each word; the assertion reads both the same.)
     */
    @Test
    void aQuotedPhraseMarksOnlyThePhrase() throws Exception {
        String out = html("A stone wall, then the old stone bridge over the river.", "\"stone bridge\"", 160);
        assertEquals("A stone wall, then the old <mark>stone bridge</mark> over the river.",
                out.replace("</mark> <mark>", " "));
    }

    /** Characterisation (see above): a wildcard word still marks what it matches. */
    @Test
    void aWildcardWordIsMarked() throws Exception {
        assertTrue(html("The remodeling took a month.", "remod*", 160).contains("<mark>remodeling</mark>"));
    }

    /** Characterisation (see above): plain words mark every occurrence in the window, stemmed. */
    @Test
    void plainWordsMarkEveryOccurrence() throws Exception {
        assertEquals("<mark>Bridges</mark> and a <mark>bridge</mark>; the <mark>river</mark> runs under.",
                html("Bridges and a bridge; the river runs under.", "bridge river", 160));
    }

    private static String unmarked(String html) {
        return html.replace("<mark>", "").replace("</mark>", "");
    }

    @Test
    void aMatchInTextWithoutSpacesStillGetsAWindow() throws Exception {
        String text = "漢字".repeat(200) + "quokka" + "漢字".repeat(200);
        String html = html(text, "quokka", 160);
        assertTrue(html.contains("<mark>quokka</mark>"), html);
        int length = unmarked(html).length();
        assertTrue(length >= 120 && length <= 170, "window of about 160, was " + length);
    }

    /** A pin: passes against the code as it stands; a "whitespace seen" flag in the fallback would break it. */
    @Test
    void aLatinWordSetOffBySpacesInUnspacedTextStillGetsAWindow() throws Exception {
        String html = html("漢字".repeat(100) + " quokka " + "漢字".repeat(100), "quokka", 160);
        assertTrue(html.contains("<mark>quokka</mark>"), html);
        assertTrue(unmarked(html).length() >= 120, html);
    }

    @Test
    void aWindowNeverCutsASurrogatePair() throws Exception {
        String html = html("😀".repeat(150) + "quokka" + "😀".repeat(150), "quokka", 161);
        String plain = unmarked(html);
        assertTrue(Character.isHighSurrogate(plain.charAt(0)) || plain.startsWith("quokka"), plain);
        assertFalse(Character.isHighSurrogate(plain.charAt(plain.length() - 1)), plain);
    }

    /** At 164 only the start cut lands inside a pair; the end cut lands between pairs. */
    @Test
    void aWindowCutInsideAPairAtBothEndsMovesOffIt() throws Exception {
        String plain = unmarked(html("😀".repeat(150) + "quokka" + "😀".repeat(150), "quokka", 164));
        assertTrue(Character.isHighSurrogate(plain.charAt(0)), plain);
        assertTrue(Character.isLowSurrogate(plain.charAt(plain.length() - 1)), plain);
    }

    @Test
    void aMatchAtTheStartAndAtTheEndOfUnspacedTextIsShown() throws Exception {
        assertTrue(html("quokka" + "漢字".repeat(200), "quokka", 160).startsWith("<mark>quokka</mark>"));
        assertTrue(html("漢字".repeat(200) + "quokka", "quokka", 160).endsWith("<mark>quokka</mark>"));
    }

    @Test
    void aMatchNearTheStartOfUnspacedTextKeepsTheWholeBeginning() throws Exception {
        String plain = unmarked(html("漢字漢字quokka" + "漢字".repeat(200), "quokka", 160));
        assertTrue(plain.startsWith("漢字漢字quokka"), plain);
    }
}
