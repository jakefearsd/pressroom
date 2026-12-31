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
package com.wikantik.pressroom.ui.rendering.util.cache;

import java.util.concurrent.atomic.LongAdder;

/**
 * How often one render cache had something to serve. An entry found but
 * refused as out of date is a miss, because the page is rendered again; the
 * store underneath counts it as a hit. Counts only go up, clearing the cache
 * included, which is what a Prometheus counter needs.
 */
public final class CacheLookups {

    private final LongAdder hits = new LongAdder();
    private final LongAdder misses = new LongAdder();

    CacheLookups() {
    }

    /** Counts one lookup, which answered {@code served}: null for a miss. */
    void record(Object served) {
        (served == null ? misses : hits).increment();
    }

    public long hits() {
        return hits.sum();
    }

    public long misses() {
        return misses.sum();
    }
}
