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
import com.wikantik.pressroom.testing.PressroomPostgresContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

/**
 * A match storing its picks while posts are deleted, as two real transactions
 * against PostgreSQL. The store deletes every pick row and inserts the new
 * ones, and each insert's foreign keys lock the two posts it names; a deletion
 * locks the posts it deletes, and its cascade needs their pick rows. Without a
 * lock both take first, the two waited on each other and PostgreSQL aborted one:
 * when that was the deletion, the owner's whole deletion rolled back.
 *
 * <p>Every interleaving here is forced: the store is held inside the database
 * transaction with a latch, and each test waits until the other side is seen
 * waiting on a lock before it lets the first go on. Nothing sleeps for a
 * guessed time.
 */
class RelatedPicksDeletionTest {

    private User user;
    private final List<String> blogIds = new ArrayList<>();
    private final TableScorer scorer = new TableScorer();
    private final ExecutorService threads = Executors.newCachedThreadPool();

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        // a match another class queued on the real manager must not overwrite this class's picks
        assertTrue(weblogger().getThreadManager().awaitBackgroundIdle(60, TimeUnit.SECONDS));
        user = TestUtils.setupUser("relateddeluser");
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        threads.shutdownNow();
        TestUtils.endSession(false);
        for (String id : blogIds) {
            if (weblogs().getWeblog(id) != null) {
                TestUtils.teardownWeblog(id);
            }
        }
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    // ------------------------------------------------------------ the store first

    /**
     * The store has replaced the old picks and holds them when an owner deletes
     * a post they name. The deletion waits for the store, then goes through,
     * and its cascade takes the pick the store has just written.
     */
    @Test
    @Timeout(120)
    void aPostDeletedWhileAMatchStoresWaitsForTheStoreAndBothSucceed() throws Exception {
        Weblog a = blog("reldel_a");
        Weblog b = blog("reldel_b");
        WeblogEntry a1 = entry(a, "reldel-a1");
        WeblogEntry b1 = entry(b, "reldel-b1");
        WeblogEntry b2 = entry(b, "reldel-b2");
        relate(a, b);
        scorer.set(a1, b1, 0.5).set(a1, b2, 0.4);
        TestUtils.endSession(true);
        assertTrue(manager(strategy()).match(), "the old picks name b1 and b2");
        touch(a1);
        PausedStore paused = new PausedStore(strategy());
        JPARelatedPostsManagerImpl manager = manager(paused.strategy);

        Future<Boolean> matched = inItsOwnUnitOfWork(manager::match);
        paused.awaitInside();
        Future<Object> deleted = inItsOwnUnitOfWork(() -> {
            entries().removeWeblogEntry(entries().getWeblogEntry(b2.getId()));
            weblogger().flush();
            return null;
        });
        awaitASessionWaitingOnALock();
        paused.release();

        succeeded(deleted, "the deletion");
        succeeded(matched, "the match");
        TestUtils.endSession(false);
        assertNull(entries().getWeblogEntry(b2.getId()), "the post is deleted");
        assertEquals(RelatedRun.State.OK, manager.getLastRun().state());
        assertEquals(List.of(b1.getId()), ids(manager.picksFor(entries().getWeblogEntry(a1.getId()))));
    }

    /** The same with a whole blog deleted: the owner's deletion never rolls back because of a match. */
    @Test
    @Timeout(120)
    void aBlogDeletedWhileAMatchStoresWaitsForTheStoreAndBothSucceed() throws Exception {
        Weblog a = blog("reldel_a");
        Weblog b = blog("reldel_b");
        Weblog c = blog("reldel_c");
        WeblogEntry a1 = entry(a, "reldel-a1");
        WeblogEntry b1 = entry(b, "reldel-b1");
        WeblogEntry b2 = entry(b, "reldel-b2");
        WeblogEntry c1 = entry(c, "reldel-c1");
        relate(a, b, c);
        scorer.set(a1, b1, 0.5).set(a1, b2, 0.4).set(a1, c1, 0.3);
        TestUtils.endSession(true);
        assertTrue(manager(strategy()).match());
        touch(a1);
        PausedStore paused = new PausedStore(strategy());
        JPARelatedPostsManagerImpl manager = manager(paused.strategy);

        Future<Boolean> matched = inItsOwnUnitOfWork(manager::match);
        paused.awaitInside();
        Future<Object> deleted = inItsOwnUnitOfWork(() -> {
            weblogs().removeWeblog(weblogs().getWeblog(b.getId()));
            weblogger().flush();
            return null;
        });
        awaitASessionWaitingOnALock();
        paused.release();

        succeeded(deleted, "the blog's deletion");
        succeeded(matched, "the match");
        TestUtils.endSession(false);
        assertNull(weblogs().getWeblog(b.getId()), "the blog is deleted");
        assertEquals(RelatedRun.State.OK, manager.getLastRun().state());
        assertEquals(List.of(c1.getId()), ids(manager.picksFor(entries().getWeblogEntry(a1.getId()))));
    }

