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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.persistence.FlushModeType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.PageTree;
import com.wikantik.pressroom.business.SiteSlugClashException;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.search.IndexManager;
import com.wikantik.pressroom.config.ProtectedPaths;
import com.wikantik.pressroom.pojos.WeblogPageRevision;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.ReservedSlugs;
import com.wikantik.pressroom.ui.rendering.util.LocaleSegment;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;

/**
 * JPA implementation of {@link WeblogPageManager}.
 */
public class JPAWeblogPageManagerImpl implements WeblogPageManager {

    private static final Logger log = LoggerFactory.getLogger(JPAWeblogPageManagerImpl.class);

    /** Width of a redirect rule's source_path and target_path column (V028). */
    private static final int REDIRECT_PATH_WIDTH = 255;

    private static final String LOCK_PAGE_CONTENT =
            "SELECT content FROM pressroom_weblogpage WHERE id = ?1 FOR UPDATE";

    private final Weblogger pressroom;
    private final JPAPersistenceStrategy strategy;
    private final RevisionLog<WeblogPage, WeblogPageRevision> revisions;
    private final TrashLifecycle<WeblogPage> trash;

    /**
     * Each weblog's published page ids, in nav order, at the stamp they were
     * read at: every render's nav asks for them.
     */
    private final WeblogStampedCache<List<String>> publishedPageIds;

    protected JPAWeblogPageManagerImpl(Weblogger pressroom, JPAPersistenceStrategy strategy) {
        log.debug("Instantiating JPA Weblog Page Manager");
        this.pressroom = pressroom;
        this.strategy = strategy;
        this.publishedPageIds = new WeblogStampedCache<>(strategy);
        this.revisions = new RevisionLog<>(strategy, new RevisionLog.Binding<>(
                RevisionRetention.Kind.PAGE, WeblogPage.class, WeblogPageRevision.class,
                "WeblogPageRevision.getByPage", WeblogPage::getId,
                WeblogPageRevision::setPage, WeblogPageRevision::getPage,
                WeblogPageRevision::getNote, WeblogPageRevision::setNote,
                WeblogPageRevision::isKept, WeblogPageRevision::setKept));
        // A trash or a restore runs persist, not savePage: no slug check, no revision.
        this.trash = new TrashLifecycle<>(new TrashLifecycle.Binding<>("page",
                WeblogPage::getId,
                page -> page.getStatus() == WeblogPage.PubStatus.TRASHED,
                WeblogPage::getTrashedAt,
                (page, at) -> {
                    page.setStatus(WeblogPage.PubStatus.TRASHED);
                    page.setTrashedAt(at);
                },
                page -> {
                    page.setStatus(WeblogPage.PubStatus.DRAFT);
                    page.setTrashedAt(null);
                },
                this::persist,
                page -> strategy.getEntityManager(true).refresh(page, LockModeType.PESSIMISTIC_WRITE),
                this::removePage,
                this::getTrashedPages));
    }

    /** Whether the published pages are remembered for this weblog; for tests. */
    boolean remembersPagesOf(String weblogId) {
        return publishedPageIds.remembers(weblogId);
    }

    @Override
    public void savePage(WeblogPage page) throws WebloggerException {
        savePage(page, null, null);
    }

    @Override
    public void savePage(WeblogPage page, User editor, String revisionNote) throws WebloggerException {
        save(page, editor, revisionNote, false);
    }

    @Override
    public void restoreRevision(WeblogPage page, WeblogPageRevision revision, User editor)
            throws WebloggerException {
        page.setTitle(revision.getTitle());
        page.setContent(revision.getContent());
        save(page, editor, null, true);
    }

    /** The save; {@code restore} marks one that puts a revision back, which is never coalesced. */
    private void save(WeblogPage page, User editor, String revisionNote, boolean restore)
            throws WebloggerException {
        String slug = page.getSlug() == null ? null : page.getSlug().trim();
        WebloggerException refusal = slugRefusal(page.getWeblog(), slug);
        if (refusal != null) {
            throw refusal;
        }
        page.setSlug(slug);
        checkParent(page);
        checkRedirectPathsFit(page);
        // The rename check inside persist reads the loaded slug, and the
        // revision the loaded content: both before the baseline moves.
        persist(page);
        recordRevision(page, editor, revisionNote, restore);
        // What was just stored is what a further save in this session
        // would be replacing.
        page.snapshotLoaded();
    }

