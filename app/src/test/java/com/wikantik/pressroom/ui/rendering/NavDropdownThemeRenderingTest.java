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

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.MenuKind;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.pojos.WeblogPage;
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
 * Sites phase 6, Task 3, acceptance criterion 12: a menu PAGE item with
 * {@code showChildren} (and, without a menu, a top-level nav page) renders its
 * published, show-in-nav subpages as a one-level {@code details.nav-sub}
 * dropdown after its link, in journal, portfolio, travel, the site theme (all
 * three header styles) and frontpage's tabs, in the platform and in the site
 * chrome mode. {@code NavGoldenCharacterisationTest} and
 * {@code MenuNavRenderingTest} pin everything that has no parent.
 */
class NavDropdownThemeRenderingTest {

    private static final List<String> NAV_THEMES = List.of("journal", "portfolio", "travel", "site");
    private static final Pattern NAV = Pattern.compile(
            "<nav class=\"(?:qj-nav|pf-nav|tg-nav|st-menu|fd-tabs)\"[^>]*>.*?</nav>", Pattern.DOTALL);
    private static final String NAV_SUB_SCRIPT = "<script data-nav-sub>";
    private static final Pattern SUB = Pattern.compile("<details class=\"nav-sub\".*?</details>", Pattern.DOTALL);
    private static final Pattern CHILD_LINK = Pattern.compile("<li class=\"page-nav-item(?: menu-item)?\">"
            + "<a href=\"([^\"]*)\"([^>]*)>(.*?)</a></li>");

