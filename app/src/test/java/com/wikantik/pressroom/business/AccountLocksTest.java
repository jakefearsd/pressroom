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
package com.wikantik.pressroom.business;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * One lock per account, always the same one, and none shared between services.
 * Characterisation tests: written against working code, so they passed when first run.
 */
class AccountLocksTest {

    @Test
    void anAccountAlwaysGetsTheSameLock() {
        AccountLocks locks = new AccountLocks();
        String id = "5f2c-account";

        // an equal id read from another request is another String object
        assertSame(locks.lockFor(id), locks.lockFor(new StringBuilder(id).toString()));
    }

    @Test
    void accountsWithDifferentHashesDoNotWaitForEachOther() {
        AccountLocks locks = new AccountLocks();

        assertNotSame(locks.lockFor("a"), locks.lockFor("b"));
    }

    @Test
    void anIdWithANegativeHashHasALock() {
        String id = "polygenelubricants";
        assertEquals(Integer.MIN_VALUE, id.hashCode());

        assertNotNull(new AccountLocks().lockFor(id));
    }

    @Test
    void twoServicesNeverShareALock() {
        assertNotSame(new AccountLocks().lockFor("a"), new AccountLocks().lockFor("a"));
    }
}
