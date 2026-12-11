/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.wikantik.pressroom.ui.core.security;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The per-address failed-sign-in block: 3 failures, then 5 minutes. */
class LoginThrottleTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);

    private LoginThrottle throttle(int threshold, int intervalSeconds, int maxEntries) {
        return new LoginThrottle(now::get, threshold, intervalSeconds, maxEntries);
    }

    @Test
    void theThirdFailureBlocksAndTwoDoNot() {
        LoginThrottle t = throttle(3, 300, 10);
        t.recordFailure("a");
        t.recordFailure("a");
        assertFalse(t.isBlocked("a"));
        t.recordFailure("a");
        assertTrue(t.isBlocked("a"));
        assertFalse(t.isBlocked("b"), "another address is not blocked");
    }

    @Test
    void theBlockLastsFiveMinutesFromTheThirdFailureNotTheFirst() {
        LoginThrottle t = throttle(3, 300, 10);
        t.recordFailure("a");
        now.addAndGet(200_000);
        t.recordFailure("a");
        t.recordFailure("a");
        now.addAndGet(299_000);
        assertTrue(t.isBlocked("a"), "299 s after the third failure");
        now.addAndGet(2_000);
        assertFalse(t.isBlocked("a"), "past 300 s");
    }

    @Test
    void failuresOutsideTheWindowDoNotAccumulate() {
        LoginThrottle t = throttle(3, 300, 10);
        t.recordFailure("a");
        t.recordFailure("a");
        now.addAndGet(301_000);
        t.recordFailure("a");
        assertFalse(t.isBlocked("a"));
    }

    @Test
    void aSuccessClearsTheCount() {
        LoginThrottle t = throttle(3, 300, 10);
        t.recordFailure("a");
        t.recordFailure("a");
        t.clear("a");
        t.recordFailure("a");
        assertFalse(t.isBlocked("a"));
    }

    @Test
    void theTableIsBounded() {
        LoginThrottle t = throttle(1, 300, 2);
        t.recordFailure("a");
        t.recordFailure("b");
        t.recordFailure("c");
        assertFalse(t.isBlocked("a"), "the oldest is forgotten");
        assertTrue(t.isBlocked("c"));
    }

    @Test
    void aNullAddressIsNeverBlockedAndNeverCounted() {
        LoginThrottle t = throttle(1, 300, 2);
        t.recordFailure(null);
        assertFalse(t.isBlocked(null));
    }

    @Test
    void nonsenseSizesFallBackToTheDefaults() {
        LoginThrottle t = throttle(0, 0, 0);
        t.recordFailure("a");
        t.recordFailure("a");
        assertFalse(t.isBlocked("a"));
        t.recordFailure("a");
        assertTrue(t.isBlocked("a"));
    }
}
