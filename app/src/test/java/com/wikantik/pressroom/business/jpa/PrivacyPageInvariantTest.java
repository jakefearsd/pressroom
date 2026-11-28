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

import java.util.Date;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The privacy-page setting is kept, not kept truthful (unlike the front door):
 * making the page a draft or trashing it leaves the id alone (the footer falls
 * back meanwhile and the link returns with the page); only removing the page
 * clears it, in the managed weblog as well as the row.
 */
class PrivacyPageInvariantTest {

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("privacypageuser");
        weblog = TestUtils.setupWeblog("privacypageblog", user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        if (weblogs().getWeblog(weblog.getId()) != null) {
            TestUtils.teardownWeblog(weblog.getId());
        }
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void unpublishingAndTrashingKeepTheSettingAndMoveTheStamp() throws Exception {
        WeblogPage legal = savePage("legal");
        choose(legal);
        Date before = managed().getLastModified();
        pause();

        WeblogPage loaded = pages().getPage(legal.getId());
        loaded.setStatus(WeblogPage.PubStatus.DRAFT);
        pages().savePage(loaded);
        TestUtils.endSession(true);
        assertEquals(legal.getId(), managed().getPrivacyPageId(), "a draft keeps it");
        assertTrue(managed().getLastModified().after(before), "the stamp moved");

        pages().trashPage(pages().getPage(legal.getId()));
        TestUtils.endSession(true);
        assertEquals(legal.getId(), managed().getPrivacyPageId(), "the trash keeps it");

        pages().restorePage(pages().getPage(legal.getId()));
        TestUtils.endSession(true);
        loaded = pages().getPage(legal.getId());
        loaded.setStatus(WeblogPage.PubStatus.PUBLISHED);
        pages().savePage(loaded);
        TestUtils.endSession(true);
        assertEquals(legal.getId(), managed().getPrivacyPageId(), "and it is still there when the page is back");
    }

    @Test
    void removingThePageClearsItInTheManagedWeblogAndTheRow() throws Exception {
        WeblogPage legal = savePage("legal");
        choose(legal);

        Weblog inMemory = managed();
        assertEquals(legal.getId(), inMemory.getPrivacyPageId());
        pages().removePage(pages().getPage(legal.getId()));

        assertNull(inMemory.getPrivacyPageId(), "the in-memory weblog loses the id");
        TestUtils.endSession(true);
        assertNull(managed().getPrivacyPageId(), "and so does the row");
    }

    @Test
    void removingEveryPageClearsIt() throws Exception {
        choose(savePage("legal"));

        Weblog inMemory = managed();
        pages().removePages(inMemory);

        assertNull(inMemory.getPrivacyPageId(), "the in-memory weblog loses the id");
        TestUtils.endSession(true);
        assertNull(managed().getPrivacyPageId(), "and so does the row");
    }

    @Test
    void removingAWeblogWithAPrivacyPageRemovesTheWeblogAndItsPages() throws Exception {
        WeblogPage legal = savePage("legal");
        choose(legal);

        weblogs().removeWeblog(managed());
        TestUtils.endSession(true);

        assertNull(weblogs().getWeblog(weblog.getId()), "the weblog is gone");
        assertNull(pages().getPage(legal.getId()), "and its privacy page");
    }

    private void choose(WeblogPage page) throws Exception {
        Weblog w = managed();
        w.setPrivacyPageId(page.getId());
        weblogs().saveWeblog(w);
        TestUtils.endSession(true);
    }

    private WeblogPage savePage(String slug) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(managed());
        page.setSlug(slug);
        page.setTitle(slug);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        page.setNavOrder(10);
        pages().savePage(page);
        TestUtils.endSession(true);
        return page;
    }

    /** lastModified is millisecond-stamped; let the clock move between writes. */
    private static void pause() throws InterruptedException {
        Thread.sleep(20);
    }

    private Weblog managed() throws Exception {
        return TestUtils.getManagedWebsite(weblog);
    }

    private static WeblogManager weblogs() {
        return TestUtils.weblogger().getWeblogManager();
    }

    private static WeblogPageManager pages() {
        return TestUtils.weblogger().getWeblogPageManager();
    }
}
