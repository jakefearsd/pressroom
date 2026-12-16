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
package com.wikantik.pressroom.pojos;

import java.util.Date;
import java.util.List;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;

/**
 * The query spec for finding weblog entries: weblog, author, date range,
 * category, tags, status, text, ordering and paging, where an unset field
 * means "any". It carries no behaviour beyond building and reading itself;
 * {@code WeblogEntryManager} turns it into a query.
 *
 * <p>A query that names no status excludes trashed entries unless
 * {@code includeTrashed} is set (default false), so a caller that thinks
 * about nothing cannot put deleted entries on a public page; ask for status
 * {@code TRASHED} to list the trash itself. {@code maxResults} of -1 is no
 * limit.
 */
public class WeblogEntrySearchCriteria {

    /**
     * Every entry in one category. {@code publishedOnly} is the theme's view
     * (published entries, trash excluded by construction); the other form is
     * what category deletion's in-use guard and the move-contents-then-delete
     * sequence rely on, and it must still see trashed entries. A trashed entry
     * still blocks deleting its category (there is nothing to restore it into
     * once the category is gone), and moving a category's contents must carry
     * a trashed entry along to the destination rather than silently leaving
     * it pointed at a row about to be removed. Without {@code includeTrashed},
     * the default exclusion this class applies to a query naming no explicit
     * status makes a category whose only entries are trashed look empty here
     * even though {@code WeblogEntry.getByCategory} ({@code isWeblogCategoryInUse}'s
     * query) still counts it as in use -- and {@code moveWeblogCategoryContents}
     * would move zero entries out of the way before the category is removed
     * out from under them.
     *
     * <p>This used to be {@code WeblogCategory.retrieveWeblogEntries(boolean)},
     * an entity method that located the entry manager statically; the query
     * spec lives here so the wrapper (the template API) and the entry manager
     * build the same one.
     */
    public static WeblogEntrySearchCriteria forCategory(WeblogCategory category, boolean publishedOnly) {
        WeblogEntrySearchCriteria wesc = new WeblogEntrySearchCriteria();
        wesc.setWeblog(category.getWeblog());
        wesc.setCatName(category.getName());
        if (publishedOnly) {
            wesc.setStatus(PubStatus.PUBLISHED);
        } else {
            wesc.setIncludeTrashed(true);
        }
        return wesc;
    }

    public enum SortOrder {ASCENDING, DESCENDING}
    // TRASH_TIME sorts by e.trashedAt, the only field guaranteed non-null
    // for a trashed entry -- pubTime is null for a draft that was trashed
    // before ever being published, and updateTime does not reflect when the
    // entry was trashed at all. Only the trash screen (includeTrashed /
    // status == TRASHED) has any reason to use it.
    public enum SortBy {PUBLICATION_TIME, UPDATE_TIME, TRASH_TIME}

    // TODO: See if can switch from name of Category to Category object

    // Weblog or null to get for all weblogs.
    private Weblog weblog;
    // User or null to get for all users.
    private User user;
    // Start date or null for no start date.
    private Date startDate;
    // End date or null for no end date.
    private Date endDate;
    // Category name or null for all categories.
    private String catName;
    // If provided, array of tags to search blog entries for, just one needs to match to retrieve entry
    private List<String> tags;
    // Publication status of the weblog entry (DRAFT, PUBLISHED, etc.)
    private PubStatus status;
    // Whether a query naming no explicit status should still see trashed
    // entries. Default false: a caller that thinks about nothing must get the
    // safe behaviour, since the unsafe direction puts deleted entries back on
    // a public page. Only the trash screen sets this true; a caller wanting
    // trash specifically should ask for status == PubStatus.TRASHED instead.
    private boolean includeTrashed;
    // Site-wide queries only: leave out unlisted blogs, the site space and noindex posts.
    private boolean listedOnly;
    // Text appearing in the text or summary, or null for all
    private String text;
    // Date field to sort by
    private SortBy sortBy = SortBy.PUBLICATION_TIME;
    // Order of sort
    private SortOrder sortOrder = SortOrder.DESCENDING;

    // null = any, TRUE = only pinned posts, FALSE = only unpinned ones.
    private Boolean pinned;

    private String locale;
    // Offset into results for paging
    private int offset;

    private int maxResults = -1;

    public Weblog getWeblog() {
        return weblog;
    }

