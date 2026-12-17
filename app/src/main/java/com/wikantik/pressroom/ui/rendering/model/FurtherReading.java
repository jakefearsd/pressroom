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
package com.wikantik.pressroom.ui.rendering.model;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.discovery.DiscoveryEligibility;
import com.wikantik.pressroom.business.search.IndexManager;
import com.wikantik.pressroom.business.related.GeoBox;
import com.wikantik.pressroom.business.related.RelatedPicker;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.pojos.WeblogEntrySearchCriteria;
import com.wikantik.pressroom.pojos.wrapper.WeblogEntryWrapper;

/**
 * What a post page offers after the article: the nearest posts and the
 * same blog's most related ones, as {@code $model.furtherReading} (the
 * showAfterEntry macro in {@code weblog.vm}). Specs
 * {@code docs/superpowers/specs/2026-11-11-post-page-discovery-design.md}
 * and {@code 2026-11-12-patch-0-9-1-design.md} (other blogs under Nearby).
 *
 * <p>Two queries whatever the size of the blog: its newest
 * {@link #CANDIDATES} published posts, and the shared-tag counts. A post
 * older than those is never offered; it still offers the newer ones. A
 * third, bounded by a box and a row limit, asks the other blogs for posts
 * nearby, and only when the post has coordinates and its own blog left a
 * Nearby place empty.
 */
public final class FurtherReading {

    /** How many of the blog's newest posts are considered. */
    static final int CANDIDATES = 200;

    static final int NEARBY_MAX = 3;

    static final int RELATED_MAX = 3;

    static final int RELATED_BLOGS_MAX = 2;

    /** Farther than this is another trip, not "nearby". */
    static final double NEARBY_KM = 80.0;

    /** The row limit of the one read of other blogs' posts around this one. */
    static final int OTHER_BLOG_ROWS = 50;

    private static final double KM_PER_MILE = 1.609344;

    /** Countries whose road signs are in miles. */
    private static final Set<String> MILE_COUNTRIES = Set.of("US", "GB", "LR", "MM");

    /** For a page that is not a post. */
    static final FurtherReading NONE = new FurtherReading(List.of(), List.of(), List.of());

    private static final Logger log = LoggerFactory.getLogger(FurtherReading.class);

    private final List<NearbyEntry> nearby;
    private final List<WeblogEntryWrapper> related;
    private final List<WeblogEntryWrapper> relatedBlogs;

    private FurtherReading(List<NearbyEntry> nearby, List<WeblogEntryWrapper> related,
            List<WeblogEntryWrapper> relatedBlogs) {
        this.nearby = nearby;
        this.related = related;
        this.relatedBlogs = relatedBlogs;
    }

    static FurtherReading of(WeblogEntry entry, URLStrategy urls, Weblogger weblogger)
            throws WebloggerException {
        WeblogEntryManager entries = weblogger.getWeblogEntryManager();
        WeblogEntrySearchCriteria newest = WeblogEntrySearchCriteria.forWeblog(entry.getWebsite())
                .status(PubStatus.PUBLISHED)
                .until(new Date())
                .max(CANDIDATES);
        List<WeblogEntry> candidates = entries.getWeblogEntries(newest);

        boolean miles = MILE_COUNTRIES.contains(entry.getWebsite().getLocaleInstance().getCountry());
        List<RelatedPicker.Near> near = RelatedPicker.nearby(entry, candidates, NEARBY_MAX, NEARBY_KM);
        if (near.size() < NEARBY_MAX && hasPlace(entry) && showsOtherBlogs(entry)) {
            near = RelatedPicker.nearby(entry, candidates, otherBlogsPostsAround(entry, entries),
                    NEARBY_MAX, NEARBY_KM);
        }
        Set<String> shown = near.stream().map(n -> n.entry().getId()).collect(Collectors.toSet());
        Map<String, Long> sharedTags = entries.getSharedTagCounts(entry);

        List<WeblogEntry> related = relatedPosts(entry, candidates, shown, sharedTags, weblogger);
        List<WeblogEntry> fromRelatedBlogs = relatedBlogPosts(entry, shown, weblogger);

        return new FurtherReading(
                near.stream()
                        .map(n -> new NearbyEntry(WeblogEntryWrapper.wrap(n.entry(), urls, weblogger),
                                Math.round(miles ? n.km() / KM_PER_MILE : n.km()), miles,
                                !sameBlog(entry, n.entry())))
                        .toList(),
                related.stream()
                        .map(e -> WeblogEntryWrapper.wrap(e, urls, weblogger))
                        .toList(),
                fromRelatedBlogs.stream()
                        .map(e -> WeblogEntryWrapper.wrap(e, urls, weblogger))
                        .toList());
    }

