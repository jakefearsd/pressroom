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

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.discovery.DiscoveryEligibility;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;

import java.util.List;

/**
 * The posts of related blogs offered under each post (spec 2026-12-17,
 * "Related blogs"): chosen in the background by a {@link SimilarityScorer} and
 * the {@link MutualMatcher}, stored, and read back by a page render with one
 * indexed read. Nobody chooses or approves a pick.
 */
public interface RelatedPostsManager {

    /**
     * The scheduled match: matches now, on the calling (background) thread,
     * never a request thread. Returns false at once when another match is
     * running; that one ends with a discovery refresh if it changes picks.
     * Skips the work when no eligible post, listing, language or scorer
     * setting has changed since the last match it stored. A failure keeps the
     * last picks, is logged and recorded ({@link #getLastRun()}), and is never
     * taken for "no matches". Throws nothing but an {@link Error}, which is
     * recorded the same way first.
     *
     * @return true when the stored picks changed
     */
    boolean match();

    /**
     * Queues a match on the background pool and returns at once; a match that
     * changed any pick ends with a discovery refresh, which expires the cached
     * pages. Requests made while one is queued and has not yet read any post
     * (it may be waiting for a running match) coalesce into it; a request made
     * after that queues another. A queued match waits for a running one rather
     * than skipping.
     */
    void requestMatch();

    /**
     * The stored picks for {@code entry}, best first, that a page may still
     * show: still eligible ({@code DiscoveryEligibility}) and on a blog the
     * entry's blog still lists. Empty when the entry's blog may not show other
     * blogs ({@code Weblog.mayShowOtherBlogs()}) or lists none. Each pick is
     * judged by {@link #mayShow(Weblog, WeblogEntry)}.
     */
    List<WeblogEntry> picksFor(WeblogEntry entry) throws WebloggerException;

    /**
     * Whether {@code weblog}'s pages may still show the stored pick {@code match}: the weblog may
     * show other blogs, the match is still eligible ({@code DiscoveryEligibility}), and its blog is
     * still listed. The one rule for every reader of the picks (pages and the owner's list alike),
     * so neither shows what the other leaves out.
     */
    static boolean mayShow(Weblog weblog, WeblogEntry match) {
        return weblog.mayShowOtherBlogs() && DiscoveryEligibility.isEligible(match)
                && weblog.getRelatedWeblogIds().contains(match.getWebsite().getId());
    }

    /** The stored picks of {@code weblog}'s posts: newest post first, then by position. */
    List<StoredPick> getPicks(Weblog weblog, int offset, int limit) throws WebloggerException;

    /** How many picks are stored for {@code weblog}'s posts. */
    int countPicks(Weblog weblog) throws WebloggerException;

    /**
     * How the last match that did work went (one that found nothing changed records nothing);
     * {@link RelatedRun#NEVER_RUN} before the first.
     */
    RelatedRun getLastRun() throws WebloggerException;
}
