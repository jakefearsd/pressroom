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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.TypedQuery;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.AnchorLockTimeoutException;
import com.wikantik.pressroom.business.AnchorTakenException;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;

/**
 * Entry anchors: the part of a permalink that names the entry, unique within
 * its weblog. Generates one from the title, or checks the one an author chose,
 * and keeps two concurrent saves from ending up with the same.
 */
final class EntryAnchors {

    private static final Logger log = LoggerFactory.getLogger(EntryAnchors.class);

    /** {@code weblogentry.anchor} is varchar(255) (V002__baseline_schema.sql). */
    private static final int MAX_LENGTH = 255;

    private final JPAPersistenceStrategy strategy;

    EntryAnchors(JPAPersistenceStrategy strategy) {
        this.strategy = strategy;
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
    void claim(WeblogEntry entry) throws WebloggerException {
        String anchor = entry.getAnchor();
        boolean needsGenerating = anchor == null || anchor.isBlank();
        if (!needsGenerating && anchor.equals(entry.getLoadedAnchor())) {
            return;
        }
        Weblog weblog = entry.getWebsite();
        if (!WeblogLock.ENTRY_ANCHORS.tryTake(strategy, weblog)) {
            int timeout = WeblogLock.ENTRY_ANCHORS.waitSeconds();
            log.warn("Gave up after {}s waiting for the anchor lock of weblog {}; the save is refused",
                    timeout, weblog.getHandle());
            throw new AnchorLockTimeoutException(weblog.getHandle(), timeout);
        }
        ClaimedAnchors claimed = claimedAnchors();
        if (needsGenerating) {
            entry.setAnchor(generate(entry));
        } else {
            refuseIfTaken(entry, claimed);
        }
        claimed.add(weblog, entry.getAnchor(), entry);
    }

    private void refuseIfTaken(WeblogEntry entry, ClaimedAnchors claimed) throws WebloggerException {
        String anchor = entry.getAnchor();
        List<WeblogEntry> holders = new ArrayList<>(entriesWithAnchor(entry.getWebsite(), anchor));
        WeblogEntry claimer = claimed.holder(entry.getWebsite(), anchor);
        if (claimer != null) {
            holders.add(claimer);
        }
        for (WeblogEntry holder : holders) {
            if (!holder.getId().equals(entry.getId())) {
                throw new AnchorTakenException(anchor, holder.getStatus());
            }
        }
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
     * An anchor from the entry's title that is free in its weblog: the title's
     * words, then the same with 1, 2, ... after it until one is not taken.
     *
     * <p>Free means held by no stored entry of the weblog and claimed by no
     * entry saved earlier in the current transaction. The base is cut so that
     * base and suffix fit {@code weblogentry.anchor}, varchar(255).
     */
    String generate(WeblogEntry entry) throws WebloggerException {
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
            String candidate = fitToColumn(base, count == 0 ? "" : String.valueOf(count));
            if (claimed.holder(entry.getWebsite(), candidate) == null
                    && entriesWithAnchor(entry.getWebsite(), candidate).isEmpty()) {
                return candidate;
            }
        }
    }

    /** {@code base + suffix}, the base cut (never inside a surrogate pair) to fit the column. */
    static String fitToColumn(String base, String suffix) {
        int room = MAX_LENGTH - suffix.length();
        if (base.length() <= room) {
            return base + suffix;
        }
        int cut = Character.isHighSurrogate(base.charAt(room - 1)) ? room - 1 : room;
        return base.substring(0, cut) + suffix;
    }
}
