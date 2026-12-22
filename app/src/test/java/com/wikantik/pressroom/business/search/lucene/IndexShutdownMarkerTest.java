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
package com.wikantik.pressroom.business.search.lucene;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.runnable.ThreadManager;
import com.wikantik.pressroom.pojos.WeblogEntry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The in-use marker survives a shutdown that leaves scheduled index writes
 * unfinished, so the next start rebuilds an index that may miss them. The
 * thread manager is a mock that queues what it is given and runs it only
 * when the test says so.
 */
class IndexShutdownMarkerTest {

    @TempDir
    Path indexDir;

    private final List<Runnable> queued = new ArrayList<>();
    private ThreadManager threads;
    private LuceneIndexManager manager;
    private File marker;

    @BeforeEach
    void setUp() throws Exception {
        Weblogger pressroom = mock(Weblogger.class);
        PassthroughRenderer.install(pressroom);
        threads = mock(ThreadManager.class);
        doAnswer(inv -> {
            queued.add(inv.getArgument(0));
            return null;
        }).when(threads).executeInBackground(any(Runnable.class));
        when(pressroom.getThreadManager()).thenReturn(threads);

        manager = new LuceneIndexManager(pressroom, indexDir.toString());
        marker = new File(indexDir.toFile(), ".index-inconsistent");
        manager.initialize();
        // the rebuild a new index schedules at start is not what these tests are about
        queued.forEach(Runnable::run);
        queued.clear();
    }

    private static WeblogEntry entry() {
        WeblogEntry entry = new WeblogEntry();
        entry.setId("some-entry");
        return entry;
    }

    @Test
    void aShutdownWithAWriteStillQueuedKeepsTheMarker() throws Exception {
        manager.addEntryReIndexOperation(entry());

        manager.shutdown();

        assertTrue(marker.exists(), "a queued write is lost; the next start must rebuild");
    }

    @Test
    void aShutdownAfterTheWriteEndedDeletesTheMarker() throws Exception {
        manager.addEntryReIndexOperation(entry());
        queued.forEach(Runnable::run);

        manager.shutdown();

        assertFalse(marker.exists());
    }

    @Test
    void aShutdownWithNothingScheduledDeletesTheMarker() {
        manager.shutdown();

        assertFalse(marker.exists());
    }

    @Test
    void aScheduleTheThreadManagerRefusedIsNotCounted() throws Exception {
        doThrow(new InterruptedException("stop")).when(threads).executeInBackground(any(Runnable.class));
        manager.addEntryReIndexOperation(entry());
        Thread.interrupted();

        manager.shutdown();

        assertFalse(marker.exists(), "a write that was never accepted is not outstanding");
    }

    @Test
    void aRuntimeRefusalIsNotCountedEither() throws Exception {
        doThrow(new java.util.concurrent.RejectedExecutionException("full"))
                .when(threads).executeInBackground(any(Runnable.class));
        try {
            manager.addEntryReIndexOperation(entry());
        } catch (RuntimeException expected) {
            // the refusal still reaches the caller, as before
        }

        manager.shutdown();

        assertFalse(marker.exists());
    }
}
