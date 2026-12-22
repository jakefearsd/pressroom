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
package com.wikantik.pressroom.business.discovery;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;

import com.wikantik.pressroom.pojos.Weblog;

/**
 * One generation's candidates and scores, indexed for selection, plus the
 * selections already computed from it. Immutable apart from those memos,
 * which are filled at most once per key.
 */
final class DiscoverySnapshot {

    /** Random picks of content published this recently weigh double. */
    private static final Duration RECENT = Duration.ofDays(30);
    private static final double RECENT_BOOST = 2.0;

    private static final int SEED_MULTIPLIER = 31;

    record CardIds(String weblogId, List<String> entryIds) {
    }

    record FrontPageIds(String headline, List<String> popular, List<CardIds> cards,
            List<String> different, List<String> allBlogs, List<String> latest, List<String> activeBlogs) {
    }

    final long generation;
    final Instant recentSince;
    final List<DiscoveryCandidate> pool;
    final Map<String, Long> scores;
    /** Scored candidates, highest first. */
    final List<DiscoveryCandidate> ranked;
    final DiscoveryCandidate newest;
    /** Every candidate, newest first. */
    final List<DiscoveryCandidate> newestFirst;
    final Map<String, List<DiscoveryCandidate>> poolByWeblog;
    final Map<String, List<DiscoveryCandidate>> rankedByWeblog;
    final Map<String, Long> weblogScores;
    /** Weblogs with a score, highest first. */
    final List<String> rankedWeblogs;
    final List<String> weblogsWithEntries;
    /** Every eligible weblog, with or without entries. */
    final List<String> weblogIds;

    final AtomicReference<FrontPageIds> frontPage = new AtomicReference<>();
    final ConcurrentMap<String, List<String>> moreFromSite = new ConcurrentHashMap<>();

    DiscoverySnapshot(long generation, Instant builtAt, List<DiscoveryCandidate> candidates,
            List<Weblog> weblogs, Map<String, Long> scores) {
        this.generation = generation;
        this.recentSince = builtAt.minus(RECENT);
        Set<String> eligibleWeblogs = new HashSet<>();
        List<String> weblogIdList = new ArrayList<>();
        for (Weblog weblog : weblogs) {
            if (DiscoveryEligibility.isEligible(weblog) && eligibleWeblogs.add(weblog.getId())) {
                weblogIdList.add(weblog.getId());
            }
        }
        this.weblogIds = List.copyOf(weblogIdList);

        List<DiscoveryCandidate> eligible = new ArrayList<>();
        for (DiscoveryCandidate c : candidates) {
            if (eligibleWeblogs.contains(c.weblogId())) {
                eligible.add(c);
            }
        }
        eligible.sort(Comparator.comparing(DiscoveryCandidate::entryId));
        this.pool = List.copyOf(eligible);

        Map<String, Long> kept = new HashMap<>();
        for (DiscoveryCandidate c : pool) {
            Long score = scores.get(c.entryId());
            if (score != null && score > 0) {
                kept.put(c.entryId(), score);
            }
        }
        this.scores = Map.copyOf(kept);

        Comparator<DiscoveryCandidate> byNewest = Comparator.comparing(DiscoveryCandidate::pubTime,
                Comparator.nullsLast(Comparator.reverseOrder()));
        this.ranked = pool.stream().filter(c -> this.scores.containsKey(c.entryId()))
                .sorted(Comparator.comparingLong((DiscoveryCandidate c) -> score(c)).reversed()
                        .thenComparing(byNewest).thenComparing(DiscoveryCandidate::entryId))
                .toList();
        this.newestFirst = pool.stream()
                .sorted(byNewest.thenComparing(DiscoveryCandidate::entryId)).toList();
        this.newest = this.newestFirst.isEmpty() ? null : this.newestFirst.get(0);

        Map<String, List<DiscoveryCandidate>> byWeblog = new HashMap<>();
        for (DiscoveryCandidate c : pool) {
            byWeblog.computeIfAbsent(c.weblogId(), k -> new ArrayList<>()).add(c);
        }
        Map<String, List<DiscoveryCandidate>> rankedBy = new HashMap<>();
        for (DiscoveryCandidate c : ranked) {
            rankedBy.computeIfAbsent(c.weblogId(), k -> new ArrayList<>()).add(c);
        }
        this.poolByWeblog = copyOfLists(byWeblog);
        this.rankedByWeblog = copyOfLists(rankedBy);

        Map<String, Long> blogTotals = new HashMap<>();
        for (DiscoveryCandidate c : ranked) {
            blogTotals.merge(c.weblogId(), score(c), Long::sum);
        }
        this.weblogScores = Map.copyOf(blogTotals);
        this.rankedWeblogs = weblogIds.stream().filter(weblogScores::containsKey)
                .sorted(Comparator.<String, Long>comparing(weblogScores::get).reversed()
                        .thenComparing(Comparator.naturalOrder()))
                .toList();
        this.weblogsWithEntries = weblogIds.stream().filter(poolByWeblog::containsKey).toList();
    }

    private static Map<String, List<DiscoveryCandidate>> copyOfLists(Map<String, List<DiscoveryCandidate>> map) {
        Map<String, List<DiscoveryCandidate>> copy = new HashMap<>();
        map.forEach((key, value) -> copy.put(key, List.copyOf(value)));
        return Map.copyOf(copy);
    }

    long score(DiscoveryCandidate c) {
        return scores.getOrDefault(c.entryId(), 0L);
    }

    int scoredEntries() {
        return scores.size();
    }

    /** Random picks lean toward less-read and recent content. */
    double weight(DiscoveryCandidate c) {
        double weight = 1.0 / (1 + score(c));
        return c.pubTime() != null && c.pubTime().isAfter(recentSince) ? weight * RECENT_BOOST : weight;
    }

    double blogWeight(String weblogId) {
        return 1.0 / (1 + weblogScores.getOrDefault(weblogId, 0L));
    }

    @SuppressFBWarnings(
            value = "PREDICTABLE_RANDOM",
            justification = "Predictable on purpose: the seed is the snapshot generation, so a "
                    + "section's random picks are the same on every request until the next "
                    + "rebuild (spec, \"Reshuffle cadence\"). Nothing secret is drawn.")
    Random random(int salt) {
        return new Random(generation * SEED_MULTIPLIER + salt);
    }
}
