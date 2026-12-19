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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.wikantik.pressroom.business.related.MutualMatcher.Pick;

/**
 * The scorer and matcher as shipped against a plain computation of the same
 * rule on a generated corpus: TF-IDF as a map of term to weight per post, every
 * pair compared, every post ranked afresh with no caching or sharing. Whatever
 * the shipped path does to go faster, its picks must be these, in this order,
 * with these scores.
 *
 * <p>A characterisation test: written before the optimisations, it passed
 * against the code as it was, and pins that behaviour for every later change.
 */
class RelatedPicksReferenceTest {

    private static final double MIN = 0.12;
    private static final double DUPLICATE = 0.60;
    private static final Pattern WORD = Pattern.compile("\\b\\w\\w+\\b", Pattern.UNICODE_CHARACTER_CLASS);

    @Test
    void manyBlogsListingTheirNeighboursGetTheReferencePicks() throws Exception {
        List<PostText> corpus = withSomeGerman(GeneratedCorpus.texts(new GeneratedCorpus(17).posts(8, 30, 400)));
        Map<String, Set<String>> listings = GeneratedCorpus.listings(8, 3);

        assertSamePicks(corpus, listings);
    }

    @Test
    void twoBlogsListingEachOtherGetTheReferencePicks() throws Exception {
        List<PostText> corpus = GeneratedCorpus.texts(new GeneratedCorpus(29).posts(2, 120, 300));
        Map<String, Set<String>> listings = GeneratedCorpus.listings(2, 1);

        assertSamePicks(corpus, listings);
    }

    private static void assertSamePicks(List<PostText> corpus, Map<String, Set<String>> listings)
            throws ScorerUnavailableException {
        Map<String, List<Pick>> shipped = MutualMatcher.match(corpus, listings, new TfIdfScorer(MIN, DUPLICATE));
        Map<String, List<Pick>> reference = reference(corpus, listings);

        assertTrue(reference.size() > corpus.size() / 4, "the corpus has matches to find: " + reference.size());
        assertEquals(reference.keySet(), shipped.keySet(), "the posts that get picks");
        reference.forEach((entryId, expected) -> {
            List<Pick> actual = shipped.get(entryId);
            assertEquals(expected.stream().map(Pick::entryId).toList(), actual.stream().map(Pick::entryId).toList(),
                    "picks of " + entryId);
            for (int i = 0; i < expected.size(); i++) {
                assertEquals(expected.get(i).score(), actual.get(i).score(), 1e-9, "score of " + entryId);
            }
        });
    }

    /** One post in seven is German, so the language rule and the stop list's reach are in play. */
    private static List<PostText> withSomeGerman(List<PostText> posts) {
        List<PostText> out = new ArrayList<>(posts.size());
        for (int i = 0; i < posts.size(); i++) {
            PostText p = posts.get(i);
            out.add(i % 7 == 3 ? new PostText(p.entryId(), p.weblogId(), "de", p.title(), p.tags(), p.text(),
                    p.published(), p.updated()) : p);
        }
        return out;
    }

    // ------------------------------------------------------------ the reference

