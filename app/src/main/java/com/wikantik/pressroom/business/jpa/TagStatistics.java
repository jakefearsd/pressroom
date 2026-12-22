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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.TypedQuery;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.TagStat;
import com.wikantik.pressroom.pojos.TagStatComparator;
import com.wikantik.pressroom.pojos.Weblog;

/**
 * Reads the tag counts {@link TagAggregateStore} keeps: how many published
 * entries carry each tag, per weblog and for the whole site.
 *
 * <p>In every method a null weblog means the site-wide counts, which are rows
 * of their own rather than a sum taken here.
 */
final class TagStatistics {

    private static final String ORDER_BY_COUNT = " GROUP BY w.name, w.total ORDER BY w.total DESC, w.name";

    private static final String ORDER_BY_NAME = " GROUP BY w.name, w.total ORDER BY w.name";

    /** Tag clouds draw tags in this many sizes; intensities run from 1 to this. */
    private static final int INTENSITY_LEVELS = 5;

    /** Keeps the scale from dividing by zero when every tag is used equally often. */
    private static final double SMALLEST_SPREAD = .01;

    /** Stretches the scale a little, so that the most used tag lands inside the top level and not above it. */
    private static final double SPREAD_MARGIN = 1.0001;

    private static final Comparator<TagStat> BY_NAME = new TagStatComparator();

    /** Most used first; equally used ones by name, as the query that cut the list ordered them. */
    private static final Comparator<TagStat> BY_COUNT =
            Comparator.comparingInt(TagStat::getCount).reversed().thenComparing(TagStat::getName);

    private final JPAPersistenceStrategy strategy;

    TagStatistics(JPAPersistenceStrategy strategy) {
        this.strategy = strategy;
    }

    /**
     * The most used tags, listed by name, each with an intensity for a tag cloud.
     *
     * @param usedSince only tags used since then; null for any time
     * @param limit the most tags to return; -1 for all
     */
    List<TagStat> mostUsed(Weblog weblog, Date usedSince, int offset, int limit) throws WebloggerException {
        JpqlParameters params = new JpqlParameters();
        StringBuilder jpql = countsOf(weblog, params);
        params.andIf(jpql, " AND w.lastUsed >= ", usedSince == null ? null : new Timestamp(usedSince.getTime()));
        List<TagStat> tags = read(jpql.append(ORDER_BY_COUNT), params, offset, limit);
        setIntensities(tags);
        // The query had to order by count to find the most used.
        tags.sort(BY_NAME);
        return tags;
    }

    /**
     * Every tag, with its count.
     *
     * @param sortBy {@code "count"} for the most used first; anything else, null included, sorts by name
     * @param startsWith only tags beginning with this; null or empty for any
     * @param limit the most tags to return; -1 for all
     */
    List<TagStat> list(Weblog weblog, String sortBy, String startsWith, int offset, int limit)
            throws WebloggerException {
        boolean mostUsedFirst = "count".equals(sortBy);
        JpqlParameters params = new JpqlParameters();
        StringBuilder jpql = countsOf(weblog, params);
        if (startsWith != null && !startsWith.isEmpty()) {
            // An underscore is legal in a tag, and a wildcard in LIKE.
            jpql.append(" AND w.name LIKE ").append(params.bind(JpqlParameters.likeLiteral(startsWith) + '%'))
                    .append(JpqlParameters.LIKE_ESCAPE);
        }
        List<TagStat> tags = read(jpql.append(mostUsedFirst ? ORDER_BY_COUNT : ORDER_BY_NAME), params, offset, limit);
        // Sorted again here because the database's collation orders names differently.
        tags.sort(mostUsedFirst ? BY_COUNT : BY_NAME);
        return tags;
    }

    /**
     * Whether each of the tags is used by some published entry, not
     * necessarily the same one. False for no tags.
     */
    boolean allInUse(Collection<String> tags, Weblog weblog) throws WebloggerException {
        if (tags == null || tags.isEmpty()) {
            return false;
        }
        // A url may name a tag twice (/tags/a+a); it is one tag to find.
        Set<String> names = new LinkedHashSet<>(tags);
        JpqlParameters params = new JpqlParameters();
        String jpql = "SELECT COUNT(DISTINCT w.name) FROM WeblogEntryTagAggregate w WHERE "
                + scope(weblog, params) + " AND w.name IN (" + params.bindAll(names) + ')';
        TypedQuery<Long> query = strategy.getDynamicQuery(jpql, Long.class);
        params.setOn(query);
        return query.getSingleResult() == names.size();
    }

    private static StringBuilder countsOf(Weblog weblog, JpqlParameters params) {
        return new StringBuilder("SELECT w.name, SUM(w.total) FROM WeblogEntryTagAggregate w WHERE ")
                .append(scope(weblog, params));
    }

    private static String scope(Weblog weblog, JpqlParameters params) {
        return weblog == null ? "w.weblog IS NULL" : "w.weblog = " + params.bind(weblog);
    }

    private List<TagStat> read(StringBuilder jpql, JpqlParameters params, int offset, int limit)
            throws WebloggerException {
        TypedQuery<Object[]> query = strategy.getDynamicQuery(jpql.toString(), Object[].class);
        params.setOn(query);
        JpqlParameters.page(query, offset, limit);
        List<TagStat> tags = new ArrayList<>();
        for (Object[] row : query.getResultList()) {
            TagStat tag = new TagStat();
            tag.setName((String) row[0]);
            tag.setCount(((Number) row[1]).intValue());
            tags.add(tag);
        }
        return tags;
    }

    /**
     * Places each tag between the least used (1) and the most used
     * ({@value #INTENSITY_LEVELS}) of the list. On a logarithmic scale: a few
     * tags are usually used far more than the rest, which a linear one would
     * squash together at the bottom.
     */
    private static void setIntensities(List<TagStat> tags) {
        if (tags.isEmpty()) {
            return;
        }
        double lowest = Double.POSITIVE_INFINITY;
        double highest = Double.NEGATIVE_INFINITY;
        for (TagStat tag : tags) {
            double weight = Math.log(1 + tag.getCount());
            lowest = Math.min(lowest, weight);
            highest = Math.max(highest, weight);
        }
        double spread = Math.max(SMALLEST_SPREAD, highest - lowest) * SPREAD_MARGIN;
        for (TagStat tag : tags) {
            double position = (Math.log(1 + tag.getCount()) - lowest) / spread;
            tag.setIntensity((int) (1 + Math.floor(INTENSITY_LEVELS * position)));
        }
    }
}