    public void setWeblog(Weblog weblog) {
        this.weblog = weblog;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public Date getStartDate() {
        return startDate;
    }

    public void setStartDate(Date startDate) {
        this.startDate = startDate;
    }

    public Date getEndDate() {
        return endDate;
    }

    public void setEndDate(Date endDate) {
        this.endDate = endDate;
    }

    public String getCatName() {
        return catName;
    }

    public void setCatName(String catName) {
        this.catName = catName;
    }

    public List<String> getTags() {
        return tags;
    }

    public void setTags(List<String> tags) {
        this.tags = tags;
    }

    public PubStatus getStatus() {
        return status;
    }

    public void setStatus(PubStatus status) {
        this.status = status;
    }

    /** Whether a site-wide query (no weblog) is limited to what is listed. */
    public boolean isListedOnly() {
        return listedOnly;
    }

    /**
     * Limit a query that names no weblog to listed content: blogs that are
     * active (listed), not the site space, and entries not marked noindex.
     * Has no effect when a weblog is set. Fluent.
     */
    public WeblogEntrySearchCriteria listedOnly() {
        this.listedOnly = true;
        return this;
    }

    public boolean isIncludeTrashed() {
        return includeTrashed;
    }

    public void setIncludeTrashed(boolean includeTrashed) {
        this.includeTrashed = includeTrashed;
    }

    public String getText() {
        return text;
    }

    public void setText(String text) {
        this.text = text;
    }

    public SortBy getSortBy() {
        return sortBy;
    }

    public void setSortBy(SortBy sortBy) {
        this.sortBy = sortBy;
    }

    public SortOrder getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(SortOrder sortOrder) {
        this.sortOrder = sortOrder;
    }

    public Boolean getPinned() {
        return pinned;
    }

    public void setPinned(Boolean pinned) {
        this.pinned = pinned;
    }

    public String getLocale() {
        return locale;
    }

    public void setLocale(String locale) {
        this.locale = locale;
    }

    public int getOffset() {
        return offset;
    }

    public void setOffset(int offset) {
        this.offset = offset;
    }

    public int getMaxResults() {
        return maxResults;
    }

    public void setMaxResults(int maxResults) {
        this.maxResults = maxResults;
    }

    // Fluent forms: each sets what the setter of the same field sets and
    // returns this, so a query reads as one expression.

    /** A query scoped to one weblog (or, for null, to all of them). */
    public static WeblogEntrySearchCriteria forWeblog(Weblog weblog) {
        return new WeblogEntrySearchCriteria().weblog(weblog);
    }

    /** Restricts to a weblog; fluent {@link #setWeblog}. */
    public WeblogEntrySearchCriteria weblog(Weblog value) {
        this.weblog = value;
        return this;
    }

    /** Restricts to an author; fluent {@link #setUser}. */
    public WeblogEntrySearchCriteria byUser(User value) {
        this.user = value;
        return this;
    }

    /** Entries from this date on; fluent {@link #setStartDate}. */
    public WeblogEntrySearchCriteria from(Date value) {
        this.startDate = value;
        return this;
    }

    /** Entries up to this date; fluent {@link #setEndDate}. */
    public WeblogEntrySearchCriteria until(Date value) {
        this.endDate = value;
        return this;
    }

    /** Restricts to a category name (null for all); fluent {@link #setCatName}. */
    public WeblogEntrySearchCriteria category(String name) {
        this.catName = name;
        return this;
    }

    /** Entries carrying any of these tags; fluent {@link #setTags}. */
    public WeblogEntrySearchCriteria tagged(List<String> value) {
        this.tags = value;
        return this;
    }

    /** Restricts to a publication status; fluent {@link #setStatus}. */
    public WeblogEntrySearchCriteria status(PubStatus value) {
        this.status = value;
        return this;
    }

    /** Whether a query naming no status still sees trash; fluent {@link #setIncludeTrashed}. */
    public WeblogEntrySearchCriteria includingTrash(boolean value) {
        this.includeTrashed = value;
        return this;
    }

    /** Text appearing in the entry text or summary; fluent {@link #setText}. */
    public WeblogEntrySearchCriteria containing(String value) {
        this.text = value;
        return this;
    }

    /** The date field to sort by; fluent {@link #setSortBy}. */
    public WeblogEntrySearchCriteria sortedBy(SortBy value) {
        this.sortBy = value;
        return this;
    }

    /** Sorts newest first (the default, stated); fluent {@link #setSortOrder}. */
    public WeblogEntrySearchCriteria newestFirst() {
        this.sortOrder = SortOrder.DESCENDING;
        return this;
    }

    /** Sorts oldest first; fluent {@link #setSortOrder}. */
    public WeblogEntrySearchCriteria oldestFirst() {
        this.sortOrder = SortOrder.ASCENDING;
        return this;
    }

    /** TRUE for only pinned entries, FALSE for only unpinned, null for any; fluent {@link #setPinned}. */
    public WeblogEntrySearchCriteria pinned(Boolean value) {
        this.pinned = value;
        return this;
    }

    /** Restricts to a locale; fluent {@link #setLocale}. */
    public WeblogEntrySearchCriteria locale(String value) {
        this.locale = value;
        return this;
    }

    /** Skips this many results (paging); fluent {@link #setOffset}. */
    public WeblogEntrySearchCriteria offset(int value) {
        this.offset = value;
        return this;
    }

    /** Returns at most this many results; fluent {@link #setMaxResults}. */
    public WeblogEntrySearchCriteria max(int value) {
        this.maxResults = value;
        return this;
    }
}
