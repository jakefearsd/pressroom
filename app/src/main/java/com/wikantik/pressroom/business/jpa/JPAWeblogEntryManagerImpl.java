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

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.text.SimpleDateFormat;
import java.sql.Timestamp;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.PersistenceUnitUtil;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import org.eclipse.persistence.annotations.BatchFetchType;
import org.eclipse.persistence.config.QueryHints;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.DuplicateCategoryNameException;
import com.wikantik.pressroom.business.EntryChangeListener;
import com.wikantik.pressroom.business.EntryChanged;
import com.wikantik.pressroom.business.EntryPins;
import com.wikantik.pressroom.business.PinLimitException;
import com.wikantik.pressroom.business.RevisionSweep;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.PressroomEvent;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.business.SitemapEntry;
import com.wikantik.pressroom.business.discovery.DiscoveryCandidate;
import com.wikantik.pressroom.business.related.GeoBox;
import com.wikantik.pressroom.business.related.PicksLock;
import com.wikantik.pressroom.pojos.WeblogEntrySearchCriteria;
import com.wikantik.pressroom.pojos.TagStat;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.pojos.WeblogEntryTag;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.business.BlogStanding;
import com.wikantik.pressroom.pojos.WeblogEntryAttribute;
import com.wikantik.pressroom.pojos.WeblogEntryRevision;
import com.wikantik.pressroom.util.DateUtil;
import com.wikantik.pressroom.business.WeblogEntryManager;

/**
 * Entries, their categories, strands, revisions and trash, stored through JPA.
 *
 * <p>This class is the facade over the entry's persistence: it owns the save
 * and the delete, and the order of the steps within them. What needs no part
 * in that order lives in a collaborator of its own: {@link EntryAnchors},
 * {@link EntrySearchQuery}, {@link EntryNeighbours}, {@link EntryProjections},
 * {@link TagAggregateStore} (writes the tag counts), {@link TagStatistics}
 * (reads them), {@link RevisionLog} and {@link TrashLifecycle}.
 */
public class JPAWeblogEntryManagerImpl implements WeblogEntryManager {
    
    private static final Logger log = LoggerFactory.getLogger(JPAWeblogEntryManagerImpl.class);

    /** Locks one entry's row until commit and reads its committed text. */
    private static final String LOCK_ENTRY_TEXT = "SELECT text FROM weblogentry WHERE id = ?1 FOR UPDATE";

    private final Weblogger pressroom;
    private final JPAPersistenceStrategy strategy;
    private final EntryAnchors anchors;
    private final TagAggregateStore tagAggregates;
    private final TagStatistics tagStatistics;
    private final EntryProjections projections;
    private final RevisionLog<WeblogEntry, WeblogEntryRevision> revisions;
    private final TrashLifecycle<WeblogEntry> trash;
    private final List<EntryChangeListener> listeners;
    
    // cached mapping of weblog handle + anchor -> entryIds; the find is free
    // while the entry is in EclipseLink's shared cache (sized in pressroom.properties)
    private final IdLookupCache<String, WeblogEntry> entryByAnchor = new IdLookupCache<>(
            this::getWeblogEntry,
            entry -> anchorKey(entry.getWebsite(), entry.getAnchor()),
            WeblogEntry::getId);
    
    public JPAWeblogEntryManagerImpl(Weblogger pressroom, JPAPersistenceStrategy strategy) {
        this(pressroom, strategy, List.of());
    }

    /** @param listeners told of every committed entry write; see {@link EntryChangeListener} */
    public JPAWeblogEntryManagerImpl(Weblogger pressroom, JPAPersistenceStrategy strategy,
            List<EntryChangeListener> listeners) {
        log.debug("Instantiating JPA Weblog Manager");
        this.pressroom = pressroom;
        this.strategy = strategy;
        this.listeners = List.copyOf(listeners);
        this.anchors = new EntryAnchors(strategy);
        this.tagAggregates = new TagAggregateStore(strategy);
        this.tagStatistics = new TagStatistics(strategy);
        this.projections = new EntryProjections(strategy);
        this.revisions = new RevisionLog<>(strategy, new RevisionLog.Binding<>(
                RevisionRetention.Kind.ENTRY, WeblogEntry.class, WeblogEntryRevision.class,
                "WeblogEntryRevision.getByEntry", WeblogEntry::getId,
                WeblogEntryRevision::setWeblogEntry, WeblogEntryRevision::getWeblogEntry,
                WeblogEntryRevision::getNote, WeblogEntryRevision::setNote,
                WeblogEntryRevision::isKept, WeblogEntryRevision::setKept));
        this.trash = new TrashLifecycle<>(new TrashLifecycle.Binding<>("entry",
                WeblogEntry::getId,
                entry -> entry.getStatus() == PubStatus.TRASHED,
                WeblogEntry::getTrashedAt,
                WeblogEntry::moveToTrash,
                WeblogEntry::restoreFromTrash,
                this::saveWeblogEntry,
                this::lockForPurge,
                this::removeWeblogEntry,
                this::getTrashedEntries));
    }
    
    @Override
    public void saveWeblogCategory(WeblogCategory cat) throws WebloggerException {
        boolean exists = getWeblogCategory(cat.getId()) != null;
        if (!exists) {
            claimCategoryName(cat);
        }

        // update weblog last modified date.  date updated by saveWebsite()
        pressroom.getWeblogManager().saveWeblog(cat.getWeblog());
        this.strategy.store(cat);
    }
    
