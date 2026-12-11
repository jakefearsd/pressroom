/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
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
package com.wikantik.pressroom.ui.core.security;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

import com.wikantik.pressroom.config.WebloggerConfig;

/**
 * The brute-force defence on the password sign-in form: after
 * {@code login.throttle.threshold} (3) failed attempts from one client
 * address, that address is refused for {@code login.throttle.interval}
 * seconds (300), the right password included.
 *
 * <p>Keyed on the address, never the account: a per-username block would let
 * anyone lock the owner out by typing their name three times. The block runs
 * from the failure that reached the threshold, not from the first one. Blocked
 * attempts are refused before the password is checked and are not counted, so
 * hammering a blocked address does not extend its block. A success clears the
 * address. The table is a bounded LRU ({@code login.throttle.maxentries}), so
 * the oldest addresses are forgotten rather than the heap growing.
 *
 * <p>Sizing is read from config on first use ({@code WebloggerConfig} may not
 * be loaded when Spring builds the bean); the on/off switch,
 * {@code login.throttle.enabled}, is read on every call.
 */
public final class LoginThrottle {

    private static final String PREFIX = "login.throttle";
    private static final int DEFAULT_THRESHOLD = 3;
    private static final int DEFAULT_INTERVAL_SECONDS = 300;
    private static final int DEFAULT_MAX_ENTRIES = 1000;

    private final LongSupplier clock;
    private final boolean fromConfig;
    private Map<String, Failures> entries;
    private int threshold;
    private long intervalMillis;

    /** Failures counted so far, and when this record lapses. */
    private static final class Failures {
        private int failures;
        private long expiresAt;
    }

    /** Access-ordered map that drops its least recently used address past {@code max}. */
    private static final class BoundedLru extends LinkedHashMap<String, Failures> {
        private static final long serialVersionUID = 1L;
        private final int max;

        BoundedLru(int max) {
            super(16, 0.75f, true);
            this.max = max;
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Failures> eldest) {
            return size() > max;
        }
    }

    /** The production throttle, sized from {@code login.throttle.*}. */
    public LoginThrottle() {
        this.clock = System::currentTimeMillis;
        this.fromConfig = true;
    }

    /** A throttle with explicit sizing, always on; for tests. */
    LoginThrottle(LongSupplier clock, int threshold, int intervalSeconds, int maxEntries) {
        this.clock = clock;
        this.fromConfig = false;
        size(threshold, intervalSeconds, maxEntries);
    }

    private boolean enabled() {
        return !fromConfig || WebloggerConfig.getBooleanProperty(PREFIX + ".enabled", true);
    }

    private void size(int thresholdValue, int intervalSeconds, int maxEntries) {
        this.threshold = thresholdValue > 0 ? thresholdValue : DEFAULT_THRESHOLD;
        this.intervalMillis = 1000L * (intervalSeconds > 0 ? intervalSeconds : DEFAULT_INTERVAL_SECONDS);
        int max = maxEntries > 0 ? maxEntries : DEFAULT_MAX_ENTRIES;
        this.entries = new BoundedLru(max);
    }

    private void ensureSized() {
        if (entries == null) {
            size(WebloggerConfig.getIntProperty(PREFIX + ".threshold", DEFAULT_THRESHOLD),
                    WebloggerConfig.getIntProperty(PREFIX + ".interval", DEFAULT_INTERVAL_SECONDS),
                    WebloggerConfig.getIntProperty(PREFIX + ".maxentries", DEFAULT_MAX_ENTRIES));
        }
    }

    /** Whether {@code address} is blocked now; always false while the throttle is off. */
    public synchronized boolean isBlocked(String address) {
        if (address == null || !enabled()) {
            return false;
        }
        ensureSized();
        Failures entry = entries.get(address);
        if (entry == null) {
            return false;
        }
        if (entry.expiresAt <= clock.getAsLong()) {
            entries.remove(address);
            return false;
        }
        return entry.failures >= threshold;
    }

    /** Counts one failed sign-in from {@code address}; the threshold-th starts the block. */
    public synchronized void recordFailure(String address) {
        if (address == null || !enabled()) {
            return;
        }
        ensureSized();
        long now = clock.getAsLong();
        Failures entry = entries.get(address);
        if (entry == null || entry.expiresAt <= now) {
            entry = new Failures();
            entries.put(address, entry);
            entry.expiresAt = now + intervalMillis;
        }
        entry.failures++;
        if (entry.failures == threshold) {
            // The block runs a full interval from the failure that earned it.
            entry.expiresAt = now + intervalMillis;
        }
    }

    /** Forgets {@code address}: it signed in. */
    public synchronized void clear(String address) {
        if (address != null && entries != null) {
            entries.remove(address);
        }
    }
}
