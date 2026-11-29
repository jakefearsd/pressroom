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
package com.wikantik.pressroom.it;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.codeborne.selenide.CollectionCondition;
import com.wikantik.pressroom.it.support.AdminToken;
import com.wikantik.pressroom.it.support.BrowserHealth;
import com.wikantik.pressroom.it.support.Editor;
import com.wikantik.pressroom.it.support.PagesMediaApp;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.codeborne.selenide.Condition.attribute;
import static com.codeborne.selenide.Condition.cssClass;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.$$;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sites phase 6 (page hierarchy), end to end against the packaged WAR, at whichever context path the run
 * was started with (the suite runs at {@code /} and at {@code -Dit.context.path=pressroom}; every address
 * here is derived from {@link #baseUrl()}, never written out).
 *
 * <ul>
 *   <li>A parent and a child made in the React editor: the parent select and the address it shows, the
 *       Pages tree, the nested address (criterion 1), the old top-level address 301 with its query
 *       (criterion 2), a wrong parent 301, a trailing slash and an unknown child 404 (criterion 5),
 *       crumbs and the dropdown on the child, {@code [subpages]} on the parent, the sitemap's nested
 *       {@code loc} (criterion 15); moving the child to the top level and back, and renaming the parent
 *       (criteria 2 and 3).</li>
 *   <li>A trashed parent leaves its child served and out of the nav; restored and republished it comes
 *       back; deleted for good, the child moves to the top level and its old address 301s (criterion 10).</li>
 *   <li>A nested page on its blog's custom domain, and a nested site page on the site host (criterion 1).</li>
 *   <li>A nested page as the blog's front page, and a child of the front page (criterion 9).</li>
 * </ul>
 *
 * <p>Written after Tasks 1 to 6 built the behaviour, so the watch-it-fail step was a deliberate mutation
 * (task 7 report): with the nested forward disabled in {@code WeblogRequestMapper} (the {@code PAGE_PATH}
 * target answered as a decline) every nested-address assertion failed with a 404.
 *
 * <p>Statuses are read over plain HTTP with redirects off (the 301 and its {@code Location} are the
 * assertion); the browser opens only pages that answer 200, so {@code BrowserHealth} sees no deliberate
 * error. Every weblog here is this class's own; the site-space pages carry a nonce, are made in the editor
 * (the API offers the site space to a session only, never to a token) and are deleted for good in a
 * {@code finally}. Creating weblogs, the class holds {@link PressroomIT#GLOBAL_CONFIG} for READ.
 */
@ResourceLock(value = PressroomIT.GLOBAL_CONFIG, mode = ResourceAccessMode.READ)
class PageHierarchyIT extends PressroomIT {

    static final String SITE_SPACE = "site-space";

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final HttpClient NO_FOLLOW = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    /**
     * Criteria 1, 2, 3, 5 and 15 through the screens an owner uses: the parent is chosen in the page
     * editor's select, and the moves and the rename are editor saves.
     */
    @Test
    void aChildMadeInTheEditorLivesUnderItsParentAndItsOldAddressesFollowIt() throws Exception {
        loginAsAdmin();
        String handle = "hierit" + nonce();
        String blog = baseUrl() + "/" + handle;
        createWeblogOnTheReactScreen(handle, "Hierarchy " + handle, "journal");

        createPageInTheEditor(handle, "services", "Services", "What we do.\n\n[subpages]", null, null);
        createPageInTheEditor(handle, "photography", "Photography", "Weddings and families.", "Services", "services");

        // --- the Pages screen shows the tree --------------------------------------------------
        openPath(PagesMediaApp.pages(handle));
        PagesMediaApp.awaitPagesList();
        $$("tr.page-row").shouldHave(CollectionCondition.attributes("data-page-slug", "services", "photography"));
        $("tr[data-page-slug='services']").shouldHave(attribute("data-page-depth", "0"));
        $("tr[data-page-slug='photography']").shouldHave(attribute("data-page-depth", "1"), cssClass("page-child"));
        String listed = $("tr[data-page-slug='photography'] td.data a").getAttribute("href");
        assertEquals(blog + "/services/photography", listed, "the Pages screen links the child where it lives");

        // --- addresses ---------------------------------------------------------------------------
        assertStatus(200, blog + "/services/photography");
        assertMoved(blog + "/photography?from=old", blog + "/services/photography?from=old");
        assertMoved(blog + "/elsewhere/photography", blog + "/services/photography");
        assertStatus(404, blog + "/services/photography/");
        assertStatus(404, blog + "/services/nope");

        String sitemap = getAnonymously(baseUrl() + "/sitemap-" + handle + ".xml");
        assertTrue(sitemap.contains("<loc>" + blog + "/services/photography</loc>"),
                "the blog's sitemap lists the child at its nested address, got: " + truncate(sitemap));

        // --- what a reader sees -------------------------------------------------------------------
        logout();
        openPath("/" + handle + "/services/photography");
        $$("nav.page-trail li").last().shouldHave(text("Photography"));
        $("nav.page-trail li:last-child [aria-current='page']").shouldHave(text("Photography"));
        $$("nav.page-trail li a").findBy(text("Services")).shouldHave(attribute("href", blog + "/services"));
        $$("nav.page-trail li a").findBy(text("Hierarchy " + handle)).should(exist);
        assertEquals(1L, ((Number) com.codeborne.selenide.Selenide.executeJavaScript(
                "return Array.from(document.querySelectorAll(\"script[type='application/ld+json']\"))"
                        + ".filter(s => s.textContent.indexOf('BreadcrumbList') >= 0).length;")).longValue(),
                "a child page carries exactly one BreadcrumbList");
        $("li.page-nav-item.has-sub > a").shouldHave(text("Services"));
        $$("li.has-sub details.nav-sub a").shouldHave(CollectionCondition.texts("Photography"));
        assertNoBrowserErrors();

        openPath("/" + handle + "/services");
        $$(".pb-subpages a.pb-subpage-title").shouldHave(CollectionCondition.texts("Photography"));
        $(".pb-subpages a.pb-subpage-title").shouldHave(attribute("href", blog + "/services/photography"));
        $$("nav.page-trail").shouldHave(CollectionCondition.size(0));
        assertNoBrowserErrors();

        // --- move the child to the top level, then back --------------------------------------------
        loginAsAdmin();
        openPageInTheEditor(handle, "photography");
        $("#page_bean_parent").selectOptionByValue("");
        $("#page_parent_address").shouldHave(text(blog + "/photography"));
        savePage();
        assertStatus(200, blog + "/photography");
        assertMoved(blog + "/services/photography", blog + "/photography");

        openPageInTheEditor(handle, "photography");
        $("#page_bean_parent").selectOption("Services");
        savePage();
        assertStatus(200, blog + "/services/photography");
        assertMoved(blog + "/photography", blog + "/services/photography");

        // --- rename the parent: it mints its own rule, the child follows by its last segment ---------
        openPageInTheEditor(handle, "services");
        replaceText($("#page_bean_slug"), "work");
        savePage();
        assertStatus(200, blog + "/work/photography");
        assertMoved(blog + "/services", blog + "/work");
        assertMoved(blog + "/services/photography", blog + "/work/photography");
        logout();
    }

    /** Criterion 10: the lifecycle of a parent, seen on the Pages screen and by a reader. */
    @Test
    void aTrashedParentLeavesItsChildServedAndADeletedParentMovesItUp() throws Exception {
        String handle = "hiertrash" + nonce();
        String blog = baseUrl() + "/" + handle;
        String childId;
        String parentId;
        try (AdminToken token = AdminToken.mint("PageHierarchyIT trash", "ADMIN", null)) {
            createWeblog(token, handle, "journal");
            parentId = createPage(token, handle, "Section", "section", null);
            childId = createPage(token, handle, "Leaf", "leaf", parentId);
            createPage(token, handle, "About", "about", null);

            // --- trash the parent on the Pages screen: the prompt names the child's fate ----------
            loginAsAdmin();
            openPath(PagesMediaApp.pages(handle));
            PagesMediaApp.awaitPagesList();
            $("tr[data-page-slug='section'] button.page-delete-btn").click();
            PagesMediaApp.dialog().shouldHave(text("1 subpage stays published at its address"));
            PagesMediaApp.confirmDialog();
            $$("tr[data-page-slug='section']").shouldHave(CollectionCondition.size(0));
            $("tr[data-page-slug='leaf']").shouldHave(attribute("data-page-depth", "0"));
            $("tr[data-page-slug='leaf'] .page-tree-mark").shouldHave(text("Parent in trash"));

            assertStatus(200, blog + "/section/leaf");
            assertTrue(getAnonymously(baseUrl() + "/sitemap-" + handle + ".xml")
                            .contains("<loc>" + blog + "/section/leaf</loc>"),
                    "a published child of a trashed parent stays in the sitemap");
            logout();
            openPath("/" + handle + "/section/leaf");
            $$("nav.page-trail li").last().shouldHave(text("Leaf"));
            $$("nav.page-trail li").findBy(text("Section")).shouldNot(exist);
            $$("details.nav-sub").shouldHave(CollectionCondition.size(0));
            $$("li.page-nav-item a").findBy(text("Leaf")).shouldNot(exist);
            $$("li.page-nav-item a").findBy(text("About")).should(exist);
            assertNoBrowserErrors();

            // --- restore (a draft: the Pages screen marks the child), then republish --------------
            loginAsAdmin();
            openPath(PagesMediaApp.pagesTrash(handle));
            $("tr.trashed-page-row[data-page-slug='section'] button.page-restore-btn").should(exist).click();
            $("#messages").shouldHave(text("draft"));
            openPath(PagesMediaApp.pages(handle));
            PagesMediaApp.awaitPagesList();
            $("tr[data-page-slug='leaf']").shouldHave(attribute("data-page-depth", "1"));
            $("tr[data-page-slug='leaf'] .page-tree-mark").shouldHave(text("Parent is not published"));
            api(token, "PATCH", "/api/v1/weblogs/" + handle + "/pages/" + parentId,
                    Map.of("status", "PUBLISHED"), 200);
            logout();
            openPath("/" + handle + "/section/leaf");
            $$("nav.page-trail li a").findBy(text("Section")).should(exist);
            $$("li.has-sub details.nav-sub a").shouldHave(CollectionCondition.texts("Leaf"));
            assertNoBrowserErrors();

            // --- delete the parent for good: the child moves up and its old address follows -------
            api(token, "DELETE", "/api/v1/weblogs/" + handle + "/pages/" + parentId, null, 204);
            loginAsAdmin();
            deletePageForeverFromTrash(handle, "section");
            JsonNode leaf = api(token, "GET", "/api/v1/weblogs/" + handle + "/pages/" + childId, null, 200);
            assertTrue(leaf.path("parent").isMissingNode(), "the child is top level now: " + leaf);
            assertEquals("leaf", leaf.path("path").asString(null), "its path is its slug: " + leaf);
            openPath(PagesMediaApp.pages(handle));
            PagesMediaApp.awaitPagesList();
            $("tr[data-page-slug='leaf']").shouldHave(attribute("data-page-depth", "0"));
            $$("tr[data-page-slug='leaf'] .page-tree-mark").shouldHave(CollectionCondition.size(0));
            logout();
            assertStatus(200, blog + "/leaf");
            assertMoved(blog + "/section/leaf", blog + "/leaf");
        }
    }

    /** Criterion 1 off the main host: a blog's custom domain, and the site space on the site host. */
    @Test
    void aNestedPageAnswersOnItsCustomDomainAndANestedSitePageOnTheSiteHost() throws Exception {
        String nonce = nonce();
        String handle = "hiervhost" + nonce;
        String domain = "hier" + nonce + ".example.com";
        String parentSlug = "guides" + nonce;
        String childSlug = "berlin" + nonce;
        try (AdminToken token = AdminToken.mint("PageHierarchyIT hosts", "ADMIN", null)) {
            createWeblog(token, handle, "journal");
            api(token, "PATCH", "/api/v1/weblogs/" + handle,
                    Map.of("customDomain", domain), 200);
            String services = createPage(token, handle, "Services", "services", null);
            createPage(token, handle, "Photography", "photography", services);

            HttpResponse<String> nested = getOnHost("/services/photography", domain);
            assertEquals(200, nested.statusCode(), "the nested address answers on the custom domain");
            assertTrue(nested.body().contains("Photography"), "and renders the child");
            HttpResponse<String> old = getOnHost("/photography?from=old", domain);
            assertEquals(301, old.statusCode(), "the old address answers 301 on the custom domain");
            assertEquals("https://" + domain + contextPath() + "/services/photography?from=old",
                    old.headers().firstValue("Location").orElse(""));

            // The site space is offered to an interactive session only, never to a token: made in the editor.
            loginAsAdmin();
            try {
                createPageInTheEditor(SITE_SPACE, parentSlug, "Guides " + nonce, "The guides.", null, null);
                createPageInTheEditor(SITE_SPACE, childSlug, "Berlin " + nonce, "Berlin.", "Guides " + nonce, parentSlug);
                String site = baseUrl() + "/" + parentSlug + "/" + childSlug;
                HttpResponse<String> sitePage = get(site);
                assertEquals(200, sitePage.statusCode(), "a nested site page answers on the site host");
                assertTrue(sitePage.body().contains("Berlin " + nonce), "and renders the child");
                assertStatus(404, baseUrl() + "/site-space/" + parentSlug + "/" + childSlug);
                assertMoved(baseUrl() + "/" + childSlug, site);
                assertMoved(baseUrl() + "/nowhere" + nonce + "/" + childSlug, site);
            } finally {
                removeSitePages(childSlug, parentSlug);
                logout();
            }
        }
    }

    /** Criterion 9: a nested page may be the blog's front page, and the front page may be a parent. */
    @Test
    void aNestedPageCanBeTheFrontPageAndTheFrontPageCanBeAParent() throws Exception {
        String handle = "hierfront" + nonce();
        String blog = baseUrl() + "/" + handle;
        try (AdminToken token = AdminToken.mint("PageHierarchyIT front", "ADMIN", null)) {
            createWeblog(token, handle, "journal");
            String home = createPage(token, handle, "Home page", "home", null);
            String start = createPage(token, handle, "Start here", "start", home);

            api(token, "PATCH", "/api/v1/weblogs/" + handle, Map.of("frontPage", start), 200);
            HttpResponse<String> root = get(blog + "/");
            assertEquals(200, root.statusCode(), "the root renders the nested front page, with no redirect loop");
            assertTrue(root.body().contains("Start here"), "the root is the nested front page");
            assertStatus(200, blog + "/home/start");

            api(token, "PATCH", "/api/v1/weblogs/" + handle, Map.of("frontPage", home), 200);
            HttpResponse<String> parentRoot = get(blog + "/");
            assertEquals(200, parentRoot.statusCode());
            assertTrue(parentRoot.body().contains("Home page"), "the root is the front page that is a parent");
            HttpResponse<String> child = get(blog + "/home/start");
            assertEquals(200, child.statusCode(), "a child of the front page lives at /home/<child>");
            assertTrue(child.body().contains("Start here"), "and renders the child");
        }
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Makes a page in the React editor, published, under the parent with this title when one is named, and
     * checks the address the editor shows for it. Needs a signed-in admin.
     */
    static void createPageInTheEditor(String handle, String slug, String title, String text, String parentTitle,
            String parentSlug) {
        open(PagesMediaApp.newPage(handle));
        PagesMediaApp.awaitPageEditor();
        $("#page_bean_slug").setValue(slug);
        $("#page_bean_title").setValue(title);
        Editor.setText(text);
        if (parentTitle != null) {
            $$("#page_bean_parent option").findBy(text(parentTitle)).should(exist);
            $("#page_bean_parent").selectOption(parentTitle);
            $("#page_parent_address").shouldHave(text((SITE_SPACE.equals(handle) ? "" : "/" + handle)
                    + "/" + parentSlug + "/" + slug));
        }
        $("#page_bean_status").selectOptionByValue("PUBLISHED");
        savePage();
    }

    private void openPageInTheEditor(String handle, String slug) {
        openPath(PagesMediaApp.pages(handle));
        PagesMediaApp.awaitPagesList();
        $("tr[data-page-slug='" + slug + "'] .page-title-cell a").should(exist).click();
        PagesMediaApp.awaitPageEditor();
    }

    /**
     * Trashes, then deletes for good, the site pages with these slugs (children first: a parent's trash
     * prompt differs), if they are there. The site space outlives every test. Needs a signed-in admin.
     */
    static void removeSitePages(String... slugs) {
        for (String slug : slugs) {
            open(PagesMediaApp.pages(SITE_SPACE));
            PagesMediaApp.awaitPagesList();
            String row = "tr[data-page-slug='" + slug + "']";
            if (!$$(row).isEmpty()) {
                $(row + " button.page-delete-btn").click();
                PagesMediaApp.confirmDialog();
                $$(row).shouldHave(CollectionCondition.size(0));
            }
            open(PagesMediaApp.pagesTrash(SITE_SPACE));
            $("#pages-trash-list-marker table, #pages-trash-list-marker .empty-state").should(exist);
            String trashed = "tr.trashed-page-row[data-page-slug='" + slug + "']";
            if (!$$(trashed).isEmpty()) {
                $(trashed + " button.page-delete-forever-btn").click();
                PagesMediaApp.confirmDialog();
                $$(trashed).shouldHave(CollectionCondition.size(0));
            }
        }
    }

    private static void open(String path) {
        com.codeborne.selenide.Selenide.open(baseUrl() + path);
        BrowserHealth.current().settle();
    }

    static void savePage() {
        PagesMediaApp.savePage();
        BrowserHealth.current().settle();
    }

    private static void assertNoBrowserErrors() {
        BrowserHealth.current().assertNoBrokenResources();
        BrowserHealth.current().assertNoFailedRequests();
    }

    private static void createWeblog(AdminToken token, String handle, String theme) throws Exception {
        api(token, "POST", "/api/v1/weblogs",
                Map.of("handle", handle, "name", "Hierarchy " + handle, "theme", theme), 201);
    }

    /** A published page; returns its id. */
    private static String createPage(AdminToken token, String handle, String title, String slug, String parent)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("slug", slug);
        body.put("text", "The " + title + " page.");
        body.put("status", "PUBLISHED");
        if (parent != null) {
            body.put("parent", parent);
        }
        JsonNode created = api(token, "POST", "/api/v1/weblogs/" + handle + "/pages", body, 201);
        return created.path("id").asString(null);
    }

    /** One API call as the token; the body is sent as JSON when there is one, and the answer read when there is one. */
    private static JsonNode api(AdminToken token, String method, String path, Map<String, Object> body, int expected)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl() + path))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token.raw());
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        }
        HttpResponse<String> response = NO_FOLLOW.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(expected, response.statusCode(), method + " " + path + ": " + response.body());
        return response.body().isBlank() ? JSON.missingNode() : JSON.readTree(response.body());
    }

    private static HttpResponse<String> get(String url) throws Exception {
        return NO_FOLLOW.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** A GET of {@code path} below the context, sent with another Host (the run allows the header). */
    private static HttpResponse<String> getOnHost(String path, String host) throws Exception {
        return NO_FOLLOW.send(HttpRequest.newBuilder(URI.create(baseUrl() + path))
                .timeout(Duration.ofSeconds(20)).header("Host", host).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void assertStatus(int expected, String url) throws Exception {
        assertEquals(expected, get(url).statusCode(), "GET " + url);
    }

    private static void assertMoved(String from, String to) throws Exception {
        HttpResponse<String> response = get(from);
        assertEquals(301, response.statusCode(), "GET " + from + " must answer 301");
        assertEquals(to, response.headers().firstValue("Location").orElse(""), "GET " + from + " must move to");
    }

    private static String truncate(String text) {
        String flat = text.replaceAll("\\s+", " ").trim();
        return flat.length() <= 600 ? flat : flat.substring(0, 600) + "...";
    }

    private static String nonce() {
        return Long.toString(System.nanoTime(), 36);
    }
}