    /**
     * The first {@link #RELATED_BLOGS_MAX} stored picks of related blogs that
     * are not already under Nearby (the manager has re-checked eligibility,
     * listing and whether this blog may show others). A display path: a
     * failure reading them logs a WARN and shows none, so the rest of the page
     * still renders.
     */
    private static List<WeblogEntry> relatedBlogPosts(WeblogEntry entry, Set<String> shown,
            Weblogger weblogger) {
        try {
            return weblogger.getRelatedPostsManager().picksFor(entry).stream()
                    .filter(pick -> !shown.contains(pick.getId()))
                    .limit(RELATED_BLOGS_MAX)
                    .toList();
        } catch (WebloggerException | RuntimeException e) {
            log.warn("Posts of related blogs could not be read for entry {}", entry.getId(), e);
            return List.of();
        }
    }

    /**
     * The index's picks first (what the post is about), resolved against the
     * blog's own newest published posts, which is the second check that each
     * is the same blog, published, not future and not the post itself; the
     * tag-and-category rule fills what is left.
     */
    private static List<WeblogEntry> relatedPosts(WeblogEntry entry, List<WeblogEntry> candidates,
            Set<String> shown, Map<String, Long> sharedTags, Weblogger weblogger) {
        Map<String, WeblogEntry> byId = new LinkedHashMap<>();
        for (WeblogEntry candidate : candidates) {
            byId.putIfAbsent(candidate.getId(), candidate);
        }
        List<WeblogEntry> picks = new ArrayList<>();
        IndexManager index = weblogger.getIndexManager();
        List<String> ids = index == null ? List.of() : index.moreLikeThis(entry, RELATED_MAX + shown.size());
        for (String id : ids) {
            WeblogEntry found = byId.get(id);
            if (found != null && !Objects.equals(id, entry.getId()) && !shown.contains(id)
                    && picks.stream().noneMatch(p -> p.getId().equals(id))) {
                picks.add(found);
            }
            if (picks.size() == RELATED_MAX) {
                break;
            }
        }
        if (picks.size() < RELATED_MAX) {
            Set<String> exclude = new HashSet<>(shown);
            picks.forEach(p -> exclude.add(p.getId()));
            picks.addAll(RelatedPicker.related(entry, candidates, sharedTags, exclude,
                    RELATED_MAX - picks.size()));
        }
        return picks;
    }

    private static boolean hasPlace(WeblogEntry entry) {
        return entry.getGeoLatitude() != null && entry.getGeoLongitude() != null;
    }

    /**
     * False for a blog that turned "more from the site" off: its pages show
     * no other blog's posts, under the article as in the footer.
     */
    private static boolean showsOtherBlogs(WeblogEntry entry) {
        return entry.getWebsite().mayShowOtherBlogs();
    }

    private static boolean sameBlog(WeblogEntry one, WeblogEntry other) {
        return Objects.equals(one.getWebsite().getId(), other.getWebsite().getId());
    }

    /**
     * Other blogs' posts that may be near enough: one read bounded by the box
     * around the post and by {@link #OTHER_BLOG_ROWS}, then discovery's own
     * rule for what one blog may show of another.
     */
    private static List<WeblogEntry> otherBlogsPostsAround(WeblogEntry entry, WeblogEntryManager entries)
            throws WebloggerException {
        GeoBox box = GeoBox.around(entry.getGeoLatitude(), entry.getGeoLongitude(), NEARBY_KM);
        return entries.getPublishedEntriesInBox(entry.getWebsite(), box, OTHER_BLOG_ROWS).stream()
                .filter(other -> DiscoveryEligibility.isEligible(other) && !sameBlog(entry, other))
                .toList();
    }

    /**
     * The nearest posts: the blog's own nearest first, then other blogs'
     * in the places left; empty for a post without coordinates.
     */
    public List<NearbyEntry> getNearby() {
        return nearby;
    }

    /** The most related posts, none of them already under {@link #getNearby()}. */
    public List<WeblogEntryWrapper> getRelated() {
        return related;
    }

    /**
     * Posts of the blogs this blog names as related, at most
     * {@link #RELATED_BLOGS_MAX}, none of them under {@link #getNearby()}.
     */
    public List<WeblogEntryWrapper> getRelatedBlogs() {
        return relatedBlogs;
    }

    /** A nearby post and how far it is, in the blog's own unit. */
    public static final class NearbyEntry {

        private final WeblogEntryWrapper entry;
        private final long distance;
        private final boolean miles;
        private final boolean otherBlog;

        NearbyEntry(WeblogEntryWrapper entry, long distance, boolean miles, boolean otherBlog) {
            this.entry = entry;
            this.distance = distance;
            this.miles = miles;
            this.otherBlog = otherBlog;
        }

        public WeblogEntryWrapper getEntry() {
            return entry;
        }

        /** Whole miles or kilometres, rounded; 0 means under one. */
        public long getDistance() {
            return distance;
        }

        public boolean isMiles() {
            return miles;
        }

        /** True for a post of another blog: the page names that blog and links it absolutely. */
        public boolean isOtherBlog() {
            return otherBlog;
        }
    }
}
