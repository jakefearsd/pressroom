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
package com.wikantik.pressroom.business.shortcodes;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.controllers.PageRules;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * {@code [subpages]} through the real tier: only this page's PUBLISHED, show-in-nav children,
 * in nav order, never a draft, a trashed or hidden page, or another page's child; and the
 * editor preview's scratch page lists the stored page's children.
 */
class SubpagesBlockRealTierTest {

    private User user;
    private Weblog weblog;
    private ShortcodeExpander expander;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("subpagesRealUser");
        weblog = TestUtils.setupWeblog("subpagesrealblog", user);
        TestUtils.endSession(true);
        expander = ShortcodeExpander.builtIn(TestUtils.weblogger(),
                mock(com.wikantik.pressroom.business.MediaFileManager.class));
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.weblogger().getWeblogPageManager().removePages(TestUtils.getManagedWebsite(weblog));
        TestUtils.endSession(true);
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private static WeblogPageManager pages() {
        return TestUtils.weblogger().getWeblogPageManager();
    }

    private WeblogPage save(String slug, WeblogPage parent, WeblogPage.PubStatus status, int navOrder,
                            boolean inNav) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(weblog));
        page.setSlug(slug);
        page.setTitle("T " + slug);
        page.setSearchDescription("About " + slug);
        page.setContent("x");
        page.setStatus(status);
        page.setNavOrder(navOrder);
        page.setShowInNav(inNav);
        page.setParent(parent == null ? null : pages().getPage(parent.getId()));
        pages().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        return pages().getPage(page.getId());
    }

    private String expand(WeblogPage host) {
        return expander.expand(host, "[subpages]");
    }

    @Test
    void draftAndTrashedExcluded() throws Exception {
        WeblogPage services = save("services", null, WeblogPage.PubStatus.PUBLISHED, 0, true);
        save("second", services, WeblogPage.PubStatus.PUBLISHED, 2, true);
        save("first", services, WeblogPage.PubStatus.PUBLISHED, 1, true);
        save("draft", services, WeblogPage.PubStatus.DRAFT, 3, true);
        save("trashed", services, WeblogPage.PubStatus.TRASHED, 4, true);
        save("hidden", services, WeblogPage.PubStatus.PUBLISHED, 5, false);
        WeblogPage other = save("other", null, WeblogPage.PubStatus.PUBLISHED, 6, true);
        save("foreign", other, WeblogPage.PubStatus.PUBLISHED, 7, true);

        String html = expand(pages().getPage(services.getId()));

        assertEquals(2, html.split("class=\"pb-subpage\"", -1).length - 1, html);
        assertTrue(html.indexOf("T first") > 0 && html.indexOf("T first") < html.indexOf("T second"), html);
        assertTrue(html.contains("/services/first\">") || html.contains("/first\">"), html);
        assertTrue(html.contains("About first"), html);
        for (String left : new String[] {"draft", "trashed", "hidden", "foreign"}) {
            assertFalse(html.contains("T " + left), left + ": " + html);
        }
    }

    @Test
    void thePreviewScratchListsTheStoredPagesChildren() throws Exception {
        WeblogPage services = save("services", null, WeblogPage.PubStatus.PUBLISHED, 0, true);
        save("photography", services, WeblogPage.PubStatus.PUBLISHED, 1, true);
        WeblogPage stored = pages().getPage(services.getId());

        String preview = expand(PageRules.previewScratch(stored.getWeblog(), stored, "[subpages]"));
        String unsaved = expand(PageRules.previewScratch(stored.getWeblog(), null, "[subpages]"));

        assertTrue(preview.contains("T photography"), preview);
        assertEquals("", unsaved, "a page not yet stored has no children");
    }

    @Test
    void aPageWithNoChildrenRendersNothing() throws Exception {
        WeblogPage lonely = save("lonely", null, WeblogPage.PubStatus.PUBLISHED, 0, true);

        assertEquals("", expand(pages().getPage(lonely.getId())));
    }
}
