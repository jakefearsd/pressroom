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
import com.wikantik.pressroom.business.DuplicateDirectoryNameException;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static com.wikantik.pressroom.business.jpa.TagAggregateRows.connection;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A media folder's name is claimed under the weblog's folder lock, against
 * the real PostgreSQL. The API checks the weblog's folders before it creates
 * one, unlocked, and the row is inserted only at commit, so two creates of
 * one name sent at once both passed and stored two folders. Now the second
 * waits for the first's commit, sees its folder and is refused by name; the
 * unique index pmfd_weblog_name_uq (V067) is the backstop.
 */
class MediaDirectoryNameRaceTest {

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("dirrace");
        weblog = TestUtils.setupWeblog("dirraceblog", user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void aNameTheWeblogHasIsRefusedByName() throws Exception {
        media().createMediaFileDirectory(managedWeblog(), "Trips");
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);

        DuplicateDirectoryNameException refused = assertThrows(DuplicateDirectoryNameException.class,
                () -> media().createMediaFileDirectory(managedWeblog(), "/Trips"));
        TestUtils.weblogger().release();

        assertEquals("Trips", refused.getName());
        assertEquals(1, foldersNamed("Trips"));
    }

    /** The race itself: the second create starts while the first is made but not committed. */
    @Test
    @Timeout(60)
    void aCreateWhileAnotherOfTheSameNameIsUncommittedWaitsAndIsRefused() throws Exception {
        CountDownLatch firstMade = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);

        List<Throwable> failures = inParallel(2, worker -> {
            if (worker == 0) {
                media().createMediaFileDirectory(managedWeblog(), "Harbour");
                firstMade.countDown();
                secondStarted.await(30, TimeUnit.SECONDS);
                awaitASessionWaitingOnALock(Duration.ofSeconds(3));
            } else {
                firstMade.await(30, TimeUnit.SECONDS);
                // the API's own check runs here, before the lock, and still finds the name free
                Weblog mine = managedWeblog();
                if (mine.hasMediaFileDirectory("Harbour")) {
                    throw new AssertionError("the first folder is not committed yet");
                }
                secondStarted.countDown();
                media().createMediaFileDirectory(mine, "Harbour");
            }
        });

        assertEquals(1, failures.size(), "exactly one of the pair is refused: " + failures);
        assertInstanceOf(DuplicateDirectoryNameException.class, failures.get(0));
        assertEquals(1, foldersNamed("Harbour"));
    }

    @Test
    void anotherCaseIsAnotherName() throws Exception {
        media().createMediaFileDirectory(managedWeblog(), "Trips");
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);

        media().createMediaFileDirectory(managedWeblog(), "trips");
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);

        assertEquals(1, foldersNamed("trips"));
    }

    // ------------------------------------------------------------- helpers

    private static MediaFileManager media() {
        return TestUtils.weblogger().getMediaFileManager();
    }

    private Weblog managedWeblog() throws Exception {
        return TestUtils.weblogger().getWeblogManager().getWeblog(weblog.getId());
    }

    private int foldersNamed(String name) throws Exception {
        try (Connection con = connection(); PreparedStatement ps = con.prepareStatement(
                "SELECT count(*) FROM pressroom_mediafiledir WHERE websiteid = ? AND name = ?")) {
            ps.setString(1, weblog.getId());
            ps.setString(2, name);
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
