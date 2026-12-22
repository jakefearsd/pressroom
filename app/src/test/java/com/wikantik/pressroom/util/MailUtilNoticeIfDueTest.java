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
package com.wikantik.pressroom.util;

import java.util.List;

import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.startup.MockMailProvider;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * {@link MailUtil#sendPendingEntryNoticeIfDue}: the one condition every save
 * path (editor, bulk action, API) shares. A notice goes out when the entry is
 * pending and mail is configured, and in no other case; in particular a site
 * with no mail configured must save a pending entry without error.
 */
class MailUtilNoticeIfDueTest {

    @AfterEach
    void uninstall() {
        MockMailProvider.uninstall();
    }

    private static User user(String name, String email) {
        User u = new User();
        u.setUserName(name);
        u.setEmailAddress(email);
        return u;
    }

    private static WeblogEntry entry(Weblogger[] weblogger, PubStatus status) throws Exception {
        MockWeblogger tier = MockWeblogger.create();
        Weblog weblog = new Weblog();
        weblog.setHandle("dueblog");
        weblog.setName("Due Blog");
        weblog.setLocale("en_US");
        User reviewer = user("reviewer", "reviewer@example.invalid");
        when(tier.weblogManager().getWeblogUsers(weblog, true)).thenReturn(List.of(reviewer));
        when(tier.userManager().getUserByUserName("author")).thenReturn(user("author", "author@example.invalid"));
        when(tier.userManager().checkPermission(any(), eq(reviewer))).thenReturn(true);
        when(tier.urlStrategy().getEntryEditURL("dueblog", "e-1", true)).thenReturn("https://x.invalid/edit");
        WeblogEntry entry = new WeblogEntry();
        entry.setId("e-1");
        entry.setWebsite(weblog);
        entry.setCreatorUserName("author");
        entry.setStatus(status);
        weblogger[0] = tier.weblogger();
        when(weblogger[0].getUrlStrategy()).thenReturn(tier.urlStrategy());
        return entry;
    }

    @Test
    void aPendingEntryOnAMailConfiguredSiteIsAnnounced() throws Exception {
        MockMailProvider mail = MockMailProvider.install();
        Weblogger[] tier = new Weblogger[1];
        WeblogEntry entry = entry(tier, PubStatus.PENDING);

        MailUtil.sendPendingEntryNoticeIfDue(tier[0], entry);

        assertEquals(1, mail.sent().size());
    }

    @Test
    void aPendingEntryWithNoMailConfiguredIsSavedQuietly() throws Exception {
        Weblogger[] tier = new Weblogger[1];
        WeblogEntry entry = entry(tier, PubStatus.PENDING);

        assertDoesNotThrow(() -> MailUtil.sendPendingEntryNoticeIfDue(tier[0], entry));
    }

    @Test
    void anEntryThatIsNotPendingIsNeverAnnounced() throws Exception {
        MockMailProvider mail = MockMailProvider.install();
        for (PubStatus status : new PubStatus[] {PubStatus.DRAFT, PubStatus.PUBLISHED}) {
            Weblogger[] tier = new Weblogger[1];
            WeblogEntry entry = entry(tier, status);

            MailUtil.sendPendingEntryNoticeIfDue(tier[0], entry);
        }
        assertTrue(mail.sent().isEmpty());
    }

    /**
     * The user lookup finds enabled accounts only, so a disabled author's is
     * null. The entry is already saved by the time the notice is sent: the
     * reviewers must still hear of it, and the save must not appear to fail.
     */
    @Test
    void anEntryWhoseAuthorIsDisabledIsStillAnnounced() throws Exception {
        MockMailProvider mail = MockMailProvider.install();
        Weblogger[] tier = new Weblogger[1];
        WeblogEntry entry = entry(tier, PubStatus.PENDING);
        when(tier[0].getUserManager().getUserByUserName("author")).thenReturn(null);

        MailUtil.sendPendingEntryNoticeIfDue(tier[0], entry);

        assertEquals(1, mail.sent().size());
        assertTrue(mail.sent().get(0).getContent().toString().contains("author"), "still says whose entry it is");
    }
}