    /**
     * Refuses a new category whose name its weblog already has. The check
     * runs under a lock on the weblog's category names, held until this
     * transaction ends, because the INSERT happens only at commit: two
     * overlapping creates of one name (a double-submitted form) both found
     * it free and both stored a row, and every lookup of the name then failed
     * on the pair. Now the second waits, and its check (a fresh READ
     * COMMITTED snapshot) sees the first. {@code wc_weblog_name_uq} (V045) is
     * the backstop for anything that bypasses this, a rename included.
     */
    private void claimCategoryName(WeblogCategory cat) throws WebloggerException {
        WeblogLock.CATEGORY_NAMES.take(strategy, cat.getWeblog());
        if (isDuplicateWeblogCategoryName(cat)) {
            throw new DuplicateCategoryNameException(cat.getName());
        }
    }

    @Override
    public void removeWeblogCategory(WeblogCategory cat)
    throws WebloggerException {
        // All entries, trash included -- see WeblogEntrySearchCriteria.forCategory
        // for why a trashed entry still blocks deleting its category.
        if(!getWeblogEntries(WeblogEntrySearchCriteria.forCategory(cat, false)).isEmpty()) {
            throw new WebloggerException("Cannot remove category with entries");
        }

        // A weblog must always keep at least one category, because
        // saveWeblogEntry() below falls back to "the first category found"
        // whenever an entry arrives without one -- which is what happens when
        // the editor's category <select> has nothing to offer. The
        // categories screen already hides Delete on the last row, but that only stops the UI; a
        // direct DELETE of the last category took the last category out
        // from under that fallback and every subsequent entry save died on
        // NoSuchElementException, with no way back through the UI since adding
        // a category is a different screen than the one that now fails.
        if (cat.getWeblog().getWeblogCategories().size() <= 1) {
            throw new WebloggerException("Cannot remove a weblog's last category");
        }

        cat.getWeblog().getWeblogCategories().remove(cat);

        // remove cat
        this.strategy.remove(cat);

        // update weblog last modified date.  date updated by saveWebsite()
        pressroom.getWeblogManager().saveWeblog(cat.getWeblog());
    }

    @Override
    public void moveWeblogCategoryContents(WeblogCategory srcCat,
            WeblogCategory destCat)
            throws WebloggerException {

        // Entries never change weblog: the tag aggregates count each tag row
        // under the weblog it was written with (TagAggregateStore), and a move
        // would leave them counting it in the wrong one.
        if (!srcCat.getWeblog().getId().equals(destCat.getWeblog().getId())) {
            throw new WebloggerException("Cannot move entries to a category of another weblog");
        }
        
        // get all entries in category and subcats
        // Trash included: a trashed entry must move with the category, not be
        // left pointing at a row about to be removed (WeblogEntrySearchCriteria.forCategory).
        List<WeblogEntry> results = getWeblogEntries(WeblogEntrySearchCriteria.forCategory(srcCat, false));
        
        // Loop through entries in src cat, assign them to dest cat
        for (WeblogEntry entry : results) {
            entry.setCategory(destCat);
            this.strategy.store(entry);
        }
    }
    
    /**
     * {@inheritDoc}
     *
     * <p>The moved rows are written, not committed, before the removal:
     * {@link #removeWeblogCategory(WeblogCategory)} refuses a category its
     * query still finds entries in, and that query does not flush first.
     */
    @Override
    public void removeWeblogCategory(WeblogCategory cat, WeblogCategory moveTo) throws WebloggerException {
        moveWeblogCategoryContents(cat, moveTo);
        strategy.getEntityManager(true).flush();
        removeWeblogCategory(cat);
    }

    @Override
    public long getLiveEntryCount(WeblogCategory cat) throws WebloggerException {
        TypedQuery<Long> q = strategy.getDynamicQuery(
                "SELECT COUNT(e) FROM WeblogEntry e WHERE e.category = ?1 AND e.status <> ?2", Long.class);
        q.setParameter(1, cat);
        q.setParameter(2, PubStatus.TRASHED);
        return q.getSingleResult();
    }

    @Override
    public long getPinnedEntryCount(Weblog weblog) throws WebloggerException {
        TypedQuery<Long> q = strategy.getDynamicQuery(
                "SELECT COUNT(e) FROM WeblogEntry e WHERE e.website = ?1 AND e.pinned = TRUE AND e.status <> ?2",
                Long.class);
        q.setParameter(1, weblog);
        q.setParameter(2, PubStatus.TRASHED);
        return q.getSingleResult();
    }

    @Override
    public List<WeblogEntry> getStrandParts(WeblogPage strand, boolean readerVisibleOnly)
            throws WebloggerException {
        String jpql = "SELECT e FROM WeblogEntry e WHERE e.strandPageId = ?1"
                + (readerVisibleOnly ? " AND e.status = ?2 AND e.pubTime <= ?3" : "")
                + " ORDER BY e.strandPosition ASC, e.id ASC";
        TypedQuery<WeblogEntry> q = strategy.getDynamicQuery(jpql, WeblogEntry.class);
        q.setParameter(1, strand.getId());
        if (readerVisibleOnly) {
            q.setParameter(2, PubStatus.PUBLISHED);
            q.setParameter(3, new Timestamp(System.currentTimeMillis()));
        }
        return q.getResultList();
    }

    @Override
    public long getStrandPartCount(WeblogPage strand) throws WebloggerException {
        TypedQuery<Long> q = strategy.getDynamicQuery(
                "SELECT COUNT(e) FROM WeblogEntry e WHERE e.strandPageId = ?1", Long.class);
        q.setParameter(1, strand.getId());
        return q.getSingleResult();
    }

