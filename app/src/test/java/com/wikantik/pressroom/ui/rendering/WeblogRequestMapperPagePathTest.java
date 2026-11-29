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

import java.util.LinkedHashMap;
import java.util.Map;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A nested page path through the mapper (spec 2026-11-28-sites-phase6-page-hierarchy,
 * "Resolving a request"; criteria 1, 5 and 6): an unknown context with exactly one
 * data segment is forwarded to the page servlet, context and data and locale kept, on
 * the main host and on a custom domain, at the root context and under
 * {@code /pressroom}. Deeper paths, a trailing slash and a POST keep their old
 * answers, and so does every existing route.
 */
class WeblogRequestMapperPagePathTest {

    private static final String PAGE = "/pressroom-ui/rendering/page/";
    private static final String HANDLE = "pathmapblog";
    private static final String DOMAIN = "pathmap.example.com";

    private User user;
    private Weblog weblog;
    private WeblogRequestMapper mapper;

    private static WebloggerProvider bootstrappedProvider() {
        Weblogger tier = TestUtils.weblogger();
        WebloggerProvider provider = mock(WebloggerProvider.class);
        when(provider.isBootstrapped()).thenReturn(true);
        when(provider.getWeblogger()).thenReturn(tier);
        return provider;
    }

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("pathmapuser");
        weblog = TestUtils.setupWeblog(HANDLE, user);
        TestUtils.endSession(true);
        mapper = new WeblogRequestMapper(bootstrappedProvider(), TestUtils.weblogger());
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
        TestUtils.weblogger().getVirtualHostRegistry().invalidate();
    }

    private void givenCustomDomain() throws Exception {
        Weblog stored = TestUtils.weblogger().getWeblogManager().getWeblogByHandle(HANDLE);
        stored.setCustomDomain(DOMAIN);
        TestUtils.weblogger().getWeblogManager().saveWeblog(stored);
        TestUtils.endSession(true);
        TestUtils.weblogger().getVirtualHostRegistry().invalidate();
    }

    private static MockHttpServletRequest at(String ctx, String method, String uriAfterContext) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, ctx + uriAfterContext);
        request.setContextPath(ctx);
        return request;
    }

    private static MockHttpServletRequest onDomain(String ctx, String method, String uriAfterContext) {
        MockHttpServletRequest request = at(ctx, method, uriAfterContext);
        request.addHeader("Host", DOMAIN);
        request.setServerName(DOMAIN);
        return request;
    }

    /** The forward for a GET on the main host, or null when the mapper did not forward. */
    private String mainHost(String ctx, String path) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        mapper.handleRequest(at(ctx, "GET", "/" + HANDLE + path), response);
        return response.getForwardedUrl();
    }

    private String customDomain(String ctx, String path) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        mapper.handleRequest(onDomain(ctx, "GET", path), response);
        return response.getForwardedUrl();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void twoSegmentUnknownContextForwardsToPagePath(String ctx) throws Exception {
        assertEquals(PAGE + HANDLE + "/services/photography", mainHost(ctx, "/services/photography"));

        givenCustomDomain();
        assertEquals(PAGE + HANDLE + "/services/photography", customDomain(ctx, "/services/photography"),
                "on the custom domain the forward still carries the handle");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void localePlusTwoSegments(String ctx) throws Exception {
        assertEquals(PAGE + HANDLE + "/de/services/photography", mainHost(ctx, "/de/services/photography"));

        givenCustomDomain();
        assertEquals(PAGE + HANDLE + "/de/services/photography", customDomain(ctx, "/de/services/photography"));
    }

    /**
     * Deeper than the page tree goes: the mapper's decline, which is the redirect
     * seam for migrated paths, exactly as before.
     */
    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void threeSegmentsDeclinesToRedirectSeam(String ctx) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertFalse(mapper.handleRequest(at(ctx, "GET", "/" + HANDLE + "/2019/05/old.html"), response));
        assertNull(response.getForwardedUrl());
        assertNull(mainHost(ctx, "/de/a/b/c"), "a locale then three segments declines too");

        givenCustomDomain();
        MockHttpServletResponse vhost = new MockHttpServletResponse();
        assertFalse(mapper.handleRequest(onDomain(ctx, "GET", "/2019/05/old.html"), vhost));
        assertNull(vhost.getForwardedUrl());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void trailingSlashIsSlashMisplaced404(String ctx) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertTrue(mapper.handleRequest(at(ctx, "GET", "/" + HANDLE + "/services/photography/"), response));
        assertEquals(404, response.getStatus());
        assertNull(response.getForwardedUrl());

        givenCustomDomain();
        MockHttpServletResponse vhost = new MockHttpServletResponse();
        assertTrue(mapper.handleRequest(onDomain(ctx, "GET", "/services/photography/"), vhost));
        assertEquals(404, vhost.getStatus());
    }

    @Test
    void postDeclines() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertFalse(mapper.handleRequest(at("", "POST", "/" + HANDLE + "/services/photography"), response));
        assertNull(response.getForwardedUrl());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void postsXStaysDeclined(String ctx) throws Exception {
        assertNull(mainHost(ctx, "/posts/x"));
        givenCustomDomain();
        assertNull(customDomain(ctx, "/posts/x"));
    }

    /**
     * A segment no page could carry -- a reserved word, a blank one, one that does
     * not decode -- is declined as before, so the mapper's redirect
     * seam still answers it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"/media/x", "/rsd/x", "/services/entry", "/services/MEDIA", "//x",
            "/a/b%zz", "/a%zz/b"})
    void aSegmentNoPageCouldCarryDeclines(String path) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertFalse(mapper.handleRequest(at("", "GET", "/" + HANDLE + path), response), path);
        assertNull(response.getForwardedUrl(), path);
    }

    /**
     * Characterisation, green before the page-path forward existed: every existing
     * route resolves exactly as before, on the main host and on a custom domain, at
     * both context paths (criterion 6).
     */
    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void everyExistingRouteResolvesAsBefore(String ctx) throws Exception {
        Map<String, String> routes = new LinkedHashMap<>();
        routes.put("/entry/my-post", PAGE + HANDLE + "/entry/my-post");
        routes.put("/date/20260101", PAGE + HANDLE + "/date/20260101");
        routes.put("/category/travel", PAGE + HANDLE + "/category/travel");
        routes.put("/tags/", PAGE + HANDLE + "/tags");
        routes.put("/tags/a+b", PAGE + HANDLE + "/tags/a+b");
        routes.put("/feed/entries/atom", "/pressroom-ui/rendering/feed/" + HANDLE + "/entries/atom");
        routes.put("/search", "/pressroom-ui/rendering/search/" + HANDLE);
        routes.put("/page/archive", PAGE + HANDLE + "/page/archive");
        routes.put("/page/basic-custom.css", PAGE + HANDLE + "/page/basic-custom.css");
        routes.put("/resource/logo.png", "/pressroom-ui/rendering/resources/" + HANDLE + "/logo.png");
        routes.put("/mediaresource/abc123", "/pressroom-ui/rendering/media-resources/" + HANDLE + "/abc123");
        routes.put("/posts", PAGE + HANDLE + "/posts");
        routes.put("/de/", PAGE + HANDLE + "/de");
        routes.put("/de/about", PAGE + HANDLE + "/de/about");
        routes.put("/about", PAGE + HANDLE + "/about");
        routes.put("/", PAGE + HANDLE);

        for (Map.Entry<String, String> route : routes.entrySet()) {
            assertEquals(route.getValue(), mainHost(ctx, route.getKey()), "main host " + route.getKey());
        }
        givenCustomDomain();
        for (Map.Entry<String, String> route : routes.entrySet()) {
            assertEquals(route.getValue(), customDomain(ctx, route.getKey()), "custom domain " + route.getKey());
        }
    }

    /** Characterisation: the path form of a custom-domain blog still answers its 301 first. */
    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void thePathFormOfANestedPageStillRedirectsToTheCustomDomain(String ctx) throws Exception {
        givenCustomDomain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertTrue(mapper.handleRequest(at(ctx, "GET", "/" + HANDLE + "/services/photography"), response));
        assertEquals(301, response.getStatus());
        assertEquals("https://" + DOMAIN + ctx + "/services/photography", response.getHeader("Location"));
    }
}
