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
package com.wikantik.pressroom.business.jpa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntrySearchCriteria;

/**
 * Entries that share a publication time (an import, a batch) are still in one
 * total order: (pubTime, id). Paging through a list neither repeats nor skips
 * one, and previous/next walk every entry instead of jumping over its
 * time-mates.
 */
class EntryOrderTieTest {

    private static final int ENTRIES = 7;

    private User user;
    private Weblog weblog;
    private final List<String> ids = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        String suffix = Long.toString(System.nanoTime(), 36);
        user = TestUtils.setupUser("tieuser" + suffix);
        weblog = TestUtils.setupWeblog("tieblog" + suffix, user);
        TestUtils.endSession(true);
        Timestamp shared = new Timestamp(System.currentTimeMillis() - 86_400_000L);
        for (int i = 0; i < ENTRIES; i++) {
            WeblogEntry entry = TestUtils.setupWeblogEntry("tie-" + i, TestUtils.getManagedWebsite(weblog),
                    TestUtils.getManagedUser(user));
            WeblogEntryManager mgr = TestUtils.weblogger().getWeblogEntryManager();
            WeblogEntry managed = mgr.getWeblogEntry(entry.getId());
            managed.setPubTime(shared);
            mgr.saveWeblogEntry(managed);
            TestUtils.endSession(true);
            ids.add(entry.getId());
        }
        ids.sort(Comparator.naturalOrder());
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private List<String> pagedIds(WeblogEntrySearchCriteria.SortOrder order) throws Exception {
        List<String> seen = new ArrayList<>();
        for (int offset = 0; offset < ENTRIES; offset += 2) {
            WeblogEntrySearchCriteria wesc = new WeblogEntrySearchCriteria();
            wesc.setWeblog(TestUtils.getManagedWebsite(weblog));
            wesc.setSortOrder(order);
            wesc.setOffset(offset);
            wesc.setMaxResults(2);
            for (WeblogEntry entry : TestUtils.weblogger().getWeblogEntryManager().getWeblogEntries(wesc)) {
                seen.add(entry.getId());
            }
            TestUtils.endSession(true);
        }
        return seen;
    }

    @Test
    void pagingNewestFirstVisitsEveryTiedEntryOnceInAStableOrder() throws Exception {
        List<String> expected = new ArrayList<>(ids);
        java.util.Collections.reverse(expected);
        assertEquals(expected, pagedIds(WeblogEntrySearchCriteria.SortOrder.DESCENDING));
    }

    @Test
    void pagingOldestFirstVisitsEveryTiedEntryOnceInAStableOrder() throws Exception {
        assertEquals(ids, pagedIds(WeblogEntrySearchCriteria.SortOrder.ASCENDING));
    }

    @Test
    void nextAndPreviousStepThroughEntriesThatShareATime() throws Exception {
        WeblogEntryManager mgr = TestUtils.weblogger().getWeblogEntryManager();
        for (int i = 0; i < ENTRIES; i++) {
            WeblogEntry current = mgr.getWeblogEntry(ids.get(i));
            WeblogEntry next = mgr.getNextEntry(current, null, null);
            WeblogEntry previous = mgr.getPreviousEntry(current, null, null);
            if (i == ENTRIES - 1) {
                assertNull(next, "nothing after the last of the tied entries");
            } else {
                assertEquals(ids.get(i + 1), next.getId(), "next of #" + i);
            }
            if (i == 0) {
                assertNull(previous, "nothing before the first of the tied entries");
            } else {
                assertEquals(ids.get(i - 1), previous.getId(), "previous of #" + i);
            }
        }
        TestUtils.endSession(true);
    }
}
