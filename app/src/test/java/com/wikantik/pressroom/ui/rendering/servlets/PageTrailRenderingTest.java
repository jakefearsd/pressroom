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
package com.wikantik.pressroom.ui.rendering.servlets;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.WeblogTheme;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A child page's visible crumbs and BreadcrumbList on every shared theme and the fallback
 * template (sites phase 6, criterion 14): {@code nav.page-trail > ol}, every step but the last a
 * link and the last text with {@code aria-current="page"}, a hostile title escaped in the markup
 * and JSON-escaped in the ld+json, exactly one more ld+json block than the page had; and a
 * top-level page renders with neither. (Characterisation: a top-level page's output was diffed
 * byte for byte against the pre-change render of every theme, apart from the stylesheet's
 * cache stamp, when the macro went in; the macro is called on the line above the title so it
 * adds no whitespace.)
 */
class PageTrailRenderingTest {

    private static final String HANDLE = "pagetrailblog";
    private static final String HOSTILE = "Photo <script>\"& </script>";
    private static final Pattern LD_JSON = Pattern.compile(
            "<script type=\"application/ld\\+json\">(.*?)</script>", Pattern.DOTALL);

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        user = TestUtils.setupUser("pagetrailuser");
        weblog = TestUtils.setupWeblog(HANDLE, user);
        TestUtils.endSession(true);
        savePage("about", "About", null);
        WeblogPage services = savePage("services", "Services", null);
        savePage("photo", HOSTILE, services);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.weblogger().getWeblogPageManager().removePages(TestUtils.getManagedWebsite(weblog));
        TestUtils.endSession(true);
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void everyThemeAndTheFallbackShowTheCrumbsOfAChildPage() throws Exception {
        for (String theme : List.of("journal", "portfolio", "site", "travel", "frontpage", WeblogTheme.CUSTOM)) {
            switchTheme(theme);
            String child = render("photo");
            String where = theme + ":\n" + child;

            Matcher nav = Pattern.compile("<nav class=\"page-trail\" aria-label=\"([^\"]+)\">(.*?)</nav>",
                    Pattern.DOTALL).matcher(child);
            assertTrue(nav.find(), "no page-trail nav " + where);
            assertFalse(nav.find(), "one page-trail only " + where);
            nav.reset().find();
            assertFalse(nav.group(1).isBlank(), where);
            String list = nav.group(2);
            assertTrue(list.startsWith("<ol>") && list.endsWith("</ol>"), where);
            assertEquals(4, list.split("<li", -1).length - 1, "site front page, blog, parent, page " + where);
            assertTrue(list.contains("<li><a href=\"http://localhost:8080/pressroom/" + HANDLE + "/\">Test Weblog</a></li>"), where);
            assertTrue(list.contains(">Services</a></li>"), where);
            assertTrue(list.contains("<li><span aria-current=\"page\">Photo &lt;script&gt;&quot;&amp; &lt;/script&gt;</span></li>"),
                    where);
            assertEquals(1, list.split("aria-current", -1).length - 1, where);
            assertFalse(child.contains("<h1") && child.indexOf("<nav class=\"page-trail\"") > child.indexOf("<h1"),
                    "the trail sits above the title " + where);
            assertFalse(child.contains("Photo <script>"), "title escaped " + where);

            List<JsonNode> blocks = ldJson(child);
            JsonNode crumbs = blocks.stream().filter(b -> "BreadcrumbList".equals(b.path("@type").asString()))
                    .findFirst().orElseThrow(() -> new AssertionError("no BreadcrumbList " + where));
            JsonNode items = crumbs.path("itemListElement");
            assertEquals(List.of("Test Weblog", "Services", HOSTILE),
                    List.of(items.get(items.size() - 3).path("name").asString(),
                            items.get(items.size() - 2).path("name").asString(),
                            items.get(items.size() - 1).path("name").asString()), where);
            assertEquals(1, blocks.stream().filter(b -> "BreadcrumbList".equals(b.path("@type").asString())).count());
            assertFalse(child.contains("#show") || child.contains("$utils.") || child.contains("$model."), where);
            assertEquals(ldJson(render("about")).size() + 1, blocks.size(),
                    "one more ld+json block than a top-level page " + where);
        }
    }

    @Test
    void aTopLevelPageHasNeitherCrumbsNorBreadcrumbList() throws Exception {
        for (String theme : List.of("journal", "portfolio", "site", "travel", "frontpage", WeblogTheme.CUSTOM)) {
            switchTheme(theme);
            String about = render("about");

            assertFalse(about.contains("page-trail"), theme);
            assertFalse(about.contains("BreadcrumbList"), theme);
        }
    }

    private List<JsonNode> ldJson(String body) {
        List<JsonNode> blocks = new ArrayList<>();
        Matcher m = LD_JSON.matcher(body);
        while (m.find()) {
            blocks.add(new ObjectMapper().readTree(m.group(1)));
        }
        return blocks;
    }

    private WeblogPage savePage(String slug, String title, WeblogPage parent) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(weblog));
        page.setSlug(slug);
        page.setTitle(title);
        page.setContent("Body of " + slug);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        page.setParent(parent == null ? null
                : TestUtils.weblogger().getWeblogPageManager().getPage(parent.getId()));
        TestUtils.weblogger().getWeblogPageManager().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        return TestUtils.weblogger().getWeblogPageManager().getPage(page.getId());
    }

    /** The page at {@code slug}, following the one redirect a moved address answers with. */
    private String render(String slug) throws Exception {
        String path = "/" + HANDLE + "/" + slug;
        for (int hops = 0; hops < 2; hops++) {
            MockHttpServletRequest request = RenderingTestSupport.anonymousGet("/pressroom-ui/rendering/page", path);
            MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request);
            if (response.getStatus() == 200) {
                return response.getContentAsString();
            }
            assertEquals(301, response.getStatus(), "page must render for " + path);
            String location = response.getHeader("Location");
            path = location.substring(location.indexOf("/" + HANDLE + "/"));
        }
        throw new AssertionError("too many redirects for " + slug);
    }

    private void switchTheme(String themeName) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setEditorTheme(themeName);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }
}
