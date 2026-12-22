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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Chooses what the front page and the "more from the site" rail show, from one
 * {@link DiscoverySnapshot}, as entry and weblog ids. Pure: the same snapshot gives the same
 * ids, because every random draw is seeded by the snapshot's generation and a salt per section,
 * so sections draw independently and the picks hold until the next rebuild. The ids are
 * resolved to entities, and checked for eligibility again, by {@link FrontPageResolver}.
 */
final class FrontPagePicker {

    /** Section sizes: fixed numbers, not settings (spec, "Front page"). */
    static final int POPULAR_SLOTS = 5;
    /**
     * The most posts of one blog among the popular picks, so one busy blog
     * does not fill the rail; relaxed only when the other blogs run out.
     */
    static final int POPULAR_PER_BLOG = 2;
    static final int BLOG_CARDS = 3;
    static final int CARD_ENTRIES = 3;
    static final int DIFFERENT_SLOTS = 3;
    /** The front page's Latest (spec 2026-11-03-front-page-redesign-design.md). */
    static final int LATEST_SLOTS = 8;
    /**
     * The sidebar's "Recently updated" blogs: few enough that the sticky
     * sidebar stays shorter than the screen however many blogs the site has.
     */
    static final int ACTIVE_BLOGS = 5;

    /** "Something different" is all random. */
    private static final int ALL_RANDOM = 100;

    /** Seed salts, one per section, so sections draw independently. */
    private static final int SALT_POPULAR = 1;
    private static final int SALT_BLOGS = 2;
    private static final int SALT_CARD_ENTRIES = 3;
    private static final int SALT_DIFFERENT = 4;

    private FrontPagePicker() {
        // static use only
    }

    static DiscoverySnapshot.FrontPageIds pick(DiscoverySnapshot s) {
        int share = DiscoverySettings.sharePercent();
        Set<DiscoveryCandidate> taken = new HashSet<>();

        // promoted first: the promotion project fills slots here, before ranking

        DiscoveryCandidate headline = s.ranked.isEmpty() ? s.newest : s.ranked.get(0);
        if (headline != null) {
            taken.add(headline);
        }
        // at most POPULAR_PER_BLOG of one blog; the headline sits beside the rail, so its blog starts at one
        Map<String, Integer> besideTheRail = headline == null ? Map.of() : Map.of(headline.weblogId(), 1);
        List<DiscoveryCandidate> popular = SlotFill.of(s.ranked, s.pool)
                .slots(POPULAR_SLOTS).sharePercent(share).weight(s::weight)
                .capPerGroup(DiscoveryCandidate::weblogId, POPULAR_PER_BLOG, besideTheRail)
                .into(taken, s.random(SALT_POPULAR));

        List<String> cardWeblogs = SlotFill.of(
                withUntaken(s, s.rankedWeblogs, taken), withUntaken(s, s.weblogsWithEntries, taken))
                .slots(BLOG_CARDS).sharePercent(share).weight(s::blogWeight)
                .into(new HashSet<>(), s.random(SALT_BLOGS));
        Random cardRandom = s.random(SALT_CARD_ENTRIES);
        List<DiscoverySnapshot.CardIds> cards = new ArrayList<>();
        for (String weblogId : cardWeblogs) {
            List<DiscoveryCandidate> entries = SlotFill.of(
                    s.rankedByWeblog.getOrDefault(weblogId, List.of()),
                    s.poolByWeblog.getOrDefault(weblogId, List.of()))
                    .slots(CARD_ENTRIES).sharePercent(share).weight(s::weight)
                    .into(taken, cardRandom);
            cards.add(new DiscoverySnapshot.CardIds(weblogId, entryIds(entries)));
        }

        List<DiscoveryCandidate> different = SlotFill.of(List.<DiscoveryCandidate>of(), s.pool)
                .slots(DIFFERENT_SLOTS).sharePercent(ALL_RANDOM).weight(s::weight)
                .into(taken, s.random(SALT_DIFFERENT));

        // Latest last: the newest posts nothing above took, so it never
        // changes what the other sections show; on a small site it may be empty.
        List<DiscoveryCandidate> latest = new ArrayList<>();
        for (DiscoveryCandidate c : s.newestFirst) {
            if (latest.size() == LATEST_SLOTS) {
                break;
            }
            if (!taken.contains(c)) {
                latest.add(c);
            }
        }

        return new DiscoverySnapshot.FrontPageIds(headline == null ? null : headline.entryId(), entryIds(popular), cards,
                entryIds(different), s.weblogIds, entryIds(latest), activeWeblogs(s));
    }

    /** The weblogs with the newest posts, newest first: each one's newest post decides its place. */
    private static List<String> activeWeblogs(DiscoverySnapshot s) {
        Set<String> active = new LinkedHashSet<>();
        for (DiscoveryCandidate c : s.newestFirst) {
            if (active.size() == ACTIVE_BLOGS) {
                break;
            }
            active.add(c.weblogId());
        }
        return List.copyOf(active);
    }

    /** The weblogs among {@code weblogIds} that still have an entry no section has taken. */
    private static List<String> withUntaken(DiscoverySnapshot s, List<String> weblogIds, Set<DiscoveryCandidate> taken) {
        List<String> result = new ArrayList<>();
        for (String weblogId : weblogIds) {
            for (DiscoveryCandidate c : s.poolByWeblog.getOrDefault(weblogId, List.of())) {
                if (!taken.contains(c)) {
                    result.add(weblogId);
                    break;
                }
            }
        }
        return result;
    }

    static List<String> moreFromSite(DiscoverySnapshot s, String excluded, int count) {
        List<DiscoveryCandidate> ranked = new ArrayList<>();
        for (DiscoveryCandidate c : s.ranked) {
            if (!c.weblogId().equals(excluded)) {
                ranked.add(c);
            }
        }
        List<DiscoveryCandidate> pool = new ArrayList<>();
        for (DiscoveryCandidate c : s.pool) {
            if (!c.weblogId().equals(excluded)) {
                pool.add(c);
            }
        }
        int salt = excluded == null ? 0 : excluded.hashCode();
        return entryIds(SlotFill.of(ranked, pool)
                .slots(count).sharePercent(DiscoverySettings.sharePercent()).weight(s::weight)
                .into(new HashSet<>(), s.random(salt)));
    }

    private static List<String> entryIds(List<DiscoveryCandidate> candidates) {
        return candidates.stream().map(DiscoveryCandidate::entryId).toList();
    }
}
