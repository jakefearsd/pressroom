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

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.jpa.JPAPersistenceStrategy;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.util.DiscoveryGeneration;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

/**
 * {@link JPARelatedPostsManagerImpl} against the real tier: the corpus read from
 * the database, picks stored and read back, eligibility at match and at render,
 * failures, the "nothing changed" skip and the discovery refresh that follows a
 * queued match. A stub scorer scores only this class's posts, so posts other
 * classes left in the shared database never get or become a pick; none of their
 * blogs lists another.
 */
class RelatedPostsManagerTest {

    private User user;
    private final List<String> blogIds = new ArrayList<>();
    private StubScorer scorer;
    private final List<String> rendered = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        // a match a previous class queued on the real manager must not overwrite this class's picks
        assertTrue(weblogger().getThreadManager().awaitBackgroundIdle(60, TimeUnit.SECONDS));
        user = TestUtils.setupUser("relateduser");
        TestUtils.endSession(true);
        scorer = new StubScorer();
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        for (String id : blogIds) {
            TestUtils.teardownWeblog(id);
        }
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    // ------------------------------------------------------------ storing and reading

    @Test
    void picksAreStoredAndReadBestFirst() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        WeblogEntry b2 = entry(b, "rel-b2");
        relate(a, b);
        scorer.set(a1, b1, 0.3).set(a1, b2, 0.5);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();

        assertTrue(manager.match(), "the first match stores picks");

        assertEquals(List.of(b2.getId(), b1.getId()), ids(manager.picksFor(entry(a1))));
        List<StoredPick> stored = manager.getPicks(weblog(a), 0, 10);
        assertEquals(2, stored.size());
        assertEquals(new StoredPick(a1.getId(), b2.getId(), 0, 0.5, "stub-1"), stored.get(0));
        assertEquals(new StoredPick(a1.getId(), b1.getId(), 1, 0.3, "stub-1"), stored.get(1));
        assertEquals(2, manager.countPicks(weblog(a)));
        assertEquals(0, manager.countPicks(weblog(b)), "B lists nothing, so its posts get no picks");
        assertTrue(manager.picksFor(entry(b1)).isEmpty());
        assertEquals(List.of(stored.get(1)), manager.getPicks(weblog(a), 1, 10), "paged");