    @Override
    public void appendToStrand(WeblogEntry entry, WeblogPage strand) throws WebloggerException {
        if (strand.getId().equals(entry.getStrandPageId())) {
            return;
        }
        TypedQuery<Integer> q = strategy.getDynamicQuery(
                "SELECT MAX(e.strandPosition) FROM WeblogEntry e WHERE e.strandPageId = ?1", Integer.class);
        q.setParameter(1, strand.getId());
        // AUTO, not the dynamic query's COMMIT: a second append in the same
        // session must see the first one's position before it is flushed.
        q.setFlushMode(FlushModeType.AUTO);
        Integer max = q.getSingleResult();
        entry.setStrandPageId(strand.getId());
        entry.setStrandPosition(max == null ? 1 : max + 1);
    }

    @Override
    public void leaveStrand(WeblogEntry entry) {
        entry.setStrandPageId(null);
        entry.setStrandPosition(null);
    }

    @Override
    public void setStrandParts(WeblogPage strand, List<WeblogEntry> parts) throws WebloggerException {
        Set<String> keep = new HashSet<>();
        for (WeblogEntry part : parts) {
            keep.add(part.getId());
        }
        for (WeblogEntry member : getStrandParts(strand, false)) {
            if (!keep.contains(member.getId())) {
                leaveStrand(member);
                strategy.store(member);
            }
        }
        int position = 1;
        for (WeblogEntry part : parts) {
            part.setStrandPageId(strand.getId());
            part.setStrandPosition(position++);
            strategy.store(part);
        }
        pressroom.getWeblogManager().saveWeblog(strand.getWeblog());
    }

    @Override
    public void saveWeblogEntry(WeblogEntry entry) throws WebloggerException {
        saveWeblogEntry(entry, null);
    }

    @Override
    public void saveWeblogEntry(WeblogEntry entry, User editor) throws WebloggerException {
        saveWeblogEntry(entry, editor, null);
    }

    @Override
    public void saveWeblogEntry(WeblogEntry entry, User editor, String revisionNote) throws WebloggerException {
        save(entry, editor, revisionNote, false);
    }

    @Override
    public void restoreRevision(WeblogEntry entry, WeblogEntryRevision revision, User editor)
            throws WebloggerException {
        entry.setTitle(revision.getTitle());
        entry.setText(revision.getText());
        entry.setSummary(revision.getSummary());
        save(entry, editor, null, true);
    }

    /** The save; {@code restore} marks one that puts a revision back, which is never coalesced. */
    private void save(WeblogEntry entry, User editor, String revisionNote, boolean restore)
            throws WebloggerException {

        // Read before the save re-snapshots the loaded status below.
        PubStatus previousStatus = entry.getLoadedStatus();
        boolean wasPublished = previousStatus == PubStatus.PUBLISHED;

        if (entry.getCategory() == null) {
            // Entry is invalid without category, so use the first one found.
            // removeWeblogCategory() guarantees there is one; if that invariant
            // is ever breached, say so rather than letting an iterator throw
            // NoSuchElementException with no hint of what is actually wrong.
            Iterator<WeblogCategory> cats =
                    entry.getWebsite().getWeblogCategories().iterator();
            if (!cats.hasNext()) {
                throw new WebloggerException("Weblog "
                        + entry.getWebsite().getHandle()
                        + " has no categories; cannot save an entry without one");
            }
            entry.setCategory(cats.next());
        }

        // Entry is invalid without local. if missing use weblog default
        if (entry.getLocale() == null) {
            entry.setLocale(entry.getWebsite().getLocale());
        }
        
        anchors.claim(entry);
        claimPin(entry);
        
        // if the entry was published to future, set status as SCHEDULED
        // we only consider an entry future published if it is scheduled
        // more than 1 minute into the future; within that minute (a client
        // clock running fast) it stays PUBLISHED with pubTime = now, because
        // listings ask for pubTime <= now and nothing expires a cached page
        // when the minute passes
        entry.scheduleIfFuture(new Timestamp(System.currentTimeMillis()));

        // A tag counts once for every PUBLISHED entry carrying it. Every tag
        // this save may have touched is recounted from the database at
        // commit (TagAggregateStore), never derived from what this session
        // believes the entry looked like before: a concurrent save of the
        // same entry may have changed that.
        Set<String> touched = tagNames(entry.getTags());
        touched.addAll(tagNames(entry.getRemovedTags()));
        tagAggregates.recount(entry, touched);

        for (WeblogEntryTag tag : entry.getRemovedTags()) {
            this.strategy.remove(tag);
        }
        
        // Store value object (creates new or updates existing)
        entry.setUpdateTime(new Timestamp(new Date().getTime()));

        this.strategy.store(entry);

        // What the revision RECORDS is the pre-save content, captured when
        // the entry was loaded; it is written once this save has committed.
        recordRevision(entry, editor, revisionNote, restore);

        // First arrival at PUBLISHED is a first-party outcome the analytics
        // tier joins against traffic. Best-effort: an event insert must never
        // fail the save that produced it.
        if (entry.getStatus() == PubStatus.PUBLISHED
                && entry.getLoadedStatus() != PubStatus.PUBLISHED) {
            try {
                PressroomEvent event = PressroomEvent.of(entry.getWebsite(),
                        PressroomEvent.EventType.ENTRY_PUBLISHED);
                event.setEntryAnchor(entry.getAnchor());
                event.setOccurredAt(new Timestamp(System.currentTimeMillis()));
                pressroom.getEventManager().record(event);
            } catch (Exception ex) {
                log.warn("Could not record entry_published event for {}",
                        entry.getAnchor(), ex);
            }
        }

        // The entry's new content is now what a further save in this session
        // would be replacing.
        entry.snapshotLoadedContent();
        
        // update weblog last modified date.  date updated by saveWeblog().
        // Leaving PUBLISHED counts as much as arriving there: an unpublished
        // (or re-scheduled) entry must leave every cached page and sitemap,
        // and those expire only through this timestamp.
        if (entry.isPublished() || wasPublished) {
            pressroom.getWeblogManager().saveWeblog(entry.getWebsite());
        }

        announce(new EntryChanged(entry, previousStatus, entry.getStatus(), false));
    }