    /**
     * The backstop behind {@code PageRules.parentProblem}, as the slug checks
     * above are behind the slug rules: a parent this save sets or changes
     * must be a live page of the same weblog that the page may sit under
     * ({@link PageTree}). A parent left as it was loaded is not judged again,
     * so a child of a parent that has since gone to the trash still saves.
     */
    private void checkParent(WeblogPage page) throws WebloggerException {
        WeblogPage parent = page.getParent();
        if (parent == null || parent.getId().equals(page.getLoadedParentId())) {
            return;
        }
        boolean stored = page.getLoadedSlug() != null;
        if (page.getWeblog() == null || !page.getWeblog().equals(parent.getWeblog())
                || PageTree.placementFault(stored ? page : null, parent, this) != null) {
            throw new WebloggerException("page parent is not a page this page may sit under: " + parent.getId());
        }
    }

    /**
     * Why {@code slug} may not be saved on a page of {@code weblog} today, as
     * the exception {@link #savePage} throws, or null when it may. Builds the
     * refusal without throwing, so {@link #slugBreaksRules} can ask the same
     * question; a lookup that cannot run still throws.
     */
    private WebloggerException slugRefusal(Weblog weblog, String slug) throws WebloggerException {
        if (slug == null || slug.isBlank()) {
            return new WebloggerException("page slug is required");
        }
        if (slug.indexOf('/') >= 0) {
            return new WebloggerException("page slug may not contain '/': " + slug);
        }
        if (StringUtils.containsAny(slug, ReservedSlugs.UNREACHABLE_CHARACTERS)) {
            return new WebloggerException("page slug may not contain '+', '%', ';' or '\\': " + slug);
        }
        if (ReservedSlugs.isReserved(slug)) {
            return new WebloggerException("page slug is reserved: " + slug);
        }
        if (LocaleSegment.isLocale(slug)) {
            // The request parser reads a leading "xx" or "xx_YY" segment as a
            // locale before it can be a slug, so such a page is never served.
            return new WebloggerException("page slug is reserved (it reads as a locale): " + slug);
        }
        return weblog != null && weblog.isSiteSpace() ? siteSlugClash(slug) : null;
    }

    @Override
    public boolean slugBreaksRules(Weblog weblog, String slug) throws WebloggerException {
        return slugRefusal(weblog, slug) != null;
    }

    /**
     * Records what this save displaced, and prunes to
     * {@code page.revisions.retention} (-1 keeps all, 0 records none, n
     * keeps the n newest), once the save has committed. Only
     * {@link #savePage} records: a trash, a restore and a reorder change no
     * prose.
     *
     * <p>As for entries ({@code JPAWeblogEntryManagerImpl.recordRevision}),
     * and for the reason given there: written in the save's own transaction,
     * a revision row the database refused would fail the commit and take the
     * save with it. So it is written after that commit, in a transaction of
     * its own, where a failure is logged and costs only the revision.
     */
    private void recordRevision(WeblogPage page, User editor, String revisionNote, boolean restore) {
        String actor = editor != null ? editor.getUserName() : null;
        revisions.record(page, () -> page.contentBeingReplaced(actor), revisionNote, actor, restore);
    }

    @Override
    public List<WeblogPageRevision> getRevisions(WeblogPage page) throws WebloggerException {
        return revisions.list(page);
    }

    @Override
    public WeblogPageRevision getRevision(String id) throws WebloggerException {
        return revisions.get(id);
    }

    @Override
    public void setRevisionKept(WeblogPageRevision revision, boolean kept) throws WebloggerException {
        revisions.setKept(revision, kept);
    }

    @Override
    public String lockPageContent(WeblogPage page) throws WebloggerException {
        Query q = strategy.getNativeQuery(LOCK_PAGE_CONTENT);
        q.setFlushMode(FlushModeType.COMMIT);
        q.setParameter(1, page.getId());
        List<?> rows = q.getResultList();
        return rows.isEmpty() ? null : (String) rows.get(0);
    }

