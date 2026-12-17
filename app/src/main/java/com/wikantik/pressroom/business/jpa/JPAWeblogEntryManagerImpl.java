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
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.text.SimpleDateFormat;
import java.sql.Timestamp;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.NoResultException;
import jakarta.persistence.PersistenceUnitUtil;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import org.eclipse.persistence.annotations.BatchFetchType;
import org.eclipse.persistence.config.QueryHints;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.text.StringEscapeUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.AnchorLockTimeoutException;
import com.wikantik.pressroom.business.AnchorTakenException;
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
import com.wikantik.pressroom.pojos.TagStatComparator;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.pojos.WeblogEntryTag;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.business.BlogStanding;
import com.wikantik.pressroom.pojos.WeblogEntryAttribute;
import com.wikantik.pressroom.pojos.WeblogEntryRevision;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.util.DateUtil;
import com.wikantik.pressroom.business.WeblogEntryManager;


/**
 * JPAWeblogManagerImpl.java
 *
 * Created on May 31, 2006, 4:08 PM
 *
 */
public class JPAWeblogEntryManagerImpl implements WeblogEntryManager {
    
    private static final Logger log = LoggerFactory.getLogger(JPAWeblogEntryManagerImpl.class);

    /** Advisory-lock key prefix for a weblog's anchors; see claimAnchor. */
    private static final String ANCHOR_LOCK_PREFIX = "weblogentry.anchor:";

    /** Locks one entry's row until commit and reads its committed text. */
    private static final String LOCK_ENTRY_TEXT = "SELECT text FROM weblogentry WHERE id = ?1 FOR UPDATE";

    /** Advisory-lock key prefix for a weblog's category names; see claimCategoryName. */
    private static final String CATEGORY_LOCK_PREFIX = "weblogcategory.name:";

    /** Advisory-lock key prefix for a weblog's pins; see claimPin. */
    private static final String PIN_LOCK_PREFIX = "weblogentry.pins:";

    /** Startup property: the longest wait, in seconds, for a weblog's anchor (or category name, or pin) lock. */
    private static final String ANCHOR_LOCK_TIMEOUT = "weblogentry.anchor.lockTimeoutSeconds";

    private static final int DEFAULT_ANCHOR_LOCK_TIMEOUT = 10;

    /** {@code weblogentry.anchor} is varchar(255) (V002__baseline_schema.sql). */
    private static final int ANCHOR_MAX_LENGTH = 255;
    
    private final Weblogger pressroom;
    private final JPAPersistenceStrategy strategy;
    private final TagAggregateStore tagAggregates;
    private final RevisionLog<WeblogEntry, WeblogEntryRevision> revisions;
    private final TrashLifecycle<WeblogEntry> trash;
    private final List<EntryChangeListener> listeners;
    
    // cached mapping of weblog handle + anchor -> entryIds; the find is free
    // while the entry is in EclipseLink's shared cache (sized in pressroom.properties)
    private final IdLookupCache<String, WeblogEntry> entryByAnchor = new IdLookupCache<>(
            this::getWeblogEntry,
            entry -> anchorKey(entry.getWebsite(), entry.getAnchor()),
            WeblogEntry::getId);
    
    private static final Comparator<TagStat> TAG_STAT_NAME_COMPARATOR = new TagStatComparator();
    
    /** Most used first; tags used equally often by name, as the query that cut the list ordered them. */
    private static final Comparator<TagStat> TAG_STAT_COUNT_REVERSE_COMPARATOR =
            Comparator.comparingInt(TagStat::getCount).reversed().thenComparing(TagStat::getName);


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
        this.tagAggregates = new TagAggregateStore(strategy);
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
    
    /**
     * @inheritDoc
     */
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
     * the backstop for anything that bypasses this, a rename included. The
     * wait is bounded like the anchor lock's (see claimAnchor).
     */
    private void claimCategoryName(WeblogCategory cat) throws WebloggerException {
        Weblog weblog = cat.getWeblog();
        int timeout = WebloggerConfig.getIntProperty(ANCHOR_LOCK_TIMEOUT, DEFAULT_ANCHOR_LOCK_TIMEOUT);
        if (!strategy.lockUntilCommit(CATEGORY_LOCK_PREFIX + weblog.getId(), timeout)) {
            throw new WebloggerException("Gave up after " + timeout
                    + "s waiting for the category lock of weblog " + weblog.getHandle());
        }
        if (isDuplicateWeblogCategoryName(cat)) {
            throw new DuplicateCategoryNameException(cat.getName());
        }
    }

    /**
     * @inheritDoc
     */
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

