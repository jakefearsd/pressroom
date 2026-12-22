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
import java.util.Date;
import java.util.List;
import java.util.StringJoiner;

import jakarta.persistence.TypedQuery;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.text.StringEscapeUtils;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.pojos.WeblogEntrySearchCriteria;

/**
 * Builds the JPQL for a {@link WeblogEntrySearchCriteria}: one method per
 * dimension of the search, each adding its condition or, when the criteria do
 * not ask for it, nothing.
 *
 * <p>Leaving a condition out widens the answer, so each method decides that
 * for itself: a dimension that was asked for with an unusable value must match
 * no entry, never every entry.
 */
final class EntrySearchQuery {

    private final WeblogEntrySearchCriteria criteria;
    private final JpqlParameters params = new JpqlParameters();
    private final List<String> conditions = new ArrayList<>();

    private EntrySearchQuery(WeblogEntrySearchCriteria criteria) {
        this.criteria = criteria;
    }

    /**
     * The query, its parameters set but not yet paged.
     *
     * @param category the category the criteria name, already looked up; null when they name none
     */
    static TypedQuery<WeblogEntry> create(JPAPersistenceStrategy strategy, WeblogEntrySearchCriteria criteria,
            WeblogCategory category) throws WebloggerException {
        EntrySearchQuery search = new EntrySearchQuery(criteria);
        search.addTags();
        search.addWeblogScope();
        search.addAuthor();
        search.addPublicationDates();
        search.addCategory(category);
        search.addStatus();
        search.addPinned();
        search.addLocale();
        search.addText();
        TypedQuery<WeblogEntry> query = strategy.getDynamicQuery(
                "SELECT e FROM WeblogEntry e WHERE " + String.join(" AND ", search.conditions)
                        + search.orderClause(), WeblogEntry.class);
        search.params.setOn(query);
        return query;
    }

    /**
     * The entry carries any of the tags. EXISTS, not a join on e.tags: a join
     * yields one row per matching tag, so an entry carrying two of the tags
     * would be listed twice, and the duplicates count against the page size.
     */
    private void addTags() {
        if (criteria.getTags() == null || criteria.getTags().isEmpty()) {
            return;
        }
        StringJoiner anyTag = new StringJoiner(" OR ");
        for (String tag : criteria.getTags()) {
            anyTag.add("t.name = " + params.bind(tag));
        }
        conditions.add("EXISTS (SELECT t FROM WeblogEntryTag t WHERE t.weblogEntry = e AND (" + anyTag + "))");
    }

    /** One weblog, or every visible one; {@code listedOnly} narrows the latter to the community's listings. */
    private void addWeblogScope() {
        if (criteria.getWeblog() != null) {
            conditions.add("e.website.id = " + params.bind(criteria.getWeblog().getId()));
            return;
        }
        conditions.add("e.website.visible = " + params.bind(Boolean.TRUE));
        if (criteria.isListedOnly()) {
            // The same rule as EntryProjections.DISCOVERY_CANDIDATES: listed
            // blogs, not the site space, not noindex.
            conditions.add("e.website.active = " + params.bind(Boolean.TRUE));
            conditions.add("e.website.siteSpace = " + params.bind(Boolean.FALSE));
            conditions.add("(e.noindex IS NULL OR e.noindex = " + params.bind(Boolean.FALSE) + ")");
        }
    }

    /** Bound even when the user has no name: that matches no entry, rather than every author's. */
    private void addAuthor() {
        if (criteria.getUser() != null) {
            conditions.add("e.creatorUserName = " + params.bind(criteria.getUser().getUserName()));
        }
    }

    private void addPublicationDates() {
        if (criteria.getStartDate() != null) {
            conditions.add("e.pubTime >= " + params.bind(timestamp(criteria.getStartDate())));
        }
        if (criteria.getEndDate() != null) {
            conditions.add("e.pubTime <= " + params.bind(timestamp(criteria.getEndDate())));
        }
    }

    private void addCategory(WeblogCategory category) {
        if (category != null) {
            conditions.add("e.category.id = " + params.bind(category.getId()));
        }
    }

    /**
     * An explicit status wins outright: a caller asking for TRASHED gets
     * trash, and a caller asking for anything else cannot get it. The whole
     * trash design rests on that asymmetry, so it is not second-guessed here.
     *
     * <p>With no explicit status, trash is excluded unless it was asked for.
     * This is the one place a caller that never thought about the trash is
     * protected. Requiring every caller to exclude TRASHED would fail open:
     * forgotten once, a deleted entry is back on a public page. Only the
     * category housekeeping asks for the trash with no status.
     */
    private void addStatus() {
        if (criteria.getStatus() != null) {
            conditions.add("e.status = " + params.bind(criteria.getStatus()));
        } else if (!criteria.isIncludeTrashed()) {
            conditions.add("e.status <> " + params.bind(PubStatus.TRASHED));
        }
    }

    private void addPinned() {
        if (criteria.getPinned() != null) {
            conditions.add("e.pinned = " + params.bind(criteria.getPinned()));
        }
    }

    /** By prefix, so {@code en} also finds entries in {@code en_GB}. */
    private void addLocale() {
        if (criteria.getLocale() != null) {
            conditions.add("e.locale LIKE " + params.bind(criteria.getLocale() + '%'));
        }
    }

    /**
     * The title is stored HTML-escaped, the text and summary as typed, so each
     * is matched against the form it is stored in.
     */
    private void addText() {
        String typed = criteria.getText();
        if (StringUtils.isEmpty(typed)) {
            return;
        }
        String asTyped = params.bind('%' + JpqlParameters.likeLiteral(typed) + '%') + JpqlParameters.LIKE_ESCAPE;
        String escaped = params.bind('%' + JpqlParameters.likeLiteral(StringEscapeUtils.escapeHtml4(typed)) + '%')
                + JpqlParameters.LIKE_ESCAPE;
        conditions.add("(e.text LIKE " + asTyped + " OR e.summary LIKE " + asTyped
                + " OR e.title LIKE " + escaped + ")");
    }

    /**
     * By update time, trash time or (the default) publication time, newest
     * first unless asked otherwise. The id breaks ties: entries imported with
     * one time, or trashed in one sweep, would otherwise come back in any
     * order, and one page could repeat an entry and another skip it.
     */
    private String orderClause() {
        WeblogEntrySearchCriteria.SortBy sortBy = criteria.getSortBy();
        String column;
        if (sortBy == WeblogEntrySearchCriteria.SortBy.UPDATE_TIME) {
            column = "e.updateTime";
        } else if (sortBy == WeblogEntrySearchCriteria.SortBy.TRASH_TIME) {
            column = "e.trashedAt";
        } else {
            column = "e.pubTime";
        }
        String direction = criteria.getSortOrder() == WeblogEntrySearchCriteria.SortOrder.ASCENDING ? "ASC" : "DESC";
        return " ORDER BY " + column + " " + direction + ", e.id " + direction;
    }

    private static Timestamp timestamp(Date date) {
        return new Timestamp(date.getTime());
    }
}