    /**
     * The trash purge reads each candidate again under a row lock before it
     * deletes it. That row lock is a lock on the post too, so the purge must
     * wait for the store before it takes it, not after.
     */
    @Test
    @Timeout(120)
    void aPostPurgedFromTheTrashWhileAMatchStoresWaitsForTheStoreAndBothSucceed() throws Exception {
        Weblog a = blog("reldel_a");
        Weblog b = blog("reldel_b");
        WeblogEntry a1 = entry(a, "reldel-a1");
        WeblogEntry b1 = entry(b, "reldel-b1");
        WeblogEntry b2 = entry(b, "reldel-b2");
        relate(a, b);
        scorer.set(a1, b1, 0.5).set(a1, b2, 0.4);
        TestUtils.endSession(true);
        assertTrue(manager(strategy()).match());
        touch(a1);
        PausedStore paused = new PausedStore(strategy());
        JPARelatedPostsManagerImpl manager = manager(paused.strategy);

        Future<Boolean> matched = inItsOwnUnitOfWork(manager::match);
        paused.awaitInside();
        // trashed after the match read its posts, so it still means to store the pick
        succeeded(inItsOwnUnitOfWork(() -> {
            entries().trashWeblogEntry(entries().getWeblogEntry(b2.getId()));
            weblogger().flush();
            return null;
        }), "trashing");
        Future<Integer> purged = inItsOwnUnitOfWork(() -> {
            int removed = entries().purgeTrash(weblogs().getWeblog(b.getId()), 0);
            weblogger().flush();
            return removed;
        });
        awaitASessionWaitingOnALock();
        paused.release();

        assertEquals(1, succeeded(purged, "the purge"));
        succeeded(matched, "the match");
        TestUtils.endSession(false);
        assertNull(entries().getWeblogEntry(b2.getId()), "the post is purged");
        assertEquals(RelatedRun.State.OK, manager.getLastRun().state());
        assertEquals(List.of(b1.getId()), ids(manager.picksFor(entries().getWeblogEntry(a1.getId()))));
    }

    // ------------------------------------------------------------ the deletion first

    /**
     * One transaction deletes two posts, as a blog's deletion deletes all of
     * its posts, and the store comes between them. The store waits for the
     * deletion; it then stores what is left and skips the deleted posts.
     */
    @Test
    @Timeout(120)
    void aMatchStoringWhileATransactionDeletesPostsWaitsForItAndBothSucceed() throws Exception {
        Weblog a = blog("reldel_a");
        Weblog b = blog("reldel_b");
        WeblogEntry a1 = entry(a, "reldel-a1");
        WeblogEntry b1 = entry(b, "reldel-b1");
        WeblogEntry b2 = entry(b, "reldel-b2");
        WeblogEntry b3 = entry(b, "reldel-b3");
        relate(a, b);
        scorer.set(a1, b1, 0.5).set(a1, b3, 0.3);
        TestUtils.endSession(true);
        JPARelatedPostsManagerImpl manager = manager(strategy());
        assertTrue(manager.match(), "the old picks name b1 and b3, not b2");
        scorer.set(a1, b2, 0.4);
        touch(a1);
        CountDownLatch firstDeleted = new CountDownLatch(1);
        CountDownLatch goOn = new CountDownLatch(1);

        Future<Object> deleted = inItsOwnUnitOfWork(() -> {
            entries().removeWeblogEntry(entries().getWeblogEntry(b2.getId()));
            // written, not committed: the transaction holds b2 as a deletion does between its posts
            strategy().getEntityManager(true).flush();
            firstDeleted.countDown();
            assertTrue(goOn.await(60, TimeUnit.SECONDS));
            entries().removeWeblogEntry(entries().getWeblogEntry(b1.getId()));
            weblogger().flush();
            return null;
        });
        assertTrue(firstDeleted.await(60, TimeUnit.SECONDS));
        Future<Boolean> matched = inItsOwnUnitOfWork(manager::match);
        awaitASessionWaitingOnALock();
        goOn.countDown();

        succeeded(deleted, "the deletion");
        succeeded(matched, "the match");
        TestUtils.endSession(false);
        RelatedRun run = manager.getLastRun();
        assertEquals(RelatedRun.State.OK, run.state(), "not failed: " + run.error());
        assertEquals(List.of(b3.getId()), ids(manager.picksFor(entries().getWeblogEntry(a1.getId()))));
    }

