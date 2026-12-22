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

package com.wikantik.pressroom.business.jpa;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.pojos.Weblog;

/**
 * The things in a weblog that only one transaction at a time may change, each
 * guarded by an advisory lock held until that transaction ends.
 *
 * <p>All of them close the same gap. An INSERT happens only at commit, so two
 * overlapping transactions can both ask "is this name free?", both hear yes,
 * and both store it. Taking the lock before asking makes the second one
 * wait for the first's commit, and its question, a fresh READ COMMITTED
 * snapshot, then sees what the first stored. The locks are per weblog and per
 * kind, so saves in different weblogs, or of different things, never wait for
 * one another.
 *
 * <p>The wait is bounded. A caller refused the lock must let its unit of work
 * fail: the timeout has already aborted the database transaction
 * ({@link JPAPersistenceStrategy#lockUntilCommit}).
 */
enum WeblogLock {

    /** The anchors (URL names) of the weblog's entries; see {@link EntryAnchors}. */
    ENTRY_ANCHORS("weblogentry.anchor:", "anchor lock", Wait.CONFIGURED),

    /** The count of pinned entries, which has a maximum. */
    PINNED_ENTRIES("weblogentry.pins:", "pin lock", Wait.CONFIGURED),

    /** A category created with a name its weblog already has would break every lookup by name. */
    CATEGORY_NAMES("weblogcategory.name:", "category lock", Wait.CONFIGURED),

    /** The names of the weblog's media folders. */
    MEDIA_FOLDER_NAMES("mediafiledir.name:", "folder lock", Wait.FIXED),

    /** The menu's rows, which a save deletes and rewrites as a whole. */
    MENU("weblog_menu_item:", "menu lock", Wait.FIXED);

    /** Where a lock's longest wait comes from: the startup property, or the constant. */
    private enum Wait { CONFIGURED, FIXED }

    /** Startup property, named for the first lock that used it; it bounds every CONFIGURED wait. */
    private static final String WAIT_PROPERTY = "weblogentry.anchor.lockTimeoutSeconds";

    private static final int DEFAULT_WAIT_SECONDS = 10;

    /** Part of the lock's identity in PostgreSQL: two releases running side by side must agree on it. */
    private final String keyPrefix;
    private final String description;
    private final Wait wait;

    WeblogLock(String keyPrefix, String description, Wait wait) {
        this.keyPrefix = keyPrefix;
        this.description = description;
        this.wait = wait;
    }

    /** The advisory-lock key for this lock on {@code weblog}. */
    String keyFor(Weblog weblog) {
        return keyPrefix + weblog.getId();
    }

    /** The longest a transaction waits for this lock, in seconds; 0 waits forever. */
    int waitSeconds() {
        return wait == Wait.CONFIGURED
                ? WebloggerConfig.getIntProperty(WAIT_PROPERTY, DEFAULT_WAIT_SECONDS)
                : DEFAULT_WAIT_SECONDS;
    }

    /**
     * Takes the lock until the transaction ends. Re-entrant: taking it again
     * in the same transaction returns at once.
     *
     * @return false when another transaction held it for longer than {@link #waitSeconds()}
     */
    boolean tryTake(JPAPersistenceStrategy strategy, Weblog weblog) throws WebloggerException {
        return strategy.lockUntilCommit(keyFor(weblog), waitSeconds());
    }

    /** {@link #tryTake}, for callers with nothing better to do about a refusal than fail the save. */
    void take(JPAPersistenceStrategy strategy, Weblog weblog) throws WebloggerException {
        if (!tryTake(strategy, weblog)) {
            throw new WebloggerException("Gave up after " + waitSeconds() + "s waiting for the "
                    + description + " of weblog " + weblog.getHandle());
        }
    }
}
