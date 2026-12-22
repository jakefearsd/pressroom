/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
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

package com.wikantik.pressroom.business.jpa;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.BlogStanding;
import com.wikantik.pressroom.business.SitemapEntry;
import com.wikantik.pressroom.business.discovery.DiscoveryCandidate;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.pojos.WeblogEntryTag;

/**
 * Queries that answer with a few columns or a count, never with entries. They
 * cover a whole weblog or the whole site, where loading each entry, its text
 * included, to read three fields would be far too much.
 */
final class EntryProjections {

    /**
     * Native, because the featured image is a bare id column with no mapped
     * relationship to join through, and one query must answer the whole
     * sitemap. A private folder's image is left out. The ordering is served by
     * {@code we_combo2_idx}, with the id to keep entries published in the same
     * instant in a stable order.
     */
    private static final String SITEMAP_ENTRIES =
            "SELECT e.anchor, e.pubtime, e.updatetime, e.noindex,"
            + " CASE WHEN d.is_private THEN NULL ELSE m.id END,"
            + " e.canonical_url"
            + " FROM weblogentry e"
            + " LEFT JOIN pressroom_mediafile m ON m.id = e.featured_image_id"
            + " LEFT JOIN pressroom_mediafiledir d ON d.id = m.directoryid"
            + " WHERE e.websiteid = ?1 AND e.status = ?2"
            + " ORDER BY e.pubtime DESC, e.id"
            + " LIMIT ?3";

    /**
     * The discovery candidates: the four columns the picker needs, never an
     * entity. The weblog conditions repeat {@code getWeblogs(TRUE, TRUE, ...)}
     * (visible, active, not the site space) so one query answers for the
     * whole site.
     */
    private static final String DISCOVERY_CANDIDATES =
            "SELECT e.id, e.website.id, e.anchor, e.pubTime FROM WeblogEntry e"
            + " WHERE e.status = ?1 AND (e.noindex IS NULL OR e.noindex = ?2)"
            + " AND e.website.visible = ?3 AND e.website.active = ?3 AND e.website.siteSpace = ?2";

    private static final String PUBLISHED_COUNTS =
            "SELECT e.website.id, COUNT(e) FROM WeblogEntry e WHERE e.status = ?1 GROUP BY e.website.id";

    private static final String SHARED_TAG_COUNTS =
            "SELECT t.weblogEntry.id, COUNT(t) FROM WeblogEntryTag t"
            + " WHERE t.weblog = ?1 AND t.name IN ?2 GROUP BY t.weblogEntry.id";

    private static final String BLOG_STANDING =
            "SELECT COUNT(e), MAX(e.pubTime) FROM WeblogEntry e"
            + " WHERE e.website = ?1 AND e.status = ?2 AND e.pubTime <= ?3";

    private final JPAPersistenceStrategy strategy;

    EntryProjections(JPAPersistenceStrategy strategy) {
        this.strategy = strategy;
    }

    /** What the sitemap says of each published entry, newest first. */
    List<SitemapEntry> sitemapEntries(Weblog weblog, int maxResults) throws WebloggerException {
        List<?> rows = strategy.getNativeQuery(SITEMAP_ENTRIES)
                .setParameter(1, weblog.getId())
                .setParameter(2, PubStatus.PUBLISHED.name())
                .setParameter(3, maxResults)
                .getResultList();
        List<SitemapEntry> entries = new ArrayList<>(rows.size());
        for (Object row : rows) {
            Object[] columns = (Object[]) row;
            entries.add(new SitemapEntry(
                    (String) columns[0],
                    instant(columns[1]),
                    instant(columns[2]),
                    Boolean.TRUE.equals(columns[3]),
                    (String) columns[4],
                    (String) columns[5]));
        }
        return entries;
    }

    /** Every published entry on the site that discovery may offer a reader. */
    List<DiscoveryCandidate> discoveryCandidates() throws WebloggerException {
        List<Object[]> rows = strategy.getDynamicQuery(DISCOVERY_CANDIDATES, Object[].class)
                .setParameter(1, PubStatus.PUBLISHED)
                .setParameter(2, Boolean.FALSE)
                .setParameter(3, Boolean.TRUE)
                .getResultList();
        List<DiscoveryCandidate> candidates = new ArrayList<>(rows.size());
        for (Object[] columns : rows) {
            candidates.add(new DiscoveryCandidate(
                    (String) columns[0],
                    (String) columns[1],
                    (String) columns[2],
                    instant(columns[3])));
        }
        return candidates;
    }

    /** Published entries per weblog, by weblog id; a weblog with none is absent. */
    Map<String, Long> publishedCountsByWeblog() throws WebloggerException {
        return countsById(strategy.getDynamicQuery(PUBLISHED_COUNTS, Object[].class)
                .setParameter(1, PubStatus.PUBLISHED)
                .getResultList());
    }

    /**
     * How many of {@code entry}'s tags each entry of its weblog shares, by
     * entry id; one that shares none is absent, and {@code entry} itself is
     * counted like any other.
     */
    Map<String, Long> sharedTagCounts(WeblogEntry entry) throws WebloggerException {
        List<String> names = entry.getTags().stream().map(WeblogEntryTag::getName).toList();
        if (names.isEmpty()) {
            return Map.of();
        }
        return countsById(strategy.getDynamicQuery(SHARED_TAG_COUNTS, Object[].class)
                .setParameter(1, entry.getWebsite())
                .setParameter(2, names)
                .getResultList());
    }

    /** How many entries the weblog had published by {@code asOf}, and when the last of them was. */
    BlogStanding blogStanding(Weblog weblog, Date asOf) throws WebloggerException {
        Object[] row = strategy.getDynamicQuery(BLOG_STANDING, Object[].class)
                .setParameter(1, weblog)
                .setParameter(2, PubStatus.PUBLISHED)
                .setParameter(3, new Timestamp(asOf.getTime()))
                .getSingleResult();
        return new BlogStanding(((Number) row[0]).longValue(), (Date) row[1]);
    }

    /** Reads (id, count) rows into a map. */
    private static Map<String, Long> countsById(List<Object[]> rows) {
        Map<String, Long> counts = new HashMap<>();
        for (Object[] columns : rows) {
            counts.put((String) columns[0], ((Number) columns[1]).longValue());
        }
        return counts;
    }

    private static Instant instant(Object timestamp) {
        return timestamp == null ? null : ((Date) timestamp).toInstant();
    }
}
