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
package com.wikantik.pressroom.business.analytics;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * At most one sync in flight and one waiting, and never a request forgotten or a queue left stuck.
 * Characterisation tests: written against working code, so they passed when first run.
 */
class SyncQueueTest {

    private final SyncQueue queue = new SyncQueue();
    private final AtomicInteger runs = new AtomicInteger();

    @Test
    void oneRequestIsOneSyncAndTheNextMustBeScheduledAgain() {
        assertTrue(queue.request());
        queue.drain(runs::incrementAndGet);

        assertEquals(1, runs.get());
        assertTrue(queue.request());
    }

    @Test
    void requestsMadeDuringASyncAreAnsweredByExactlyOneMore() {
        assertTrue(queue.request());
        queue.drain(() -> {
            if (runs.incrementAndGet() == 1) {
                assertFalse(queue.request());
                assertFalse(queue.request());
                assertFalse(queue.request());
            }
        });

        assertEquals(2, runs.get());
        assertTrue(queue.request());
    }

    @Test
    void aRequestDuringTheFollowUpSyncRunsAfterIt() {
        assertTrue(queue.request());
        queue.drain(() -> {
            if (runs.incrementAndGet() <= 2) {
                assertFalse(queue.request());
            }
        });

        assertEquals(3, runs.get());
    }

    @Test
    void aRunThatCouldNotBeScheduledDoesNotBlockTheNextRequest() {
        assertTrue(queue.request());
        queue.abandon();

        assertTrue(queue.request());
    }

    @Test
    void aSyncThatDiesLeavesTheQueueOpen() {
        assertTrue(queue.request());
        assertThrows(StackOverflowError.class, () -> queue.drain(() -> {
            queue.request();
            throw new StackOverflowError("sync died");
        }));

        assertTrue(queue.request());
    }
}
