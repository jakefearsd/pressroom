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
package com.wikantik.pressroom.business.jpa;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.EntryPins;
import com.wikantik.pressroom.business.PinLimitException;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static com.wikantik.pressroom.business.jpa.TagAggregateRows.connection;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The pin limit held by the save itself, against the real PostgreSQL. The
 * editor and the API count a blog's pins before they save, with no lock, so
 * two pins sent at once both found room and the blog ended with four. The
 * save now counts again under the blog's pin lock, held until commit, and
 * refuses the one that would exceed {@link EntryPins#MAX_PER_WEBLOG}.
 */
class EntryPinLimitTest {

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("pinrace");
        weblog = TestUtils.setupWeblog("pinraceblog", user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    /** What a caller that skipped (or lost the race past) the unlocked check reaches. */
    @Test
    void aSaveThatWouldMakeOneTooManyPinsIsRefused() throws Exception {
        for (int i = 1; i <= EntryPins.MAX_PER_WEBLOG; i++) {
            commit(newPinnedEntry("Pinned " + i));
        }

        assertThrows(PinLimitException.class, () -> entries().saveWeblogEntry(newPinnedEntry("One too many")));
        TestUtils.weblogger().release();

        assertEquals(EntryPins.MAX_PER_WEBLOG, pinnedCount());
    }

    @Test
    void pinningAnEntryAlreadySavedIsRefusedTooOnceTheBlogIsFull() throws Exception {
        WeblogEntry plain = newPinnedEntry("Plain for now");
        plain.setPinned(Boolean.FALSE);
        commit(plain);
        for (int i = 1; i <= EntryPins.MAX_PER_WEBLOG; i++) {
            commit(newPinnedEntry("Pinned " + i));
        }

        WeblogEntry managed = entries().getWeblogEntry(plain.getId());
        managed.setPinned(Boolean.TRUE);
        assertThrows(PinLimitException.class, () -> entries().saveWeblogEntry(managed));
        TestUtils.weblogger().release();

        assertEquals(EntryPins.MAX_PER_WEBLOG, pinnedCount());
    }

    /** Only a new pin is counted: a full blog can still save its pinned posts. */
    @Test
    void reSavingAPinnedEntryOfAFullBlogPasses() throws Exception {
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= EntryPins.MAX_PER_WEBLOG; i++) {
            WeblogEntry pinned = newPinnedEntry("Pinned " + i);
            commit(pinned);
            ids.add(pinned.getId());
        }

        WeblogEntry managed = entries().getWeblogEntry(ids.get(0));
        managed.setText("edited");
        assertDoesNotThrow(() -> entries().saveWeblogEntry(managed));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);

        assertEquals("edited", entries().getWeblogEntry(ids.get(0)).getText());
    }

    /**
     * The race itself: with one place left, the second pin starts while the
     * first is saved but not committed. It must wait for that commit, then
     * count it and be refused, not see the place free.
     */
    @Test
    @Timeout(60)
    void aPinSavedWhileAnotherIsUncommittedWaitsAndIsRefused() throws Exception {
        for (int i = 1; i < EntryPins.MAX_PER_WEBLOG; i++) {
            commit(newPinnedEntry("Pinned " + i));
        }
        CountDownLatch firstSaved = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);

        List<Throwable> failures = inParallel(2, worker -> {
            if (worker == 0) {
                entries().saveWeblogEntry(newPinnedEntry("First of the pair"));
                firstSaved.countDown();
                secondStarted.await(30, TimeUnit.SECONDS);
                awaitASessionWaitingOnALock(Duration.ofSeconds(3));
            } else {
                firstSaved.await(30, TimeUnit.SECONDS);
                secondStarted.countDown();
                entries().saveWeblogEntry(newPinnedEntry("Second of the pair"));
            }
        });

        assertEquals(1, failures.size(), "exactly one of the pair is refused: " + failures);
        assertInstanceOf(PinLimitException.class, failures.get(0));
        assertEquals(EntryPins.MAX_PER_WEBLOG, pinnedCount());
    }

    // ------------------------------------------------------------- helpers

    private static WeblogEntryManager entries() {
        return TestUtils.weblogger().getWeblogEntryManager();
    }

    private static void commit(WeblogEntry entry) throws Exception {
        entries().saveWeblogEntry(entry);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    /** A published, pinned entry of the weblog, not yet saved. */
    private WeblogEntry newPinnedEntry(String title) throws Exception {
        Weblog w = TestUtils.weblogger().getWeblogManager().getWeblog(weblog.getId());
        WeblogEntry entry = new WeblogEntry();
        entry.setWebsite(w);
        entry.setTitle(title);
        entry.setText("text");
        entry.setCreatorUserName(user.getUserName());
        Timestamp now = new Timestamp(System.currentTimeMillis());
        entry.setPubTime(now);
        entry.setUpdateTime(now);
        entry.setStatus(PubStatus.PUBLISHED);
        entry.setPinned(Boolean.TRUE);
        return entry;
    }

    private int pinnedCount() throws Exception {
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(
                "SELECT count(*) FROM weblogentry WHERE websiteid = ? AND pinned")) {
            ps.setString(1, weblog.getId());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    @FunctionalInterface
    private interface Worker {
        void run(int worker) throws Exception;
    }

    /** Runs the workers on their own threads, each its own transaction; returns what they threw. */
    private static List<Throwable> inParallel(int count, Worker worker) throws Exception {
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(count);
        try {
            List<Future<?>> done = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int n = i;
                done.add(pool.submit(() -> {
                    Weblogger tier = TestUtils.weblogger();
                    try {
                        worker.run(n);
                        tier.flush();
                    } catch (Exception | AssertionError e) {
                        failures.add(e);
                    } finally {
                        tier.release();
                    }
                }));
            }
            for (Future<?> f : done) {
                f.get(50, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        return failures;
    }

    private static void awaitASessionWaitingOnALock(Duration atMost) throws Exception {
        long deadline = System.nanoTime() + atMost.toNanos();
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(
                "SELECT count(*) FROM pg_stat_activity "
                        + "WHERE datname = current_database() AND wait_event_type = 'Lock'")) {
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
    }
}
