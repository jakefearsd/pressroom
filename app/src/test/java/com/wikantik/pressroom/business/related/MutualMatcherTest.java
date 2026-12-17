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

package com.wikantik.pressroom.business.related;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.wikantik.pressroom.business.related.MutualMatcher.Pick;

/**
 * The mutual rule of spec 2026-12-17, "Choosing posts", against a table of
 * scores, so the rule is tested apart from any scorer. Blog A lists B unless a
 * test says otherwise.
 */
class MutualMatcherTest {

    private static final Instant OLD = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant NEW = Instant.parse("2026-06-01T00:00:00Z");
    private static final Map<String, Set<String>> A_LISTS_B = Map.of("A", Set.of("B"));

    /** A score table with its own thresholds. */
    private static final class Table implements SimilarityScorer {
        private final double min;
        private final double duplicate;
        private final Map<String, Double> scores = new HashMap<>();
        private final AtomicInteger lookups = new AtomicInteger();
        private boolean down;

        Table(double min, double duplicate) {
            this.min = min;
            this.duplicate = duplicate;
        }

        Table set(String a, String b, double score) {
            scores.put(a.compareTo(b) < 0 ? a + "|" + b : b + "|" + a, score);
            return this;
        }

        Table unavailable() {
            down = true;
            return this;
        }

        @Override
        public String id() {
            return "table";
        }

        @Override
        public double minScore() {
            return min;
        }

        @Override
        public double duplicateScore() {
            return duplicate;
        }

        @Override
        public Similarities score(List<PostText> corpus) throws ScorerUnavailableException {
            if (down) {
                throw new ScorerUnavailableException("model service is down", null);
            }
            return (a, b) -> {
                lookups.incrementAndGet();
                return scores.getOrDefault(a.compareTo(b) < 0 ? a + "|" + b : b + "|" + a, 0.0);
            };
        }
    }

    private static PostText post(String id, String weblog) {
        return post(id, weblog, "en", OLD);
    }

    private static PostText post(String id, String weblog, String language, Instant published) {
        return new PostText(id, weblog, language, id, List.of(), "", published, published);
    }

    private static List<String> ids(List<Pick> picks) {
        return picks == null ? null : picks.stream().map(Pick::entryId).toList();
    }

    private static Table tfidfLike() {
        return new Table(0.12, 0.60);
    }

    @Test
    void aScoreBelowTheMinimumIsDropped() throws Exception {
        Table t = tfidfLike().set("p", "q", 0.11).set("p", "r", 0.12);
        Map<String, List<Pick>> out = MutualMatcher.match(
                List.of(post("p", "A"), post("q", "B"), post("r", "B")), A_LISTS_B, t);
        assertEquals(List.of("r"), ids(out.get("p")));
    }

    @Test
    void aScoreAtTheDuplicateLimitIsDroppedAndTakesNoTopThreePlace() throws Exception {
        Table t = tfidfLike().set("p", "dup", 0.60).set("p", "b1", 0.50).set("p", "b2", 0.40)
                .set("p", "b3", 0.30);
        List<PostText> corpus = List.of(post("p", "A"), post("dup", "B"), post("b1", "B"),
                post("b2", "B"), post("b3", "B"));
        Map<String, List<Pick>> out = MutualMatcher.match(corpus, A_LISTS_B, t);
        assertEquals(List.of("b1", "b2", "b3"), ids(out.get("p")));
    }

    @Test
    void aPostInAnotherLanguageIsDropped() throws Exception {
        Table t = tfidfLike().set("p", "q", 0.50).set("p", "r", 0.20);
        Map<String, List<Pick>> out = MutualMatcher.match(
                List.of(post("p", "A"), post("q", "B", "de", OLD), post("r", "B")), A_LISTS_B, t);
        assertEquals(List.of("r"), ids(out.get("p")));
    }

    @Test
    void listingIsOneWay() throws Exception {
        Table t = tfidfLike().set("p", "q", 0.50);
        Map<String, List<Pick>> out = MutualMatcher.match(
                List.of(post("p", "A"), post("q", "B")), A_LISTS_B, t);
        assertEquals(List.of("q"), ids(out.get("p")));
        assertEquals(null, out.get("q"), "B does not list A, so q gets no links");
    }

    @Test
    void aCandidateOutsideTheTopThreeOfThePostIsDropped() throws Exception {
        Table t = tfidfLike().set("p", "b1", 0.50).set("p", "b2", 0.45).set("p", "b3", 0.40)
                .set("p", "b4", 0.30);
        List<PostText> corpus = List.of(post("p", "A"), post("b1", "B"), post("b2", "B"),
                post("b3", "B"), post("b4", "B"));
        assertEquals(List.of("b1", "b2", "b3"), ids(MutualMatcher.match(corpus, A_LISTS_B, t).get("p")));
    }

    @Test
    void aPostOutsideTheTopThreeOfTheCandidateIsDroppedThoughTheCandidateIsItsBest() throws Exception {
        Table t = tfidfLike().set("p", "q", 0.30)
                .set("a1", "q", 0.50).set("a2", "q", 0.45).set("a3", "q", 0.40);
        List<PostText> corpus = List.of(post("p", "A"), post("a1", "A"), post("a2", "A"),
                post("a3", "A"), post("q", "B"));
        Map<String, List<Pick>> out = MutualMatcher.match(corpus, A_LISTS_B, t);
        assertEquals(null, out.get("p"), "q prefers three other posts of A");
        assertEquals(List.of("q"), ids(out.get("a1")));
    }

