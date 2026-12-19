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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The TF-IDF scorer against scikit-learn: {@code related/expected.json} is
 * produced by {@code reference_tfidf.py} from {@code related/posts.json} and is
 * never edited by hand. Every post in the fixture says "en", the Russian and
 * Japanese ones too, because the reference applies the English stop list to all.
 */
class TfIdfScorerTest {

    private static final double TOLERANCE = 0.0001;
    private static final Instant T = Instant.parse("2026-12-01T00:00:00Z");

    private final TfIdfScorer scorer = new TfIdfScorer(0.12, 0.60);

    private static JsonNode resource(String name) throws IOException {
        try (InputStream in = TfIdfScorerTest.class.getResourceAsStream("/related/" + name)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static List<PostText> fixture() throws IOException {
        List<PostText> posts = new ArrayList<>();
        for (JsonNode p : resource("posts.json")) {
            List<String> tags = new ArrayList<>();
            p.get("tags").forEach(t -> tags.add(t.asString()));
            posts.add(new PostText(p.get("entryId").asString(), p.get("weblogId").asString(),
                    p.get("language").asString(), p.get("title").asString(), tags,
                    p.get("text").asString(), Instant.parse(p.get("published").asString()),
                    Instant.parse(p.get("updated").asString())));
        }
        return posts;
    }

    private static PostText post(String id, String language, String title, String text) {
        return new PostText(id, "w", language, title, List.of(), text, T, T);
    }

    @Test
    void identifiesItself() {
        assertEquals("tfidf-1", scorer.id());
        assertEquals(0.12, scorer.minScore());
        assertEquals(0.60, scorer.duplicateScore());
    }

    @Test
    void everyPairMatchesScikitLearn() throws Exception {
        List<PostText> posts = fixture();
        JsonNode expected = resource("expected.json");
        Similarities sims = scorer.score(posts);
        assertTrue(posts.size() >= 12);
        assertEquals(posts.size(), expected.size());
        for (int i = 0; i < posts.size(); i++) {
            for (int j = 0; j < posts.size(); j++) {
                assertEquals(expected.get(i).get(j).asDouble(),
                        sims.between(posts.get(i).entryId(), posts.get(j).entryId()), TOLERANCE,
                        posts.get(i).entryId() + " vs " + posts.get(j).entryId());
            }
        }
    }

    @Test
    void emptyAndStopWordOnlyPostsScoreExactlyZero() throws Exception {
        Similarities sims = scorer.score(fixture());
        for (String other : List.of("p01", "p05", "p12", "p13")) {
            assertEquals(0.0, sims.between("p12", other));
            assertEquals(0.0, sims.between("p13", other));
        }
    }

    @Test
    void unknownIdScoresZero() throws Exception {
        Similarities sims = scorer.score(fixture());
        assertEquals(0.0, sims.between("p01", "nope"));
        assertEquals(0.0, sims.between("nope", "p01"));
    }

    @Test
    void theRussianPairScoresAboveZero() throws Exception {
        assertTrue(scorer.score(fixture()).between("p09", "p10") > 0.0);
    }

    @Test
    void aNonEnglishPostKeepsAnEnglishStopWordAsATerm() throws Exception {
        List<PostText> corpus = List.of(
                post("a", "de", "x", "because because"), post("b", "de", "y", "because"),
                post("c", "en", "x", "because because"), post("d", "en", "y", "because"),
                post("e", "de", "z", "other words"), post("f", "de", "q", "more words"));
        Similarities sims = scorer.score(corpus);
        assertTrue(sims.between("a", "b") > 0.0, "German posts share the term 'because'");
        assertEquals(0.0, sims.between("c", "d"), "English posts drop it as a stop word");
    }

    @Test
    void aTermInMoreThanHalfOfThePostsIsDroppedAndOneInExactlyHalfIsKept() {
        List<PostText> half = new ArrayList<>();
        List<PostText> more = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            half.add(post("h" + i, "en", "t" + i, i < 2 ? "shared" : "other" + i));
            more.add(post("m" + i, "en", "t" + i, i < 3 ? "shared" : "other" + i));
        }
        assertTrue(scorer.score(half).between("h0", "h1") > 0.0, "2 of 4 is exactly half: kept");
        assertEquals(0.0, scorer.score(more).between("m0", "m1"), "3 of 4 is more than half: dropped");
    }

    /**
     * A score is the same, to the last bit, whichever post is asked about first
     * and in whatever order pairs are asked for: the matcher asks for one post
     * against many, then another, then comes back. Written as a characterisation
     * test before the scorer kept any state between calls; it passed then.
     */
    @Test
    void aScoreDoesNotDependOnTheOrderOfTheQuestions() throws Exception {
        List<PostText> posts = GeneratedCorpus.texts(new GeneratedCorpus(5).posts(3, 20, 200));
        posts.addAll(fixture());
        List<String> ids = posts.stream().map(PostText::entryId).toList();
        Similarities inOrder = scorer.score(posts);
        double[][] expected = new double[ids.size()][ids.size()];
        for (int i = 0; i < ids.size(); i++) {
            for (int j = 0; j < ids.size(); j++) {
                expected[i][j] = inOrder.between(ids.get(i), ids.get(j));
            }
        }

        Similarities shuffled = scorer.score(posts);
        java.util.Random random = new java.util.Random(3);
        for (int k = 0; k < 20_000; k++) {
            int i = random.nextInt(ids.size());
            int j = random.nextInt(ids.size());
            double score = shuffled.between(ids.get(i), ids.get(j));
            assertEquals(Double.doubleToLongBits(expected[i][j]), Double.doubleToLongBits(score),
                    ids.get(i) + " vs " + ids.get(j));
            assertEquals(Double.doubleToLongBits(expected[i][j]), Double.doubleToLongBits(expected[j][i]),
                    "symmetric: " + ids.get(i) + " vs " + ids.get(j));
        }
        assertEquals(0.0, shuffled.between(ids.get(0), "nope"));
        assertEquals(0.0, shuffled.between("nope", ids.get(1)));
        assertEquals(Double.doubleToLongBits(expected[0][1]), Double.doubleToLongBits(shuffled.between(ids.get(0),
                ids.get(1))), "an unknown id in between changes nothing");
    }

    /**
     * Every score of a small generated corpus, to the last bit, hashed: the
     * digest is the one the scorer of release 0.23.0 (160db3dc5) gives. The
     * other tests allow some tolerance; this one fails if any change to the
     * scorer moves a score by one bit, for instance by summing in another
     * order. A characterisation test: it passed against the scorer as it was
     * before the dense-row and shared-term changes, and against the scorer after them.
     *
     * <p>The digest depends on {@code HashMap} iteration order, which decides
     * the order of term ids and so of every sum. Re-check it when the JDK moves:
     * a new digest there is not a regression unless the picks change as well.
     */
    @Test
    void everyScoreOfAGeneratedCorpusIsTheReleasedOneToTheLastBit() throws Exception {
        List<PostText> corpus = new ArrayList<>();
        for (PostText p : GeneratedCorpus.texts(new GeneratedCorpus(11).posts(4, 15, 300))) {
            corpus.add(corpus.size() % 5 == 2 ? new PostText(p.entryId(), p.weblogId(), "de", p.title(), p.tags(),
                    p.text(), p.published(), p.updated()) : p);
        }
        Similarities sims = scorer.score(corpus);
        java.security.MessageDigest sha = java.security.MessageDigest.getInstance("SHA-256");
        java.nio.ByteBuffer bits = java.nio.ByteBuffer.allocate(Long.BYTES);
        for (PostText a : corpus) {
            for (PostText b : corpus) {
                bits.clear();
                bits.putLong(Double.doubleToLongBits(sims.between(a.entryId(), b.entryId())));
                sha.update(bits.array());
            }
        }

        assertEquals("a3c46264c168b503d4a738bcc2a9e6e52df7700cfcd4d9883909d2fa1c3501ed",
                java.util.HexFormat.of().formatHex(sha.digest()));
    }

    @Test
    void nullTextIsRejected() {
        org.junit.jupiter.api.Assertions.assertThrows(NullPointerException.class,
                () -> new PostText("a", "w", "en", null, List.of(), "", T, T));
    }
}