    /**
     * @inheritDoc
     */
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

    /**
     * @inheritDoc
     */
    // TODO: perhaps the createAnchor() and queuePings() items should go outside this method?
    @Override
    public void saveWeblogEntry(WeblogEntry entry) throws WebloggerException {
        saveWeblogEntry(entry, null);
    }

    /**
     * @inheritDoc
     */
    @Override
    public void saveWeblogEntry(WeblogEntry entry, User editor) throws WebloggerException {
        saveWeblogEntry(entry, editor, null);
    }

    /**
     * @inheritDoc
     */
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
        
        claimAnchor(entry);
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
     * transaction of its own ({@link #storeRevision}), where a failure is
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
     * @inheritDoc
     *
     * <p>Goes through {@code saveWeblogEntry} like every other status change
     * in this class, which takes a published entry's tags out of the tag
     * counts (they follow the status as loaded against the status as saved).
     * {@code saveWeblogEntry} bumps the weblog's {@code lastModified} when
     * the entry was LOADED as PUBLISHED; this method also makes an explicit
     * {@code saveWeblog} call from the in-memory status it saw before
     * trashing, so an entry that was never loaded is covered too --
     * {@code WeblogPageCache} has no CacheHandler and expires a rendered page
     * only by comparing it against that timestamp (see the Templates section
     * of CLAUDE.md), so without this a reader keeps seeing a trashed post on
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
     * @inheritDoc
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
     * other than this entry, counted under the weblog's pin lock (bounded as
     * the anchor lock is; see claimAnchor). The lock is re-entrant within the
     * transaction, so restore's check and the save after it take it once.
     */
    private boolean hasPinRoom(WeblogEntry entry) throws WebloggerException {
        Weblog weblog = entry.getWebsite();
        int timeout = WebloggerConfig.getIntProperty(ANCHOR_LOCK_TIMEOUT, DEFAULT_ANCHOR_LOCK_TIMEOUT);
        if (!strategy.lockUntilCommit(PIN_LOCK_PREFIX + weblog.getId(), timeout)) {
            throw new WebloggerException("Gave up after " + timeout
                    + "s waiting for the pin lock of weblog " + weblog.getHandle());
        }
        TypedQuery<Long> q = strategy.getDynamicQuery(
                "SELECT COUNT(e) FROM WeblogEntry e WHERE e.website = ?1 AND e.pinned = TRUE AND e.status <> ?2"
                        + " AND e.id <> ?3", Long.class);
        q.setParameter(1, weblog);
        q.setParameter(2, PubStatus.TRASHED);
        q.setParameter(3, entry.getId());
        return !EntryPins.wouldExceed(false, true, q.getSingleResult());
    }

    /**
     * @inheritDoc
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
     * @inheritDoc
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

    private List<WeblogEntry> getNextPrevEntries(WeblogEntry current, String catName,
            String locale, int maxEntries, boolean next)
            throws WebloggerException {

		if (current == null) {
			log.debug("current WeblogEntry cannot be null");
			return Collections.emptyList();
		}

        JpqlParameters params = new JpqlParameters();
        StringBuilder whereClause = new StringBuilder(192);

        whereClause.append("e.website = ").append(params.bind(current.getWebsite()))
                .append(" AND e.status = ").append(params.bind(PubStatus.PUBLISHED));

        // Chronological order is (pubTime, id): entries sharing a publication
        // time (an import, a batch) are neighbours of one another, not skipped.
        if (next) {
            whereClause.append(" AND (e.pubTime > ").append(params.bind(current.getPubTime()))
                    .append(" OR (e.pubTime = ").append(params.bind(current.getPubTime()))
                    .append(" AND e.id > ").append(params.bind(current.getId())).append("))");
        } else if (current.getPubTime() != null) {
            // pub time null if current article not yet published, in Draft view
            whereClause.append(" AND (e.pubTime < ").append(params.bind(current.getPubTime()))
                    .append(" OR (e.pubTime = ").append(params.bind(current.getPubTime()))
                    .append(" AND e.id < ").append(params.bind(current.getId())).append("))");
        }

        if (catName != null) {
            WeblogCategory category = getWeblogCategoryByName(current.getWebsite(), catName);
            if (category == null) {
                throw new WebloggerException("Cannot find category: " + catName);
            }
            whereClause.append(" AND e.category = ").append(params.bind(category));
        }

        if (locale != null) {
            whereClause.append(" AND e.locale like ").append(params.bind(locale + '%'));
        }

        whereClause.append(next ? " ORDER BY e.pubTime ASC, e.id ASC" : " ORDER BY e.pubTime DESC, e.id DESC");
        TypedQuery<WeblogEntry> query = strategy.getDynamicQuery(
                "SELECT e FROM WeblogEntry e WHERE " + whereClause, WeblogEntry.class);
        params.setOn(query);
        query.setMaxResults(maxEntries);

        return query.getResultList();
    }
    
    /**
     * @inheritDoc
     */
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

    /**
     * The entry carries any of the tags. EXISTS, not a join on e.tags: a join
     * yields one row per matching tag, so an entry carrying two of the tags
     * was listed twice and the duplicates counted against maxResults (short
     * pages).
     */
    private static void appendTagCondition(StringBuilder queryString, JpqlParameters params, List<String> tags) {
        queryString.append("EXISTS (SELECT t FROM WeblogEntryTag t WHERE t.weblogEntry = e AND (");
        String or = "";
        for (String tag : tags) {
            queryString.append(or).append(" t.name = ").append(params.bind(tag));
            or = " OR ";
        }
        queryString.append(")) AND ");
    }

    private static final String LIKE_ESCAPE = " ESCAPE '!'";

    /** {@code value} with the LIKE wildcards and {@link #LIKE_ESCAPE}'s own character made literal. */
    static String likeLiteral(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    /** By update time, trash time or (the default) publication time; newest first unless asked otherwise. */
    private static String orderClause(WeblogEntrySearchCriteria wesc) {
        String column;
        if (wesc.getSortBy() == WeblogEntrySearchCriteria.SortBy.UPDATE_TIME) {
            column = "e.updateTime";
        } else if (wesc.getSortBy() == WeblogEntrySearchCriteria.SortBy.TRASH_TIME) {
            column = "e.trashedAt";
        } else {
            column = "e.pubTime";
        }
        String direction = wesc.getSortOrder() == WeblogEntrySearchCriteria.SortOrder.ASCENDING ? "ASC " : "DESC ";
        // id last: rows that tie on the column (entries imported with one
        // time, trashed in one sweep) would otherwise come back in any order,
        // and an offset page could repeat one and skip another.
        return " ORDER BY " + column + " " + direction + ", e.id " + direction;
    }

    /**
     * The status condition of an entry search. An explicit status wins
     * outright: a caller asking for TRASHED gets trash, and a caller asking
     * for anything else cannot get it -- that asymmetry is the property the
     * whole trash design rests on, so it must not be second-guessed here.
     *
     * <p>With no explicit status, trash is excluded unless it was asked for.
     * This is the ONE place a new, thoughtless caller is protected --
     * getWeblogEntries() backs 23 call sites, 11 of which set no status, and
     * every one of them must default to never seeing a deleted entry. The
     * alternative (require every caller to remember to exclude TRASHED) fails
     * open: forget it once and a deleted entry is back on a public page. With
     * no status and includeTrashed true there is no status condition at all
     * (only the trash screen does this).
     */
    private static String statusCondition(JpqlParameters params, WeblogEntrySearchCriteria wesc) {
        if (wesc.getStatus() != null) {
            return " AND e.status = " + params.bind(wesc.getStatus());
        }
        if (!wesc.isIncludeTrashed()) {
            return " AND e.status <> " + params.bind(PubStatus.TRASHED);
        }
        return "";
    }

    /**
     * @inheritDoc
     */
    @Override
    public List<WeblogEntry> getWeblogEntries(WeblogEntrySearchCriteria wesc) throws WebloggerException {

        WeblogCategory cat = null;
        if (StringUtils.isNotEmpty(wesc.getCatName()) && wesc.getWeblog() != null) {
            cat = getWeblogCategoryByName(wesc.getWeblog(), wesc.getCatName());
            if (cat == null) {
                // A category was asked for and no such category exists, so
                // nothing can match. Previously the filter was simply left off
                // and every entry came back -- a url naming a category that had
                // been renamed answered with the weblog's whole archive, which
                // reads as "here is everything" rather than "there is nothing
                // here". Callers that do not care about a category pass no name
                // at all and are unaffected.
                return Collections.emptyList();
            }
        }

        JpqlParameters params = new JpqlParameters();
        StringBuilder queryString = new StringBuilder(384);

        queryString.append("SELECT e FROM WeblogEntry e WHERE ");
        if (wesc.getTags() != null && !wesc.getTags().isEmpty()) {
            appendTagCondition(queryString, params, wesc.getTags());
        }

        if (wesc.getWeblog() != null) {
            queryString.append("e.website.id = ").append(params.bind(wesc.getWeblog().getId()));
        } else {
            queryString.append("e.website.visible = ").append(params.bind(Boolean.TRUE));
            if (wesc.isListedOnly()) {
                // The same rule as DISCOVERY_CANDIDATES: listed blogs, not the site space, not noindex.
                queryString.append(" AND e.website.active = ").append(params.bind(Boolean.TRUE))
                        .append(" AND e.website.siteSpace = ").append(params.bind(Boolean.FALSE))
                        .append(" AND (e.noindex IS NULL OR e.noindex = ").append(params.bind(Boolean.FALSE))
                        .append(')');
            }
        }
        if (wesc.getUser() != null) {
            // Bound even when the name is null: a user was asked for, so a
            // nameless one matches no row rather than every author's (andIf
            // would drop the condition and widen the query).
            queryString.append(" AND e.creatorUserName = ").append(params.bind(wesc.getUser().getUserName()));
        }
        params.andIf(queryString, " AND e.pubTime >= ",
                wesc.getStartDate() == null ? null : new Timestamp(wesc.getStartDate().getTime()));
        params.andIf(queryString, " AND e.pubTime <= ",
                wesc.getEndDate() == null ? null : new Timestamp(wesc.getEndDate().getTime()));
        if (cat != null) {
            queryString.append(" AND e.category.id = ").append(params.bind(cat.getId()));
        }
        queryString.append(statusCondition(params, wesc));
        if (wesc.getPinned() != null) {
            queryString.append(" AND e.pinned = ").append(params.bind(wesc.getPinned()));
        }
        params.andIf(queryString, " AND e.locale like ",
                wesc.getLocale() == null ? null : wesc.getLocale() + '%');

        if (StringUtils.isNotEmpty(wesc.getText())) {
            // The title is stored HTML-escaped, the text and summary as typed: each is
            // matched against the form it is stored in, and a % or _ typed is a character.
            String typed = wesc.getText();
            String text = params.bind('%' + likeLiteral(typed) + '%');
            String title = params.bind('%' + likeLiteral(StringEscapeUtils.escapeHtml4(typed)) + '%');
            queryString.append(" AND ( e.text LIKE ").append(text).append(LIKE_ESCAPE)
                    .append("    OR e.summary LIKE ").append(text).append(LIKE_ESCAPE)
                    .append("    OR e.title LIKE ").append(title).append(LIKE_ESCAPE)
                    .append(") ");
        }

        queryString.append(orderClause(wesc));

        TypedQuery<WeblogEntry> query = strategy.getDynamicQuery(queryString.toString(), WeblogEntry.class);
        params.setOn(query);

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
    
    /**
     * Native, because the featured image is a bare id column with no mapped
     * relationship to join through, and the point of this query is to answer
     * the whole sitemap in one round trip: the old way built every entry as
     * an entity and then looked each featured image up on its own. The
     * ordering is the entity query's own ({@code pubtime DESC}, nulls first
     * as PostgreSQL sorts them) and is served by {@code we_combo2_idx}, plus
     * an {@code id} tiebreak the entity query never had: entries published in
     * the same instant used to come back in whatever order the plan produced,
     * and now come back in a stable one. No non-tied order changes.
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
     * @inheritDoc
     */
    @Override
    public List<SitemapEntry> getSitemapEntries(Weblog weblog, int maxResults)
            throws WebloggerException {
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

    /**
     * @inheritDoc
     */
    @Override
    public List<DiscoveryCandidate> getDiscoveryCandidates() throws WebloggerException {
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

    private static java.time.Instant instant(Object timestamp) {
        return timestamp == null ? null : ((Date) timestamp).toInstant();
    }

    /**
     * @inheritDoc
     */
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

        // seems silly, why is this not done in WeblogEntry?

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

    /**
     * @inheritDoc
     */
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
            try {
                return q.getSingleResult();
            } catch (NoResultException e) {
                return null;
            }
        });
    }

    private static String anchorKey(Weblog website, String anchor) {
        return website.getHandle() + ":" + anchor;
    }

    /**
     * Gives a new entry its anchor, or checks the one its caller chose, so
     * that no two entries of a weblog ever share one.
     *
     * <p>Checking and then inserting is safe only if no other transaction can
     * claim an anchor of this weblog in between; the INSERT itself happens at
     * commit. So the check runs under a lock on the weblog's anchors
     * ({@link JPAPersistenceStrategy#lockUntilCommit}), held until this
     * transaction commits: a concurrent create waits, and its check, a fresh
     * READ COMMITTED snapshot, then sees this entry. Per weblog rather than per
     * title, because a generated {@code foo1} (title "foo", "foo" taken) and a
     * chosen {@code foo1}, or one generated from the title "foo1", are the
     * same anchor. Creates of one weblog are serialised from here to commit;
     * edits, which keep the stored anchor, take no lock. The unique index
     * {@code we_website_anchor_uq} (V035) is the backstop for any path that
     * bypasses this.
     *
     * <p>Within one transaction the database cannot answer: an entry saved
     * earlier in it is not flushed until commit, and the check's query does
     * not flush. So the anchors this transaction has claimed are kept too
     * ({@link ClaimedAnchors}), and are consulted alongside the database.
     *
     * <p>The wait is bounded by {@code weblogentry.anchor.lockTimeoutSeconds}
     * (startup property, default 10): a save that waits longer fails, and its
     * transaction rolls back, rather than hanging a request thread behind a
     * stuck holder.
     *
     * <p>No row lock is held while waiting, unless this transaction had
     * already flushed a write -- nothing in Pressroom saves an entry after one --
     * and the tag recount's aggregate row locks are taken only at commit,
     * after this lock. A wait here is therefore never part of a lock cycle
     * with {@link TagAggregateStore}.
     *
     * @throws AnchorTakenException for a chosen anchor another entry of the
     *         weblog holds, a trashed one included, or one an entry saved
     *         earlier in this transaction claimed
     * @throws AnchorLockTimeoutException when the lock was not granted within
     *         the bound: transient, so a caller may tell its client to retry
     */
    private void claimAnchor(WeblogEntry entry) throws WebloggerException {
        String anchor = entry.getAnchor();
        boolean generate = anchor == null || anchor.isBlank();
        if (!generate && anchor.equals(entry.getLoadedAnchor())) {
            return;
        }
        Weblog weblog = entry.getWebsite();
        int timeout = WebloggerConfig.getIntProperty(ANCHOR_LOCK_TIMEOUT, DEFAULT_ANCHOR_LOCK_TIMEOUT);
        if (!strategy.lockUntilCommit(ANCHOR_LOCK_PREFIX + weblog.getId(), timeout)) {
            log.warn("Gave up after {}s waiting for the anchor lock of weblog {}; the save is refused",
                    timeout, weblog.getHandle());
            throw new AnchorLockTimeoutException(weblog.getHandle(), timeout);
        }
        ClaimedAnchors claimed = claimedAnchors();
        if (generate) {
            entry.setAnchor(createAnchor(entry));
        } else {
            List<WeblogEntry> holders = new ArrayList<>(entriesWithAnchor(weblog, anchor));
            WeblogEntry claimer = claimed.holder(weblog, anchor);
            if (claimer != null) {
                holders.add(claimer);
            }
            for (WeblogEntry holder : holders) {
                if (!holder.getId().equals(entry.getId())) {
                    throw new AnchorTakenException(anchor, holder.getStatus());
                }
            }
        }
        claimed.add(weblog, entry.getAnchor(), entry);
    }

    private ClaimedAnchors claimedAnchors() {
        return strategy.beforeCommit(ClaimedAnchors.class, ClaimedAnchors::new);
    }

    /**
     * The anchors the CURRENT transaction has claimed, by weblog, for checks
     * the database cannot answer until commit. Held as a before-commit action
     * only for its lifetime: the strategy discards it when the unit of work
     * commits ({@link JPAPersistenceStrategy#flush()}) or is released, so a
     * pooled thread's next request never sees it. Running it does nothing.
     */
    static final class ClaimedAnchors implements JPAPersistenceStrategy.BeforeCommit {

        private final Map<String, WeblogEntry> byWeblogAndAnchor = new HashMap<>();

        WeblogEntry holder(Weblog weblog, String anchor) {
            return byWeblogAndAnchor.get(key(weblog, anchor));
        }

        void add(Weblog weblog, String anchor, WeblogEntry entry) {
            byWeblogAndAnchor.put(key(weblog, anchor), entry);
        }

        private static String key(Weblog weblog, String anchor) {
            return weblog.getId() + '/' + anchor;
        }

        @Override
        public void run() {
            // nothing to do at commit; the claims were only needed until then
        }
    }

    private List<WeblogEntry> entriesWithAnchor(Weblog weblog, String anchor) throws WebloggerException {
        TypedQuery<WeblogEntry> q = strategy.getNamedQuery(
                "WeblogEntry.getByWebsite&Anchor", WeblogEntry.class);
        q.setParameter(1, weblog);
        q.setParameter(2, anchor);
        return q.getResultList();
    }

    /**
     * @inheritDoc
     *
     * <p>Free means held by no stored entry of the weblog and claimed by no
     * entry saved earlier in the current transaction. The base is cut so that
     * base and suffix fit {@code weblogentry.anchor}, varchar(255).
     */
    @Override
    public String createAnchor(WeblogEntry entry) throws WebloggerException {
        // Word separator for generated anchors. Read per call rather than
        // cached in a static: the setting is runtime-settable, and a value
        // latched at class load could not see a change made from the site
        // settings. It only affects anchors generated from here on -- anchors
        // already stored on entries keep whichever separator was in force when
        // they were created, which is what keeps existing permalinks working
        // across a change.
        char separator = WebloggerRuntimeConfig
                .getBooleanProperty("weblogentry.title.useUnderscoreSeparator") ? '_' : '-';
        String base = entry.createAnchorBase(separator);
        ClaimedAnchors claimed = claimedAnchors();
        for (int count = 0; ; count++) {
            String name = fitAnchor(base, count == 0 ? "" : String.valueOf(count));
            if (claimed.holder(entry.getWebsite(), name) == null
                    && entriesWithAnchor(entry.getWebsite(), name).isEmpty()) {
                return name;
            }
        }
    }

    /** {@code base + suffix}, the base cut (never inside a surrogate pair) to fit the column. */
    static String fitAnchor(String base, String suffix) {
        int room = ANCHOR_MAX_LENGTH - suffix.length();
        if (base.length() <= room) {
            return base + suffix;
        }
        int cut = Character.isHighSurrogate(base.charAt(room - 1)) ? room - 1 : room;
        return base.substring(0, cut) + suffix;
    }

    /**
     * @inheritDoc
     */
    @Override
    public boolean isDuplicateWeblogCategoryName(WeblogCategory cat)
    throws WebloggerException {
        return getWeblogCategoryByName(
                cat.getWeblog(), cat.getName()) != null;
    }
    
    /**
     * @inheritDoc
     */
    @Override
    public boolean isWeblogCategoryInUse(WeblogCategory cat)
    throws WebloggerException {
        TypedQuery<WeblogEntry> q = strategy.getNamedQuery("WeblogEntry.getByCategory", WeblogEntry.class);
        q.setParameter(1, cat);
        // one row answers it; this used to read every entry of the category
        q.setMaxResults(1);
        return !q.getResultList().isEmpty();
    }
    
    /**
     * @inheritDoc
     */
    @Override
    public WeblogCategory getWeblogCategory(String id)
    throws WebloggerException {
        return (WeblogCategory) this.strategy.load(
                WeblogCategory.class, id);
    }
    
    //--------------------------------------------- WeblogCategory Queries
    
    /**
     * @inheritDoc
     */
    @Override
    public WeblogCategory getWeblogCategoryByName(Weblog weblog,
            String categoryName) throws WebloggerException {
        TypedQuery<WeblogCategory> q = strategy.getNamedQuery(
                "WeblogCategory.getByWeblog&Name", WeblogCategory.class);
        q.setParameter(1, weblog);
        q.setParameter(2, categoryName);
        try {
            return q.getSingleResult();
        } catch (NoResultException e) {
            return null;
        }
    }

    /**
     * @inheritDoc
     */
    @Override
    public WeblogEntry getWeblogEntry(String id) throws WebloggerException {
        return (WeblogEntry)strategy.load(WeblogEntry.class, id);
    }
    
    /**
     * @inheritDoc
     */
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

    /**
     * @inheritDoc
     */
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

    /**
     * @inheritDoc
     */
    @Override
    public WeblogEntry getNextEntry(WeblogEntry current,
            String catName, String locale) throws WebloggerException {
        WeblogEntry entry = null;
        List<WeblogEntry> entryList = getNextPrevEntries(current, catName, locale, 1, true);
        if (entryList != null && !entryList.isEmpty()) {
            entry = entryList.get(0);
        }
        return entry;
    }
    
    /**
     * @inheritDoc
     */
    @Override
    public WeblogEntry getPreviousEntry(WeblogEntry current,
            String catName, String locale) throws WebloggerException {
        WeblogEntry entry = null;
        List<WeblogEntry> entryList = getNextPrevEntries(current, catName, locale, 1, false);
        if (entryList != null && !entryList.isEmpty()) {
            entry = entryList.get(0);
        }
        return entry;
    }
    
    /**
     * @inheritDoc
     */
    @Override
    public void release() {}

    /**
     * @inheritDoc
     */
    @Override
    public List<TagStat> getPopularTags(Weblog website, Date startDate, int offset, int limit)
    throws WebloggerException {
        TypedQuery<TagStat> query;
        List<TagStat> queryResults;
        
        if (website != null) {
            if (startDate != null) {
                Timestamp start = new Timestamp(startDate.getTime());
                query = strategy.getNamedQuery(
                        "WeblogEntryTagAggregate.getPopularTagsByWebsite&StartDate", TagStat.class);
                query.setParameter(1, website);
                query.setParameter(2, start);
            } else {
                query = strategy.getNamedQuery(
                        "WeblogEntryTagAggregate.getPopularTagsByWebsite", TagStat.class);
                query.setParameter(1, website);
            }
        } else {
            if (startDate != null) {
                Timestamp start = new Timestamp(startDate.getTime());
                query = strategy.getNamedQuery(
                        "WeblogEntryTagAggregate.getPopularTagsByWebsiteNull&StartDate", TagStat.class);
                query.setParameter(1, start);
            } else {
                query = strategy.getNamedQuery(
                        "WeblogEntryTagAggregate.getPopularTagsByWebsiteNull", TagStat.class);
            }
        }
        JpqlParameters.page(query, offset, limit);
        queryResults = query.getResultList();
        
        double min = Integer.MAX_VALUE;
        double max = Integer.MIN_VALUE;
        
        List<TagStat> results = new ArrayList<>(limit >= 0 ? limit : 25);
        
        if (queryResults != null) {
            for (Object obj : queryResults) {
                Object[] row = (Object[]) obj;
                TagStat t = new TagStat();
                t.setName((String) row[0]);
                t.setCount(((Number) row[1]).intValue());

                min = Math.min(min, t.getCount());
                max = Math.max(max, t.getCount());
                results.add(t);
            }
        }

        min = Math.log(1+min);
        max = Math.log(1+max);
        
        double range = Math.max(.01, max - min) * 1.0001;
        
        for (TagStat t : results) {
            t.setIntensity((int) (1 + Math.floor(5 * (Math.log(1+t.getCount()) - min) / range)));
        }

        // sort results by name, because query had to sort by total
        results.sort(TAG_STAT_NAME_COMPARATOR);
        
        return results;
    }
    
    /**
     * @inheritDoc
     */
    @Override
    public List<TagStat> getTags(Weblog website, String sortBy,
            String startsWith, int offset, int limit) throws WebloggerException {
        Query query;
        List<?> queryResults;
        boolean sortByName = sortBy == null || !"count".equals(sortBy);
                
        JpqlParameters params = new JpqlParameters();
        StringBuilder queryString = new StringBuilder(192);
        queryString.append("SELECT w.name, SUM(w.total) FROM WeblogEntryTagAggregate w WHERE ");
                
        if (website != null) {
            queryString.append(" w.weblog.id = ").append(params.bind(website.getId()));
        } else {
            queryString.append(" w.weblog IS NULL"); 
        }
                       
        if (startsWith != null && startsWith.length() > 0) {
            queryString.append(" AND w.name LIKE ").append(params.bind(startsWith + '%'));
        }
                    
        String orderBy = "count".equals(sortBy) ? "w.total DESC, w.name" : "w.name";
        queryString.append(" GROUP BY w.name, w.total ORDER BY ").append(orderBy);

        query = strategy.getDynamicQuery(queryString.toString());
        params.setOn(query);
        JpqlParameters.page(query, offset, limit);
        queryResults = query.getResultList();

        List<TagStat> results = new ArrayList<>();
        if (queryResults != null) {
            for (Object obj : queryResults) {
                Object[] row = (Object[]) obj;
                TagStat ce = new TagStat();
                ce.setName((String) row[0]);
                // The JPA query retrieves SUM(w.total) always as long
                ce.setCount(((Long) row[1]).intValue());
                results.add(ce);
            }
        }

        if (sortByName) {
            results.sort(TAG_STAT_NAME_COMPARATOR);
        } else {
            results.sort(TAG_STAT_COUNT_REVERSE_COMPARATOR);
        }
        
        return results;
    }
    
    
    /**
     * @inheritDoc
     */
    @Override
    public boolean getTagComboExists(List<String> tags, Weblog weblog) throws WebloggerException{
        
        if (tags == null || tags.isEmpty()) {
            return false;
        }
        // Compared below with the distinct names found, so a tag named twice
        // (/tags/a+a) is counted once here too.
        List<String> names = new ArrayList<>(new LinkedHashSet<>(tags));
        
        JpqlParameters params = new JpqlParameters();
        StringBuilder queryString = new StringBuilder(128);
        // Tags as parameter markers, to avoid escaping issues: (?1, ?2, ..)
        queryString.append("SELECT DISTINCT w.name FROM WeblogEntryTagAggregate w WHERE w.name IN (")
                .append(params.bindAll(names)).append(')');

        if (weblog != null) {
            queryString.append(" AND w.weblog = ").append(params.bind(weblog));
        } else {
            queryString.append(" AND w.weblog IS NULL");
        }

        TypedQuery<String> q = strategy.getDynamicQuery(queryString.toString(), String.class);
        params.setOn(q);
        List<String> results = q.getResultList();
        
        //TODO: DatamapperPort: Since we are only interested in knowing whether
        //results.size() == names.size(). This query can be optimized to just fetch COUNT
        //instead of objects as done currently
        return results != null && results.size() == names.size();
    }

    public static Date getStartDateNow(int sinceDays) {
        Calendar cal = Calendar.getInstance();
        cal.setTime(new Date());
        cal.add(Calendar.DATE, -1 * sinceDays);
        return cal.getTime();
    }


    @Override
    public boolean hasEntriesCreatedBy(User user) throws WebloggerException {
        TypedQuery<String> q = strategy.getNamedQuery("WeblogEntry.getIdsByCreator", String.class);
        q.setParameter(1, user.getUserName());
        q.setMaxResults(1);
        return !q.getResultList().isEmpty();
    }

    /**
     * @inheritDoc
     */
    @Override
    public long getEntryCount() throws WebloggerException {
        TypedQuery<Long> q = strategy.getNamedQuery(
                "WeblogEntry.getCountDistinctByStatus", Long.class);
        q.setParameter(1, PubStatus.PUBLISHED);
        return q.getResultList().get(0);
    }
    
    /**
     * @inheritDoc
     */
    @Override
    public long getEntryCount(Weblog website) throws WebloggerException {
        return getEntryCount(website, PubStatus.PUBLISHED);
    }

    /**
     * @inheritDoc
     */
    @Override
    public long getEntryCount(Weblog website, PubStatus status) throws WebloggerException {
        TypedQuery<Long> q = strategy.getNamedQuery(
                "WeblogEntry.getCountDistinctByStatus&Website", Long.class);
        q.setParameter(1, status);
        q.setParameter(2, website);
        return q.getResultList().get(0);
    }

    /**
     * @inheritDoc
     */
    @Override
    public Map<String, Long> getPublishedEntryCounts() throws WebloggerException {
        List<Object[]> rows = strategy.getDynamicQuery(PUBLISHED_ENTRY_COUNTS, Object[].class)
                .setParameter(1, PubStatus.PUBLISHED)
                .getResultList();
        Map<String, Long> counts = new HashMap<>();
        for (Object[] columns : rows) {
            counts.put((String) columns[0], ((Number) columns[1]).longValue());
        }
        return counts;
    }

    /**
     * @inheritDoc
     */
    @Override
    public Map<String, Long> getSharedTagCounts(WeblogEntry entry) throws WebloggerException {
        List<String> names = entry.getTags().stream().map(WeblogEntryTag::getName).toList();
        if (names.isEmpty()) {
            return Map.of();
        }
        List<Object[]> rows = strategy.getDynamicQuery(SHARED_TAG_COUNTS, Object[].class)
                .setParameter(1, entry.getWebsite())
                .setParameter(2, names)
                .getResultList();
        Map<String, Long> counts = new HashMap<>();
        for (Object[] columns : rows) {
            counts.put((String) columns[0], ((Number) columns[1]).longValue());
        }
        return counts;
    }

    /**
     * @inheritDoc
     */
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

    private static final String SHARED_TAG_COUNTS =
            "SELECT t.weblogEntry.id, COUNT(t) FROM WeblogEntryTag t"
            + " WHERE t.weblog = ?1 AND t.name IN ?2 GROUP BY t.weblogEntry.id";

    private static final String BLOG_STANDING =
            "SELECT COUNT(e), MAX(e.pubTime) FROM WeblogEntry e"
            + " WHERE e.website = ?1 AND e.status = ?2 AND e.pubTime <= ?3";

    @Override
    public BlogStanding getBlogStanding(Weblog weblog, Date asOf) throws WebloggerException {
        Object[] row = strategy.getDynamicQuery(BLOG_STANDING, Object[].class)
                .setParameter(1, weblog)
                .setParameter(2, PubStatus.PUBLISHED)
                .setParameter(3, new Timestamp(asOf.getTime()))
                .getSingleResult();
        return new BlogStanding(((Number) row[0]).longValue(), (Date) row[1]);
    }

    private static final String PUBLISHED_ENTRY_COUNTS =
            "SELECT e.website.id, COUNT(e) FROM WeblogEntry e WHERE e.status = ?1 GROUP BY e.website.id";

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