    // ------------------------------------------------------------ the lock itself

    /** Deletions take the lock shared: one under way never holds up another. */
    @Test
    @Timeout(120)
    void aDeletionDoesNotWaitForAnotherDeletion() throws Exception {
        Weblog b = blog("reldel_b");
        WeblogEntry b1 = entry(b, "reldel-b1");
        TestUtils.endSession(true);
        try (Connection other = connection()) {
            other.setAutoCommit(false);
            try (PreparedStatement ps = other.prepareStatement(
                    "SELECT 1 FROM pg_advisory_xact_lock_shared(hashtextextended(?, 0))")) {
                ps.setString(1, PicksLock.KEY);
                ps.executeQuery().close();
            }

            Future<Object> deleted = inItsOwnUnitOfWork(() -> {
                entries().removeWeblogEntry(entries().getWeblogEntry(b1.getId()));
                weblogger().flush();
                return null;
            });

            // the deletion's own wait is 120 s: within 30 it went through or it waited for the other
            deleted.get(30, TimeUnit.SECONDS);
            other.rollback();
        }
        TestUtils.endSession(false);
        assertNull(entries().getWeblogEntry(b1.getId()));
    }

    /**
     * A store that cannot take the lock in time (deletions held it) is a failed
     * match: recorded, the last picks stand, and the next match does the work.
     */
    @Test
    @Timeout(120)
    void aStoreThatCannotTakeTheLockIsAFailedMatchAndTheLastPicksStand() throws Exception {
        Weblog a = blog("reldel_a");
        Weblog b = blog("reldel_b");
        WeblogEntry a1 = entry(a, "reldel-a1");
        WeblogEntry b1 = entry(b, "reldel-b1");
        WeblogEntry b2 = entry(b, "reldel-b2");
        relate(a, b);
        scorer.set(a1, b1, 0.5);
        TestUtils.endSession(true);
        assertTrue(manager(strategy()).match());
        scorer.set(a1, b2, 0.6);
        touch(a1);
        JPAPersistenceStrategy refusing = spy(strategy());
        doReturn(false).when(refusing).lockUntilCommit(PicksLock.KEY, PicksLock.STORE_WAIT_SECONDS);
        JPARelatedPostsManagerImpl manager = manager(refusing);

        assertFalse(manager.match());

        RelatedRun run = manager.getLastRun();
        assertEquals(RelatedRun.State.FAILED, run.state());
        assertTrue(run.error().contains("waiting for posts being deleted"), run.error());
        assertEquals(List.of(b1.getId()), ids(manager.picksFor(entries().getWeblogEntry(a1.getId()))));
        JPARelatedPostsManagerImpl next = manager(strategy());
        assertTrue(next.match(), "the next match stores the picks");
        assertEquals(List.of(b2.getId(), b1.getId()), ids(next.picksFor(entries().getWeblogEntry(a1.getId()))));
    }

    // ------------------------------------------------------------ helpers

    private JPARelatedPostsManagerImpl manager(JPAPersistenceStrategy strategy) {
        return new JPARelatedPostsManagerImpl(weblogger(), strategy, scorer,
                JPARelatedPostsManagerImpl.searchableText(weblogger()), Runnable::run, () -> { });
    }