    @Test
    void aDuplicateOnTheReturnSideTakesNoTopThreePlaceOfTheCandidate() throws Exception {
        Table t = tfidfLike().set("p", "q", 0.30).set("q", "dup", 0.60)
                .set("q", "a1", 0.50).set("q", "a2", 0.40);
        List<PostText> corpus = List.of(post("p", "A"), post("dup", "A"), post("a1", "A"),
                post("a2", "A"), post("q", "B"));
        assertEquals(List.of("q"), ids(MutualMatcher.match(corpus, A_LISTS_B, t).get("p")),
                "q ranks a1, a2, p once the duplicate is out");
    }

    @Test
    void aPostOfAnotherLanguageOnTheReturnSideTakesNoTopThreePlaceOfTheCandidate() throws Exception {
        Table t = tfidfLike().set("p", "q", 0.30).set("q", "de", 0.55)
                .set("q", "a1", 0.50).set("q", "a2", 0.40);
        List<PostText> corpus = List.of(post("p", "A"), post("de", "A", "de", OLD), post("a1", "A"),
                post("a2", "A"), post("q", "B"));
        assertEquals(List.of("q"), ids(MutualMatcher.match(corpus, A_LISTS_B, t).get("p")),
                "q ranks a1, a2, p once the German post is out");
    }

    @Test
    void keepsTheBestFiveOfSixOverTwoRelatedBlogsBestFirst() throws Exception {
        Table t = tfidfLike().set("p", "b1", 0.20).set("p", "b2", 0.50).set("p", "b3", 0.30)
                .set("p", "c1", 0.40).set("p", "c2", 0.25).set("p", "c3", 0.35);
        List<PostText> corpus = List.of(post("p", "A"), post("b1", "B"), post("b2", "B"),
                post("b3", "B"), post("c1", "C"), post("c2", "C"), post("c3", "C"));
        Map<String, List<Pick>> out = MutualMatcher.match(corpus, Map.of("A", Set.of("B", "C")), t);
        assertEquals(List.of("b2", "c1", "c3", "b3", "c2"), ids(out.get("p")));
        assertEquals(0.50, out.get("p").get(0).score());
    }

    @Test
    void aTieGoesToTheNewerPostThenTheLowerId() throws Exception {
        Table t = tfidfLike().set("p", "q1", 0.30).set("p", "q2", 0.30).set("p", "q3", 0.30)
                .set("p", "q4", 0.30);
        List<PostText> corpus = List.of(post("p", "A"), post("q3", "B", "en", OLD),
                post("q4", "B", "en", NEW), post("q2", "B", "en", OLD), post("q1", "B", "en", OLD));
        Map<String, List<Pick>> out = MutualMatcher.match(corpus, Map.of("A", Set.of("B")), t);
        assertEquals(List.of("q4", "q1", "q2"), ids(out.get("p")));
    }

    @Test
    void aScorerOnAZeroToHundredScaleWorksUnchanged() throws Exception {
        Table t = new Table(40, 95).set("p", "q1", 39).set("p", "q2", 70).set("p", "q3", 95)
                .set("p", "q4", 55);
        List<PostText> corpus = List.of(post("p", "A"), post("q1", "B"), post("q2", "B"),
                post("q3", "B"), post("q4", "B"));
        assertEquals(List.of("q2", "q4"), ids(MutualMatcher.match(corpus, A_LISTS_B, t).get("p")));
    }

    /**
     * Each post's ranking within a blog is worked out once, not again for every
     * post that has it as a candidate: two blogs of ten posts that all fit each
     * other need at most 10 x 10 scores each way. Ranking again per candidate
     * took four times as many, which at 2,000 posts in two blogs was 40 seconds.
     */
    @Test
    void eachRankingIsWorkedOutOnce() throws Exception {
        Table t = tfidfLike();
        List<PostText> corpus = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            corpus.add(post("a" + i, "A"));
            corpus.add(post("b" + i, "B"));
        }
        for (int i = 0; i < 10; i++) {
            for (int j = 0; j < 10; j++) {
                t.set("a" + i, "b" + j, 0.30);
            }
        }
        Map<String, List<Pick>> out = MutualMatcher.match(corpus, Map.of("A", Set.of("B"), "B", Set.of("A")), t);

        assertEquals(List.of("b0", "b1", "b2"), ids(out.get("a0")));
        assertEquals(List.of("a0", "a1", "a2"), ids(out.get("b0")));
        assertTrue(t.lookups.get() <= 10 * 10 * 2, "scores looked up: " + t.lookups.get());
    }

    @Test
    void aPostWithNoPickIsAbsent() throws Exception {
        assertTrue(MutualMatcher.match(List.of(post("p", "A"), post("q", "B")), A_LISTS_B, tfidfLike())
                .isEmpty());
    }

    @Test
    void anUnavailableScorerPropagates() {
        List<PostText> corpus = new ArrayList<>(List.of(post("p", "A"), post("q", "B")));
        assertThrows(ScorerUnavailableException.class,
                () -> MutualMatcher.match(corpus, A_LISTS_B, tfidfLike().unavailable()));
    }
}
