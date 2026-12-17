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
import com.wikantik.pressroom.business.jpa.JPAPersistenceStrategy;

/**
 * Keeps a match's store of picks and a deletion of posts apart. The store
 * deletes every pick row and inserts the new ones, and each insert's foreign
 * keys lock the two posts it names; a deletion locks the posts it deletes, and
 * their cascade needs the pick rows. Left to the row locks, each could hold
 * what the other waits for, and PostgreSQL then aborted one of them: when that
 * was a deletion, the owner's whole deletion rolled back
 * ({@code RelatedPicksDeletionTest}).
 *
 * <p>So both take this transaction lock first, before any row lock either
 * needs, and hold it to their commit. Deletions take it shared, so they never
 * wait for one another; the store takes it exclusive, only once it has scored
 * (a deletion never waits for scoring, only for the short store). A wait is
 * bounded: a deletion that times out fails rather than hang its request, and
 * a store that times out is a failed match, which keeps the last picks.
 */
public final class PicksLock {

    /** The advisory lock's name, after the table it guards. */
    static final String KEY = "pressroom_entry_match";

    /**
     * The longest a deletion waits. A store takes under half a second at
     * 2,000 posts (spec, "Measurements"), but PostgreSQL queues a deletion
     * behind a store that is itself waiting for an earlier deletion, which
     * lasts at most {@link #STORE_WAIT_SECONDS}.
     */
    static final int DELETION_WAIT_SECONDS = 120;

    /** The longest a store waits for the deletions under way, which hold the lock to their commit. */
    static final int STORE_WAIT_SECONDS = 60;

    private PicksLock() {
    }

    /**
     * Taken by every transaction that deletes posts, before it locks or
     * deletes any (a blog's deletion, one post's, the trash purge).
     *
     * @throws WebloggerException when a store held it past the bound; the
     *         unit of work must fail and be released
     */
    public static void beforeDeletingPosts(JPAPersistenceStrategy strategy) throws WebloggerException {
        if (!strategy.lockSharedUntilCommit(KEY, DELETION_WAIT_SECONDS)) {
            throw new WebloggerException("Gave up after " + DELETION_WAIT_SECONDS
                    + "s waiting for the related-posts match to store its picks; try again");
        }
    }

    /** Taken by the match's store, first in its transaction. */
    static void beforeStoring(JPAPersistenceStrategy strategy) throws WebloggerException {
        if (!strategy.lockUntilCommit(KEY, STORE_WAIT_SECONDS)) {
            throw new WebloggerException("Gave up after " + STORE_WAIT_SECONDS
                    + "s waiting for posts being deleted; the next match stores the picks");
        }
    }
}
