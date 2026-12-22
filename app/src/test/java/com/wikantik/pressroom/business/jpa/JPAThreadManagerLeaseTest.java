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

import java.util.Date;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.TestTask;
import com.wikantik.pressroom.business.runnable.ThreadManager;
import com.wikantik.pressroom.pojos.TaskLock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The refusal paths of the database lease: a lease can only be taken or
 * released against an existing lock row, and only the client that holds it
 * can release it. {@code TaskLockTest} covers the happy cycle; these are the
 * cases that decide whether two nodes can run the same task.
 *
 * <p>The {@code TestTask} lock row is created at start-up (it is listed in
 * {@code tasks.enabled} for tests); every test ends with the lease released.
 */
class JPAThreadManagerLeaseTest {

    private ThreadManager manager;
    private TestTask holder;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        manager = TestUtils.weblogger().getThreadManager();
        holder = new TestTask();
        holder.init(TestUtils.weblogger());
    }

    @AfterEach
    void releaseLease() throws Exception {
        manager.unregisterLease(holder);
        TestUtils.endSession(false);
    }

    private TestTask taskNamed(String name, String clientId) throws Exception {
        TestTask task = new TestTask(clientId, "immediate");
        task.init(TestUtils.weblogger(), name);
        return task;
    }

    @Test
    void aLeaseCannotBeTakenOrReleasedForATaskWithNoLockRow() throws Exception {
        TestTask stranger = taskNamed("NoSuchLockRow", "x");

        assertNull(manager.getTaskLockByName("NoSuchLockRow"));
        assertFalse(manager.registerLease(stranger), "no row, no lease");
        assertFalse(manager.unregisterLease(stranger), "nothing to release");
    }

    @Test
    void onlyTheClientHoldingTheLeaseCanReleaseIt() throws Exception {
        assertTrue(manager.registerLease(holder));
        TestUtils.endSession(false);

        TestTask other = taskNamed(TestTask.NAME, "another-node");
        assertFalse(manager.unregisterLease(other), "another node must not release our lease");
        TestUtils.endSession(false);
        assertFalse(manager.registerLease(holder), "the lease is still held");
        TestUtils.endSession(false);

        TaskLock lock = manager.getTaskLockByName(TestTask.NAME);
        assertNotNull(lock);
        assertEquals("TestTaskClientId", lock.getClientId(), "the holder is unchanged");
        assertTrue(manager.unregisterLease(holder), "the holder can release it");
    }

    @Test
    void aSavedTaskLockComesBackWithTheChange() throws Exception {
        TaskLock lock = manager.getTaskLockByName(TestTask.NAME);
        Date original = lock.getLastRun();
        try {
            lock.setLastRun(new Date(1_000_000L));
            manager.saveTaskLock(lock);
            TestUtils.endSession(true);

            assertEquals(new Date(1_000_000L).getTime(),
                    manager.getTaskLockByName(TestTask.NAME).getLastRun().getTime());
        } finally {
            TaskLock again = manager.getTaskLockByName(TestTask.NAME);
            again.setLastRun(original);
            manager.saveTaskLock(again);
            TestUtils.endSession(true);
        }
    }

    /**
     * A task that fails part way through must not have what it had changed
     * but not saved committed by the lease release, which flushes the same
     * transaction. The task here edits the lock row it can see and throws.
     */
    @Test
    void aFailedTasksUnsavedChangesAreNotCommittedByTheLeaseRelease() throws Exception {
        Date original = manager.getTaskLockByName(TestTask.NAME).getLastRun();
        TestUtils.endSession(false);
        Date scribbled = new Date(1_234_567_000L);
        TestTask failing = new TestTask() {
            @Override
            public void runTask() {
                try {
                    weblogger().getThreadManager().getTaskLockByName(TestTask.NAME).setLastRun(scribbled);
                } catch (com.wikantik.pressroom.WebloggerException e) {
                    throw new IllegalStateException(e);
                }
                throw new IllegalStateException("fails after changing something");
            }
        };
        failing.init(TestUtils.weblogger());

        failing.run();
        TestUtils.endSession(false);

        Date after = manager.getTaskLockByName(TestTask.NAME).getLastRun();
        assertEquals(original == null ? null : original.getTime(), after == null ? null : after.getTime(),
                "the failed task's unsaved edit was committed along with the lease release");
        assertTrue(manager.registerLease(holder), "the lease was released");
    }
}