    /**
     * Tells every {@link EntryChangeListener} once this unit of work has
     * committed. A write that is rolled back, or never flushed, tells no one.
     * A listener that fails is logged and the rest still run: the write is
     * already durable.
     */
    private void announce(EntryChanged change) {
        if (listeners.isEmpty()) {
            return;
        }
        strategy.runAfterCommit(() -> {
            for (EntryChangeListener listener : listeners) {
                try {
                    listener.entryChanged(change);
                } catch (WebloggerException | RuntimeException e) {
                    log.error("{} failed for entry {}", listener.getClass().getSimpleName(),
                            change.entry().getId(), e);
                }
            }
        });
    }
    
    /**
     * Records what this save is about to displace, and prunes to the
     * configured retention, once the save has committed.
     *
     * <p>Retention lives in {@code entry.revisions.retention}: -1 (the
     * default) keeps everything, 0 records nothing, and a positive n keeps the
     * n newest.
     *
     * <p>A failure here must not cost the author their save -- revisions are a
     * convenience, the entry is the work. Written in the save's own
     * transaction, a revision row the database refused (a constraint, a lost
     * connection) failed the commit and took the save with it, whatever was
     * caught here. So the revision is written after that commit, in a
     * transaction of its own ({@link RevisionLog#record}), where a failure is
     * logged and costs only the revision. A save that never commits records
     * nothing.
     */
    private void recordRevision(WeblogEntry entry, User editor, String revisionNote, boolean restore) {
        // The acting user, null for a save no person made, even where the
        // revision's creator falls back to the entry's own: coalescing joins
        // only one person's own repeated saves.
        String actor = editor != null ? editor.getUserName() : null;
        revisions.record(entry,
                () -> entry.contentBeingReplaced(actor != null ? actor : entry.getCreatorUserName()),
                revisionNote, actor, restore);
    }

    /** Created on first use: it needs the factory, which the strategy has only once it is running. */
    private volatile RevisionSweeper revisionSweeper;

    private RevisionSweeper revisionSweeper() {
        RevisionSweeper sweeper = revisionSweeper;
        if (sweeper == null) {
            synchronized (this) {
                sweeper = revisionSweeper;
                if (sweeper == null) {
                    sweeper = new RevisionSweeper(strategy.getEntityManager(false).getEntityManagerFactory());
                    revisionSweeper = sweeper;
                }
            }
        }
        return sweeper;
    }

    @Override
    public void setRevisionKept(WeblogEntryRevision revision, boolean kept) throws WebloggerException {
        revisions.setKept(revision, kept);
    }

    @Override
    public RevisionSweep.Report sweepRevisions(boolean dryRun) {
        return revisionSweeper().sweep(dryRun);
    }

    @Override
    public RevisionSweep.Stats revisionStats() throws WebloggerException {
        try {
            return revisionSweeper().stats();
        } catch (RuntimeException e) {
            throw new WebloggerException("Could not read the revision figures", e);
        }
    }

    @Override
    public List<WeblogEntryRevision> getRevisions(WeblogEntry entry) throws WebloggerException {
        return revisions.list(entry);
    }

    @Override
    public WeblogEntryRevision getRevision(String id) throws WebloggerException {
        return revisions.get(id);
    }

    @Override
    public void removeWeblogEntry(WeblogEntry entry) throws WebloggerException {
        PicksLock.beforeDeletingPosts(strategy);
        remove(entry, false);
    }

    @Override
    public void removeWeblogEntries(Weblog weblog) throws WebloggerException {
        PicksLock.beforeDeletingPosts(strategy);
        TypedQuery<WeblogEntry> query = strategy.getNamedQuery("WeblogEntry.getByWebsite", WeblogEntry.class);
        query.setParameter(1, weblog);
        for (WeblogEntry entry : query.getResultList()) {
            remove(entry, true);
        }
    }

    /**
     * The one hard delete. {@code withWeblog}: the weblog is being deleted
     * too, so it is not saved for the entry's sake and the change says so.
     */
    private void remove(WeblogEntry entry, boolean withWeblog) throws WebloggerException {
        Weblog weblog = entry.getWebsite();

        // Revisions FK the entry, so they go first. The database would cascade
        // anyway, but doing it here keeps the persistence context in step --
        // EclipseLink does not know about a cascade it did not issue.
        Query removeRevisions = strategy.getNamedUpdate("WeblogEntryRevision.removeByEntry");
        removeRevisions.setParameter(1, entry);
        removeRevisions.executeUpdate();

        // reader comments cascade in the database too; removing the entities
        // keeps the shared cache from serving them after the entry is gone
        pressroom.getCommentManager().removeCommentsForEntry(entry);

        // remove tag & tag aggregates
        if (entry.getTags() != null) {
            tagAggregates.recount(weblog, tagNames(entry.getTags()));
            for (WeblogEntryTag tag : entry.getTags()) {
                this.strategy.remove(tag);
            }
        }
        
        // remove attributes
        if (entry.getEntryAttributes() != null) {
            for (Iterator<WeblogEntryAttribute> it = entry.getEntryAttributes().iterator(); it.hasNext(); ) {
                WeblogEntryAttribute att = it.next();
                it.remove();
                this.strategy.remove(att);
            }
        }

        // remove entry
        this.strategy.remove(entry);
        
        // update weblog last modified date.  date updated by saveWebsite()
        if (entry.isPublished() && !withWeblog) {
            pressroom.getWeblogManager().saveWeblog(weblog);
        }
        
        // remove entry from cache mapping
        this.entryByAnchor.evict(anchorKey(entry.getWebsite(), entry.getAnchor()));

        announce(new EntryChanged(entry, entry.getStatus(), null, true, withWeblog));
    }

