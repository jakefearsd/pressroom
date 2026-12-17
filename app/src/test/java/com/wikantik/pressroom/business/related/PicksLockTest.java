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
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link PicksLock}'s modes and bounds. That a deletion and a store really keep
 * apart is {@code RelatedPicksDeletionTest}'s, against PostgreSQL.
 */
class PicksLockTest {

    private final JPAPersistenceStrategy strategy = mock(JPAPersistenceStrategy.class);

    @Test
    void aDeletionTakesItSharedAndAStoreExclusive() throws Exception {
        when(strategy.lockSharedUntilCommit(PicksLock.KEY, PicksLock.DELETION_WAIT_SECONDS)).thenReturn(true);
        when(strategy.lockUntilCommit(PicksLock.KEY, PicksLock.STORE_WAIT_SECONDS)).thenReturn(true);

        assertDoesNotThrow(() -> PicksLock.beforeDeletingPosts(strategy));
        assertDoesNotThrow(() -> PicksLock.beforeStoring(strategy));

        verify(strategy).lockSharedUntilCommit(PicksLock.KEY, PicksLock.DELETION_WAIT_SECONDS);
        verify(strategy).lockUntilCommit(PicksLock.KEY, PicksLock.STORE_WAIT_SECONDS);
    }

    /** A wait that timed out has aborted the transaction: the caller must fail, never carry on. */
    @Test
    void aWaitThatTimesOutFailsTheUnitOfWork() throws Exception {
        WebloggerException deletion = assertThrows(WebloggerException.class,
                () -> PicksLock.beforeDeletingPosts(strategy));
        assertTrue(deletion.getMessage().contains("try again"), deletion.getMessage());
        WebloggerException store = assertThrows(WebloggerException.class, () -> PicksLock.beforeStoring(strategy));
        assertTrue(store.getMessage().contains("the next match stores the picks"), store.getMessage());
    }

    /**
     * A deletion may queue behind a store that is waiting for an earlier
     * deletion, so it must be willing to wait longer than a store does.
     */
    @Test
    void aDeletionOutwaitsAStore() {
        assertTrue(PicksLock.DELETION_WAIT_SECONDS > PicksLock.STORE_WAIT_SECONDS);
    }
}
