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
package com.wikantik.pressroom.ui.rendering;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture.PageType;
import com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Two of the review focuses of sites phase 1 (a blog with a custom domain
 * renders without platform chrome), each against a site and, to show the
 * test bites, the same blog without a domain:
 * reader sign-in on leaks nothing into a site page (Review Focus 2), and a
 * frontpage-themed site offers no directory of the install's blogs (Review
 * Focus 3).
 */
class SiteChromeSiteModeTest {

    /**
     * What reader sign-in puts on a page, matched anywhere in it (scripts
     * included): the provider's button and its client-side twin, the sign-in
     * address, the reader's stub and bundle, the places recorder and its
     * script, and the follow and save controls.
     */
    private static final List<String> SIGN_IN_LEAKS = List.of("g-signin", "pressroomGoogleSignIn", "sso/start",
            "data-sign-in-return", "data-reader-stub", "pressroom-reader", "data-places", "pressroom.places",
            "data-reader-follow", "data-reader-save");

    private final SiteChromeFixture fixture = new SiteChromeFixture("chromemode");

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.tearDown();
    }

    @Test
    void ssoOnLeaksNothingIntoASitePage() throws Exception {
        List<String> failures = new ArrayList<>();
        try (var _ = SiteChromeFixture.ssoOn()) {
            for (String theme : SiteChromeFixture.THEMES) {
                Weblog site = fixture.blog("modesso" + theme, theme, true);
                for (PageType type : PageType.values()) {
                    for (String user : Arrays.asList(null, fixture.ownerName())) {
                        String body = fixture.renderAs(user, site, type);
                        List<String> leaks = SIGN_IN_LEAKS.stream().filter(body::contains).toList();
                        if (!leaks.isEmpty()) {
                            failures.add(theme + " " + type + (user == null ? " signed out: " : " signed in: ") + leaks);
                        }
                    }
                }
            }
            // the same blog without a domain: the sign-in pieces are there, so the scan can see them
            Weblog platform = fixture.blog("modessoplat", "journal", false);
            String body = fixture.render(platform, PageType.ENTRY);
            assertTrue(body.contains("g-signin") && body.contains("pressroom.places"), body);
        }
        assertTrue(failures.isEmpty(), "reader sign-in leaked into a site page:\n  " + String.join("\n  ", failures));
    }

    @Test
    void frontpageThemeSiteHasNoDirectory() throws Exception {
        Weblog site = fixture.blog("modefront", "frontpage", true);
        // search's other-blog hits are SearchResultsModel's (Task 5), held by SiteChromeRenderingTest
        for (PageType type : List.of(PageType.FRONT_DOOR, PageType.POSTS, PageType.ENTRY, PageType.CATEGORY)) {
            String body = fixture.render(site, type);
            assertFalse(body.contains(">Directory</a>") || body.contains("/page/directory"),
                    type + ": the Directory tab is gone on a site\n" + body);
            assertNoOtherBlog(type.toString(), body);
        }

        MockHttpServletResponse directory = directory(site);
        String body = directory.getContentAsString();
        assertTrue(directory.getStatus() == 200 || directory.getStatus() == 404,
                "the directory address answers the posts view or a 404: " + directory.getStatus());
        assertFalse(body.contains("fd-letters") || body.contains("All weblogs"), "no directory on a site:\n" + body);
        assertNoOtherBlog("/page/directory", body);
        if (directory.getStatus() == 200) {
            assertTrue(body.contains("Harbour at dawn"), "the directory address is the site's posts view:\n" + body);
        }

        // the same theme without a domain still offers the tab and lists the install's blogs
        Weblog platform = fixture.blog("modefrontplat", "frontpage", false);
        String posts = fixture.render(platform, PageType.POSTS);
        assertTrue(posts.contains(">Directory</a>") && posts.contains("Other Chrome Blog"), posts);
        MockHttpServletResponse platformDirectory = directory(platform);
        assertEquals(200, platformDirectory.getStatus());
        assertTrue(platformDirectory.getContentAsString().contains("All weblogs"));
    }

    /**
     * A site's search box names the blog alone: "and the rest of {install}"
     * offers a search a site never runs (its search stays on the blog). The
     * same blog without a domain keeps the wording.
     */
    @Test
    void aSitesSearchBoxNamesOnlyTheBlog() throws Exception {
        for (String theme : List.of("journal", "portfolio", "site", "travel")) {
            Weblog site = fixture.blog("modebox" + theme, theme, true);
            String body = fixture.render(site, PageType.POSTS);
            assertTrue(body.contains("placeholder=\"Search Chrome Blog modebox" + theme + "\""),
                    theme + ": the search box names the blog\n" + body);
            assertFalse(body.contains("and the rest of"), theme + ": a site's search box offers the install\n" + body);
        }
        Weblog platform = fixture.blog("modeboxplat", "journal", false);
        String body = fixture.render(platform, PageType.POSTS);
        assertTrue(body.contains("placeholder=\"Search Chrome Blog modeboxplat and the rest of Chrome Site\""), body);
        // the site theme's box (in its footer, on every page) says the same before launch
        Weblog sitePlatform = fixture.blog("modeboxplatsite", "site", false);
        for (PageType type : List.of(PageType.FRONT_DOOR, PageType.POSTS, PageType.ENTRY)) {
            String page = fixture.render(sitePlatform, type);
            assertTrue(page.contains("placeholder=\"Search Chrome Blog modeboxplatsite and the rest of Chrome Site\""),
                    type + ": " + page);
        }
    }

    /**
     * A site's og:site_name is the blog's name (escaped once, by the wrapper),
     * not the install's: a link shared from a site names the site. The same
     * blog without a domain names the install.
     */
    @Test
    void aSitesOgSiteNameIsTheBlogsName() throws Exception {
        for (String theme : SiteChromeFixture.THEMES) {
            Weblog site = fixture.blog("modeog" + theme, theme, true);
            rename(site, "Sea & Sky " + theme);
            for (PageType type : List.of(PageType.FRONT_DOOR, PageType.POSTS, PageType.ENTRY)) {
                String body = fixture.render(site, type);
                // escaped once: twice would read "&amp;amp;"
                assertTrue(body.contains("<meta property=\"og:site_name\" content=\"Sea &amp; Sky " + theme + "\">"),
                        theme + " " + type + ": og:site_name is the blog\n" + body);
            }
        }
        Weblog platform = fixture.blog("modeogplat", "journal", false);
        assertTrue(fixture.render(platform, PageType.ENTRY)
                .contains("<meta property=\"og:site_name\" content=\"Chrome Site\">"));
    }

    /**
     * A frontpage-themed site pages through its own posts in the blog's
     * order, so with oldest first the step further down the list (rel=next)
     * leads to newer posts and says so, as the journal theme's steps do. The
     * same site newest first keeps "Older" there.
     */
    @Test
    void anOldestFirstFrontpageSiteLabelsItsStepsByItsOrder() throws Exception {
        Weblog site = fixture.blog("modeorder", "frontpage", true);
        listing(site, "OLDEST");
        String oldest = pager(fixture.render(site, PageType.POSTS));
        assertTrue(oldest.contains("rel=\"next\"><span class=\"fd-step-label\">Newer</span>"
                + "<span class=\"fd-step-title\">More recent posts</span>"), oldest);
        assertFalse(oldest.contains("Earlier posts"), oldest);

        listing(site, "NEWEST");
        String newest = pager(fixture.render(site, PageType.POSTS));
        assertTrue(newest.contains("rel=\"next\"><span class=\"fd-step-label\">Older</span>"
                + "<span class=\"fd-step-title\">Earlier posts</span>"), newest);
    }

    private static void rename(Weblog blog, String name) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(blog);
        managed.setName(name);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }

    /** One post a page, in this order, so the two posts need a step. */
    private static void listing(Weblog blog, String order) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(blog);
        managed.setEntryDisplayCount(1);
        managed.setEntryOrder(order);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }

    private static String pager(String body) {
        int start = body.indexOf("<nav class=\"fd-pager");
        assertTrue(start >= 0, "a pager:\n" + body);
        return body.substring(start, body.indexOf("</nav>", start)).replaceAll(">\\s+<", "><");
    }

    /** No other blog's name, posts or address, and none of the frontpage theme's lists of them. */
    private static void assertNoOtherBlog(String label, String body) {
        for (String other : List.of("Other Chrome Blog", "elsewhere", "chromemodeother", "Latest across the site",
                "class=\"fd-dir\"", "class=\"fd-blog\"")) {
            assertFalse(body.contains(other), label + ": a site shows " + other + "\n" + body);
        }
    }

    private static MockHttpServletResponse directory(Weblog blog) throws Exception {
        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(),
                RenderingTestSupport.anonymousGet(SiteChromeFixture.PAGE_SERVLET, "/" + blog.getHandle()
                        + "/page/directory"));
        TestUtils.endSession(true);
        return response;
    }
}