    /** Runs {@code work} on a thread, and so a unit of work and a transaction, of its own. */
    private <T> Future<T> inItsOwnUnitOfWork(Callable<T> work) {
        return threads.submit(() -> {
            try {
                return work.call();
            } finally {
                weblogger().release();
            }
        });
    }

    private static <T> T succeeded(Future<T> outcome, String what) throws Exception {
        try {
            return outcome.get(60, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw new AssertionError(what + " failed: " + rootMessage(e), e);
        }
    }

    private static String rootMessage(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage();
    }

    private static Connection connection() throws Exception {
        return DriverManager.getConnection(PressroomPostgresContainer.getJdbcUrl(),
                PressroomPostgresContainer.getUsername(), PressroomPostgresContainer.getPassword());
    }

    /** Returns once some session of the test database waits on a lock; fails after 30 seconds. */
    private static void awaitASessionWaitingOnALock() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        try (Connection con = connection();
             PreparedStatement ps = con.prepareStatement("SELECT count(*) FROM pg_stat_activity"
                     + " WHERE datname = current_database() AND wait_event_type = 'Lock'")) {
            while (System.nanoTime() < deadline) {
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    if (rs.getInt(1) > 0) {
                        return;
                    }
                }
                Thread.sleep(20);
            }
        }
        throw new AssertionError("no session came to wait on a lock");
    }

    private Weblog blog(String handle) throws Exception {
        Weblog created = TestUtils.setupWeblog(handle, user);
        blogIds.add(created.getId());
        return weblogs().getWeblog(created.getId());
    }

    private WeblogEntry entry(Weblog blog, String anchor) throws Exception {
        WeblogEntry created = TestUtils.setupWeblogEntry(anchor, weblogs().getWeblog(blog.getId()), user,
                WeblogEntry.PubStatus.PUBLISHED);
        return entries().getWeblogEntry(created.getId());
    }

    private void relate(Weblog blog, Weblog... related) throws Exception {
        Weblog managed = weblogs().getWeblog(blog.getId());
        Set<String> ids = new java.util.HashSet<>();
        for (Weblog r : related) {
            ids.add(r.getId());
        }
        managed.setRelatedWeblogIds(ids);
        weblogs().saveWeblog(managed);
        TestUtils.weblogger().flush();
    }

    /** Saves the entry with new text: its update time moves, so the next match does the work. */
    private static void touch(WeblogEntry entry) throws Exception {
        WeblogEntry e = entries().getWeblogEntry(entry.getId());
        e.setText("edited text of " + e.getAnchor());
        entries().saveWeblogEntry(e);
        TestUtils.endSession(true);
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

    /**
     * The real strategy, with the store's first pick insert held until
     * released: by then the store has deleted every old pick row, in its open
     * transaction, and holds them.
     */
    private static final class PausedStore {
        private final JPAPersistenceStrategy strategy;
        private final CountDownLatch inside = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);
        private final AtomicBoolean paused = new AtomicBoolean();

        PausedStore(JPAPersistenceStrategy real) {
            strategy = spy(real);
            doAnswer(call -> {
                String sql = call.getArgument(0);
                if (sql.startsWith("INSERT INTO pressroom_entry_match (") && paused.compareAndSet(false, true)) {
                    inside.countDown();
                    assertTrue(released.await(60, TimeUnit.SECONDS), "never released");
                }
                return call.callRealMethod();
            }).when(strategy).getNativeQuery(anyString());
        }

        void awaitInside() throws InterruptedException {
            assertTrue(inside.await(30, TimeUnit.SECONDS), "the match never reached its store");
            assertFalse(released.getCount() == 0, "released before it paused");
        }

        void release() {
            released.countDown();
        }
    }

    /** Scores from a table of this class's pairs; 0 for every other pair, so other classes' posts never match. */
    private static final class TableScorer implements SimilarityScorer {
        private final Map<String, Double> table = new HashMap<>();

        TableScorer set(WeblogEntry one, WeblogEntry other, double score) {
            table.put(one.getId() + "|" + other.getId(), score);
            table.put(other.getId() + "|" + one.getId(), score);
            return this;
        }

        @Override
        public String id() {
            return "table-1";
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
        public Similarities score(List<PostText> corpus) {
            Map<String, Double> scores = Map.copyOf(table);
            return (x, y) -> scores.getOrDefault(x + "|" + y, 0.0);
        }
    }
}
