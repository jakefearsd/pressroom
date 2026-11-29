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
package com.wikantik.pressroom.pojos;

import java.io.Serializable;
import java.sql.Timestamp;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.apache.commons.lang3.builder.HashCodeBuilder;
import com.wikantik.pressroom.business.shortcodes.ShortcodeContext;

/**
 * A static page: content authored in Markdown, outside the entry chronology.
 *
 * <p>Deliberately not a {@link WeblogEntry} with a flag -- see the header
 * comment on {@code V014__weblog_pages.sql} for why. A page has no category,
 * tags, pubtime, comment settings, or locale.
 */
public class WeblogPage implements ShortcodeContext, Serializable, SeoFields {

    private static final long serialVersionUID = 1L;

    /** A page's publication state. */
    public enum PubStatus {
        DRAFT, PUBLISHED,
        /** In the trash: served nowhere, listed only in the trash, restorable as a DRAFT. */
        TRASHED
    }

    private String id = EntityIds.newId();
    private Weblog weblog;
    private String slug;
    private WeblogPage parent;
    private transient String loadedSlug;
    private transient String loadedParentId;
    private transient WeblogPageRevision loadedContent;
    private String title;
    private String content;
    private PubStatus status = PubStatus.DRAFT;
    private Timestamp trashedAt;
    private Boolean showInNav = Boolean.TRUE;
    private int navOrder;
    private Timestamp created;
    private Timestamp updated;
    private String metaTitle;
    private String searchDescription;
    private String canonicalUrl;
    private Boolean noindex = Boolean.FALSE;
    private Boolean strand = Boolean.FALSE;
    private String ogImageId;

    public WeblogPage() {
    }

    /**
     * Database surrogate key.
     */
    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    /**
     * The weblog this page belongs to.
     */
    @Override
    public Weblog getWeblog() {
        return weblog;
    }

    public void setWeblog(Weblog weblog) {
        this.weblog = weblog;
    }

