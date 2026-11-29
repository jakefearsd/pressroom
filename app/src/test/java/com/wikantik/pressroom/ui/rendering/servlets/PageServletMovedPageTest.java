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

import jakarta.servlet.RequestDispatcher;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.WeblogRedirect;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;
import com.wikantik.pressroom.ui.rendering.util.cache.RenderCache;
import com.wikantik.pressroom.ui.rendering.util.cache.RenderCaches;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Moves answer 301 by the last segment (spec 2026-11-28-sites-phase6-page-hierarchy,
 * "Old addresses keep working"; criteria 2, 4 and 5): at the page servlet's
 * {@code selectTemplate == null} exit, after the redirect rules have had their
 * chance, a request whose last segment is a published page with another path
 * answers 301 to that page's address plus the original query string. Never cached,
 * never served. At the root context and under {@code /pressroom}.
 */
class PageServletMovedPageTest {

    private static final String SERVLET = "/pressroom-ui/rendering/page";
    private static final String ABSOLUTE_HOST = "http://moved.example.com";

    private String handle;
    private User user;
    private Weblog weblog;
    private String previousRelative;
    private String previousAbsolute;
    private String ctx = "/pressroom";

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        clearCaches();
        previousRelative = WebloggerRuntimeConfig.getRelativeContextURL();
        previousAbsolute = WebloggerRuntimeConfig.getAbsoluteContextURL();
        context("/pressroom");
        handle = "movedpage" + Long.toString(System.nanoTime(), 36);
        user = TestUtils.setupUser(handle + "user");
        weblog = TestUtils.setupWeblog(handle, user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        WebloggerRuntimeConfig.setRelativeContextURL(previousRelative);
        WebloggerRuntimeConfig.setAbsoluteContextURL(previousAbsolute);
        TestUtils.endSession(false);
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
        TestUtils.weblogger().getVirtualHostRegistry().invalidate();
        clearCaches();
    }

    private static void clearCaches() {
        RenderingTestSupport.clearRenderCaches();
        RenderCaches.forPage(false).clear();
        RenderCaches.forPage(true).clear();
    }

    private void context(String contextPath) {
        ctx = contextPath;
        WebloggerRuntimeConfig.setRelativeContextURL(contextPath);
        WebloggerRuntimeConfig.setAbsoluteContextURL(ABSOLUTE_HOST + contextPath);
    }

    private static WeblogPageManager pages() {
        return TestUtils.weblogger().getWeblogPageManager();
    }

    private WeblogPage save(String slug, WeblogPage parent, WeblogPage.PubStatus status) throws Exception {
        WeblogPage page = pages().getPageBySlug(TestUtils.getManagedWebsite(weblog), slug);
        if (page == null) {
            page = new WeblogPage();
            page.setWeblog(TestUtils.getManagedWebsite(weblog));
            page.setSlug(slug);
            page.setTitle("Title " + slug);
            page.setContent("Body of " + slug);
        }
        page.setStatus(status);
        page.setParent(parent == null ? null : pages().getPage(parent.getId()));
        pages().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        settle();
        return pages().getPage(page.getId());
    }

    private WeblogPage save(String slug, WeblogPage parent) throws Exception {
        return save(slug, parent, WeblogPage.PubStatus.PUBLISHED);
    }

    /** Waits for the clock to pass the weblog's stamp, so an entry cached now is newer than the last change. */
    private void settle() throws Exception {
        long stamped = TestUtils.getManagedWebsite(weblog).getLastModified().getTime();
        TestUtils.endSession(true);
        while (System.currentTimeMillis() <= stamped) {
            Thread.onSpinWait();
        }
    }

    /** A cacheable anonymous GET of {@code /<handle><path>} at the current context. */
    private MockHttpServletRequest request(String path) {
        String pathInfo = "/" + handle + path;
        MockHttpServletRequest request = new MockHttpServletRequest("GET", ctx + SERVLET + pathInfo);
        request.setContextPath(ctx);
        request.setServletPath(SERVLET);
        request.setPathInfo(pathInfo);
        return request;
    }

