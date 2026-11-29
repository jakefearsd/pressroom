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

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;
import com.wikantik.pressroom.ui.rendering.util.cache.RenderCache;
import com.wikantik.pressroom.ui.rendering.util.cache.RenderCaches;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Rendered pages expire only through {@code weblog.lastModified}
 * (spec 2026-11-28-sites-phase6-page-hierarchy, "Cache expiry"; criterion 17): with the
 * page cache genuinely in play, setting or clearing a parent, renaming, trashing,
 * restoring and deleting a page each change the next render of a cached page that
 * shows its address, and a nested page's own address is cached under its path.
 *
 * <p>Characterisation of the expiry side: green on first run, because every one of
 * these changes goes through {@code savePage}/{@code removePage} (task 1). Pinned so a
 * later change that moves an address some other way is caught.
 */
class PageHierarchyCacheTest {

    private static final String SERVLET = "/pressroom-ui/rendering/page";

    private String handle;
    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        clearCaches();
        handle = "hiercache" + Long.toString(System.nanoTime(), 36);
        user = TestUtils.setupUser(handle + "user");
        weblog = TestUtils.setupWeblog(handle, user);
        TestUtils.endSession(true);
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setEditorTheme("journal");
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        settle();
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
        clearCaches();
    }

    private static void clearCaches() {
        RenderingTestSupport.clearRenderCaches();
        RenderCaches.forPage(false).clear();
        RenderCaches.forPage(true).clear();
    }

    private static WeblogPageManager pages() {
        return TestUtils.weblogger().getWeblogPageManager();
    }

    private void settle() throws Exception {
        long stamped = TestUtils.getManagedWebsite(weblog).getLastModified().getTime();
        TestUtils.endSession(true);
        while (System.currentTimeMillis() <= stamped) {
            Thread.onSpinWait();
        }
    }

    private WeblogPage save(String slug, WeblogPage parent) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(weblog));
        page.setSlug(slug);
        page.setTitle("Title " + slug);
        page.setContent("Body of " + slug);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        page.setShowInNav(true);
        page.setParent(parent == null ? null : pages().getPage(parent.getId()));
        pages().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        settle();
        return pages().getPage(page.getId());
    }

    /** Applies {@code change} to the stored page and saves it the way every screen does. */
    private void change(WeblogPage page, java.util.function.Consumer<WeblogPage> change) throws Exception {
        WeblogPage stored = pages().getPage(page.getId());
        change.accept(stored);
        pages().savePage(stored);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        settle();
    }

    private MockHttpServletRequest request(String path) {
        String pathInfo = "/" + handle + path;
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom" + SERVLET + pathInfo);
        request.setContextPath("/pressroom");
        request.setServletPath(SERVLET);
        request.setPathInfo(pathInfo);
        return request;
    }

    /** Renders {@code path} through the cache, twice, and checks the second came from the cache. */
    private String cachedRender(String path) throws Exception {
        MockHttpServletResponse first = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request(path));
        assertEquals(200, first.getStatus(), path);
        String key = RenderCaches.forPage(false).generateKey(
                new WeblogPageRequest(TestUtils.weblogger(), request(path)));
        assertNotNull(RenderCaches.forPage(false).get(key, new RenderCache.Basis(0L, 0L)), "cached: " + key);
        MockHttpServletResponse second = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request(path));
        assertEquals(first.getContentAsString(), second.getContentAsString());
        return second.getContentAsString();
    }

    private String link(String path) {
        return "href=\"/pressroom/" + handle + path + "\"";
    }

    @Test
    void everyAddressChangeChangesTheNextRenderOfACachedPage() throws Exception {
        WeblogPage services = save("services", null);
        WeblogPage photography = save("photography", null);
        assertTrue(cachedRender("/").contains(link("/photography")), "the nav links the top-level page");

        WeblogPage parent = pages().getPage(services.getId());
        change(photography, p -> p.setParent(parent));
        assertFalse(cachedRender("/").contains(link("/photography")), "parent set: the old address is gone");

        change(photography, p -> p.setParent(null));
        assertTrue(cachedRender("/").contains(link("/photography")), "parent cleared: back at the top level");

        change(photography, p -> p.setSlug("photos"));
        String renamed = cachedRender("/");
        assertTrue(renamed.contains(link("/photos")), "renamed");
        assertFalse(renamed.contains(link("/photography")));

        pages().trashPage(pages().getPage(photography.getId()));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        settle();
        assertFalse(cachedRender("/").contains(link("/photos")), "trashed");

        pages().restorePage(pages().getPage(photography.getId()));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        settle();
        change(photography, p -> p.setStatus(WeblogPage.PubStatus.PUBLISHED));
        assertTrue(cachedRender("/").contains(link("/photos")), "restored and republished");

        pages().removePage(pages().getPage(photography.getId()));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        settle();
        assertFalse(cachedRender("/").contains(link("/photos")), "deleted for good");
    }

    /** A nested page's own address is cached under its path, and a renamed parent moves it. */
    @Test
    void aNestedPagesOwnAddressIsCachedAndARenamedParentMovesIt() throws Exception {
        WeblogPage services = save("services", null);
        save("photography", services);
        assertTrue(cachedRender("/services/photography").contains("Body of photography"));

        change(services, p -> p.setSlug("work"));

        MockHttpServletResponse old = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(),
                request("/services/photography"));
        assertEquals(301, old.getStatus(), "the cached bytes of the old address are never served");
        assertTrue(old.getHeader("Location").endsWith("/" + handle + "/work/photography"), old.getHeader("Location"));
        assertTrue(cachedRender("/work/photography").contains("Body of photography"));
    }
}
