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

import java.util.List;

import jakarta.persistence.TypedQuery;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;

/**
 * Finds the published entry before or after another in its weblog.
 *
 * <p>Chronological order is (pubTime, id): entries sharing a publication time
 * (an import, a batch) are neighbours of one another, not skipped.
 */
final class EntryNeighbours {

    /** Which way to look, and so how to compare with the current entry and which match is nearest. */
    enum Direction {
        /** The nearest newer entry. */
        NEXT(">", "ASC"),
        /** The nearest older entry. */
        PREVIOUS("<", "DESC");

        private final String comparison;
        private final String nearestFirst;

        Direction(String comparison, String nearestFirst) {
            this.comparison = comparison;
            this.nearestFirst = nearestFirst;
        }
    }

    private EntryNeighbours() {
    }

    /**
     * @param category only entries in this category; null for any
     * @param locale only entries whose locale starts with this; null for any
     * @return the neighbour, or null at that end of the weblog
     */
    static WeblogEntry find(JPAPersistenceStrategy strategy, WeblogEntry current, WeblogCategory category,
            String locale, Direction direction) throws WebloggerException {
        JpqlParameters params = new JpqlParameters();
        StringBuilder jpql = new StringBuilder(256);
        jpql.append("SELECT e FROM WeblogEntry e WHERE e.website = ").append(params.bind(current.getWebsite()))
                .append(" AND e.status = ").append(params.bind(PubStatus.PUBLISHED));

        // A draft being previewed has no publication time. Its predecessor is
        // then the newest published entry, which leaving the condition out
        // finds; it has no successor, and comparing with null matches none.
        if (direction == Direction.NEXT || current.getPubTime() != null) {
            String pubTime = params.bind(current.getPubTime());
            String id = params.bind(current.getId());
            jpql.append(" AND (e.pubTime ").append(direction.comparison).append(' ').append(pubTime)
                    .append(" OR (e.pubTime = ").append(pubTime)
                    .append(" AND e.id ").append(direction.comparison).append(' ').append(id).append("))");
        }
        params.andIf(jpql, " AND e.category = ", category);
        params.andIf(jpql, " AND e.locale LIKE ", locale == null ? null : locale + '%');
        jpql.append(" ORDER BY e.pubTime ").append(direction.nearestFirst)
                .append(", e.id ").append(direction.nearestFirst);

        TypedQuery<WeblogEntry> query = strategy.getDynamicQuery(jpql.toString(), WeblogEntry.class);
        params.setOn(query);
        query.setMaxResults(1);
        List<WeblogEntry> nearest = query.getResultList();
        return nearest.isEmpty() ? null : nearest.get(0);
    }
}
