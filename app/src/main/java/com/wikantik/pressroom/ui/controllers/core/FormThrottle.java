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
package com.wikantik.pressroom.ui.controllers.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.wikantik.pressroom.util.PressroomConstants;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.util.GenericThrottle;

/**
 * The per-client throttle an anonymous form (contact, subscribe, password
 * reset) shares, driven by the config keys {@code <prefix>.enabled},
 * {@code .threshold}, {@code .interval} (seconds) and {@code .maxentries}.
 *
 * <p>Two guarantees callers rely on. The tracking cache is sized from config
 * on first use, never at construction ({@code WebloggerConfig} is not
 * necessarily loaded when Spring instantiates controllers), and is then built
 * exactly once. The on/off switch is read on every call, and while it is off
 * both methods do nothing and the cache is never built.
 */
public final class FormThrottle {

    private static final Logger log = LoggerFactory.getLogger(FormThrottle.class);

    private final String prefix;
    private final int defaultThreshold;
    private final int defaultInterval;
    private final int defaultMaxEntries;
    private final String label;
    private final String unit;
    private volatile GenericThrottle throttle;

    private FormThrottle(String prefix, int defaultThreshold, int defaultInterval,
            int defaultMaxEntries, String label, String unit) {
        this.prefix = prefix;
        this.defaultThreshold = defaultThreshold;
        this.defaultInterval = defaultInterval;
        this.defaultMaxEntries = defaultMaxEntries;
        this.label = label;
        this.unit = unit;
    }

    /**
     * A throttle configured under {@code prefix}. Nothing is read from config
     * until the first hit or query.
     *
     * @param label the name in the sizing log line, e.g. "Contact throttle"
     * @param unit  what is counted in that line, e.g. "submissions"
     */
    public static FormThrottle fromConfig(String prefix, int defaultThreshold, int defaultInterval,
            int defaultMaxEntries, String label, String unit) {
        return new FormThrottle(prefix, defaultThreshold, defaultInterval, defaultMaxEntries, label, unit);
    }

    /** Whether {@code key} is over the threshold; always false while the throttle is disabled. */
    public boolean isAbusive(String key) {
        return enabled() && throttle().isAbusive(key);
    }

    /** Counts a hit for {@code key}; a no-op while the throttle is disabled. */
    public void processHit(String key) {
        if (enabled()) {
            throttle().processHit(key);
        }
    }

    private boolean enabled() {
        return WebloggerConfig.getBooleanProperty(prefix + ".enabled", true);
    }

    private GenericThrottle throttle() {
        GenericThrottle t = throttle;
        if (t == null) {
            synchronized (this) {
                t = throttle;
                if (t == null) {
                    t = build();
                    throttle = t;
                }
            }
        }
        return t;
    }

    private GenericThrottle build() {
        int threshold = intProperty(prefix + ".threshold", defaultThreshold);
        int interval = intProperty(prefix + ".interval", defaultInterval);
        int maxEntries = intProperty(prefix + ".maxentries", defaultMaxEntries);
        log.info("{} sized at {} {} per {}s", label, threshold, unit, interval);
        return new GenericThrottle(threshold, interval * PressroomConstants.SEC_IN_MS, maxEntries);
    }

    private static int intProperty(String name, int fallback) {
        try {
            return Integer.parseInt(WebloggerConfig.getProperty(name));
        } catch (NumberFormatException e) {
            log.warn("bad input for config property {}; using {}", name, fallback, e);
            return fallback;
        }
    }
}
