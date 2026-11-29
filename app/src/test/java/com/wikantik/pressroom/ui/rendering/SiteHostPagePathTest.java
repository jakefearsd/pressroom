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

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Site pages under a parent on the site host (spec
 * 2026-11-28-sites-phase6-page-hierarchy, "Site host"; criteria 1, 5 and 10): after the
 * reserved-word, site-space-handle and blog checks, a path of up to two segments with
 * no trailing slash is offered to the site page lookup. The last segment must be a
 * PUBLISHED site page; its path matching is a forward, a mismatch a 301 to its
 * address, the front door's page a 301 to the root. At the root context and under
 * {@code /pressroom}.
 */
class SiteHostPagePathTest {

    private static final String SITE_PAGE = "/pressroom-ui/rendering/page/site-space/";
    private static final String ABSOLUTE_HOST = "http://sitehost.example.com";

    private User user;
    private Weblog blog;
    private Weblog site;
    private WeblogRequestMapper mapper;
    private String previousRelative;
    private String previousAbsolute;

    private static WebloggerProvider bootstrapped(Weblogger tier) {
        WebloggerProvider provider = mock(WebloggerProvider.class);
        when(provider.isBootstrapped()).thenReturn(true);
        when(provider.getWeblogger()).thenReturn(tier);
        return provider;
    }

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        previousRelative = WebloggerRuntimeConfig.getRelativeContextURL();
        previousAbsolute = WebloggerRuntimeConfig.getAbsoluteContextURL();
        user = TestUtils.setupUser("sitehostpathuser");
        blog = TestUtils.setupWeblog("sitehostpathblog", user);
        TestUtils.endSession(true);
        site = TestUtils.weblogger().getWeblogManager().getOrCreateSiteSpace(
                TestUtils.weblogger().getUserManager().getUserByUserName(user.getUserName()));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        mapper = new WeblogRequestMapper(bootstrapped(TestUtils.weblogger()), TestUtils.weblogger());
    }

    @AfterEach
    void tearDown() throws Exception {
        WebloggerRuntimeConfig.setRelativeContextURL(previousRelative);
        WebloggerRuntimeConfig.setAbsoluteContextURL(previousAbsolute);
        TestUtils.endSession(false);
        WeblogManager weblogs = TestUtils.weblogger().getWeblogManager();
        Weblog current = weblogs.getSiteSpace();
        if (current != null) {
            weblogs.removeWeblog(current);
            TestUtils.endSession(true);
        }
        TestUtils.teardownWeblog(blog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private static void context(String ctx) {
        WebloggerRuntimeConfig.setRelativeContextURL(ctx);
        WebloggerRuntimeConfig.setAbsoluteContextURL(ABSOLUTE_HOST + ctx);
    }

    private static WeblogPageManager pages() {
        return TestUtils.weblogger().getWeblogPageManager();
    }

    private WeblogPage save(String slug, WeblogPage parent, WeblogPage.PubStatus status) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(site));
        page.setSlug(slug);
        page.setTitle(slug);
        page.setContent("Body of " + slug);
        page.setStatus(status);
        page.setParent(parent == null ? null : pages().getPage(parent.getId()));
        pages().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        return pages().getPage(page.getId());
    }

    private WeblogPage save(String slug, WeblogPage parent) throws Exception {
        return save(slug, parent, WeblogPage.PubStatus.PUBLISHED);
    }

    private void guidesBerlin() throws Exception {
        save("berlin", save("guides", null));
    }

    private static MockHttpServletRequest get(String ctx, String uriAfterContext) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", ctx + uriAfterContext);
        request.setContextPath(ctx);
        return request;
    }

    private MockHttpServletResponse handled(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertTrue(mapper.handleRequest(request, response), request.getRequestURI());
        return response;
    }

    private void declined(String ctx, String uriAfterContext) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertFalse(mapper.handleRequest(get(ctx, uriAfterContext), response), uriAfterContext);
        assertNull(response.getForwardedUrl(), uriAfterContext);
        assertNull(response.getHeader("Location"), uriAfterContext);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void guidesBerlinForwardsToSiteSpacePath(String ctx) throws Exception {
        context(ctx);
        guidesBerlin();

        assertEquals(SITE_PAGE + "guides/berlin", handled(get(ctx, "/guides/berlin")).getForwardedUrl());
        assertEquals(SITE_PAGE + "guides", handled(get(ctx, "/guides")).getForwardedUrl(),
                "the parent keeps its own address");
    }

    @Test
    void segmentsAreForwardedAsTheyCame() throws Exception {
        save("münchen", save("city guides", null));

        assertEquals(SITE_PAGE + "city+guides/m%C3%BCnchen",
                handled(get("", "/city+guides/m%C3%BCnchen")).getForwardedUrl());
    }

    @Test
    void siteSpaceHandleFormStays404() throws Exception {
        guidesBerlin();

        declined("", "/" + Weblog.SITE_SPACE_HANDLE + "/guides/berlin");
        declined("/pressroom", "/" + Weblog.SITE_SPACE_HANDLE + "/guides/berlin");
    }

    @Test
    void blogHandleStillWins() throws Exception {
        save("berlin", save("sitehostpathblog-guides", null));

        assertEquals("/pressroom-ui/rendering/page/sitehostpathblog/berlin",
                handled(get("", "/sitehostpathblog/berlin")).getForwardedUrl(),
                "the blog's own page path, never the site page");
    }

    /** A segment no slug can be is declined before any page is looked up. */
    @ParameterizedTest
    @ValueSource(strings = {"/de/berlin", "/guides/de", "/guides/en_US", "/guides/entry", "/guides/Posts",
            "/guides/media", "/guides/+", "/guides/%zz"})
    void reservedOrLocaleSegmentNoQuery(String path) throws Exception {
        Weblogger tier = mock(Weblogger.class);
        WeblogManager weblogs = mock(WeblogManager.class);
        WeblogPageManager pageManager = mock(WeblogPageManager.class);
        when(tier.getWeblogManager()).thenReturn(weblogs);
        when(tier.getWeblogPageManager()).thenReturn(pageManager);
        when(weblogs.getSiteSpace()).thenReturn(site);
        WeblogRequestMapper mocked = new WeblogRequestMapper(bootstrapped(tier), tier);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(mocked.handleRequest(get("", path), response), path);
        verify(pageManager, never()).getPublishedPages(any());
        verify(weblogs, never()).getSiteSpace();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void mismatchedPath301ToAddress(String ctx) throws Exception {
        context(ctx);
        guidesBerlin();
        save("munich", null);

        MockHttpServletRequest wrongParent = get(ctx, "/x/berlin");
        wrongParent.setQueryString("ref=old");
        MockHttpServletResponse response = handled(wrongParent);
        assertEquals(301, response.getStatus());
        assertEquals(ABSOLUTE_HOST + ctx + "/guides/berlin?ref=old", response.getHeader("Location"));

        MockHttpServletResponse oldTopLevel = handled(get(ctx, "/berlin"));
        assertEquals(301, oldTopLevel.getStatus(), "the old top-level address of a moved site page");
        assertEquals(ABSOLUTE_HOST + ctx + "/guides/berlin", oldTopLevel.getHeader("Location"));

        MockHttpServletResponse topLevel = handled(get(ctx, "/guides/munich"));
        assertEquals(301, topLevel.getStatus());
        assertEquals(ABSOLUTE_HOST + ctx + "/munich", topLevel.getHeader("Location"));
        assertNull(topLevel.getForwardedUrl());
    }

    @Test
    void unpublishedLast404() throws Exception {
        save("berlin", save("guides", null), WeblogPage.PubStatus.DRAFT);

        declined("", "/guides/berlin");
        declined("", "/berlin");
        declined("", "/guides/nope");
    }

    @Test
    void trailingSlash404() throws Exception {
        guidesBerlin();

        declined("", "/guides/berlin/");
        declined("", "/guides/berlin/x");
    }

    @Test
    void publishedChildOfDraftParentServed() throws Exception {
        save("berlin", save("guides", null, WeblogPage.PubStatus.DRAFT));

        assertEquals(SITE_PAGE + "guides/berlin", handled(get("", "/guides/berlin")).getForwardedUrl());
        declined("", "/guides");
    }

    @Test
    void aPostIsNeverForwarded() throws Exception {
        guidesBerlin();
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(mapper.handleRequest(new MockHttpServletRequest("POST", "/guides/berlin"), response));
        assertNull(response.getForwardedUrl());
    }

    /** A lookup that throws declines, the 404 it would have been, never a 500. */
    @Test
    void aFailingLookupDeclines() throws Exception {
        Weblogger tier = mock(Weblogger.class);
        WeblogManager weblogs = mock(WeblogManager.class);
        when(tier.getWeblogManager()).thenReturn(weblogs);
        when(weblogs.getSiteSpace()).thenThrow(new IllegalStateException("tier gone"));
        WeblogRequestMapper broken = new WeblogRequestMapper(bootstrapped(tier), tier);

        assertFalse(broken.handleRequest(get("", "/guides/berlin"), new MockHttpServletResponse()));
    }
}
