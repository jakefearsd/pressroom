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
package com.wikantik.pressroom.ui.restapi.v1;

import java.util.List;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture;
import com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;
import com.wikantik.pressroom.ui.rendering.util.cache.RenderCache;
import com.wikantik.pressroom.ui.rendering.util.cache.RenderCaches;
import com.wikantik.pressroom.ui.restapi.dto.AdminDtos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Review Focus 1 of sites phase 1: a blog whose custom domain is set or
 * cleared after its pages were cached flips mode on the very next request.
 * The page is rendered and cached in platform mode, the domain is set through
 * the settings API (the admin's and the MCP's way), and the next render is a
 * site page; clearing the domain brings platform mode back the same way.
 * Rendered pages expire only against {@code weblog.lastModified}, which the
 * API's {@code CacheManager.invalidate} bumps.
 */
class SiteChromeDomainFlipTest {

    private static final String HANDLE = "chromeflipblog";
    private static final RenderCache.Basis ANY = new RenderCache.Basis(0L, 0L);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final SiteChromeFixture fixture = new SiteChromeFixture("chromeflip");

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.tearDown();
    }

    @Test
    void changingTheCustomDomainChangesTheNextRender() throws Exception {
        Weblog blog = fixture.blog(HANDLE, "journal", false);

        String platform = cachedRender();
        assertNotNull(RenderCaches.forPage(false).get(pageKey(), ANY), "the platform page is cached");
        assertTrue(SiteChromeFixture.platformPiecesIn(platform).containsAll(List.of("site-bar", "colophon-version")),
                platform);

        patch(blog, "{\"customDomain\":\"" + SiteChromeFixture.customDomainOf(HANDLE) + "\"}");
        String site = cachedRender();
        assertEquals(List.of(), SiteChromeFixture.platformPiecesIn(site).stream()
                .filter(List.of("site-bar", "colophon-version", "colophon-account", "more-from-site")::contains)
                .toList(), "the next render after setting the domain is a site page");

        patch(blog, "{\"customDomain\":\"\"}");
        String back = cachedRender();
        assertTrue(SiteChromeFixture.platformPiecesIn(back).containsAll(List.of("site-bar", "colophon-version")),
                "the next render after clearing the domain is a platform page again:\n" + back);
    }

    /** The settings API's PATCH of the blog, as its owner's request would reach it. */
    private static void patch(Weblog blog, String json) throws Exception {
        WeblogSettingsApi api = new WeblogSettingsApi();
        api.weblogger = TestUtils.weblogger();
        MockHttpServletRequest request = new MockHttpServletRequest("PATCH", "/api/v1/weblogs/" + HANDLE);
        request.setAttribute("actionWeblog", TestUtils.getManagedWebsite(blog));
        api.update(request, JSON.readValue(json, AdminDtos.WeblogPatch.class));
        TestUtils.endSession(true);
    }

    /** The blog's home, signed out, through the page cache (no skipCache). */
    private static String cachedRender() throws Exception {
        MockHttpServletRequest request = home();
        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request);
        assertEquals(200, response.getStatus());
        TestUtils.endSession(true);
        return response.getContentAsString();
    }

    private static MockHttpServletRequest home() {
        MockHttpServletRequest request = RenderingTestSupport.anonymousGet("/pressroom-ui/rendering/page",
                "/" + HANDLE + "/");
        request.removeAttribute("skipCache");
        return request;
    }

    private static String pageKey() throws Exception {
        WeblogPageRequest pageRequest = new WeblogPageRequest(TestUtils.weblogger(), home());
        pageRequest.resolveFrontDoor(); // as the page servlet does before it keys the render
        return RenderCaches.forPage(false).generateKey(pageRequest);
    }
}