    /**
     * The write itself, and everything that must follow any write of a page.
     * Runs no slug check: {@link #trashPage} and {@link #restorePage} change
     * no address, and a slug saved before a rule existed must not strand its
     * page outside the trash or inside it.
     */
    private void persist(WeblogPage page) throws WebloggerException {
        String slug = page.getSlug();
        Timestamp now = new Timestamp(System.currentTimeMillis());
        if (page.getCreated() == null) {
            page.setCreated(now);
        }
        page.setUpdated(now);

        strategy.store(page);

        // Automatic slug history: a rename mints the redirect that keeps the
        // old URL alive. loadedSlug is the JPA post-load snapshot (null on a
        // brand-new page), so this fires exactly when a persisted slug
        // changed. Deliberately NOT best-effort -- same transaction as the
        // save, because a rename whose history row failed to write is a
        // rename that silently killed a URL, which is the exact failure the
        // redirect feature exists to prevent. The rule is in path form (sites
        // phase 6): from where the page lived as loaded (its loaded parent's
        // path and loaded slug) to where it lives now. A move without a
        // rename mints nothing (the old address answers 301 by its last
        // segment) but re-points the rules that targeted the old path.
        String loadedSlug = page.getLoadedSlug();
        if (loadedSlug != null) {
            String oldPath = loadedPath(page, loadedSlug);
            String newPath = page.getPath();
            if (!loadedSlug.equals(slug)) {
                pressroom.getWeblogRedirectManager().recordRename(page.getWeblog(), "/" + oldPath, "/" + newPath);
            } else if (!oldPath.equals(newPath)) {
                pressroom.getWeblogRedirectManager().recordMove(page.getWeblog(), "/" + oldPath, "/" + newPath);
            }
        }

        // update weblog last modified date.  date updated by saveWeblog().
        // WeblogPageCache has no CacheHandler -- a rendered page expires
        // lazily by comparing itself against weblog.lastModified (see
        // saveTemplate/saveComment for the same pattern) -- so without this
        // a published page never reaches a reader holding a cached copy.
        // The front door is kept truthful at the write: the front page no
        // longer PUBLISHED stops being the front page, and republishing does
        // not restore it. Cleared before the save below so one save carries both.
        Weblog owner = page.getWeblog();
        if (owner != null && page.getId() != null && page.getId().equals(owner.getFrontPageId())
                && page.getStatus() != WeblogPage.PubStatus.PUBLISHED) {
            owner.setFrontPageId(null);
        }
        pressroom.getWeblogManager().saveWeblog(page.getWeblog());

        // Search follows every save, whoever made it (editor, Pages screen,
        // API, a strand's parts): published and not noindex is indexed,
        // anything else taken out. Once committed, and queued: the reindex
        // runs on another thread, re-reads the row, and never holds up or
        // fails the save.
        IndexManager index = pressroom.getIndexManager();
        strategy.runAfterCommit(() -> index.reindexPage(page));
    }

    /**
     * The rename or move this save makes mints or re-points a redirect, whose
     * paths are {@code varchar(255)} with a leading slash. A page path that
     * does not fit is refused here, before anything is written, rather than
     * failing at commit with a database error.
     */
    private void checkRedirectPathsFit(WeblogPage page) throws WebloggerException {
        String loadedSlug = page.getLoadedSlug();
        if (loadedSlug == null) {
            return;
        }
        String newPath = page.getPath();
        String oldPath = loadedPath(page, loadedSlug);
        if (!oldPath.equals(newPath) && Math.max(oldPath.length(), newPath.length()) + 1 > REDIRECT_PATH_WIDTH) {
            throw new WebloggerException("page path is too long to keep a redirect for (at most "
                    + (REDIRECT_PATH_WIDTH - 1) + " characters): " + newPath);
        }
    }

