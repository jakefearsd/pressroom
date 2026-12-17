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

import java.time.Instant;

/**
 * How the last match that did work went, for whoever inspects the picks. A
 * match that finds nothing changed since the last stored one stops before it
 * scores and writes no run row, so {@code finished} is the last match that
 * stored picks or failed, not the last that looked.
 *
 * @param state    what the last match achieved
 * @param finished when the last match that did work ended; null before the first
 * @param scorer   the scorer it ran with; null before the first
 * @param posts    the posts it compared (on a failure, those it had gathered when it failed)
 * @param links    the picks stored when it ended; a failure leaves the last ones standing
 * @param error    why it failed; null unless {@code state} is FAILED
 */
public record RelatedRun(State state, Instant finished, String scorer, int posts, int links, String error) {

    /** No match has run yet. */
    public static final RelatedRun NEVER_RUN = new RelatedRun(State.NEVER, null, null, 0, 0, null);

    /** What the last match achieved. */
    public enum State {
        /** No match has run yet. */
        NEVER,
        /** The last match stored its picks. */
        OK,
        /** The last match failed; the picks before it stand. */
        FAILED
    }
}