    /**
     * The URL-safe identifier that resolves this page within its weblog;
     * unique per weblog.
     */
    @Override
    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }

    /**
     * The page this one sits under, of the same weblog, or null for a
     * top-level page (sites phase 6). It decides the page's address
     * ({@link #getPath}), the menu dropdown it appears in and its crumbs,
     * nothing else. Same weblog, two levels and no cycles are the rules'
     * ({@code PageRules.parentProblem}), re-checked by {@code savePage}.
     */
    public WeblogPage getParent() {
        return parent;
    }

    public void setParent(WeblogPage parent) {
        this.parent = parent;
    }

    /**
     * This page's ancestors, the top-level one first; empty for a top-level
     * page. The walk stops at a page already seen, so a cycle written behind
     * the rules (corrupt data) ends instead of looping. Not mapped: a getter
     * without a setter.
     */
    public List<WeblogPage> getAncestors() {
        Deque<WeblogPage> ancestors = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        seen.add(id);
        for (WeblogPage up = parent; up != null && seen.add(up.getId()); up = up.getParent()) {
            ancestors.addFirst(up);
        }
        return List.copyOf(ancestors);
    }

    /**
     * The weblog-relative address: the ancestors' slugs, then this page's
     * own, joined by {@code /} ({@code services/photography}; {@code about}
     * for a top-level page). Raw, unencoded: the URL strategy encodes each
     * segment. Whether the page is a front page does not change it. Computed
     * on every call, as a parent or a slug may change at any save.
     */
    public String getPath() {
        StringBuilder path = new StringBuilder();
        for (WeblogPage ancestor : getAncestors()) {
            path.append(ancestor.getSlug()).append('/');
        }
        return path.append(slug).toString();
    }

    /**
     * The slug this page was LOADED with, snapshotted by a JPA post-load
     * callback (see {@code WeblogPage.orm.xml}) -- the same mechanism entry
     * revisions use. {@code savePage} only ever sees the caller's new value,
     * so this is how it can tell a rename from any other edit and mint the
     * redirect that keeps the old URL alive. Getter-only on purpose: a
     * property without a setter is not mapped, so no {@code <transient>} row
     * is needed.
     *
     * @return the loaded slug, or {@code null} on an instance that was never
     *         loaded from the store (a brand-new page).
     */
    public String getLoadedSlug() {
        return loadedSlug;
    }

    /**
     * The id of the parent this page was LOADED with (null for a top-level
     * page, or one never loaded), snapshotted with {@link #getLoadedSlug}:
     * with it, {@code savePage} can tell where the page lived before this
     * save, which is what a rename's or a move's redirect needs. Getter-only,
     * so not mapped.
     */
    public String getLoadedParentId() {
        return loadedParentId;
    }

    /**
     * JPA post-load callback; also called by {@code savePage} once a save is
     * stored, so a further save in the same session measures from it. Takes
     * the slug and parent (see {@link #getLoadedSlug}, {@link
     * #getLoadedParentId}) and the title and content, the
     * baseline a save's revision is cut from.
     */
    public void snapshotLoaded() {
        this.loadedSlug = slug;
        this.loadedParentId = parent == null ? null : parent.getId();
        // Built without an id: most loaded pages are never saved, and every
        // load would otherwise draw a UUID. contentBeingReplaced assigns one
        // when the snapshot is going to be stored.
        this.loadedContent = EntityIds.materialise(() -> WeblogPageRevision.of(this, null));
    }

    /**
     * The title and content this page held before the caller's pending
     * changes, as an unsaved revision; null when there is nothing to record:
     * a new page that was never loaded, or a save that leaves both exactly
     * as they were (a change of slug, status, navigation or SEO fields).
     *
     * @param creator username to credit, or null for a save no person made
     */
    public WeblogPageRevision contentBeingReplaced(String creator) {
        if (loadedContent == null || !loadedContent.differsFrom(this)) {
            return null;
        }
        if (loadedContent.getId() == null) {
            loadedContent.setId(EntityIds.newId());
        }
        // Now, not when the snapshot was built at load: a prune keeps the
        // newest by this time, and two sessions can load in one order and
        // save in the other.
        loadedContent.setCreated(Timestamp.from(java.time.Instant.now()));
        loadedContent.setCreator(creator);
        return loadedContent;
    }

    /**
     * The page's title.
     */
    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    /**
     * The page's source text, in Markdown, before shortcode expansion.
     */
    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    /**
     * {@inheritDoc}
     *
     * <p>A page's raw text is its {@link #getContent()}.
     */
    @Override
    public String getRawText() {
        return content;
    }

    /**
     * Whether the page is a draft or published.
     */
    public PubStatus getStatus() {
        return status;
    }

    public void setStatus(PubStatus status) {
        this.status = status;
    }

    /**
     * When the page was moved to the trash; null for a page that is not in
     * it. The purge counts its retention from here.
     */
    public Timestamp getTrashedAt() {
        return trashedAt;
    }

    public void setTrashedAt(Timestamp trashedAt) {
        this.trashedAt = trashedAt;
    }

    /**
     * Whether the page appears in navigation.
     */
    public Boolean getShowInNav() {
        return showInNav;
    }

    public void setShowInNav(Boolean showInNav) {
        this.showInNav = showInNav;
    }

    /**
     * Whether the page is a strand: it carries an ordered list of this blog's
     * posts (membership lives on the post). Never null.
     */
    public Boolean getStrand() {
        return strand == null ? Boolean.FALSE : strand;
    }

    public void setStrand(Boolean strand) {
        this.strand = strand == null ? Boolean.FALSE : strand;
    }

    /**
     * Sort order among pages shown in navigation, ascending.
     */
    public int getNavOrder() {
        return navOrder;
    }

    public void setNavOrder(int navOrder) {
        this.navOrder = navOrder;
    }

    /**
     * When the page was created.
     */
    public Timestamp getCreated() {
        return created;
    }

    public void setCreated(Timestamp created) {
        this.created = created;
    }

    /**
     * When the page was last updated.
     */
    public Timestamp getUpdated() {
        return updated;
    }

    public void setUpdated(Timestamp updated) {
        this.updated = updated;
    }

    /**
     * SEO title override; null falls back to {@link #getTitle()}.
     */
    @Override
    public String getMetaTitle() {
        return metaTitle;
    }

    @Override
    public void setMetaTitle(String metaTitle) {
        this.metaTitle = metaTitle;
    }

    /**
     * SEO meta description.
     */
    @Override
    public String getSearchDescription() {
        return searchDescription;
    }

    @Override
    public void setSearchDescription(String searchDescription) {
        this.searchDescription = searchDescription;
    }

    /**
     * SEO canonical URL override.
     */
    @Override
    public String getCanonicalUrl() {
        return canonicalUrl;
    }

    @Override
    public void setCanonicalUrl(String canonicalUrl) {
        this.canonicalUrl = canonicalUrl;
    }

    /**
     * Whether to emit a {@code noindex} robots directive.
     */
    public Boolean getNoindex() {
        return noindex;
    }

    public void setNoindex(Boolean noindex) {
        this.noindex = noindex;
    }

    /**
     * The {@link MediaFile} id used as the Open Graph / Twitter card image.
     */
    public String getOgImageId() {
        return ogImageId;
    }

    public void setOgImageId(String ogImageId) {
        this.ogImageId = ogImageId;
    }

    /**
     * The slug a page takes from its title when its author names none: the
     * title's runs of letters and digits, lower-cased and joined by hyphens.
     * Empty when the title holds neither, which the slug rules then refuse
     * as they refuse any blank slug.
     */
    public static String slugFromTitle(String title) {
        if (title == null) {
            return "";
        }
        StringBuilder slug = new StringBuilder(title.length());
        for (char c : title.toLowerCase(java.util.Locale.ROOT).toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                slug.append(c);
            } else if (slug.length() > 0 && slug.charAt(slug.length() - 1) != '-') {
                slug.append('-');
            }
        }
        int end = slug.length();
        return end > 0 && slug.charAt(end - 1) == '-' ? slug.substring(0, end - 1) : slug.toString();
    }

    // ------------------------------------------------------- Good citizenship

    @Override
    public String toString() {
        return "WeblogPage [id=" + getId() + ", weblog="
                + (getWeblog() == null ? null : getWeblog().getHandle())
                + ", slug=" + getSlug() + "]";
    }

    @Override
    public boolean equals(Object other) {
        if (other == this) {
            return true;
        }
        if (!(other instanceof WeblogPage)) {
            return false;
        }
        final WeblogPage that = (WeblogPage) other;
        return this.getId() != null && this.getId().equals(that.getId());
    }

    @Override
    public int hashCode() {
        return new HashCodeBuilder().append(getId()).toHashCode();
    }

}