    /**
     * Where the page lived as it was loaded: the path of the parent it was
     * loaded with (as that parent stands now), then the loaded slug. A loaded
     * parent since deleted leaves the slug alone, as its children moved up.
     */
    private String loadedPath(WeblogPage page, String loadedSlug) throws WebloggerException {
        String loadedParentId = page.getLoadedParentId();
        if (loadedParentId == null) {
            return loadedSlug;
        }
        WeblogPage loadedParent = page.getParent() != null && loadedParentId.equals(page.getParent().getId())
                ? page.getParent() : getPage(loadedParentId);
        return loadedParent == null ? loadedSlug : loadedParent.getPath() + "/" + loadedSlug;
    }

    /**
     * A site page lives at {@code /<slug>}, in the namespace of blog handles
     * and the application's protected paths. Compared case-insensitively, as
     * the reserved-path check is, and against the site space's own handle.
     */
    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Lower-cases a slug only to compare it with handles and protected paths, "
                    + "which are ASCII; a mismatch can only miss a clash, never let one name stand for "
                    + "another, and the database unique index on the handle remains the backstop.")
    private SiteSlugClashException siteSlugClash(String slug) throws WebloggerException {
        String lower = slug.toLowerCase(Locale.ROOT);
        // sitemap-<handle>.xml and sitemap-site-pages.xml are root routes that
        // are not in the protected set; a dot in a slug could shadow them.
        if (ProtectedPaths.site().contains(lower) || lower.startsWith("sitemap-")) {
            return new SiteSlugClashException("pageEdit.error.slugIsReservedPath", slug);
        }
        if (Weblog.SITE_SPACE_HANDLE.equals(lower)) {
            return new SiteSlugClashException("pageEdit.error.slugIsWeblog", Weblog.SITE_SPACE_HANDLE);
        }
        // Lower-cased both sides: a legacy mixed-case handle (TrAvel) still
        // clashes with TRAVEL. The site space is excluded by its flag.
        List<Weblog> blogs = strategy.getDynamicQuery(
                "SELECT w FROM Weblog w WHERE LOWER(w.handle) = ?1", Weblog.class)
                .setParameter(1, lower).getResultList();
        for (Weblog blog : blogs) {
            if (!blog.isSiteSpace()) {
                return new SiteSlugClashException("pageEdit.error.slugIsWeblog", blog.getHandle());
            }
        }
        return null;
    }

    @Override
    public void trashPage(WeblogPage page) throws WebloggerException {
        // No longer PUBLISHED: persist clears the front door, moves the
        // stamp and takes the page out of search. Strand parts stay.
        trash.trash(page);
    }

    @Override
    public void restorePage(WeblogPage page) throws WebloggerException {
        trash.restore(page, restoring -> { });
    }

    @Override
    public List<WeblogPage> getTrashedPages(Weblog weblog) throws WebloggerException {
        TypedQuery<WeblogPage> query = strategy.getNamedQuery(
                "WeblogPage.getTrashedByWeblog", WeblogPage.class);
        query.setParameter(1, weblog);
        query.setParameter(2, WeblogPage.PubStatus.TRASHED);
        return query.getResultList();
    }

    @Override
    public int purgeTrash(Weblog weblog, int retentionDays) throws WebloggerException {
        // One removePage per page, never a bulk delete: each takes its
        // strand's parts out, its search document and a stale front-door id.
        return trash.purge(weblog, retentionDays);
    }

    /** The purge step on one candidate; see {@link TrashLifecycle#removeIfStillTrashed}. */
    boolean removeIfStillTrashed(WeblogPage page, Timestamp cutoff) throws WebloggerException {
        return trash.removeIfStillTrashed(page, cutoff);
    }

    @Override
    public void removePage(WeblogPage page) throws WebloggerException {
        // Parts are posts; they stay, outside any strand. The FK's SET NULL
        // would clear the page id alone and leave a stale position behind.
        // Bulk update: entries already loaded in this session are stale afterwards.
        Query detach = strategy.getNamedUpdate("WeblogEntry.clearStrandByPage");
        detach.setParameter(1, page.getId());
        detach.executeUpdate();
        // Revisions FK the page, so they go first. The database would cascade
        // anyway; doing it here keeps the persistence context in step.
        Query removeRevisions = strategy.getNamedUpdate("WeblogPageRevision.removeByPage");
        removeRevisions.setParameter(1, page);
        removeRevisions.executeUpdate();
        reparentChildren(page);
        this.strategy.remove(page);

        // The FK's SET NULL clears the row, not the managed weblog: clear it
        // here so the save below does not write the stale id back.
        Weblog owner = page.getWeblog();
        if (owner != null && page.getId() != null && page.getId().equals(owner.getFrontPageId())) {
            owner.setFrontPageId(null);
        }
        // Same for the privacy page (only its removal clears it, not unpublishing).
        if (owner != null && page.getId() != null && page.getId().equals(owner.getPrivacyPageId())) {
            owner.setPrivacyPageId(null);
        }

        // update weblog last modified date.  date updated by saveWeblog()
        pressroom.getWeblogManager().saveWeblog(page.getWeblog());

        // Out of search once the delete is durable (see savePage).
        IndexManager index = pressroom.getIndexManager();
        strategy.runAfterCommit(() -> index.removePage(page));
    }

    /**
     * The page's children, whatever their status, move to its own parent (the
     * top level, at two levels) in this transaction, by one bulk update; the
     * FK's {@code SET NULL} is only the backstop. Their addresses change, and
     * the old ones answer 301 by their last segment, so no rule is minted.
     * A bulk update bypasses the persistence context, so the children this
     * unit of work already holds are refreshed after it, as they would
     * otherwise keep answering the deleted parent.
     */
    private void reparentChildren(WeblogPage page) throws WebloggerException {
        List<WeblogPage> children = getChildren(page);
        if (children.isEmpty()) {
            return;
        }
        WeblogPage grandparent = page.getParent();
        Query reparent;
        if (grandparent == null) {
            reparent = strategy.getNamedUpdate("WeblogPage.clearParentOfChildren");
        } else {
            reparent = strategy.getNamedUpdate("WeblogPage.reparentChildren");
            reparent.setParameter(2, grandparent);
        }
        reparent.setParameter(1, page);
        reparent.executeUpdate();
        for (WeblogPage child : children) {
            strategy.getEntityManager(true).refresh(child);
        }
    }

    @Override
    public WeblogPage getPage(String id) throws WebloggerException {
        return (WeblogPage) strategy.load(WeblogPage.class, id);
    }

    @Override
    public WeblogPage getPageBySlug(Weblog weblog, String slug) throws WebloggerException {
        TypedQuery<WeblogPage> query = strategy.getNamedQuery(
                "WeblogPage.getByWeblogAndSlug", WeblogPage.class);
        query.setParameter(1, weblog);
        query.setParameter(2, slug);
        List<WeblogPage> results = query.getResultList();
        return results.isEmpty() ? null : results.get(0);
    }

    @Override
    public List<WeblogPage> getPages(Weblog weblog) throws WebloggerException {
        TypedQuery<WeblogPage> query = strategy.getNamedQuery(
                "WeblogPage.getByWeblog", WeblogPage.class);
        query.setParameter(1, weblog);
        query.setParameter(2, WeblogPage.PubStatus.TRASHED);
        return query.getResultList();
    }

    @Override
    public List<WeblogPage> getPublishedPages(Weblog weblog) throws WebloggerException {
        List<String> known = publishedPageIds.get(weblog);
        if (known != null) {
            List<WeblogPage> remembered = new ArrayList<>(known.size());
            if (resolvePublished(known, remembered)) {
                return remembered;
            }
        }
        TypedQuery<WeblogPage> query = strategy.getNamedQuery(
                "WeblogPage.getByWeblogAndStatus", WeblogPage.class);
        query.setParameter(1, weblog);
        query.setParameter(2, WeblogPage.PubStatus.PUBLISHED);
        List<WeblogPage> pages = query.getResultList();
        publishedPageIds.put(weblog, pages.stream().map(WeblogPage::getId).toList());
        return pages;
    }

    /**
     * Loads the remembered pages through this unit of work into
     * {@code pages}; false when one of them is gone or no longer published --
     * a change that moved no stamp ({@link #removePages} deletes in bulk), so
     * the list must be read again.
     */
    private boolean resolvePublished(List<String> ids, List<WeblogPage> pages)
            throws WebloggerException {
        for (String id : ids) {
            WeblogPage page = (WeblogPage) strategy.load(WeblogPage.class, id);
            if (page == null || page.getStatus() != WeblogPage.PubStatus.PUBLISHED) {
                return false;
            }
            pages.add(page);
        }
        return true;
    }

    @Override
    public List<WeblogPage> getChildren(WeblogPage parent) throws WebloggerException {
        if (parent == null) {
            return List.of();
        }
        TypedQuery<WeblogPage> query = strategy.getNamedQuery("WeblogPage.getChildren", WeblogPage.class);
        query.setParameter(1, parent);
        return query.getResultList();
    }

    @Override
    public List<WeblogPage> getPublishedChildren(WeblogPage parent) throws WebloggerException {
        if (parent == null || parent.getWeblog() == null) {
            return List.of();
        }
        List<WeblogPage> children = new ArrayList<>();
        for (WeblogPage page : getPublishedPages(parent.getWeblog())) {
            if (page.getParent() != null && parent.getId().equals(page.getParent().getId())) {
                children.add(page);
            }
        }
        return children;
    }

    @Override
    public boolean hasChildren(WeblogPage page) throws WebloggerException {
        if (page == null) {
            return false;
        }
        TypedQuery<Long> query = strategy.getNamedQuery("WeblogPage.countChildren", Long.class);
        query.setParameter(1, page);
        return query.getSingleResult() > 0;
    }

    @Override
    public void setNavOrder(Weblog weblog, List<String> pageIds) throws WebloggerException {
        List<WeblogPage> current = getPages(weblog);
        Map<String, WeblogPage> byId = new LinkedHashMap<>();
        for (WeblogPage page : current) {
            byId.put(page.getId(), page);
        }
        // Named pages of THIS weblog first, in the order given. A stale id,
        // another weblog's id (never in byId: it is read from this weblog's
        // own list) and a repeat are skipped; pages not named follow in the
        // order they already have.
        Map<String, WeblogPage> ordered = new LinkedHashMap<>();
        if (pageIds != null) {
            for (String id : pageIds) {
                WeblogPage page = byId.get(id);
                if (page != null) {
                    ordered.putIfAbsent(id, page);
                }
            }
        }
        for (WeblogPage page : current) {
            ordered.putIfAbsent(page.getId(), page);
        }
        int position = 0;
        for (WeblogPage page : ordered.values()) {
            if (page.getNavOrder() != position) {
                page.setNavOrder(position);
                strategy.store(page);
            }
            position++;
        }
        // The rendered pages and the remembered published list expire only
        // through the weblog's stamp (see savePage). Left untouched: the
        // front door, which a reorder cannot change.
        pressroom.getWeblogManager().saveWeblog(weblog);
    }

    @Override
    public void removePages(Weblog weblog) throws WebloggerException {
        // Bulk update: entries already loaded in this session are stale afterwards.
        Query detach = strategy.getNamedUpdate("WeblogEntry.clearStrandByWeblog");
        detach.setParameter(1, weblog);
        detach.executeUpdate();
        Query removeRevisions = strategy.getNamedUpdate("WeblogPageRevision.removeByWeblog");
        removeRevisions.setParameter(1, weblog);
        removeRevisions.executeUpdate();
        Query removePages = strategy.getNamedUpdate("WeblogPage.removeByWeblog");
        removePages.setParameter(1, weblog);
        removePages.executeUpdate();
        // The FK would null the row; the managed weblog must not write it back.
        weblog.setFrontPageId(null);
        weblog.setPrivacyPageId(null);

        // No search work here: removeWeblog, the only caller, takes every
        // document of the weblog's handle (pages included) out of the index
        // once the delete commits.

        // Moves no stamp. A remembered page that no longer resolves is a miss
        // anyway; and removeWeblog deletes through here, after which the
        // weblog's stamp never moves again, so its slot is dropped once the
        // delete is durable.
        String weblogId = weblog.getId();
        strategy.runAfterCommit(() -> publishedPageIds.forget(weblogId));
    }
}