    private final SiteChromeFixture fixture = new SiteChromeFixture("navdd");

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.tearDown();
    }

    /** The exact markup of the spec, in every theme and both chrome modes, from the menu. */
    @Test
    void aMenuItemThatShowsChildrenRendersLinkThenDetailsInNavOrder() throws Exception {
        for (String theme : NAV_THEMES) {
            for (boolean site : List.of(false, true)) {
                Weblog blog = blog(theme, site, "m");
                tree(blog);
                menu(blog, pageRow(blog, "services", true, "Our work"), new WeblogMenuItem[0]);
                String label = theme + (site ? " site" : " platform");
                String nav = nav(fixture.render(blog, PageType.FRONT_DOOR), label);

                Matcher item = Pattern.compile("<li class=\"page-nav-item menu-item has-sub\">"
                        + "<a href=\"([^\"]*/services)\">Our work</a>"
                        + "<details class=\"nav-sub\" name=\"nav-sub\"><summary>"
                        + "<span class=\"nav-sub-caret\" aria-hidden=\"true\"></span>"
                        + "<span class=\"nav-sub-label\">Pages under Our work</span></summary><ul>"
                        + "(.*?)</ul></details></li>", Pattern.DOTALL).matcher(nav);
                assertTrue(item.find(), label + ":\n" + nav);
                assertEquals(List.of("Weddings", "Portraits"), childLabels(item.group(2)), label);
                assertTrue(childHrefs(item.group(2)).get(0).endsWith("/services/weddings"), label + item.group(2));
                assertFalse(nav.contains(" open"), label + ": never rendered open:\n" + nav);
                assertNoLeak(nav, label);
            }
        }
    }

    /** The fallback nav (no menu rows): the same disclosure under a top-level page with children. */
    @Test
    void aTopLevelNavPageWithChildrenRendersTheSameDisclosureWithoutAMenu() throws Exception {
        for (String theme : NAV_THEMES) {
            for (boolean site : List.of(false, true)) {
                Weblog blog = blog(theme, site, "f");
                tree(blog);
                String label = theme + (site ? " site" : " platform");
                String nav = nav(fixture.render(blog, PageType.FRONT_DOOR), label);

                assertTrue(nav.contains("<li class=\"page-nav-item has-sub\"><a href=\""), label + ":\n" + nav);
                Matcher sub = SUB.matcher(nav);
                assertTrue(sub.find(), label + ":\n" + nav);
                assertTrue(sub.group().startsWith("<details class=\"nav-sub\" name=\"nav-sub\"><summary>"
                        + "<span class=\"nav-sub-caret\" aria-hidden=\"true\"></span>"
                        + "<span class=\"nav-sub-label\">Pages under Services</span></summary><ul>"), sub.group());
                assertEquals(List.of("Weddings", "Portraits"), childLabels(sub.group()), label);
                assertFalse(SUB.matcher(nav.substring(sub.end())).find(), label + ": only Services has a dropdown");
                // the children are not top-level items beside it
                assertEquals(1, count(nav, ">Weddings</a>"), label + ":\n" + nav);
                assertNoLeak(nav, label);
            }
        }
    }

    @Test
    void aParentWithNoVisibleChildrenRendersPlain() throws Exception {
        for (String theme : NAV_THEMES) {
            Weblog blog = blog(theme, false, "p");
            child(blog, "thanks", "Thank you", "visit", false, WeblogPage.PubStatus.PUBLISHED);
            child(blog, "wip", "Work in progress", "visit", true, WeblogPage.PubStatus.DRAFT);
            child(blog, "gone", "Gone", "visit", true, WeblogPage.PubStatus.TRASHED);
            String fallback = nav(fixture.render(blog, PageType.FRONT_DOOR), theme);
            assertFalse(fallback.contains("nav-sub") || fallback.contains("has-sub"), theme + ":\n" + fallback);
            assertFalse(fallback.contains("Thank you") || fallback.contains("Work in progress")
                    || fallback.contains("Gone"), theme + ":\n" + fallback);

            menu(blog, pageRow(blog, "visit", true, null), new WeblogMenuItem[0]);
            String withMenu = nav(fixture.render(blog, PageType.FRONT_DOOR), theme);
            assertFalse(withMenu.contains("nav-sub") || withMenu.contains("has-sub"), theme + ":\n" + withMenu);
            assertTrue(withMenu.contains("<li class=\"page-nav-item menu-item\"><a href="), withMenu);
        }
    }

    @Test
    void anItemThatDoesNotShowChildrenIsPlainAndAnUnpublishedPageItemIsSkippedWithItsDropdown() throws Exception {
        for (String theme : NAV_THEMES) {
            Weblog blog = blog(theme, false, "u");
            tree(blog);
            menu(blog, pageRow(blog, "services", false, null), new WeblogMenuItem[0]);
            String plain = nav(fixture.render(blog, PageType.FRONT_DOOR), theme);
            assertFalse(plain.contains("nav-sub"), theme + ":\n" + plain);
            assertTrue(plain.contains(">Services</a>"), plain);

            WeblogMenuItem row = pageRow(blog, "services", true, null);
            setStatus(blog, "services", WeblogPage.PubStatus.DRAFT);
            menu(blog, row, new WeblogMenuItem[0]);
            String skipped = nav(fixture.render(blog, PageType.FRONT_DOOR), theme);
            assertFalse(skipped.contains("Services") || skipped.contains("Weddings") || skipped.contains("nav-sub"),
                    theme + ":\n" + skipped);
        }
    }

    /** Draft, trashed and show-in-nav-off children are absent from both the menu and the fallback dropdown. */
    @Test
    void hiddenChildrenAbsent() throws Exception {
        for (String theme : NAV_THEMES) {
            Weblog blog = blog(theme, false, "h");
            tree(blog);
            child(blog, "thanks", "Thank you", "services", false, WeblogPage.PubStatus.PUBLISHED);
            child(blog, "wip", "Work in progress", "services", true, WeblogPage.PubStatus.DRAFT);
            child(blog, "gone", "Gone", "services", true, WeblogPage.PubStatus.TRASHED);
            for (boolean withMenu : List.of(false, true)) {
                if (withMenu) {
                    menu(blog, pageRow(blog, "services", true, null), new WeblogMenuItem[0]);
                }
                String nav = nav(fixture.render(blog, PageType.FRONT_DOOR), theme);
                assertEquals(List.of("Weddings", "Portraits"), childLabels(sub(nav, theme)), theme + withMenu);
                for (String hidden : List.of("Thank you", "Work in progress", "Gone")) {
                    assertFalse(nav.contains(hidden), theme + " " + hidden + ":\n" + nav);
                }
            }
        }
    }

    @Test
    void aChildOfADraftParentIsNotInTheFallbackNavAtAll() throws Exception {
        for (String theme : NAV_THEMES) {
            Weblog blog = blog(theme, false, "d");
            tree(blog);
            setStatus(blog, "services", WeblogPage.PubStatus.DRAFT);
            String nav = nav(fixture.render(blog, PageType.FRONT_DOOR), theme);
            assertFalse(nav.contains("Services") || nav.contains("Weddings") || nav.contains("Portraits"),
                    theme + ":\n" + nav);
        }
    }

    /** Review Focus 5: titles with quotes and markup are escaped in the links and in the summary's label. */
    @Test
    void titlesAreEscapedInLinksAndInTheSummaryLabel() throws Exception {
        String nasty = "<b>\"Q\"</b> & 'o'";
        String escaped = "&lt;b&gt;&quot;Q&quot;&lt;/b&gt; &amp; 'o'";
        for (String theme : NAV_THEMES) {
            Weblog blog = blog(theme, false, "e");
            WeblogPage parent = page(blog, "nasty-parent", nasty, null, true, WeblogPage.PubStatus.PUBLISHED);
            child(blog, "nasty-child", nasty, parent.getSlug(), true, WeblogPage.PubStatus.PUBLISHED);
            for (boolean withMenu : List.of(false, true)) {
                if (withMenu) {
                    menu(blog, pageRow(blog, "nasty-parent", true, null), new WeblogMenuItem[0]);
                }
                String nav = nav(fixture.render(blog, PageType.FRONT_DOOR), theme);
                assertFalse(nav.contains("<b>") || nav.contains("</b>"), theme + ":\n" + nav);
                assertFalse(nav.contains("\"Q\""), theme + ":\n" + nav);
                assertTrue(nav.contains(">" + escaped + "</a>"), theme + ":\n" + nav);
                assertTrue(nav.contains("Pages under " + escaped + "</span>"), theme + ":\n" + nav);
                assertEquals(escaped, childLabels(sub(nav, theme)).get(0), theme);
            }
        }
    }

    @Test
    void ariaCurrentIsOnTheExactPageAndTheParentIsMarkedCurrentSectionWhenAChildIsServed() throws Exception {
        for (String theme : NAV_THEMES) {
            Weblog blog = blog(theme, false, "c");
            tree(blog);
            menu(blog, pageRow(blog, "services", true, null), new WeblogMenuItem[0]);

            String onChild = nav(page(blog, "services/weddings"), theme);
            assertTrue(onChild.contains("<li class=\"page-nav-item menu-item has-sub current-section\">"),
                    theme + ":\n" + onChild);
            assertEquals(1, count(onChild, "aria-current=\"page\""), theme + ":\n" + onChild);
            assertTrue(onChild.contains("aria-current=\"page\">Weddings</a>"), theme + ":\n" + onChild);

            String onParent = nav(page(blog, "services"), theme);
            assertEquals(1, count(onParent, "aria-current=\"page\""), theme + ":\n" + onParent);
            assertFalse(onParent.contains("current-section"), theme + ":\n" + onParent);
            assertTrue(onParent.contains("aria-current=\"page\">Services</a>"), theme + ":\n" + onParent);
        }
    }

    /** The site theme's three header styles each keep the toggle, the label and the nav in sibling order. */
    @Test
    void theSiteThemeRendersTheDropdownInEveryHeaderStyle() throws Exception {
        for (String header : List.of("INLINE", "CENTRED", "MINIMAL")) {
            for (boolean site : List.of(false, true)) {
                Weblog blog = blog("site", site, "h" + header.substring(0, 2).toLowerCase());
                tree(blog);
                look(blog, header);
                menu(blog, pageRow(blog, "services", true, null), new WeblogMenuItem[0]);
                String body = fixture.render(blog, PageType.FRONT_DOOR);
                String label = header + (site ? " site" : " platform");
                assertTrue(body.contains("st-hd-" + header.toLowerCase()), label);
                assertTrue(Pattern.compile("<input class=\"st-menu-toggle\" id=\"st-menu-toggle\" type=\"checkbox\">\\s*"
                        + "<label class=\"st-menu-btn\" for=\"st-menu-toggle\">.*?</label>\\s*"
                        + "<nav class=\"st-menu\"[^>]*>.*?<details class=\"nav-sub\"", Pattern.DOTALL)
                        .matcher(body).find(), label + ": the dropdown sits inside the drawer nav:\n" + body);
                assertEquals(List.of("Weddings", "Portraits"), childLabels(sub(nav(body, label), label)), label);
            }
        }
    }

    /** Frontpage draws tabs, not list items: a parent with children is a tab group around the same details. */
    @Test
    void theFrontpageTabsWrapAParentWithChildrenInATabGroup() throws Exception {
        for (boolean site : List.of(false, true)) {
            Weblog blog = blog("frontpage", site, "m");
            tree(blog);
            menu(blog, pageRow(blog, "services", true, "Our work"), new WeblogMenuItem[0]);
            String tabs = nav(fixture.render(blog, PageType.FRONT_DOOR), "frontpage");

            Matcher group = Pattern.compile("<div class=\"fd-tab-group\"><a class=\"menu-item\" href=\"([^\"]*/services)\">"
                    + "Our work</a><details class=\"nav-sub\" name=\"nav-sub\"><summary>"
                    + "<span class=\"nav-sub-caret\" aria-hidden=\"true\"></span>"
                    + "<span class=\"nav-sub-label\">Pages under Our work</span></summary><ul>(.*?)</ul></details></div>",
                    Pattern.DOTALL).matcher(tabs);
            assertTrue(group.find(), tabs);
            assertEquals(List.of("Weddings", "Portraits"), childLabels(group.group(2)));
            assertFalse(tabs.contains(" open"), tabs);
            assertNoLeak(tabs, "frontpage");

            menu(blog, pageRow(blog, "services", false, "Our work"), new WeblogMenuItem[0]);
            String plain = nav(fixture.render(blog, PageType.FRONT_DOOR), "frontpage");
            assertFalse(plain.contains("fd-tab-group") || plain.contains("nav-sub"), plain);

            menu(blog, pageRow(blog, "services", true, "Our work"), new WeblogMenuItem[0]);
            String current = nav(page(blog, "services/weddings"), "frontpage");
            assertEquals(1, count(current, "aria-current=\"page\""), current);
            assertTrue(current.contains("aria-current=\"page\">Weddings</a>"), current);
            assertTrue(current.contains("<div class=\"fd-tab-group current-section\">"), current);
        }
    }

    /**
     * Criterion 13 (amended by the fix wave): a nav holding dropdowns carries
     * the closing script (Escape, an outside click) exactly once, inside the
     * nav after its last dropdown, from the menu and from the fallback nav, in
     * every theme; a nav with no dropdown carries none, so a blog with no
     * parent renders as before.
     */
    @Test
    void aNavWithDropdownsCarriesTheClosingScriptOnceAndANavWithoutOneHasNone() throws Exception {
        List<String> themes = new ArrayList<>(NAV_THEMES);
        themes.add("frontpage");
        for (String theme : themes) {
            Weblog blog = blog(theme, false, "s");
            String before = fixture.render(blog, PageType.FRONT_DOOR);
            assertEquals(0, count(before, NAV_SUB_SCRIPT), theme + ": no dropdown, no script:\n" + before);

            tree(blog);
            child(blog, "hours", "Hours", "visit", true, WeblogPage.PubStatus.PUBLISHED);
            List<Boolean> paths = "frontpage".equals(theme) ? List.of(true) : List.of(false, true);
            for (boolean withMenu : paths) {
                if (withMenu) {
                    menu(blog, pageRow(blog, "services", true, null),
                            new WeblogMenuItem[] {pageRow(blog, "visit", true, null)});
                }
                String label = theme + (withMenu ? " menu" : " fallback");
                String body = fixture.render(blog, PageType.FRONT_DOOR);
                String nav = nav(body, label);
                assertEquals(2, count(nav, "<details class=\"nav-sub\""), label + ":\n" + nav);
                assertEquals(1, count(body, NAV_SUB_SCRIPT), label + ": the script once a page:\n" + body);
                assertTrue(nav.indexOf(NAV_SUB_SCRIPT) > nav.lastIndexOf("</details>"),
                        label + ": inside the nav, after its last dropdown:\n" + nav);
                assertNoLeak(nav, label);
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    private Weblog blog(String theme, boolean site, String tag) throws Exception {
        return fixture.blog("navdd" + theme + (site ? "s" : "p") + tag, theme, site);
    }

    /** services (Weddings, Portraits) beside the fixture's own top-level pages. */
    private void tree(Weblog blog) throws Exception {
        page(blog, "services", "Services", null, true, WeblogPage.PubStatus.PUBLISHED);
        child(blog, "weddings", "Weddings", "services", true, WeblogPage.PubStatus.PUBLISHED);
        child(blog, "portraits", "Portraits", "services", true, WeblogPage.PubStatus.PUBLISHED);
    }

    private WeblogPage child(Weblog blog, String slug, String title, String parentSlug, boolean inNav,
            WeblogPage.PubStatus status) throws Exception {
        return page(blog, slug, title, parentSlug, inNav, status);
    }

    private WeblogPage page(Weblog blog, String slug, String title, String parentSlug, boolean inNav,
            WeblogPage.PubStatus status) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(blog);
        WeblogPage page = new WeblogPage();
        page.setWeblog(managed);
        page.setSlug(slug);
        page.setTitle(title);
        page.setContent("Body of " + slug);
        page.setStatus(status);
        page.setShowInNav(inNav);
        page.setNavOrder(10 + TestUtils.weblogger().getWeblogPageManager().getPages(managed).size());
        if (parentSlug != null) {
            page.setParent(TestUtils.weblogger().getWeblogPageManager().getPageBySlug(managed, parentSlug));
        }
        if (status == WeblogPage.PubStatus.TRASHED) {
            page.setTrashedAt(new java.sql.Timestamp(System.currentTimeMillis()));
        }
        TestUtils.weblogger().getWeblogPageManager().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
        return page;
    }

    private void setStatus(Weblog blog, String slug, WeblogPage.PubStatus status) throws Exception {
        WeblogPage page = TestUtils.weblogger().getWeblogPageManager()
                .getPageBySlug(TestUtils.getManagedWebsite(blog), slug);
        page.setStatus(status);
        TestUtils.weblogger().getWeblogPageManager().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }

    private void look(Weblog blog, String header) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(blog);
        managed.setSiteHeader(header);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }

    private static WeblogMenuItem pageRow(Weblog blog, String slug, boolean showChildren, String label)
            throws Exception {
        WeblogMenuItem row = new WeblogMenuItem();
        row.setKind(MenuKind.PAGE);
        row.setLabel(label);
        row.setShowChildren(showChildren);
        row.setPageId(TestUtils.weblogger().getWeblogPageManager()
                .getPageBySlug(TestUtils.getManagedWebsite(blog), slug).getId());
        return row;
    }

    private static void menu(Weblog blog, WeblogMenuItem first, WeblogMenuItem[] more) throws Exception {
        List<WeblogMenuItem> rows = new ArrayList<>();
        rows.add(first);
        rows.addAll(List.of(more));
        TestUtils.weblogger().getWeblogMenuManager().replaceMenu(TestUtils.getManagedWebsite(blog), rows);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }

    /**
     * A page by its path, the nested address first; the flat address when this
     * tree does not serve the nested one (the page is served either way).
     */
    private String page(Weblog blog, String path) throws Exception {
        String leaf = path.substring(path.lastIndexOf('/') + 1);
        for (String candidate : List.of(path, leaf)) {
            MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(),
                    RenderingTestSupport.anonymousGet(SiteChromeFixture.PAGE_SERVLET,
                            "/" + blog.getHandle() + "/" + candidate));
            TestUtils.endSession(true);
            if (response.getStatus() == 200) {
                return response.getContentAsString();
            }
        }
        throw new AssertionError("neither " + path + " nor " + leaf + " rendered");
    }

    private static String nav(String body, String label) {
        Matcher nav = NAV.matcher(body);
        assertTrue(nav.find(), label + ": no nav block:\n" + body);
        return nav.group();
    }

    private static String sub(String nav, String label) {
        Matcher sub = SUB.matcher(nav);
        assertTrue(sub.find(), label + ": no dropdown:\n" + nav);
        return sub.group();
    }

    private static List<String> childLabels(String html) {
        List<String> labels = new ArrayList<>();
        Matcher item = CHILD_LINK.matcher(html);
        while (item.find()) {
            labels.add(item.group(3));
        }
        return labels;
    }

    private static List<String> childHrefs(String html) {
        List<String> hrefs = new ArrayList<>();
        Matcher item = CHILD_LINK.matcher(html);
        while (item.find()) {
            hrefs.add(item.group(1));
        }
        return hrefs;
    }

    private static int count(String text, String part) {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1)) {
            n++;
        }
        return n;
    }

    /** No unresolved Velocity reference or directive in a nav. */
    private static void assertNoLeak(String nav, String label) {
        assertFalse(nav.contains("$"), label + ": a Velocity reference leaked:\n" + nav);
        assertFalse(nav.contains("#"), label + ": a Velocity directive leaked:\n" + nav);
    }
}
