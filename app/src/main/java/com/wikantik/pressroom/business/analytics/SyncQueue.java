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

import java.util.concurrent.atomic.AtomicReference;

/**
 * The request-to-sync queue of {@link JPAAnalyticsManagerImpl}: at most one sync in flight and at most one
 * more waiting, however many requests arrive. A request made while a sync runs cannot be answered by that
 * sync (it may already have read what the request is about), so it is remembered once and runs after it;
 * further requests while one is remembered add nothing.
 *
 * <p>It holds no lock and runs nothing itself: {@link #request()} says whether the caller must schedule a
 * {@link #drain}, and the drain runs the syncs it is given.
 */
final class SyncQueue {

    private enum RunState {
        /** No sync in flight. */
        IDLE,
        /** A sync is in flight. */
        RUNNING,
        /** A sync is in flight, and one more is to follow it. */
        QUEUED
    }

    private final AtomicReference<RunState> state = new AtomicReference<>(RunState.IDLE);

    /**
     * Records a request for a sync.
     *
     * @return true when nothing was running, so the caller must now schedule {@link #drain}; false when a
     *         sync is in flight and will pick the request up, or one is already queued behind it
     */
    boolean request() {
        while (true) {
            RunState current = state.get();
            if (current == RunState.QUEUED) {
                return false;
            }
            if (current == RunState.RUNNING) {
                if (state.compareAndSet(RunState.RUNNING, RunState.QUEUED)) {
                    return false;
                }
            } else if (state.compareAndSet(RunState.IDLE, RunState.RUNNING)) {
                return true;
            }
        }
    }

    /** Gives up a run {@link #request()} granted but that could not be scheduled, so the next request starts one. */
    void abandon() {
        state.set(RunState.IDLE);
    }

    /**
     * Runs {@code sync} until no request is queued. Only this leaves QUEUED. A sync that throws an
     * {@link Error} ends the drain with the state reset to IDLE, which drops a request queued behind it; the
     * next request or the scheduled sync picks its change up.
     */
    void drain(Runnable sync) {
        boolean drained = false;
        try {
            do {
                sync.run();
            } while (anotherRun());
            drained = true;
        } finally {
            if (!drained) {
                state.set(RunState.IDLE);
            }
        }
    }

    private boolean anotherRun() {
        if (state.compareAndSet(RunState.RUNNING, RunState.IDLE)) {
            return false;
        }
        // QUEUED: a request came in during the run; it becomes the run in flight
        state.set(RunState.RUNNING);
        return true;
    }
}
