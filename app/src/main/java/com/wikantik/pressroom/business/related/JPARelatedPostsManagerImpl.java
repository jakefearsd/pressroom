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

package com.wikantik.pressroom.business.related;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.UnitOfWork;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.discovery.DiscoveryEligibility;
import com.wikantik.pressroom.business.jpa.JPAPersistenceStrategy;
import com.wikantik.pressroom.business.search.lucene.SearchableText;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.pojos.WeblogEntryTag;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.Query;
import org.apache.commons.text.StringEscapeUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * Related-blog picks over Pressroom's own database (spec 2026-12-17, "Staying
 * current"). A match reads every eligible post of the site, has the scorer
 * compare them, lets the {@link MutualMatcher} choose, and replaces every
 * stored pick and the run row in one transaction, so a reader sees the old set
 * or the new one. A page render reads one post's picks with one indexed read
 * and checks each again: still eligible, its blog still listed.
 *
 * <p><b>Threads.</b> A match runs on a background thread (the scheduled
 * {@code PopularityRefreshTask} through {@link #match()}, or the pool after
 * {@link #requestMatch()}), under this manager's own lock, never the discovery
 * refresh lock. Its picks are committed before anything advances the discovery
 * generation, which is what expires cached pages. The scheduled match skips
 * when another is running, so its task's discovery refresh is not held up; a
 * queued match waits its turn, so a settings save is never lost.
 *
 * <p><b>Deletions.</b> Reading and scoring hold no transaction. The store
 * takes {@link PicksLock} first, so it waits for the deletions of posts under
 * way and they wait for it, never the other way round as well; a deletion
 * never waits for scoring.
 *
 * <p><b>Skipping work.</b> The last stored match leaves a fingerprint in
 * memory: scorer, thresholds, the effective listings, and each eligible post's
 * id, blog, language, publication and update time. A match that finds the same
 * fingerprint stops before scoring. A post's text is rendered again only when
 * its update time moves; texts of posts that leave the corpus are dropped. Both
 * are lost on restart, so the first match after one does the full work.
 *
 * <p><b>Failures.</b> A failed match keeps the last picks, is logged, and is
 * recorded in the run row; it is never taken for "no matches". It also forgets
 * the last fingerprint, so the next match does the full work and records how it
 * went, even when the corpus is back to what the last stored match saw. An
 * Error is recorded the same way and then rethrown.
 *
 * <p><b>The run row</b> is written only by a match that did work: one that
 * finds the fingerprint unchanged stops before it, so {@code finished} is the
 * last match that stored picks or failed, not the last that looked.
 */
public class JPARelatedPostsManagerImpl implements RelatedPostsManager {

    private static final Logger log = LoggerFactory.getLogger(JPARelatedPostsManagerImpl.class);

    /** The longest failure reason kept in the run row. */
    private static final int MAX_ERROR = 1000;

    /** Eligible posts, as {@code DiscoveryEligibility} has it; no entity is built. */
    private static final String ELIGIBLE_POSTS =
            "SELECT e.id, e.website.id, e.locale, e.pubTime, e.updateTime FROM WeblogEntry e"
            + " WHERE e.status = ?1 AND (e.noindex IS NULL OR e.noindex = ?2)"
            + " AND e.website.visible = ?3 AND e.website.active = ?3 AND e.website.siteSpace = ?2";

    private static final String ALL_PICKS = "SELECT entryid, matchid, position, scorer FROM pressroom_entry_match";
    private static final String DELETE_PICKS = "DELETE FROM pressroom_entry_match";
    /** Inserts nothing when either post was deleted since the corpus was read. */
    private static final String INSERT_PICK =
            "INSERT INTO pressroom_entry_match (entryid, matchid, position, score, scorer)"
            + " SELECT ?1, ?2, ?3, ?4, ?5"
            + " WHERE EXISTS (SELECT 1 FROM weblogentry WHERE id = ?1)"
            + " AND EXISTS (SELECT 1 FROM weblogentry WHERE id = ?2)";
    /** The links column counts what is stored now, so a failed run reports the picks still standing. */
    private static final String SAVE_RUN =
            "INSERT INTO pressroom_entry_match_run (id, state, finished, scorer, posts, links, error)"
            + " VALUES (1, ?1, ?2, ?3, ?4, (SELECT count(*) FROM pressroom_entry_match), ?5)"
            + " ON CONFLICT (id) DO UPDATE SET state = EXCLUDED.state, finished = EXCLUDED.finished,"
            + " scorer = EXCLUDED.scorer, posts = EXCLUDED.posts, links = EXCLUDED.links, error = EXCLUDED.error";
    private static final String LAST_RUN =
            "SELECT state, finished, scorer, posts, links, error FROM pressroom_entry_match_run WHERE id = 1";
    private static final String MATCHES_OF_ENTRY =
            "SELECT matchid FROM pressroom_entry_match WHERE entryid = ?1 ORDER BY position";
    private static final String PICKS_OF_WEBLOG =
            "SELECT m.entryid, m.matchid, m.position, m.score, m.scorer FROM pressroom_entry_match m"
            + " JOIN weblogentry e ON e.id = m.entryid WHERE e.websiteid = ?1"
            + " ORDER BY e.pubtime DESC NULLS LAST, m.entryid, m.position";
    private static final String COUNT_OF_WEBLOG =
            "SELECT count(*) FROM pressroom_entry_match m JOIN weblogentry e ON e.id = m.entryid"
            + " WHERE e.websiteid = ?1";

    private final Weblogger weblogger;
    private final JPAPersistenceStrategy strategy;
    private final SimilarityScorer scorer;
    private final Function<WeblogEntry, String> plainText;
    private final Executor background;
    private final Runnable onPicksChanged;

    /** Serialises matches. Never the discovery refresh lock. */
    private final ReentrantLock matchLock = new ReentrantLock();

    /** A match is queued and has not started; further requests coalesce into it. */
    private final AtomicBoolean queued = new AtomicBoolean();

    /** What the last stored match saw; guarded by {@link #matchLock}. Null until one succeeds. */
    private Fingerprint lastStored;

    /** Each corpus post's text as last rendered; guarded by {@link #matchLock}. */
    private Map<String, Text> texts = Map.of();

    public JPARelatedPostsManagerImpl(Weblogger weblogger, JPAPersistenceStrategy strategy, SimilarityScorer scorer) {
        this(weblogger, strategy, scorer, searchableText(weblogger), inBackgroundOf(weblogger),
                () -> weblogger.getDiscoveryManager().refresh());
    }

    /**
     * @param plainText      a post's words, as search indexes them
     * @param background     where {@link #requestMatch()} hands its match
     * @param onPicksChanged runs after a queued match committed changed picks: the discovery refresh
     */
    JPARelatedPostsManagerImpl(Weblogger weblogger, JPAPersistenceStrategy strategy, SimilarityScorer scorer,
            Function<WeblogEntry, String> plainText, Executor background, Runnable onPicksChanged) {
        this.weblogger = weblogger;
        this.strategy = strategy;
        this.scorer = scorer;
        this.plainText = plainText;
        this.background = background;
        this.onPicksChanged = onPicksChanged;
    }

    /** The search index's text rule, rendered uncached; resolved per post, so the lazy facade is not touched here. */
    static Function<WeblogEntry, String> searchableText(Weblogger weblogger) {
        return entry -> SearchableText.of(entry, weblogger.getEntryRenderer());
    }

    /** The tier's background pool; resolved per task, so the lazy {@code Weblogger} is not touched at construction. */
    private static Executor inBackgroundOf(Weblogger weblogger) {
        return task -> weblogger.getThreadManager().background().execute(task);
    }

    // ------------------------------------------------------------ matching

    @Override
    public boolean match() {
        if (!matchLock.tryLock()) {
            log.debug("Related posts: a match is running; the scheduled one is skipped");
            return false;
        }
        try {
            return matchLocked();
        } finally {
            matchLock.unlock();
        }
    }

    // A failure of any kind keeps the last picks and is recorded, whatever threw it:
    // the scorer is a seam, and a model service's client fails with what it fails with.
    // An Error is recorded too, and then goes on to whoever runs the match: caught
    // only to record it (PMD's generic-catch rule), never swallowed.
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private boolean matchLocked() {
        int posts = 0;
        try {
            Corpus corpus = readCorpus();
            if (corpus.fingerprint().equals(lastStored)) {
                log.debug("Related posts: nothing changed since the last match");
                return false;
            }
            Map<String, List<MutualMatcher.Pick>> picks;
            if (corpus.fingerprint().listings().isEmpty()) {
                // no blog lists another: nothing to score, and any stored pick goes
                picks = Map.of();
            } else {
                List<PostText> posted = texts(corpus.posts());
                posts = posted.size();
                picks = MutualMatcher.match(posted, corpus.fingerprint().listings(), scorer);
            }
            boolean changed = store(picks, posts);
            lastStored = corpus.fingerprint();
            return changed;
        } catch (ScorerUnavailableException | WebloggerException | RuntimeException e) {
            failed(posts, e);
            return false;
        } catch (Error e) {
            failed(posts, e);
            throw e;
        }
    }

    private void failed(int posts, Throwable failure) {
        log.error("Related posts: the match failed; the last picks stand", failure);
        lastStored = null;
        recordFailure(posts, failure);
    }

    @Override
    public void requestMatch() {
        if (!queued.compareAndSet(false, true)) {
            return;
        }
        try {
            background.execute(UnitOfWork.releasing(weblogger, this::runQueued));
        } catch (RuntimeException e) {
            queued.set(false);
            log.warn("Related posts could not queue a match; the scheduled one will run it", e);
        }
    }

    /**
     * A queued match. It waits for a running one, because it may carry a change
     * that one did not read; requests made while it waits coalesce into it.
     * Once it holds the lock, and before it reads any post, it clears the flag,
     * so a request made from then on queues another (it may change what this
     * one reads).
     */
    // the refresh after it is a display-path side effect: whatever it throws must not reach the pool
    private void runQueued() {
        boolean changed;
        matchLock.lock();
        try {
            queued.set(false);
            changed = matchLocked();
        } finally {
            matchLock.unlock();
        }
        if (changed) {
            try {
                onPicksChanged.run();
            } catch (RuntimeException e) {
                log.error("Related posts: the discovery refresh after a match failed; the next one expires the pages",
                        e);
            }
        }
    }

    /** The eligible weblogs, the listings among them and the eligible posts, with no post text yet. */
    private Corpus readCorpus() throws WebloggerException {
        Map<String, Weblog> eligible = new HashMap<>();
        for (Weblog weblog : weblogger.getWeblogManager().getWeblogs(Boolean.TRUE, Boolean.TRUE, null, null, 0, -1)) {
            if (DiscoveryEligibility.isEligible(weblog)) {
                eligible.put(weblog.getId(), weblog);
            }
        }
        Map<String, Set<String>> listings = listings(eligible);
        List<Object[]> rows = strategy.getDynamicQuery(ELIGIBLE_POSTS, Object[].class)
                .setParameter(1, PubStatus.PUBLISHED)
                .setParameter(2, Boolean.FALSE)
                .setParameter(3, Boolean.TRUE)
                .getResultList();
        List<Post> posts = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            Weblog weblog = eligible.get((String) row[1]);
            if (weblog != null) {
                posts.add(new Post((String) row[0], weblog.getId(), language((String) row[2], weblog.getLocale()),
                        instant(row[3]), instant(row[4])));
            }
        }
        posts.sort((x, y) -> x.entryId().compareTo(y.entryId()));
        return new Corpus(new Fingerprint(scorer.id(), scorer.minScore(), scorer.duplicateScore(),
                Map.copyOf(listings), List.copyOf(posts)), posts);
    }

    /**
     * The blogs each eligible blog that may show other blogs lists, among the
     * eligible ones: an id whose blog is gone, hidden or unlisted is simply not
     * listed. A blog that lists none is absent.
     */
    private static Map<String, Set<String>> listings(Map<String, Weblog> eligible) {
        Map<String, Set<String>> listings = new HashMap<>();
        for (Weblog weblog : eligible.values()) {
            if (!weblog.mayShowOtherBlogs()) {
                continue;
            }
            Set<String> listed = new HashSet<>(weblog.getRelatedWeblogIds());
            listed.remove(weblog.getId());
            listed.retainAll(eligible.keySet());
            if (!listed.isEmpty()) {
                listings.put(weblog.getId(), Set.copyOf(listed));
            }
        }
        return listings;
    }

    /**
     * The scorer's view of each post, rendering only posts that are new or whose
     * update time moved. A post deleted since the corpus was read is left out.
     */
    private List<PostText> texts(List<Post> posts) throws WebloggerException {
        Map<String, Text> next = new HashMap<>();
        List<PostText> corpus = new ArrayList<>(posts.size());
        for (Post post : posts) {
            Text text = texts.get(post.entryId());
            if (text == null || !Objects.equals(text.updated(), post.updated())) {
                WeblogEntry entry = weblogger.getWeblogEntryManager().getWeblogEntry(post.entryId());
                if (entry == null) {
                    continue;
                }
                text = new Text(instant(entry.getUpdateTime()), title(entry), tags(entry), plainText.apply(entry));
            }
            next.put(post.entryId(), text);
            corpus.add(new PostText(post.entryId(), post.weblogId(), post.language(), text.title(), text.tags(),
                    text.text(), post.published(), post.updated()));
        }
        texts = Map.copyOf(next);
        return corpus;
    }

    /**
     * Replaces every stored pick and the run row in one transaction, which
     * first takes {@link PicksLock}: it waits for the deletions of posts under
     * way and holds new ones off until it commits. A post deleted in between
     * is skipped (see {@link #INSERT_PICK}).
     *
     * @return whether any post's picks differ from what was stored
     */
    private boolean store(Map<String, List<MutualMatcher.Pick>> picks, int posts) throws WebloggerException {
        PicksLock.beforeStoring(strategy);
        Set<List<Object>> before = new HashSet<>();
        for (Object row : nativeQuery(ALL_PICKS).getResultList()) {
            Object[] columns = (Object[]) row;
            before.add(List.of(columns[0], columns[1], ((Number) columns[2]).intValue(), columns[3]));
        }
        Set<List<Object>> after = new HashSet<>();
        write(DELETE_PICKS).executeUpdate();
        picks.forEach((entryId, chosen) -> {
            for (int position = 0; position < chosen.size(); position++) {
                MutualMatcher.Pick pick = chosen.get(position);
                int inserted = write(INSERT_PICK)
                        .setParameter(1, entryId)
                        .setParameter(2, pick.entryId())
                        .setParameter(3, position)
                        .setParameter(4, pick.score())
                        .setParameter(5, scorer.id())
                        .executeUpdate();
                if (inserted > 0) {
                    after.add(List.of(entryId, pick.entryId(), position, scorer.id()));
                }
            }
        });
        saveRun(RelatedRun.State.OK, posts, null);
        strategy.flush();
        log.info("Related posts: {} posts compared, {} picks stored", posts, after.size());
        return !before.equals(after);
    }

    /** Records a failed match in a transaction of its own; the stored picks are not touched. */
    // recording is best effort: the failure is already logged, and is not to be replaced by this one
    private void recordFailure(int posts, Throwable failure) {
        // whatever the failed match began is rolled back first
        strategy.release();
        try {
            saveRun(RelatedRun.State.FAILED, posts, describe(failure));
            strategy.flush();
        } catch (WebloggerException | RuntimeException e) {
            log.error("Related posts: the failed match could not be recorded", e);
            strategy.release();
        }
    }

    private void saveRun(RelatedRun.State state, int posts, String error) {
        write(SAVE_RUN)
                .setParameter(1, state.name())
                .setParameter(2, Timestamp.from(Instant.now()))
                .setParameter(3, scorer.id())
                .setParameter(4, posts)
                .setParameter(5, error)
                .executeUpdate();
    }

    private static String describe(Throwable e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return message.length() > MAX_ERROR ? message.substring(0, MAX_ERROR) : message;
    }

    // ------------------------------------------------------------ reading

    @Override
    public List<WeblogEntry> picksFor(WeblogEntry entry) throws WebloggerException {
        Weblog weblog = entry == null ? null : entry.getWebsite();
        if (weblog == null || !weblog.mayShowOtherBlogs() || weblog.getRelatedWeblogIds().isEmpty()) {
            return List.of();
        }
        List<WeblogEntry> shown = new ArrayList<>();
        for (Object matchId : nativeQuery(MATCHES_OF_ENTRY).setParameter(1, entry.getId()).getResultList()) {
            WeblogEntry match = weblogger.getWeblogEntryManager().getWeblogEntry((String) matchId);
            if (RelatedPostsManager.mayShow(weblog, match)) {
                shown.add(match);
            }
        }
        return shown;
    }

    @Override
    public List<StoredPick> getPicks(Weblog weblog, int offset, int limit) throws WebloggerException {
        Query query = nativeQuery(PICKS_OF_WEBLOG).setParameter(1, weblog.getId()).setFirstResult(offset);
        if (limit >= 0) {
            query.setMaxResults(limit);
        }
        List<StoredPick> picks = new ArrayList<>();
        for (Object row : query.getResultList()) {
            Object[] c = (Object[]) row;
            picks.add(new StoredPick((String) c[0], (String) c[1], ((Number) c[2]).intValue(),
                    ((Number) c[3]).doubleValue(), (String) c[4]));
        }
        return picks;
    }

    @Override
    public int countPicks(Weblog weblog) throws WebloggerException {
        return ((Number) nativeQuery(COUNT_OF_WEBLOG).setParameter(1, weblog.getId()).getSingleResult()).intValue();
    }

    @Override
    public RelatedRun getLastRun() throws WebloggerException {
        List<?> rows = nativeQuery(LAST_RUN).getResultList();
        if (rows.isEmpty()) {
            return RelatedRun.NEVER_RUN;
        }
        Object[] c = (Object[]) rows.get(0);
        return new RelatedRun(RelatedRun.State.valueOf((String) c[0]), instant(c[1]), (String) c[2],
                ((Number) c[3]).intValue(), ((Number) c[4]).intValue(), (String) c[5]);
    }

    /**
     * A write in the match's transaction that flushes nothing first. The match
     * changes no entity, but every post it read is still in its unit of work, and
     * the default flush mode checks each of them for changes before every
     * statement: most of a cold match's time at 2,000 posts.
     */
    private Query write(String sql) {
        Query query = strategy.getNativeQuery(sql);
        query.setFlushMode(FlushModeType.COMMIT);
        return query;
    }

    /**
     * A read with no transaction and no flush: a page render that reads picks
     * must not begin a unit of work's transaction (its caches then refuse to fill).
     */
    private Query nativeQuery(String sql) {
        Query query = strategy.getEntityManager(false).createNativeQuery(sql);
        query.setFlushMode(FlushModeType.COMMIT);
        return query;
    }

    // ------------------------------------------------------------ helpers

    /**
     * The language part of the post's locale, or of its blog's when the post
     * has none, lower case: {@code en} for {@code en_US} and {@code en_GB}.
     * Empty when neither has a locale.
     */
    static String language(String entryLocale, String weblogLocale) {
        String locale = entryLocale == null || entryLocale.isBlank() ? weblogLocale : entryLocale;
        if (locale == null || locale.isBlank()) {
            return "";
        }
        String language = locale.trim().split("[_-]", 2)[0];
        // Locale normalises the case (and the old codes: iw is he)
        return language.isEmpty() ? "" : Locale.of(language).getLanguage();
    }

    /** Titles are stored escaped; the scorer reads words. */
    private static String title(WeblogEntry entry) {
        return entry.getTitle() == null ? "" : StringEscapeUtils.unescapeHtml4(entry.getTitle());
    }

    private static List<String> tags(WeblogEntry entry) {
        List<String> names = new ArrayList<>();
        for (WeblogEntryTag tag : entry.getTags()) {
            names.add(tag.getName());
        }
        names.sort(null);
        return List.copyOf(names);
    }

    private static Instant instant(Object timestamp) {
        return timestamp == null ? null : ((Date) timestamp).toInstant();
    }

    /** An eligible post before its text is read. */
    private record Post(String entryId, String weblogId, String language, Instant published, Instant updated) {
    }

    /** A post's rendered words, kept while its update time holds. */
    private record Text(Instant updated, String title, List<String> tags, String text) {
    }

    /** Everything a match's outcome depends on, apart from the words of each post (covered by its update time). */
    private record Fingerprint(String scorer, double minScore, double duplicateScore,
            Map<String, Set<String>> listings, List<Post> posts) {
    }

    private record Corpus(Fingerprint fingerprint, List<Post> posts) {
    }
}