    /**
     * {@inheritDoc}
     *
     * <p>Goes through {@code saveWeblogEntry} like every other status change
     * in this class, which takes a published entry's tags out of the tag
     * counts (they follow the status as loaded against the status as saved).
     * {@code saveWeblogEntry} bumps the weblog's {@code lastModified} when
     * the entry was LOADED as PUBLISHED; this method also makes an explicit
     * {@code saveWeblog} call from the in-memory status it saw before
     * trashing, so an entry that was never loaded is covered too --
     * {@code WeblogPageCache} has no CacheHandler and expires a rendered page
     * only by comparing it against that timestamp (docs/dev/themes-and-templates.md,
     * "Templates"), so without this a reader keeps seeing a trashed post on
     * the cached home page until something unrelated happens to bump it.
     *
     * <p>{@code saveWeblogEntry}'s revision recording compares only
     * title/text/summary, so a pure status change deposits no revision, and
     * its {@code ENTRY_PUBLISHED} event gate requires the NEW status to be
     * PUBLISHED, which TRASHED never is -- so trashing a published entry
     * fires no event either.
     */
    @Override
    public void trashWeblogEntry(WeblogEntry entry) throws WebloggerException {
        boolean wasPublished = entry.isPublished();
        trash.trash(entry);

        if (wasPublished) {
            pressroom.getWeblogManager().saveWeblog(entry.getWebsite());
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>Always DRAFT -- never the status the entry held before it was
     * trashed, because nothing records what that was. Restoring to whatever
     * came before would mean an undelete of a formerly-published entry could
     * silently republish it to feeds, the sitemap and every subscriber; one
     * extra click to hit Publish again is the safer failure mode, so this
     * intentionally does not try to remember or infer the prior status.
     *
     * <p>Unlike {@link #trashWeblogEntry}, this needs no explicit
     * {@code weblog.lastModified} bump, and changes no tag counts.
     * TRASHED and DRAFT are both absent from every reader-facing query path
     * (see {@code WeblogEntrySearchCriteria}'s default exclusion of
     * TRASHED, and DRAFT was never included to begin with), so nothing a
     * reader can see changes by moving an entry between them, and
     * {@code trashWeblogEntry} already decremented the tag counts on the
     * way in whenever the entry being restored had been published -- there
     * is nothing left here to undo.
     *
     * <p>The trash does not count toward the pin limit, so other posts may
     * have been pinned up to {@link EntryPins#MAX_PER_WEBLOG} meanwhile; a
     * pinned entry restored then comes back unpinned rather than make one
     * more. Counted while the entry is still TRASHED, so the count is of the
     * others alone.
     */
    @Override
    public void restoreWeblogEntry(WeblogEntry entry) throws WebloggerException {
        trash.restore(entry, restoring -> {
            // a trashed pin is not among the counted, so it comes back as a new one
            if (restoring.getPinned() && !hasPinRoom(restoring)) {
                restoring.setPinned(Boolean.FALSE);
            }
        });
    }

    /**
     * Refuses a save that would pin one post more than
     * {@link EntryPins#MAX_PER_WEBLOG}. The editor and the API check first,
     * but unlocked, so two pins sent at once both found room and the blog
     * ended with four; this repeats the count under the weblog's pin lock,
     * held until the transaction ends, so the second waits for the first's
     * commit and counts it. Only a new pin is checked: an entry that already
     * counted (pinned, out of the trash) re-saves freely.
     */
    private void claimPin(WeblogEntry entry) throws WebloggerException {
        if (entry.countsAsPin() && !entry.wasLoadedAsPin() && !hasPinRoom(entry)) {
            throw new PinLimitException(entry.getWebsite().getHandle());
        }
    }

    /**
     * Whether the weblog has room for {@code entry} as one more pin: its pins
     * other than this entry, counted under the weblog's pin lock ({@link
     * WeblogLock#PINNED_ENTRIES}). The lock is re-entrant within the
     * transaction, so restore's check and the save after it take it once.
     */
    private boolean hasPinRoom(WeblogEntry entry) throws WebloggerException {
        Weblog weblog = entry.getWebsite();
        WeblogLock.PINNED_ENTRIES.take(strategy, weblog);
        TypedQuery<Long> q = strategy.getDynamicQuery(
                "SELECT COUNT(e) FROM WeblogEntry e WHERE e.website = ?1 AND e.pinned = TRUE AND e.status <> ?2"
                        + " AND e.id <> ?3", Long.class);
        q.setParameter(1, weblog);
        q.setParameter(2, PubStatus.TRASHED);
        q.setParameter(3, entry.getId());
        return !EntryPins.wouldExceed(false, true, q.getSingleResult());
    }

    /**
     * {@inheritDoc}
     *
     * <p>Routed through {@link #getWeblogEntries(WeblogEntrySearchCriteria)}
     * like every other entry listing, rather than a hand-written query --
     * the TRASHED dimension is meant to live in exactly one query path (see
     * the W5 trash design). An explicit {@code status == TRASHED} names the
     * entries directly, and {@link WeblogEntrySearchCriteria.SortBy#TRASH_TIME}
     * sorts by {@code trashedAt}, the only timestamp guaranteed non-null for
     * an entry that was trashed before ever being published.
     */
    @Override
    public List<WeblogEntry> getTrashedEntries(Weblog weblog) throws WebloggerException {
        if (weblog == null) {
            throw new WebloggerException("weblog is null");
        }
        WeblogEntrySearchCriteria wesc = new WeblogEntrySearchCriteria();
        wesc.setWeblog(weblog);
        wesc.setStatus(PubStatus.TRASHED);
        wesc.setSortBy(WeblogEntrySearchCriteria.SortBy.TRASH_TIME);
        wesc.setSortOrder(WeblogEntrySearchCriteria.SortOrder.DESCENDING);
        return getWeblogEntries(wesc);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Deletes one entry at a time through {@link #removeWeblogEntry},
     * deliberately: that is the only permanent-deletion path in this class
     * (also used by "delete forever" and the weblog-deletion cascade), and a
     * bulk JPQL delete here would bypass its revision/tag/attribute cleanup
     * the same way a bulk entry delete would.
     */
    @Override
    public int purgeTrash(Weblog weblog, int retentionDays) throws WebloggerException {
        // A negative retention (-1, and defensively any other) keeps the trash forever.
        return trash.purge(weblog, retentionDays);
    }

    /**
     * Reads a purge candidate again under a row lock. The row lock is a lock
     * on the post, so the related-posts lock comes first ({@link PicksLock}):
     * taken after it, a store waiting on the row could hold what the deletion
     * then waits for.
     */
    private void lockForPurge(WeblogEntry entry) throws WebloggerException {
        PicksLock.beforeDeletingPosts(strategy);
        strategy.getEntityManager(true).refresh(entry, LockModeType.PESSIMISTIC_WRITE);
    }

    /** The purge step on one candidate; see {@link TrashLifecycle#removeIfStillTrashed}. */
    boolean removeIfStillTrashed(WeblogEntry entry, Timestamp cutoff) throws WebloggerException {
        return trash.removeIfStillTrashed(entry, cutoff);
    }

    @Override
    public List<WeblogCategory> getWeblogCategories(Weblog website)
    throws WebloggerException {
        if (website == null) {
            throw new WebloggerException("website is null");
        }
        
        TypedQuery<WeblogCategory> q = strategy.getNamedQuery(
                "WeblogCategory.getByWeblog", WeblogCategory.class);
        q.setParameter(1, website);
        return q.getResultList();
    }

    @Override
    public List<WeblogEntry> getWeblogEntries(WeblogEntrySearchCriteria wesc) throws WebloggerException {

        WeblogCategory cat = null;
        if (StringUtils.isNotEmpty(wesc.getCatName()) && wesc.getWeblog() != null) {
            cat = getWeblogCategoryByName(wesc.getWeblog(), wesc.getCatName());
            if (cat == null) {
                // A category was asked for and no such category exists, so
                // nothing can match. Leaving the filter off instead would answer
                // the old URL of a renamed category with the whole archive.
                return Collections.emptyList();
            }
        }

        TypedQuery<WeblogEntry> query = EntrySearchQuery.create(strategy, wesc, cat);
        JpqlParameters.page(query, wesc.getOffset(), wesc.getMaxResults());
        if (wesc.getMaxResults() <= 0) {
            return query.getResultList();
        }
        // A page (a feed, an API list, a theme's list): read its entries'
        // tags in one IN query instead of one per entry. EclipseLink's shared
        // cache holds a bounded number of entries (eclipselink.cache.size.
        // WeblogEntry, 5000 by default; docs/dev/database.md), so a page's
        // entries may have been rebuilt with their tags unloaded, and the feed
        // and the API show every one.
        // Loaded here, at once: an untouched batch holder keeps the whole
        // query and every row it read (text included) alive in the cache.
        // Unbounded lists (a reindex reads every entry) are left lazy, so a
        // cached entry never pins more than its own row.
        query.setHint(QueryHints.BATCH, "e.tags");
        query.setHint(QueryHints.BATCH_TYPE, BatchFetchType.IN);
        List<WeblogEntry> page = query.getResultList();
        PersistenceUnitUtil loader = strategy.getEntityManager(false)
                .getEntityManagerFactory().getPersistenceUnitUtil();
        for (WeblogEntry entry : page) {
            loader.load(entry, "tags");
        }
        return page;
    }
    
    @Override
    public List<WeblogEntry> getWeblogEntriesPinnedToMain(Integer max)
    throws WebloggerException {
        TypedQuery<WeblogEntry> query = strategy.getNamedQuery(
                "WeblogEntry.getByPinnedToMain&statusOrderByPubTimeDesc", WeblogEntry.class);
        query.setParameter(1, Boolean.TRUE);
        query.setParameter(2, PubStatus.PUBLISHED);
        if (max != null) {
            query.setMaxResults(max);
        }
        return query.getResultList();
    }
    
    @Override
    public void removeWeblogEntryAttribute(String name, WeblogEntry entry)
    throws WebloggerException {

        // Not a method of WeblogEntry, because taking the attribute out of the
        // entry's collection does not delete its row.

        for (Iterator<WeblogEntryAttribute> it = entry.getEntryAttributes().iterator(); it.hasNext();) {
            WeblogEntryAttribute entryAttribute = it.next();
            if (entryAttribute.getName().equals(name)) {

                //Remove it from database
                this.strategy.remove(entryAttribute);

                //Remove it from the collection
                it.remove();
            }
        }
    }
    
    private static Set<String> tagNames(Collection<WeblogEntryTag> tags) {
        Set<String> names = new HashSet<>();
        for (WeblogEntryTag tag : tags) {
            names.add(tag.getName());
        }
        return names;
    }

    @Override
    public WeblogEntry getWeblogEntryByAnchor(Weblog website,
            String anchor) throws WebloggerException {
        
        if (website == null) {
            throw new WebloggerException("Website is null");
        }
        
        if (anchor == null) {
            throw new WebloggerException("Anchor is null");
        }
        
        return entryByAnchor.find(anchorKey(website, anchor), key -> {
            TypedQuery<WeblogEntry> q = strategy.getNamedQuery(
                    "WeblogEntry.getByWebsite&AnchorOrderByPubTimeDesc", WeblogEntry.class);
            q.setParameter(1, website);
            q.setParameter(2, anchor);
            return q.getSingleResultOrNull();
        });
    }

    private static String anchorKey(Weblog website, String anchor) {
        return website.getHandle() + ":" + anchor;
    }

    /**
     * {@inheritDoc}
     *
     * <p>See {@link EntryAnchors#generate}.
     */
    @Override
    public String createAnchor(WeblogEntry entry) throws WebloggerException {
        return anchors.generate(entry);
    }

    @Override
    public boolean isDuplicateWeblogCategoryName(WeblogCategory cat)
    throws WebloggerException {
        return getWeblogCategoryByName(
                cat.getWeblog(), cat.getName()) != null;
    }
    
    @Override
    public boolean isWeblogCategoryInUse(WeblogCategory cat)
    throws WebloggerException {
        TypedQuery<WeblogEntry> q = strategy.getNamedQuery("WeblogEntry.getByCategory", WeblogEntry.class);
        q.setParameter(1, cat);
        // one row answers it
        q.setMaxResults(1);
        return !q.getResultList().isEmpty();
    }
    
    @Override
    public WeblogCategory getWeblogCategory(String id)
    throws WebloggerException {
        return this.strategy.load(
                WeblogCategory.class, id);
    }
    
    //--------------------------------------------- WeblogCategory Queries
    
    @Override
    public WeblogCategory getWeblogCategoryByName(Weblog weblog,
            String categoryName) throws WebloggerException {
        TypedQuery<WeblogCategory> q = strategy.getNamedQuery(
                "WeblogCategory.getByWeblog&Name", WeblogCategory.class);
        q.setParameter(1, weblog);
        q.setParameter(2, categoryName);
        return q.getSingleResultOrNull();
    }

    @Override
    public WeblogEntry getWeblogEntry(String id) throws WebloggerException {
        return strategy.load(WeblogEntry.class, id);
    }
    
    @Override
    public Map<Date, List<WeblogEntry>> getWeblogEntryObjectMap(WeblogEntrySearchCriteria wesc) throws WebloggerException {
        // Day keys follow the criteria's sort order, so a day map read oldest
        // first iterates oldest first.
        Map<Date, List<WeblogEntry>> map =
                wesc.getSortOrder() == WeblogEntrySearchCriteria.SortOrder.ASCENDING
                        ? new TreeMap<>() : new TreeMap<>(Collections.reverseOrder());

        List<WeblogEntry> entries = getWeblogEntries(wesc);

        Calendar cal = Calendar.getInstance();
        if (wesc.getWeblog() != null) {
            cal.setTimeZone(wesc.getWeblog().getTimeZoneInstance());
        }

        for (WeblogEntry entry : entries) {
            Date sDate = DateUtil.getNoonOfDay(entry.getPubTime(), cal);
            List<WeblogEntry> dayEntries = map.computeIfAbsent(sDate, k -> new ArrayList<>());
            dayEntries.add(entry);
        }
        return map;
    }

    @Override
    public Map<Date, String> getWeblogEntryStringMap(WeblogEntrySearchCriteria wesc) throws WebloggerException {
        Map<Date, String> map = new TreeMap<>(Collections.reverseOrder());

        List<WeblogEntry> entries = getWeblogEntries(wesc);

        Calendar cal = Calendar.getInstance();
        SimpleDateFormat formatter = DateUtil.get8charDateFormat();
        if (wesc.getWeblog() != null) {
            TimeZone tz = wesc.getWeblog().getTimeZoneInstance();
            cal.setTimeZone(tz);
            formatter.setTimeZone(tz);
        }

        for (WeblogEntry entry : entries) {
            Date sDate = DateUtil.getNoonOfDay(entry.getPubTime(), cal);
            if (map.get(sDate) == null) {
                map.put(sDate, formatter.format(sDate));
            }
        }
        return map;
    }

    @Override
    public WeblogEntry getNextEntry(WeblogEntry current,
            String catName, String locale) throws WebloggerException {
        return neighbour(current, catName, locale, EntryNeighbours.Direction.NEXT);
    }
    
    @Override
    public WeblogEntry getPreviousEntry(WeblogEntry current,
            String catName, String locale) throws WebloggerException {
        return neighbour(current, catName, locale, EntryNeighbours.Direction.PREVIOUS);
    }

    private WeblogEntry neighbour(WeblogEntry current, String catName, String locale,
            EntryNeighbours.Direction direction) throws WebloggerException {
        if (current == null) {
            return null;
        }
        WeblogCategory category = null;
        if (catName != null) {
            category = getWeblogCategoryByName(current.getWebsite(), catName);
            if (category == null) {
                throw new WebloggerException("Cannot find category: " + catName);
            }
        }
        return EntryNeighbours.find(strategy, current, category, locale, direction);
    }
    
    @Override
    public void release() {}

    @Override
    public List<TagStat> getPopularTags(Weblog website, Date startDate, int offset, int limit)
            throws WebloggerException {
        return tagStatistics.mostUsed(website, startDate, offset, limit);
    }

    @Override
    public List<TagStat> getTags(Weblog website, String sortBy, String startsWith, int offset, int limit)
            throws WebloggerException {
        return tagStatistics.list(website, sortBy, startsWith, offset, limit);
    }

    @Override
    public boolean getTagComboExists(List<String> tags, Weblog weblog) throws WebloggerException {
        return tagStatistics.allInUse(tags, weblog);
    }

    @Override
    public boolean hasEntriesCreatedBy(User user) throws WebloggerException {
        TypedQuery<String> q = strategy.getNamedQuery("WeblogEntry.getIdsByCreator", String.class);
        q.setParameter(1, user.getUserName());
        q.setMaxResults(1);
        return !q.getResultList().isEmpty();
    }

    @Override
    public long getEntryCount() throws WebloggerException {
        TypedQuery<Long> q = strategy.getNamedQuery(
                "WeblogEntry.getCountDistinctByStatus", Long.class);
        q.setParameter(1, PubStatus.PUBLISHED);
        return q.getResultList().get(0);
    }
    
    @Override
    public long getEntryCount(Weblog website) throws WebloggerException {
        return getEntryCount(website, PubStatus.PUBLISHED);
    }

    @Override
    public long getEntryCount(Weblog website, PubStatus status) throws WebloggerException {
        TypedQuery<Long> q = strategy.getNamedQuery(
                "WeblogEntry.getCountDistinctByStatus&Website", Long.class);
        q.setParameter(1, status);
        q.setParameter(2, website);
        return q.getResultList().get(0);
    }

    @Override
    public List<WeblogEntry> getPublishedEntriesInBox(Weblog excluded, GeoBox box, int max)
            throws WebloggerException {
        return strategy.getDynamicQuery(
                        box.crossesAntimeridian() ? ENTRIES_IN_BOX_ACROSS_180 : ENTRIES_IN_BOX, WeblogEntry.class)
                .setParameter(1, PubStatus.PUBLISHED)
                .setParameter(2, new Timestamp(System.currentTimeMillis()))
                .setParameter(3, excluded)
                .setParameter(4, Boolean.TRUE)
                .setParameter(5, Boolean.FALSE)
                .setParameter(6, box.south())
                .setParameter(7, box.north())
                .setParameter(8, box.west())
                .setParameter(9, box.east())
                .setMaxResults(max)
                .getResultList();
    }

    /**
     * Other weblogs' posts a reader may be offered, inside a latitude band.
     * The weblog and noindex conditions repeat DiscoveryEligibility so that
     * rows it would drop do not use up the row limit; that class stays the
     * rule, and the caller applies it.
     */
    private static final String ENTRIES_IN_BAND =
            "SELECT e FROM WeblogEntry e WHERE e.status = ?1 AND e.pubTime <= ?2 AND e.website <> ?3"
            + " AND e.website.visible = ?4 AND e.website.active = ?4 AND e.website.siteSpace = ?5"
            + " AND (e.noindex IS NULL OR e.noindex = ?5)"
            + " AND e.geoLatitude BETWEEN ?6 AND ?7 AND ";

    private static final String NEWEST_FIRST = " ORDER BY e.pubTime DESC, e.id";

    private static final String ENTRIES_IN_BOX =
            ENTRIES_IN_BAND + "e.geoLongitude BETWEEN ?8 AND ?9" + NEWEST_FIRST;

    /** West of 180 or east of -180: the box runs across the antimeridian. */
    private static final String ENTRIES_IN_BOX_ACROSS_180 =
            ENTRIES_IN_BAND + "(e.geoLongitude >= ?8 OR e.geoLongitude <= ?9)" + NEWEST_FIRST;

    @Override
    public List<SitemapEntry> getSitemapEntries(Weblog weblog, int maxResults) throws WebloggerException {
        return projections.sitemapEntries(weblog, maxResults);
    }

    @Override
    public List<DiscoveryCandidate> getDiscoveryCandidates() throws WebloggerException {
        return projections.discoveryCandidates();
    }

    @Override
    public Map<String, Long> getPublishedEntryCounts() throws WebloggerException {
        return projections.publishedCountsByWeblog();
    }

    @Override
    public Map<String, Long> getSharedTagCounts(WeblogEntry entry) throws WebloggerException {
        return projections.sharedTagCounts(entry);
    }

    @Override
    public BlogStanding getBlogStanding(Weblog weblog, Date asOf) throws WebloggerException {
        return projections.blogStanding(weblog, asOf);
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@code SELECT ... FOR UPDATE} under READ COMMITTED: a row another
     * transaction has written waits for that transaction, then is read as it
     * committed. Native, so the answer is the database's and never this
     * persistence context's copy; flush mode COMMIT, so nothing pending is
     * written (and row-locked) first.
     */
    @Override
    public String lockEntryText(WeblogEntry entry) throws WebloggerException {
        Query q = strategy.getNativeQuery(LOCK_ENTRY_TEXT);
        q.setFlushMode(FlushModeType.COMMIT);
        q.setParameter(1, entry.getId());
        List<?> rows = q.getResultList();
        return rows.isEmpty() ? null : (String) rows.get(0);
    }

}