    private MockHttpServletResponse get(String path) throws Exception {
        return RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request(path));
    }

    private String address(String path) {
        return ABSOLUTE_HOST + ctx + "/" + handle + path;
    }

    private WeblogPage photographyUnderServices() throws Exception {
        return save("photography", save("services", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void oldTopLevelAnswers301ToNestedWithQuery(String contextPath) throws Exception {
        context(contextPath);
        photographyUnderServices();
        MockHttpServletRequest request = request("/photography");
        request.setQueryString("utm_source=feed&x=1");

        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request);

        assertEquals(301, response.getStatus());
        assertEquals(address("/services/photography") + "?utm_source=feed&x=1", response.getHeader("Location"));
        assertEquals(200, get("/services/photography").getStatus());
    }

    /** Inside the mapper's forward the reader's query lives in the forward attributes. */
    @Test
    void theQueryIsTheReadersOwnInsideAForward() throws Exception {
        photographyUnderServices();
        MockHttpServletRequest request = request("/photography");
        request.setAttribute(RequestDispatcher.FORWARD_REQUEST_URI, ctx + "/" + handle + "/photography");
        request.setAttribute(RequestDispatcher.FORWARD_QUERY_STRING, "ref=old");

        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request);

        assertEquals(301, response.getStatus());
        assertEquals(address("/services/photography") + "?ref=old", response.getHeader("Location"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void nestedAnswers301ToTopLevelAfterMoveBack(String contextPath) throws Exception {
        context(contextPath);
        photographyUnderServices();
        save("photography", null);

        MockHttpServletResponse response = get("/services/photography");

        assertEquals(301, response.getStatus());
        assertEquals(address("/photography"), response.getHeader("Location"));
        assertEquals(200, get("/photography").getStatus());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void wrongParentAnswers301AndIsNeverCachedOrServed(String contextPath) throws Exception {
        context(contextPath);
        photographyUnderServices();
        save("x", null);

        MockHttpServletResponse first = get("/x/photography");
        assertEquals(301, first.getStatus());
        assertEquals(address("/services/photography"), first.getHeader("Location"));
        assertEquals("", first.getContentAsString(), "nothing of the page is served");

        MockHttpServletResponse real = get("/services/photography");
        assertEquals(200, real.getStatus());
        assertTrue(real.getContentAsString().contains("Body of photography"));

        MockHttpServletResponse again = get("/x/photography");
        assertEquals(301, again.getStatus(), "the real address's cached bytes never answer the wrong one");
        assertFalse(again.getContentAsString().contains("Body of photography"));
        assertNull(cached("/x/photography"), "a mismatch is never written to the cache");
    }

    @Test
    void unknownSecondSegment404() throws Exception {
        save("services", null);

        assertEquals(404, get("/services/nope").getStatus());
    }

    /** {@code /nope/services} names a published page by its last segment: a 301 to its address. */
    @Test
    void aTopLevelPageAskedForUnderAParentAnswers301ToItsAddress() throws Exception {
        save("services", null);

        MockHttpServletResponse response = get("/nope/services");

        assertEquals(301, response.getStatus());
        assertEquals(address("/services"), response.getHeader("Location"));
    }

    /** A draft holds its slug but has no address: its old one is a 404, never a 301 that reveals the new one. */
    @Test
    void aDraftAtAnOldAddressIs404() throws Exception {
        save("photography", save("services", null), WeblogPage.PubStatus.DRAFT);

        assertEquals(404, get("/photography").getStatus());
        assertEquals(404, get("/services/photography").getStatus());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void matchingRuleWins301OverInferred(String contextPath) throws Exception {
        context(contextPath);
        photographyUnderServices();
        save("about", null);
        WeblogRedirect rule = new WeblogRedirect();
        rule.setWeblog(TestUtils.getManagedWebsite(weblog));
        rule.setSourcePath("/photography");
        rule.setTargetPath("/about");
        rule.setOrigin(WeblogRedirect.Origin.MANUAL);
        TestUtils.weblogger().getWeblogRedirectManager().saveRedirect(rule);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);

        MockHttpServletResponse response = get("/photography");

        assertEquals(301, response.getStatus());
        assertEquals(address("/about"), response.getHeader("Location"), "an owner's rule wins over the inferred 301");
    }

    @Test
    void the301IsNeverCached() throws Exception {
        WeblogPage photography = photographyUnderServices();

        assertEquals(301, get("/photography").getStatus());
        assertNull(cached("/photography"), "a 301 is never written to the cache");
        assertEquals(301, get("/photography").getStatus());

        save(photography.getSlug(), null);
        assertEquals(200, get("/photography").getStatus(), "moved back: the old address serves again");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void onACustomDomainThe301IsTheDomainAddress(String contextPath) throws Exception {
        context(contextPath);
        photographyUnderServices();
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setCustomDomain(handle + ".example.org");
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);

        MockHttpServletResponse response = get("/photography");

        assertEquals(301, response.getStatus());
        assertEquals("https://" + handle + ".example.org" + contextPath + "/services/photography",
                response.getHeader("Location"));
    }

    /**
     * A localised old address answers the page's served address, with no locale: multi-locale weblogs are
     * gone, so {@code <root>/de/services/photography} is a locale view no weblog serves (a 404), and putting
     * the reader's locale back would 301 them onto it. Characterisation: the whole-phase review asked for the
     * locale to be kept; the test written for that failed on its own 404 assertion, so it pins this instead.
     */
    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void aLocalisedOldAddressAnswersTheServedAddressWithoutTheLocale(String contextPath) throws Exception {
        context(contextPath);
        photographyUnderServices();
        save("x", null);

        assertEquals(404, get("/de/services/photography").getStatus(), "a locale view is never served");

        MockHttpServletRequest request = request("/de/photography");
        request.setQueryString("ref=old");
        MockHttpServletResponse old = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request);
        assertEquals(301, old.getStatus());
        assertEquals(address("/services/photography") + "?ref=old", old.getHeader("Location"));
        assertEquals(200, get("/services/photography").getStatus(), "where it lands serves");

        MockHttpServletResponse wrongParent = get("/de/x/photography");
        assertEquals(301, wrongParent.getStatus());
        assertEquals(address("/services/photography"), wrongParent.getHeader("Location"));
    }

    /** What the weblog's page cache holds for that path, whatever its age, or null. */
    private Object cached(String path) throws Exception {
        String key = RenderCaches.forPage(false).generateKey(
                new WeblogPageRequest(TestUtils.weblogger(), request(path)));
        return RenderCaches.forPage(false).get(key, new RenderCache.Basis(0L, 0L));
    }
}
