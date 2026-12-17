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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The mutual rule of spec 2026-12-17, "Choosing posts". For a post P of blog A,
 * over the posts of the blogs A lists, a candidate Q of blog B is kept only if Q
 * is among P's three best matches in B <em>and</em> P is among Q's three best in
 * A: a test of fit, not consent, so B need not list A. Only same-language pairs
 * count, and a score below the scorer's minimum or at or above its duplicate limit
 * is dropped before anything is ranked. The five best survivors over all the
 * listed blogs are kept, best first; ties go to the newer post, then the lower id.
 *
 * <p>Pure: the scorer decides what a score means, and its own thresholds apply.
 */
public final class MutualMatcher {

    /** Posts a blog may offer from each listed blog, in both directions. */
    private static final int RANK = 3;
    /** Posts stored for one post, over all the listed blogs. */
    private static final int KEPT = 5;

    /** A chosen post and the score that chose it. */
    public record Pick(String entryId, double score) {
    }

    private MutualMatcher() {
    }

    /**
     * @param relatedByWeblog weblog id to the weblog ids it lists
     * @return entry id to its picks, best first; a post with no pick is absent
     * @throws ScorerUnavailableException when the scorer cannot run; nothing is returned
     */
    public static Map<String, List<Pick>> match(List<PostText> corpus,
            Map<String, Set<String>> relatedByWeblog, SimilarityScorer scorer)
            throws ScorerUnavailableException {
        Similarities sims = scorer.score(corpus);
        Map<String, List<PostText>> byWeblog = new HashMap<>();
        for (PostText post : corpus) {
            byWeblog.computeIfAbsent(post.weblogId(), k -> new ArrayList<>()).add(post);
        }
        Ranker ranker = new Ranker(sims, scorer);
        Map<String, List<Pick>> result = new LinkedHashMap<>();
        relatedByWeblog.forEach((weblogId, listed) -> {
            for (PostText post : byWeblog.getOrDefault(weblogId, List.of())) {
                List<Candidate> kept = new ArrayList<>();
                for (String otherId : listed) {
                    if (!otherId.equals(weblogId)) {
                        kept.addAll(mutual(post, otherId, weblogId, byWeblog, ranker));
                    }
                }
                kept.sort(ranker.order());
                if (!kept.isEmpty()) {
                    result.put(post.entryId(), kept.stream().limit(KEPT)
                            .map(c -> new Pick(c.post().entryId(), c.score())).toList());
                }
            }
        });
        return result;
    }

    private static List<Candidate> mutual(PostText post, String theirs, String mine,
            Map<String, List<PostText>> byWeblog, Ranker ranker) {
        List<Candidate> kept = new ArrayList<>();
        for (Candidate candidate : ranker.top(post, theirs, byWeblog)) {
            boolean returned = ranker.top(candidate.post(), mine, byWeblog).stream()
                    .anyMatch(c -> c.post().entryId().equals(post.entryId()));
            if (returned) {
                kept.add(candidate);
            }
        }
        return kept;
    }

    private record Candidate(PostText post, double score) {
    }

    /**
     * Scores, eligibility and the order of candidates, for one scorer. Each
     * post's ranking within a blog is worked out once and kept for the match:
     * a post is the candidate of many posts, and ranking it again for each took
     * most of a large match's time.
     */
    private static final class Ranker {
        private final Similarities sims;
        private final double min;
        private final double duplicate;
        /** Entry id, then weblog id, to that post's best posts in that blog. */
        private final Map<String, Map<String, List<Candidate>>> rankings = new HashMap<>();
        private final Comparator<Candidate> order = Comparator
                .comparingDouble(Candidate::score).reversed()
                .thenComparing((Candidate c) -> c.post().published(), Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(c -> c.post().entryId());

        Ranker(Similarities sims, SimilarityScorer scorer) {
            this.sims = sims;
            this.min = scorer.minScore();
            this.duplicate = scorer.duplicateScore();
        }

        Comparator<Candidate> order() {
            return order;
        }

        /** The best {@value #RANK} posts of blog {@code weblogId} for {@code from}, after the cuts. */
        List<Candidate> top(PostText from, String weblogId, Map<String, List<PostText>> byWeblog) {
            return rankings.computeIfAbsent(from.entryId(), k -> new HashMap<>())
                    .computeIfAbsent(weblogId, k -> rank(from, byWeblog.getOrDefault(weblogId, List.of())));
        }

        private List<Candidate> rank(PostText from, List<PostText> pool) {
            List<Candidate> ranked = new ArrayList<>();
            for (PostText other : pool) {
                if (Objects.equals(from.language(), other.language())) {
                    double score = sims.between(from.entryId(), other.entryId());
                    if (score >= min && score < duplicate) {
                        ranked.add(new Candidate(other, score));
                    }
                }
            }
            ranked.sort(order);
            return ranked.stream().limit(RANK).toList();
        }
    }
}
