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
package com.wikantik.pressroom.ui.rendering;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.MenuKind;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture.PageType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The owner's menu in the three bundled themes that draw their nav through
 * the page-links and category-list macros (journal, portfolio, travel), as a
 * platform blog and as a site (custom domain): sites phase 1, Task 7,
 * acceptance criteria 4, 6 and 8. The frontpage theme draws its own two tabs
 * and no macro; it keeps them, and {@code NavGoldenCharacterisationTest}
 * pins them.
 */
class MenuNavRenderingTest {

    private static final List<String> THEMES = List.of("journal", "portfolio", "travel");

    private static final Pattern NAV = Pattern.compile(
            "<nav class=\"(?:qj-nav|pf-nav|tg-nav)\"[^>]*>.*?</nav>", Pattern.DOTALL);
    private static final Pattern ITEM = Pattern.compile(
            "<li class=\"page-nav-item menu-item\"><a href=\"([^\"]*)\"([^>]*)>(.*?)</a></li>");
    private static final Pattern HREF = Pattern.compile(
            "href=\"[^\"]*?(/(?:posts|category/[^\"/]*|about-us|visit))\"");

    private final SiteChromeFixture fixture = new SiteChromeFixture("menunav");

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.tearDown();
    }

    @Test
    void withNoMenuRowsTheNavIsTodaysNav() throws Exception {
        for (String theme : THEMES) {
            for (boolean site : List.of(false, true)) {
                Weblog blog = fixture.blog(handle(theme, site), theme, site);
                String nav = nav(fixture.render(blog, PageType.FRONT_DOOR), theme + " " + site);
                // links are absolute at the blog's own address, which the golden's blog does not share
                assertEquals(HREF.matcher(golden(theme)).replaceAll("href=\"$1\"")
                                .replace("navgolden" + theme, "X"),
                        HREF.matcher(nav).replaceAll("href=\"$1\"").replace(blog.getHandle(), "X"),
                        theme + (site ? " site" : " platform") + ": the nav of a blog without a menu changed");
                assertFalse(nav.contains("menu-item"), nav);
            }
        }
    }

    @Test
    void withMenuRowsTheNavShowsExactlyThoseItemsInOrderWithLabels() throws Exception {
        for (String theme : THEMES) {
            for (boolean site : List.of(false, true)) {
                Weblog blog = fixture.blog(handle(theme, site), theme, site);
                saveMenu(blog,
                        page(blog, SiteChromeFixture.PAGE_SLUG, null),
                        url("Out & about", "https://example.org/x"),
                        row(MenuKind.POSTS, null),
                        category(blog, SiteChromeFixture.SECOND_CATEGORY, "The hills"));
                String label = theme + (site ? " site" : " platform");
                String nav = nav(fixture.render(blog, PageType.FRONT_DOOR), label);

                assertEquals(List.of("About us", "Out &amp; about", "Posts", "The hills"), labels(nav), label);
                assertFalse(nav.contains("General"), label + ": no category list beside a menu:\n" + nav);
                assertFalse(nav.contains("Visit"), label + ": a page not in the menu is not in the nav:\n" + nav);
                assertFalse(nav.contains("Harbours"), label + ": a category not in the menu is not in the nav");
                List<String> hrefs = hrefs(nav);
                assertTrue(hrefs.get(0).endsWith("/about-us"), hrefs.toString());
                assertEquals("https://example.org/x", hrefs.get(1));
                assertTrue(hrefs.get(2).endsWith("/posts"), "a front door moves the posts: " + hrefs);
                assertTrue(hrefs.get(3).endsWith("/category/Hills"), hrefs.toString());
                assertTrue(nav.contains("href=\"https://example.org/x\" rel=\"noopener\""), nav);
            }
        }
    }

    @Test
    void aDanglingItemIsAbsentAndThePageStillRenders() throws Exception {
        for (String theme : THEMES) {
            Weblog blog = fixture.blog(handle(theme, false), theme, false);
            savePage(blog, "secret", "Secret draft", WeblogPage.PubStatus.DRAFT);
            savePage(blog, "binned", "Binned", WeblogPage.PubStatus.TRASHED);
            saveMenu(blog,
                    page(blog, "secret", null),
                    page(blog, "binned", null),
                    page(blog, SiteChromeFixture.SECOND_PAGE_SLUG, null),
                    category(blog, SiteChromeFixture.SECOND_CATEGORY, null),
                    category(blog, SiteChromeFixture.CATEGORY, null));
            // the category goes; the DB cascade removes its row, and a page that is gone likewise
            TestUtils.weblogger().getWeblogEntryManager().removeWeblogCategory(
                    TestUtils.categoryNamed(TestUtils.getManagedWebsite(blog), SiteChromeFixture.SECOND_CATEGORY));
            TestUtils.weblogger().flush();
            TestUtils.endSession(true);
            com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport.clearRenderCaches();

            for (PageType type : PageType.values()) {
                String body = fixture.render(blog, type);
                assertEquals(List.of("Visit &amp; stay", "Harbours"), labels(nav(body, theme + " " + type)),
                        theme + " " + type);
            }
        }
    }

    @Test
    void labelMarkupIsEscaped() throws Exception {
        for (String theme : THEMES) {
            Weblog blog = fixture.blog(handle(theme, false), theme, false);
            saveMenu(blog,
                    url("<b>x</b> & \"co\"", "https://example.org/?a=1&b=<i>x</i>"),
                    page(blog, SiteChromeFixture.PAGE_SLUG, "<script>alert(1)</script>"),
                    category(blog, SiteChromeFixture.CATEGORY, "<u>c</u>"));
            String body = fixture.render(blog, PageType.FRONT_DOOR);
            String nav = nav(body, theme);

            assertTrue(nav.contains("&lt;b&gt;x&lt;/b&gt; &amp; &quot;co&quot;"), nav);
            assertTrue(nav.contains("href=\"https://example.org/?a=1&amp;b=&lt;i&gt;x&lt;/i&gt;\""), nav);
            assertTrue(nav.contains("&lt;script&gt;alert(1)&lt;/script&gt;"), nav);
            assertTrue(nav.contains("&lt;u&gt;c&lt;/u&gt;"), nav);
            assertFalse(nav.contains("<b>") || nav.contains("<script") || nav.contains("<u>") || nav.contains("<i>"),
                    nav);
        }
    }

    @Test
    void savingTheMenuChangesTheNextRenderOfACachedPage() throws Exception {
        for (String theme : THEMES) {
            Weblog blog = fixture.blog(handle(theme, false), theme, false);
            String before = fixture.render(blog, PageType.FRONT_DOOR);
            assertEquals(before, fixture.render(blog, PageType.FRONT_DOOR), "the page is served from the cache");
            Date stamp = TestUtils.getManagedWebsite(blog).getLastModified();
            Thread.sleep(5);

            saveMenu(blog, url("Fresh", "https://example.org/fresh"));

            assertTrue(TestUtils.getManagedWebsite(blog).getLastModified().after(stamp), "the stamp moved");
            String after = fixture.render(blog, PageType.FRONT_DOOR);
            assertNotEquals(before, after, theme);
            assertEquals(List.of("Fresh"), labels(nav(after, theme)));

            saveMenu(blog);
            assertEquals(nav(before, theme), nav(fixture.render(blog, PageType.FRONT_DOOR), theme),
                    "an emptied menu is today's nav again");
        }
    }

    @Test
    void aMenuAppliesInBothChromeModes() throws Exception {
        for (String theme : THEMES) {
            for (boolean site : List.of(false, true)) {
                Weblog blog = fixture.blog(handle(theme, site), theme, site);
                saveMenu(blog, page(blog, SiteChromeFixture.PAGE_SLUG, "Who we are"));
                for (PageType type : List.of(PageType.FRONT_DOOR, PageType.PAGE, PageType.POSTS, PageType.ENTRY)) {
                    String label = theme + (site ? " site " : " platform ") + type;
                    List<String> items = labels(nav(fixture.render(blog, type), label));
                    assertEquals(List.of("Who we are"), items, label);
                }
                // the served page is the current item
                String onPage = nav(fixture.render(blog, PageType.PAGE), theme);
                assertTrue(onPage.contains("aria-current=\"page\""), onPage);
                assertFalse(nav(fixture.render(blog, PageType.POSTS), theme).contains("aria-current"));
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    private static String handle(String theme, boolean site) {
        return "menunav" + theme + (site ? "s" : "p");
    }

    private static String nav(String body, String label) {
        Matcher nav = NAV.matcher(body);
        assertTrue(nav.find(), label + ": no nav block:\n" + body);
        return nav.group();
    }

    private static List<String> labels(String nav) {
        List<String> labels = new ArrayList<>();
        Matcher item = ITEM.matcher(nav);
        while (item.find()) {
            labels.add(item.group(3));
        }
        return labels;
    }

    private static List<String> hrefs(String nav) {
        List<String> hrefs = new ArrayList<>();
        Matcher item = ITEM.matcher(nav);
        while (item.find()) {
            hrefs.add(item.group(1).replace("&amp;", "&"));
        }
        return hrefs;
    }

    private static String golden(String theme) throws IOException {
        String name = "nav-golden-" + theme + ".html";
        try (InputStream in = NavGoldenCharacterisationTest.class.getResourceAsStream(name)) {
            assertNotNull(in, "missing golden " + name);
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
            return text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
        }
    }

    private static void saveMenu(Weblog blog, WeblogMenuItem... rows) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(blog);
        TestUtils.weblogger().getWeblogMenuManager().replaceMenu(managed, List.of(rows));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private static WeblogMenuItem row(MenuKind kind, String label) {
        WeblogMenuItem row = new WeblogMenuItem();
        row.setKind(kind);
        row.setLabel(label);
        return row;
    }

    private static WeblogMenuItem url(String label, String url) {
        WeblogMenuItem row = row(MenuKind.URL, label);
        row.setOutsideUrl(url);
        return row;
    }

    private static WeblogMenuItem page(Weblog blog, String slug, String label) throws Exception {
        WeblogMenuItem row = row(MenuKind.PAGE, label);
        row.setPageId(TestUtils.weblogger().getWeblogPageManager()
                .getPageBySlug(TestUtils.getManagedWebsite(blog), slug).getId());
        return row;
    }

    private static WeblogMenuItem category(Weblog blog, String name, String label) throws Exception {
        WeblogMenuItem row = row(MenuKind.CATEGORY, label);
        row.setCategoryId(TestUtils.categoryNamed(TestUtils.getManagedWebsite(blog), name).getId());
        return row;
    }

    private static void savePage(Weblog blog, String slug, String title, WeblogPage.PubStatus status)
            throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(blog));
        page.setSlug(slug);
        page.setTitle(title);
        page.setContent("Body of " + slug);
        page.setStatus(status);
        page.setShowInNav(true);
        if (status == WeblogPage.PubStatus.TRASHED) {
            page.setTrashedAt(new java.sql.Timestamp(System.currentTimeMillis()));
        }
        TestUtils.weblogger().getWeblogPageManager().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }
}