    private static Map<String, List<Pick>> reference(List<PostText> corpus, Map<String, Set<String>> listings) {
        Map<String, Map<String, Double>> vectors = vectors(corpus);
        Map<String, PostText> byId = new HashMap<>();
        for (PostText p : corpus) {
            byId.put(p.entryId(), p);
        }
        Comparator<Map.Entry<PostText, Double>> order = Comparator
                .comparingDouble((Map.Entry<PostText, Double> e) -> e.getValue()).reversed()
                .thenComparing(e -> e.getKey().published(), Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(e -> e.getKey().entryId());
        Map<String, List<Pick>> picks = new LinkedHashMap<>();
        for (PostText p : corpus) {
            Set<String> listed = listings.getOrDefault(p.weblogId(), Set.of());
            List<Map.Entry<PostText, Double>> kept = new ArrayList<>();
            for (String blog : listed) {
                if (blog.equals(p.weblogId())) {
                    continue;
                }
                for (Map.Entry<PostText, Double> q : best(p, blog, corpus, vectors, order)) {
                    boolean back = best(q.getKey(), p.weblogId(), corpus, vectors, order).stream()
                            .anyMatch(e -> e.getKey().entryId().equals(p.entryId()));
                    if (back) {
                        kept.add(q);
                    }
                }
            }
            kept.sort(order);
            if (!kept.isEmpty()) {
                picks.put(p.entryId(), kept.stream().limit(5)
                        .map(e -> new Pick(e.getKey().entryId(), e.getValue())).toList());
            }
        }
        return picks;
    }

    private static List<Map.Entry<PostText, Double>> best(PostText from, String blog, List<PostText> corpus,
            Map<String, Map<String, Double>> vectors, Comparator<Map.Entry<PostText, Double>> order) {
        List<Map.Entry<PostText, Double>> ranked = new ArrayList<>();
        for (PostText other : corpus) {
            if (other.weblogId().equals(blog) && from.language().equals(other.language())) {
                double score = cosine(vectors.get(from.entryId()), vectors.get(other.entryId()));
                if (score >= MIN && score < DUPLICATE) {
                    ranked.add(Map.entry(other, score));
                }
            }
        }
        ranked.sort(order);
        return ranked.stream().limit(3).toList();
    }

    private static double cosine(Map<String, Double> a, Map<String, Double> b) {
        double dot = 0;
        for (Map.Entry<String, Double> e : a.entrySet()) {
            dot += e.getValue() * b.getOrDefault(e.getKey(), 0.0);
        }
        return dot / (norm(a) * norm(b));
    }

    private static double norm(Map<String, Double> v) {
        double sum = 0;
        for (double w : v.values()) {
            sum += w * w;
        }
        return sum == 0 ? 1 : Math.sqrt(sum);
    }

    /** {@code (1 + ln tf) * (ln((1 + n) / (1 + df)) + 1)}, terms in 2 to n / 2 posts, not normalised. */
    private static Map<String, Map<String, Double>> vectors(List<PostText> corpus) {
        Set<String> stop = new HashSet<>(GeneratedCorpus.stopWords());
        Map<String, Map<String, Integer>> counts = new HashMap<>();
        Map<String, Integer> df = new HashMap<>();
        for (PostText p : corpus) {
            List<String> words = new ArrayList<>();
            String document = String.join(" ", p.title(), p.title(), p.title()) + " "
                    + (p.tags().isEmpty() ? "" : String.join(" ", p.tags()) + " " + String.join(" ", p.tags()) + " ")
                    + p.text();
            Matcher m = WORD.matcher(document.toLowerCase(Locale.ROOT));
            while (m.find()) {
                if (!"en".equals(p.language()) || !stop.contains(m.group())) {
                    words.add(m.group());
                }
            }
            Map<String, Integer> tf = new HashMap<>();
            for (int i = 0; i < words.size(); i++) {
                tf.merge(words.get(i), 1, Integer::sum);
                if (i + 1 < words.size()) {
                    tf.merge(words.get(i) + " " + words.get(i + 1), 1, Integer::sum);
                }
            }
            counts.put(p.entryId(), tf);
            tf.keySet().forEach(t -> df.merge(t, 1, Integer::sum));
        }
        int n = corpus.size();
        Map<String, Map<String, Double>> vectors = new HashMap<>();
        counts.forEach((id, tf) -> {
            Map<String, Double> v = new HashMap<>();
            tf.forEach((term, count) -> {
                int d = df.get(term);
                if (d >= 2 && d <= 0.5 * n) {
                    v.put(term, (1 + Math.log(count)) * (Math.log((1.0 + n) / (1.0 + d)) + 1));
                }
            });
            vectors.put(id, v);
        });
        return vectors;
    }
}
