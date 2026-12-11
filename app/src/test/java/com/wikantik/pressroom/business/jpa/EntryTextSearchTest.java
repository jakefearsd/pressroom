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
 * The entry list's text filter matches what the author typed: a title is
 * stored HTML-escaped, so "café" must find "Caf&eacute;", and a "%" or "_"
 * the author typed is a character to find, not a wildcard.
 */
class EntryTextSearchTest {

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        String suffix = Long.toString(System.nanoTime(), 36);
        user = TestUtils.setupUser("txtuser" + suffix);
        weblog = TestUtils.setupWeblog("txtblog" + suffix, user);
        TestUtils.endSession(true);
        entry("accent", "Caf&eacute; Wien", "plain body");
        entry("amp", "Tom &amp; Jerry", "plain body");
        entry("percent", "Sale", "everything is 50% off");
        entry("other", "Other", "nothing to see");
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private void entry(String anchor, String storedTitle, String text) throws Exception {
        WeblogEntry created = TestUtils.setupWeblogEntry(anchor, TestUtils.getManagedWebsite(weblog),
                TestUtils.getManagedUser(user));
        WeblogEntryManager mgr = TestUtils.weblogger().getWeblogEntryManager();
        WeblogEntry managed = mgr.getWeblogEntry(created.getId());
        managed.setTitle(storedTitle);
        managed.setText(text);
        mgr.saveWeblogEntry(managed);
        TestUtils.endSession(true);
    }

    private List<String> anchorsContaining(String typed) throws Exception {
        WeblogEntrySearchCriteria wesc = new WeblogEntrySearchCriteria();
        wesc.setWeblog(TestUtils.getManagedWebsite(weblog));
        wesc.containing(typed);
        List<String> anchors = TestUtils.weblogger().getWeblogEntryManager().getWeblogEntries(wesc)
                .stream().map(WeblogEntry::getAnchor).sorted().toList();
        TestUtils.endSession(true);
        return anchors;
    }

    @Test
    void anAccentedWordTypedByTheAuthorFindsTheEscapedTitle() throws Exception {
        assertEquals(List.of("accent"), anchorsContaining("café".replace('c', 'C')));
    }

    @Test
    void anAmpersandTypedByTheAuthorFindsTheEscapedTitle() throws Exception {
        assertEquals(List.of("amp"), anchorsContaining("Tom & Jerry"));
    }

    @Test
    void aPercentSignIsACharacterNotAWildcard() throws Exception {
        assertEquals(List.of("percent"), anchorsContaining("%"));
    }

    @Test
    void anUnderscoreIsACharacterNotAWildcard() throws Exception {
        assertEquals(List.of(), anchorsContaining("_"));
    }
}