        RelatedRun run = manager.getLastRun();
        assertEquals(RelatedRun.State.OK, run.state());
        assertEquals("stub-1", run.scorer());
        assertNotNull(run.finished());
        assertTrue(run.posts() >= 3, "every eligible post of the site is compared");
        assertEquals(2, run.links());
    }

    /**
     * A match reads every post it scores as an entity, and they stay in its unit
     * of work. A write left in the default flush mode makes the persistence layer
     * check each of them for changes first, once per stored pick: 12 of a cold
     * match's 19 seconds at 2,000 posts (spec, "Measurements"). The match changes
     * no entity, so its writes need no flush.
     */
    @Test
    void storingPicksDoesNotFlushThePostsTheMatchRead() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        relate(a, b);
        scorer.set(a1, b1, 0.5);
        TestUtils.endSession(true);
        JPAPersistenceStrategy watched = spy(strategy());
        List<Query> writes = new CopyOnWriteArrayList<>();
        doAnswer(call -> {
            Query query = (Query) call.callRealMethod();
            writes.add(query);
            return query;
        }).when(watched).getNativeQuery(anyString());
        JPARelatedPostsManagerImpl manager = new JPARelatedPostsManagerImpl(weblogger(), watched, scorer,
                plainText(), Runnable::run, () -> { });

        assertTrue(manager.match());

        assertTrue(writes.size() >= 3, "delete, insert, run row: " + writes.size());
        for (Query write : writes) {
            assertEquals(FlushModeType.COMMIT, write.getFlushMode());
        }
        assertEquals(List.of(b1.getId()), ids(manager.picksFor(entry(a1))));
    }

    @Test
    void ineligiblePostsAndBlogsAreNeverMatched() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        Weblog hidden = blog("rel_hidden");
        Weblog unlisted = blog("rel_unlisted");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry good = entry(b, "rel-good");
        List<WeblogEntry> never = new ArrayList<>();
        never.add(entry(b, "rel-draft", PubStatus.DRAFT));
        never.add(entry(b, "rel-pending", PubStatus.PENDING));
        never.add(entry(b, "rel-trashed", PubStatus.TRASHED));
        // created as a draft and scheduled in one save, so the scheduled-entries task cannot publish it first
        WeblogEntry scheduled = entries().getWeblogEntry(entry(b, "rel-scheduled", PubStatus.DRAFT).getId());
        scheduled.setPubTime(new Timestamp(System.currentTimeMillis() + 86_400_000L));
        scheduled.setStatus(PubStatus.SCHEDULED);
        entries().saveWeblogEntry(scheduled);
        never.add(scheduled);
        WeblogEntry noindex = entries().getWeblogEntry(entry(b, "rel-noindex").getId());
        noindex.setNoindex(Boolean.TRUE);
        entries().saveWeblogEntry(noindex);
        never.add(noindex);
        never.add(entry(hidden, "rel-hidden1"));
        never.add(entry(unlisted, "rel-unlisted1"));
        Weblog h = weblog(hidden);
        h.setVisible(Boolean.FALSE);
        weblogs().saveWeblog(h);
        Weblog u = weblog(unlisted);
        u.setActive(Boolean.FALSE);
        weblogs().saveWeblog(u);
        relate(a, b, hidden, unlisted);
        scorer.set(a1, good, 0.2);
        for (WeblogEntry e : never) {
            scorer.set(a1, e, 0.5);
        }
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();

        manager.match();

        assertEquals(List.of(good.getId()), ids(manager.picksFor(entry(a1))));
        assertEquals(List.of(good.getId()),
                manager.getPicks(weblog(a), 0, 10).stream().map(StoredPick::matchId).toList());
        Set<String> compared = scorer.corpusIds();
        for (WeblogEntry e : never) {
            assertFalse(compared.contains(e.getId()), "not in the corpus: " + e.getAnchor());
        }
    }

    @Test
    void aPickUnpublishedOrUnlistedAfterMatchingIsGoneAtOnce() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        Weblog c = blog("rel_c");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        WeblogEntry b2 = entry(b, "rel-b2");
        WeblogEntry c1 = entry(c, "rel-c1");
        relate(a, b, c);
        scorer.set(a1, b1, 0.5).set(a1, b2, 0.4).set(a1, c1, 0.3);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();
        manager.match();
        assertEquals(List.of(b1.getId(), b2.getId(), c1.getId()), ids(manager.picksFor(entry(a1))));

        WeblogEntry unpublish = entries().getWeblogEntry(b1.getId());
        unpublish.setStatus(PubStatus.DRAFT);
        entries().saveWeblogEntry(unpublish);
        TestUtils.endSession(true);
        assertEquals(List.of(b2.getId(), c1.getId()), ids(manager.picksFor(entry(a1))), "no match ran in between");

        Weblog unlist = weblog(c);
        unlist.setActive(Boolean.FALSE);
        weblogs().saveWeblog(unlist);
        TestUtils.endSession(true);
        assertEquals(List.of(b2.getId()), ids(manager.picksFor(entry(a1))));

        Weblog source = weblog(a);
        source.setRelatedWeblogIds(new HashSet<>(Set.of(c.getId())));
        weblogs().saveWeblog(source);
        TestUtils.endSession(true);
        assertTrue(manager.picksFor(entry(a1)).isEmpty(), "a blog no longer listed shows nothing");
    }

    @Test
    void aBlogThatMayNotShowOtherBlogsGetsNone() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        Weblog c = blog("rel_c");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        WeblogEntry c1 = entry(c, "rel-c1");
        relate(a, b);
        relate(c, b);
        Weblog off = weblog(a);
        off.setShowMoreFromSite(Boolean.FALSE);
        weblogs().saveWeblog(off);
        scorer.set(a1, b1, 0.5).set(c1, b1, 0.5);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();

        manager.match();

        assertEquals(0, manager.countPicks(weblog(a)), "not matched at all");
        assertTrue(manager.picksFor(entry(a1)).isEmpty());
        assertEquals(List.of(b1.getId()), ids(manager.picksFor(entry(c1))));

        Weblog turnedOff = weblog(c);
        turnedOff.setShowMoreFromSite(Boolean.FALSE);
        weblogs().saveWeblog(turnedOff);
        TestUtils.endSession(true);
        assertTrue(manager.picksFor(entry(c1)).isEmpty(), "turned off after matching: gone at once");
        assertEquals(1, manager.countPicks(weblog(c)), "stored until the next match");
    }

    @Test
    void aRelatedIdWhoseBlogIsGoneIsIgnored() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        Weblog managed = weblog(a);
        managed.setRelatedWeblogIds(new HashSet<>(Set.of(b.getId())));
        weblogs().saveWeblog(managed);
        scorer.set(a1, b1, 0.5);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();
        manager.match();
        assertEquals(1, manager.countPicks(weblog(a)));

        TestUtils.teardownWeblog(b.getId());
        blogIds.remove(b.getId());
        TestUtils.endSession(true);

        manager.match();
        assertEquals(0, manager.countPicks(weblog(a)), "the deleted blog's posts took their picks with them");
        assertTrue(manager.picksFor(entry(a1)).isEmpty());
        assertEquals(RelatedRun.State.OK, manager.getLastRun().state());
    }

    // ------------------------------------------------------------ failures

    @Test
    void aScorerThatFailsLeavesThePicksAndRecordsWhy() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        relate(a, b);
        scorer.set(a1, b1, 0.5);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();
        manager.match();
        List<StoredPick> before = manager.getPicks(weblog(a), 0, 10);

        touch(b1);
        scorer.failWith(new ScorerUnavailableException("model service down", null));
        assertFalse(manager.match(), "a failure changes no pick");
        assertEquals(before, manager.getPicks(weblog(a), 0, 10));
        assertEquals(List.of(b1.getId()), ids(manager.picksFor(entry(a1))));
        RelatedRun failed = manager.getLastRun();
        assertEquals(RelatedRun.State.FAILED, failed.state());
        assertEquals("model service down", failed.error());
        assertEquals(1, failed.links(), "the stored picks still stand");

        scorer.failWith(new IllegalStateException("bug in the scorer"));
        assertFalse(manager.match(), "a runtime fault is a failure too, never \"no matches\"");
        assertEquals(before, manager.getPicks(weblog(a), 0, 10));
        assertEquals("bug in the scorer", manager.getLastRun().error());

        scorer.failWith(null);
        int calls = scorer.calls.get();
        manager.match();
        assertEquals(calls + 1, scorer.calls.get(), "a failed match is not remembered as done");
        assertEquals(RelatedRun.State.OK, manager.getLastRun().state());
        assertEquals(null, manager.getLastRun().error());
    }

    /**
     * A listing added and taken away again around a failed match leaves the
     * corpus as the last stored match saw it. The match after that must not
     * skip and leave the run row FAILED: the stored picks are current, and the
     * row says so.
     */
    @Test
    void aMatchAfterAFailureRecordsOkEvenWhenNothingChangedSinceTheLastStoredOne() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        Weblog c = blog("rel_c");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        entry(c, "rel-c1");
        relate(a, b);
        scorer.set(a1, b1, 0.5);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();
        assertTrue(manager.match());

        relate(a, b, c);
        TestUtils.endSession(true);
        scorer.failWith(new ScorerUnavailableException("model service down", null));
        manager.match();
        assertEquals(RelatedRun.State.FAILED, manager.getLastRun().state());

        relate(a, b);
        TestUtils.endSession(true);
        scorer.failWith(null);
        assertFalse(manager.match(), "the same picks as before the failure");

        RelatedRun run = manager.getLastRun();
        assertEquals(RelatedRun.State.OK, run.state());
        assertEquals(null, run.error());
        assertEquals(List.of(b1.getId()), ids(manager.picksFor(entry(a1))));
    }

    /**
     * An Error (out of memory, a stack overflow) is a failed match too: it is
     * recorded, the last picks stand, and the next match does the full work.
     * It still goes on to whoever runs the match, which decides what an Error
     * means; the scheduled task runs its discovery refresh first.
     */
    @Test
    void anErrorFromTheScorerIsRecordedAsAFailureAndStillThrown() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        relate(a, b);
        scorer.set(a1, b1, 0.5);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();
        assertTrue(manager.match());
        List<StoredPick> before = manager.getPicks(weblog(a), 0, 10);

        touch(b1);
        OutOfMemoryError error = new OutOfMemoryError("simulated: Java heap space");
        scorer.failWith(error);
        assertSame(error, assertThrows(OutOfMemoryError.class, manager::match));

        RelatedRun failed = manager.getLastRun();
        assertEquals(RelatedRun.State.FAILED, failed.state(), "not the last match's OK");
        assertEquals("simulated: Java heap space", failed.error());
        assertEquals(before, manager.getPicks(weblog(a), 0, 10), "the last picks stand");
        scorer.failWith(null);
        int calls = scorer.calls.get();
        manager.match();
        assertEquals(calls + 1, scorer.calls.get(), "the failed match is not remembered as done");
        assertEquals(RelatedRun.State.OK, manager.getLastRun().state());
    }

    /** A queued match that ends in an Error leaves nothing queued: the next request queues a match again. */
    @Test
    void aQueuedMatchEndingInAnErrorLeavesTheNextRequestFreeToQueue() throws Exception {
        List<Runnable> queue = new ArrayList<>();
        JPARelatedPostsManagerImpl manager = new JPARelatedPostsManagerImpl(weblogger(), strategy(), scorer,
                plainText(), queue::add, () -> { });
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        relate(a, b);
        scorer.set(a1, b1, 0.5);
        TestUtils.endSession(true);
        scorer.failWith(new StackOverflowError("simulated"));

        manager.requestMatch();
        assertEquals(1, queue.size());
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread t = new Thread(() -> {
            try {
                queue.remove(0).run();
            } catch (StackOverflowError e) {
                thrown.set(e);
            } finally {
                weblogger().release();
            }
        });
        t.start();
        t.join(60_000);

        assertTrue(thrown.get() instanceof StackOverflowError, "the Error reaches the pool: " + thrown.get());
        assertEquals(RelatedRun.State.FAILED, manager.getLastRun().state());
        manager.requestMatch();
        assertEquals(1, queue.size(), "a request after it queues another");
    }

    // ------------------------------------------------------------ one match at a time

    /**
     * The scheduled match finds a queued one in the scorer. It returns at once
     * rather than waiting on the lock, which would hold up the discovery refresh
     * its task runs next; the running match refreshes discovery itself when it
     * changes picks.
     */
    @Test
    void theScheduledMatchSkipsWhileAQueuedOneIsRunning() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        relate(a, b);
        scorer.set(a1, b1, 0.5);
        TestUtils.endSession(true);
        Blocker blocker = new Blocker(scorer);
        AtomicInteger refreshes = new AtomicInteger();
        List<Thread> started = new CopyOnWriteArrayList<>();
        JPARelatedPostsManagerImpl manager = new JPARelatedPostsManagerImpl(weblogger(), strategy(), scorer,
                plainText(), task -> started.add(startThread(task)), refreshes::incrementAndGet);
        try {
            manager.requestMatch();
            blocker.awaitInside();

            assertFalse(onAnotherThreadWithin(10, manager::match), "skipped, not waiting for the lock");
        } finally {
            blocker.release();
            joinAll(started);
        }
        assertEquals(1, scorer.calls.get(), "only the queued match scored");
        assertEquals(1, refreshes.get(), "the queued match refreshed discovery after changing picks");
        assertEquals(List.of(b1.getId()), ids(manager.picksFor(entry(a1))));
    }

    /**
     * A settings save during the scheduled match queues one that waits its turn
     * and then sees the new listing: a request is never lost to the skip above.
     * This passed before the skip was added too; it guards the skip from
     * reaching the queued path.
     */
    @Test
    void aMatchQueuedWhileTheScheduledOneRunsWaitsAndRuns() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        Weblog c = blog("rel_c");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        WeblogEntry c1 = entry(c, "rel-c1");
        relate(a, b);
        scorer.set(a1, b1, 0.5).set(a1, c1, 0.6);
        TestUtils.endSession(true);
        Blocker blocker = new Blocker(scorer);
        List<Thread> started = new CopyOnWriteArrayList<>();
        JPARelatedPostsManagerImpl manager = new JPARelatedPostsManagerImpl(weblogger(), strategy(), scorer,
                plainText(), task -> started.add(startThread(task)), () -> { });
        try {
            started.add(startThread(() -> {
                try {
                    manager.match();
                } finally {
                    weblogger().release();
                }
            }));
            blocker.awaitInside();
            onAnotherThread(() -> relate(a, b, c));
            manager.requestMatch();
        } finally {
            blocker.release();
            joinAll(started);
        }
        assertEquals(2, scorer.calls.get(), "the queued match ran after the scheduled one");
        assertEquals(List.of(c1.getId(), b1.getId()), ids(manager.picksFor(entry(a1))));
    }

    /**
     * Requests made while a queued match waits for the running one coalesce
     * into it: one pool thread waits, not one per request. Before, the queued
     * match cleared its flag before it took the lock, so every settings save
     * during a long match parked another pool thread.
     */
    @Test
    void requestsMadeWhileAQueuedMatchWaitsForTheLockCoalesceIntoIt() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        Weblog c = blog("rel_c");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        WeblogEntry c1 = entry(c, "rel-c1");
        relate(a, b);
        scorer.set(a1, b1, 0.5).set(a1, c1, 0.6);
        TestUtils.endSession(true);
        Blocker blocker = new Blocker(scorer);
        List<Thread> queued = new CopyOnWriteArrayList<>();
        List<Thread> started = new CopyOnWriteArrayList<>();
        JPARelatedPostsManagerImpl manager = new JPARelatedPostsManagerImpl(weblogger(), strategy(), scorer,
                plainText(), task -> queued.add(startThread(task)), () -> { });
        try {
            started.add(startThread(() -> {
                try {
                    manager.match();
                } finally {
                    weblogger().release();
                }
            }));
            blocker.awaitInside();
            manager.requestMatch();
            assertEquals(1, queued.size());
            awaitWaiting(queued.get(0));

            onAnotherThread(() -> relate(a, b, c));
            manager.requestMatch();
            manager.requestMatch();

            assertEquals(1, queued.size(), "the waiting match takes these requests");
        } finally {
            blocker.release();
            joinAll(started);
            joinAll(queued);
        }
        assertEquals(2, scorer.calls.get(), "the scheduled match, then the queued one");
        assertEquals(List.of(c1.getId(), b1.getId()), ids(manager.picksFor(entry(a1))),
                "the queued match saw the listing the later requests were for");
    }

    /**
     * A request made once a queued match has read its posts is not lost to the
     * coalescing above: it queues another match, which sees the change.
     * Written after the code, as a characterisation test: it passed when first
     * run, and guards the flag being cleared before the posts are read.
     */
    @Test
    void aRequestMadeAfterAQueuedMatchReadItsPostsQueuesAnother() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        Weblog c = blog("rel_c");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        WeblogEntry c1 = entry(c, "rel-c1");
        relate(a, b);
        scorer.set(a1, b1, 0.5).set(a1, c1, 0.6);
        TestUtils.endSession(true);
        Blocker blocker = new Blocker(scorer);
        List<Thread> queued = new CopyOnWriteArrayList<>();
        JPARelatedPostsManagerImpl manager = new JPARelatedPostsManagerImpl(weblogger(), strategy(), scorer,
                plainText(), task -> queued.add(startThread(task)), () -> { });
        try {
            manager.requestMatch();
            blocker.awaitInside();
            onAnotherThread(() -> relate(a, b, c));
            manager.requestMatch();
            assertEquals(2, queued.size(), "the running match read the old listing");
        } finally {
            blocker.release();
            joinAll(queued);
        }
        assertEquals(2, scorer.calls.get());
        assertEquals(List.of(c1.getId(), b1.getId()), ids(manager.picksFor(entry(a1))));
    }

    /**
     * Spec, "Done means" 9: a slow match delays neither a page nor a discovery
     * refresh that something else starts. Written after the code, as a
     * characterisation test: it passed when first run.
     */
    @Test
    void aMatchBlockedInTheScorerDelaysNeitherAPageNorADiscoveryRefresh() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        relate(a, b);
        scorer.set(a1, b1, 0.5);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();
        assertTrue(manager.match());
        touch(b1);
        Blocker blocker = new Blocker(scorer);
        List<Thread> started = new CopyOnWriteArrayList<>();
        try {
            started.add(startThread(() -> {
                try {
                    manager.match();
                } finally {
                    weblogger().release();
                }
            }));
            blocker.awaitInside();
            long generation = DiscoveryGeneration.current();

            assertEquals(List.of(b1.getId()), onAnotherThreadWithin(10, () -> ids(manager.picksFor(entry(a1)))),
                    "a page reads the stored picks");
            onAnotherThreadWithin(30, () -> {
                weblogger().getDiscoveryManager().refresh();
                return null;
            });
            assertTrue(DiscoveryGeneration.current() > generation, "the refresh ran to the end");
        } finally {
            blocker.release();
            joinAll(started);
        }
    }

    @Test
    void anEntryDeletedWhileTheScorerRunsDoesNotStopTheOtherPicks() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        WeblogEntry b2 = entry(b, "rel-b2");
        relate(a, b);
        scorer.set(a1, b1, 0.3).set(a1, b2, 0.5);
        scorer.whileScoring = () -> onAnotherThread(() -> TestUtils.teardownWeblogEntry(b2.getId()));
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();

        assertTrue(manager.match());

        assertEquals(List.of(b1.getId()),
                manager.getPicks(weblog(a), 0, 10).stream().map(StoredPick::matchId).toList());
        assertEquals(RelatedRun.State.OK, manager.getLastRun().state());
    }

    // ------------------------------------------------------------ skipping work

    @Test
    void aSecondMatchWithNothingChangedDoesNoWork() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        relate(a, b);
        scorer.set(a1, b1, 0.5);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();
        assertTrue(manager.match());
        int calls = scorer.calls.get();
        rendered.clear();

        assertFalse(manager.match());

        assertEquals(calls, scorer.calls.get(), "the scorer is not called");
        assertTrue(rendered.isEmpty(), "nothing is rendered");
    }

    @Test
    void anEditedPostIsTheOnlyOneRenderedAgain() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        WeblogEntry b2 = entry(b, "rel-b2");
        relate(a, b);
        scorer.set(a1, b1, 0.5);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();
        manager.match();
        assertTrue(rendered.containsAll(List.of(a1.getId(), b1.getId(), b2.getId())));
        rendered.clear();

        touch(b2);
        assertFalse(manager.match(), "the scorer ran and chose the same picks");

        assertEquals(List.of(b2.getId()), rendered);
        assertEquals(2, scorer.calls.get());
        assertEquals("edited text of rel-b2", scorer.textOf(b2.getId()), "the new text is what was scored");
    }

    @Test
    void aChangedSettingOrListingRunsTheScorerAgain() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        Weblog c = blog("rel_c");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        WeblogEntry c1 = entries().getWeblogEntry(entry(c, "rel-c1").getId());
        c1.setLocale("");
        entries().saveWeblogEntry(c1);
        relate(a, b);
        scorer.set(a1, b1, 0.5).set(a1, c1, 0.6);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();
        manager.match();

        relate(a, b, c);
        TestUtils.endSession(true);
        assertTrue(manager.match(), "a new listing is a change");
        assertEquals(List.of(c1.getId(), b1.getId()), ids(manager.picksFor(entry(a1))));

        Weblog locale = weblog(c);
        locale.setLocale("de_DE");
        weblogs().saveWeblog(locale);
        TestUtils.endSession(true);
        assertTrue(manager.match(), "a blog's language is a change: c1 is German now");
        assertEquals(List.of(b1.getId()), ids(manager.picksFor(entry(a1))));
    }

    @Test
    void aBlankPostLocaleTakesItsBlogsLanguage() throws Exception {
        Weblog a = blog("rel_a");
        Weblog german = weblog(blog("rel_de"));
        german.setLocale("de_DE");
        weblogs().saveWeblog(german);
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry blank = entries().getWeblogEntry(entry(german, "rel-blank").getId());
        blank.setLocale("");
        entries().saveWeblogEntry(blank);
        WeblogEntry british = entries().getWeblogEntry(entry(german, "rel-british").getId());
        british.setLocale("en_GB");
        entries().saveWeblogEntry(british);
        relate(a, german);
        scorer.set(a1, blank, 0.6).set(a1, british, 0.3);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager();

        manager.match();

        assertEquals("de", scorer.languageOf(blank.getId()));
        assertEquals("en", scorer.languageOf(british.getId()), "the language part only, lower case");
        assertEquals("en", scorer.languageOf(a1.getId()), "the blog's en_US");
        assertEquals(List.of(british.getId()), ids(manager.picksFor(entry(a1))), "only same-language pairs");
    }

    /**
     * The real scorer on the text the manager renders. Its term weights depend on
     * the whole corpus, and the corpus is every eligible post of the site, posts
     * other test classes left in the shared database included. So the scorer
     * here sees only these four posts: the outcome is independent of whatever
     * else is in the database.
     */
    @Test
    void theRealTfIdfScorerLinksTwoPostsOnOneSubject() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        WeblogEntry bread = written(a, "rel-bread", "Baking sourdough bread at home",
                "A sourdough starter needs flour and water. Feed the starter daily, then mix the dough, "
                + "fold it, proof it overnight and bake the loaf in a hot oven. Weekend mornings suit it, with coffee and "
                + "the radio on, before the long walk to the market.");
        written(a, "rel-bikes", "Cycling to work in winter",
                "Winter cycling needs lights, mudguards and warm gloves. Commute routes change with snow, "
                + "and weekend mornings suit a longer ride along the river, with coffee and the radio on, before the long "
                + "walk to the market.");
        WeblogEntry loaf = written(b, "rel-loaf", "My first sourdough loaf",
                "I fed my sourdough starter for a week, mixed the dough with flour and water, folded it, "
                + "let it proof and baked the loaf. The crust cracked in the oven. Sunday afternoons go to tea in the shed "
                + "while the cat watches the neighbours.");
        written(b, "rel-garden", "Planting tomatoes in spring",
                "Tomatoes want sun, compost and steady water. Plant them after the last frost and stake "
                + "them early. Winter is for planning the beds. Sunday afternoons go to tea in the shed while the cat "
                + "watches the neighbours.");
        relate(a, b);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = new JPARelatedPostsManagerImpl(weblogger(), strategy(),
                new OnlyTheseBlogs(Set.of(a.getId(), b.getId()), new TfIdfScorer(0.12, 0.60)));

        manager.match();

        assertEquals(List.of(loaf.getId()), ids(manager.picksFor(entry(bread))));
        assertEquals("tfidf-1", manager.getPicks(weblog(a), 0, 10).get(0).scorer());
    }

    // ------------------------------------------------------------ queued matches

    @Test
    void aQueuedMatchThatChangesPicksRefreshesDiscoveryAfterTheyAreCommitted() throws Exception {
        Weblog a = blog("rel_a");
        Weblog b = blog("rel_b");
        WeblogEntry a1 = entry(a, "rel-a1");
        WeblogEntry b1 = entry(b, "rel-b1");
        relate(a, b);
        scorer.set(a1, b1, 0.5);
        TestUtils.endSession(true);
        String weblogId = a.getId();
        AtomicInteger seenAtRefresh = new AtomicInteger(-1);
        AtomicInteger refreshes = new AtomicInteger();
        List<Runnable> queue = new ArrayList<>();
        JPARelatedPostsManagerImpl[] holder = new JPARelatedPostsManagerImpl[1];
        Runnable refresh = () -> {
            refreshes.incrementAndGet();
            // another thread, another connection: sees only what is committed
            onAnotherThread(() -> seenAtRefresh.set(holder[0].countPicks(weblogs().getWeblog(weblogId))));
            weblogger().getDiscoveryManager().refresh();
        };
        holder[0] = new JPARelatedPostsManagerImpl(weblogger(), strategy(), scorer, plainText(), queue::add,
                refresh);
        JPARelatedPostsManagerImpl manager = holder[0];
        long generation = DiscoveryGeneration.current();

        manager.requestMatch();
        manager.requestMatch();
        manager.requestMatch();
        assertEquals(1, queue.size(), "requests made while one is queued coalesce");
        assertEquals(0, scorer.calls.get(), "requestMatch only queues");
        runOnAnotherThread(queue.remove(0));

        assertEquals(1, refreshes.get());
        assertEquals(1, seenAtRefresh.get(), "the picks were committed before the refresh began");
        assertTrue(DiscoveryGeneration.current() > generation, "the refresh advanced the generation");

        manager.requestMatch();
        assertEquals(1, queue.size(), "a request after the run queues another");
        runOnAnotherThread(queue.remove(0));
        assertEquals(1, refreshes.get(), "a match that changed nothing does not refresh");
    }

    @Test
    void aMatchThatCannotBeQueuedIsDroppedQuietlyAndTheNextRequestQueuesAgain() throws Exception {
        List<Runnable> queue = new ArrayList<>();
        AtomicInteger attempts = new AtomicInteger();
        Executor refusing = task -> {
            if (attempts.incrementAndGet() == 1) {
                throw new java.util.concurrent.RejectedExecutionException("pool shut down");
            }
            queue.add(task);
        };
        JPARelatedPostsManagerImpl manager = new JPARelatedPostsManagerImpl(weblogger(), strategy(), scorer,
                plainText(), refusing, () -> { });

        manager.requestMatch();
        manager.requestMatch();

        assertEquals(2, attempts.get());
        assertEquals(1, queue.size());
    }

    @Test
    void theTierHasARelatedPostsManager() throws Exception {
        RelatedPostsManager manager = weblogger().getRelatedPostsManager();
        assertTrue(manager instanceof JPARelatedPostsManagerImpl);
        assertNotNull(manager.getLastRun());
    }

    // ------------------------------------------------------------ helpers

    private JPARelatedPostsManagerImpl manager() throws Exception {
        return new JPARelatedPostsManagerImpl(weblogger(), strategy(), scorer, plainText(), Runnable::run, () -> { });
    }

    /** The real text rule, counting what it renders. */
    private Function<WeblogEntry, String> plainText() {
        Function<WeblogEntry, String> real = JPARelatedPostsManagerImpl.searchableText(weblogger());
        return e -> {
            rendered.add(e.getId());
            return real.apply(e);
        };
    }

    private Weblog blog(String handle) throws Exception {
        Weblog created = TestUtils.setupWeblog(handle, user);
        blogIds.add(created.getId());
        return weblog(created);
    }

    private WeblogEntry entry(Weblog blog, String anchor) throws Exception {
        return entry(blog, anchor, PubStatus.PUBLISHED);
    }

    private WeblogEntry entry(Weblog blog, String anchor, PubStatus status) throws Exception {
        WeblogEntry created = TestUtils.setupWeblogEntry(anchor, weblog(blog), user, status);
        return entries().getWeblogEntry(created.getId());
    }

    private WeblogEntry written(Weblog blog, String anchor, String title, String text) throws Exception {
        WeblogEntry e = entries().getWeblogEntry(entry(blog, anchor).getId());
        e.setTitle(title);
        e.setText(text);
        entries().saveWeblogEntry(e);
        TestUtils.weblogger().flush();
        return e;
    }

    /** Saves the entry with new text, which moves its update time. */
    private void touch(WeblogEntry entry) throws Exception {
        WeblogEntry e = entries().getWeblogEntry(entry.getId());
        e.setText("edited text of " + e.getAnchor());
        entries().saveWeblogEntry(e);
        TestUtils.endSession(true);
    }

    private void relate(Weblog blog, Weblog... related) throws Exception {
        Weblog managed = weblog(blog);
        Set<String> ids = new HashSet<>();
        for (Weblog r : related) {
            ids.add(r.getId());
        }
        managed.setRelatedWeblogIds(ids);
        weblogs().saveWeblog(managed);
        TestUtils.weblogger().flush();
    }

    private static Weblog weblog(Weblog blog) throws Exception {
        return weblogs().getWeblog(blog.getId());
    }

    private static WeblogEntry entry(WeblogEntry e) throws Exception {
        return entries().getWeblogEntry(e.getId());
    }

    private static List<String> ids(List<WeblogEntry> entries) {
        return entries.stream().map(WeblogEntry::getId).toList();
    }

    private static Weblogger weblogger() {
        return TestUtils.weblogger();
    }

    private static WeblogManager weblogs() {
        return weblogger().getWeblogManager();
    }

    private static WeblogEntryManager entries() {
        return weblogger().getWeblogEntryManager();
    }

    private static JPAPersistenceStrategy strategy() throws Exception {
        Object manager = entries();
        Field f = manager.getClass().getDeclaredField("strategy");
        f.setAccessible(true);
        return (JPAPersistenceStrategy) f.get(manager);
    }

    @FunctionalInterface
    private interface Work {
        void run() throws Exception;
    }

    /** Runs {@code work} on its own thread and unit of work, and waits for it. */
    private static void onAnotherThread(Work work) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread t = new Thread(() -> {
            try {
                work.run();
                weblogger().flush();
            } catch (Exception | AssertionError e) {
                failure.set(e);
            } finally {
                weblogger().release();
            }
        });
        t.start();
        try {
            t.join(60_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
    }

    private static void runOnAnotherThread(Runnable task) {
        onAnotherThread(task::run);
    }

    /**
     * Runs {@code work} on its own thread and unit of work and returns its
     * result, failing the test if it takes longer than {@code seconds}.
     */
    private static <T> T onAnotherThreadWithin(int seconds, Callable<T> work) throws Exception {
        ExecutorService single = Executors.newSingleThreadExecutor();
        try {
            Future<T> result = single.submit(() -> {
                try {
                    return work.call();
                } finally {
                    weblogger().release();
                }
            });
            try {
                return result.get(seconds, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                throw new AssertionError("still waiting after " + seconds + " seconds", e);
            }
        } finally {
            single.shutdown();
        }
    }

    private static Thread startThread(Runnable task) {
        Thread t = new Thread(task);
        t.start();
        return t;
    }

    /** Returns once {@code thread} is parked (on the match lock, in these tests); fails after 30 seconds. */
    private static void awaitWaiting(Thread thread) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (thread.getState() != Thread.State.WAITING) {
            assertTrue(System.nanoTime() < deadline, "the queued match never came to wait: " + thread.getState());
            Thread.sleep(10);
        }
    }

    private static void joinAll(List<Thread> threads) throws InterruptedException {
        // a queued match started while joining is in the list by the time its starter returns
        for (int i = 0; i < threads.size(); i++) {
            threads.get(i).join(60_000);
            assertFalse(threads.get(i).isAlive(), "a match thread did not finish");
        }
    }

    /** Holds the first scoring call inside the scorer until released. */
    private static final class Blocker {
        private final CountDownLatch inside = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        Blocker(StubScorer scorer) {
            scorer.whileScoring = () -> {
                inside.countDown();
                assertTrue(released.await(60, TimeUnit.SECONDS), "never released");
            };
        }

        void awaitInside() throws InterruptedException {
            assertTrue(inside.await(30, TimeUnit.SECONDS), "no match reached the scorer");
        }

        void release() {
            released.countDown();
        }
    }

    /** A scorer that hands another only the posts of the given blogs; every other post scores 0. */
    private record OnlyTheseBlogs(Set<String> weblogIds, SimilarityScorer scorer) implements SimilarityScorer {

        @Override
        public String id() {
            return scorer.id();
        }

        @Override
        public double minScore() {
            return scorer.minScore();
        }

        @Override
        public double duplicateScore() {
            return scorer.duplicateScore();
        }

        @Override
        public Similarities score(List<PostText> corpus) throws ScorerUnavailableException {
            Set<String> mine = new HashSet<>();
            List<PostText> these = new ArrayList<>();
            for (PostText post : corpus) {
                if (weblogIds.contains(post.weblogId())) {
                    these.add(post);
                    mine.add(post.entryId());
                }
            }
            Similarities sims = scorer.score(these);
            return (x, y) -> mine.contains(x) && mine.contains(y) ? sims.between(x, y) : 0.0;
        }
    }

    /** Scores from a table of this class's pairs; 0 for everything else. Records each corpus it is given. */
    private static final class StubScorer implements SimilarityScorer {
        private final Map<String, Double> table = new HashMap<>();
        private final AtomicInteger calls = new AtomicInteger();
        private final AtomicReference<List<PostText>> lastCorpus = new AtomicReference<>(List.of());
        private volatile Throwable failure;
        private volatile Work whileScoring;

        StubScorer set(WeblogEntry one, WeblogEntry other, double score) {
            table.put(key(one.getId(), other.getId()), score);
            table.put(key(other.getId(), one.getId()), score);
            return this;
        }

        void failWith(Throwable e) {
            failure = e;
        }

        Set<String> corpusIds() {
            Set<String> ids = new HashSet<>();
            lastCorpus.get().forEach(p -> ids.add(p.entryId()));
            return ids;
        }

        String languageOf(String entryId) {
            return post(entryId).language();
        }

        String textOf(String entryId) {
            return post(entryId).text();
        }

        private PostText post(String entryId) {
            return lastCorpus.get().stream().filter(p -> p.entryId().equals(entryId)).findFirst()
                    .orElseThrow(() -> new AssertionError("not in the corpus: " + entryId));
        }

        private static String key(String a, String b) {
            return a + "|" + b;
        }

        @Override
        public String id() {
            return "stub-1";
        }

        @Override
        public double minScore() {
            return 0.1;
        }

        @Override
        public double duplicateScore() {
            return 0.9;
        }

        @Override
        public Similarities score(List<PostText> corpus) throws ScorerUnavailableException {
            calls.incrementAndGet();
            lastCorpus.set(List.copyOf(corpus));
            Work during = whileScoring;
            if (during != null) {
                whileScoring = null;
                onAnotherThread(during);
            }
            Throwable f = failure;
            if (f instanceof ScorerUnavailableException unavailable) {
                throw unavailable;
            }
            if (f instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (f instanceof Error error) {
                throw error;
            }
            Map<String, Double> scores = Map.copyOf(table);
            return (x, y) -> scores.getOrDefault(key(x, y), 0.0);
        }
    }
}
