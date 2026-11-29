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

import jakarta.servlet.DispatcherType;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.PropertiesManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.RuntimeConfigProperty;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A nested page as a front door (spec 2026-11-28-sites-phase6-page-hierarchy, "Front
 * doors"; criterion 9): a blog's front page and the site front door may sit under a
 * parent. The root renders it (200, no redirect loop), its own path behaves as a
 * top-level front page's does, and a child of a front page {@code home} is served at
 * {@code /home/<child>}. At the root context and under {@code /pressroom}.
 */
class FrontDoorNestedTest {

    private static final String SERVLET = "/pressroom-ui/rendering/page";
    private static final String ABSOLUTE_HOST = "http://frontdoor.example.com";

    private String handle;
    private User user;
    private Weblog weblog;
    private Weblog site;
    private WeblogRequestMapper mapper;
    private String ctx = "/pressroom";
    private String previousRelative;
    private String previousAbsolute;
    private final Map<String, String> originalProperties = new LinkedHashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        previousRelative = WebloggerRuntimeConfig.getRelativeContextURL();
        previousAbsolute = WebloggerRuntimeConfig.getAbsoluteContextURL();
        context("/pressroom");
        handle = "nestfront" + Long.toString(System.nanoTime(), 36);
        user = TestUtils.setupUser(handle + "user");
        TestUtils.weblogger().getUserManager().grantRole("admin", user);
        weblog = TestUtils.setupWeblog(handle, user);
        TestUtils.endSession(true);
        site = TestUtils.weblogger().getWeblogManager().getOrCreateSiteSpace(
                TestUtils.weblogger().getUserManager().getUserByUserName(user.getUserName()));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);

        Weblogger tier = TestUtils.weblogger();
        WebloggerProvider provider = mock(WebloggerProvider.class);
        when(provider.isBootstrapped()).thenReturn(true);
        when(provider.getWeblogger()).thenReturn(tier);
        mapper = new WeblogRequestMapper(provider, tier);
    }

    @AfterEach
    void tearDown() throws Exception {
        WebloggerRuntimeConfig.setRelativeContextURL(previousRelative);
        WebloggerRuntimeConfig.setAbsoluteContextURL(previousAbsolute);
        TestUtils.endSession(false);
        if (!originalProperties.isEmpty()) {
            PropertiesManager pmgr = TestUtils.weblogger().getPropertiesManager();
            Map<String, RuntimeConfigProperty> config = pmgr.getProperties();
            originalProperties.forEach((name, value) -> config.get(name).setValue(value));
            pmgr.saveProperties(config);
            TestUtils.weblogger().flush();
            TestUtils.endSession(true);
        }
        WeblogManager weblogs = TestUtils.weblogger().getWeblogManager();
        Weblog current = weblogs.getSiteSpace();
        if (current != null) {
            weblogs.removeWeblog(current);
            TestUtils.endSession(true);
        }
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }

    private void context(String contextPath) {
        ctx = contextPath;
        WebloggerRuntimeConfig.setRelativeContextURL(contextPath);
        WebloggerRuntimeConfig.setAbsoluteContextURL(ABSOLUTE_HOST + contextPath);
    }

    private void setProperty(String name, String value) throws Exception {
        PropertiesManager pmgr = TestUtils.weblogger().getPropertiesManager();
        Map<String, RuntimeConfigProperty> config = pmgr.getProperties();
        originalProperties.computeIfAbsent(name, key -> config.get(key).getValue());
        config.get(name).setValue(value);
        pmgr.saveProperties(config);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private static WeblogPageManager pages() {
        return TestUtils.weblogger().getWeblogPageManager();
    }

    private static WeblogPage save(Weblog target, String slug, WeblogPage parent) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(target));
        page.setSlug(slug);
        page.setTitle("Title " + slug);
        page.setContent("Body of " + slug);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        page.setParent(parent == null ? null : pages().getPage(parent.getId()));
        pages().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        return pages().getPage(page.getId());
    }

    private void frontPage(WeblogPage page) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setFrontPageId(page.getId());
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private MockHttpServletResponse page(String pathInfo, boolean forward) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", ctx + SERVLET + pathInfo);
        request.setContextPath(ctx);
        request.setServletPath(SERVLET);
        request.setPathInfo(pathInfo);
        request.setAttribute("skipCache", "true");
        if (forward) {
            request.setDispatcherType(DispatcherType.FORWARD);
        }
        return RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request);
    }

    private MockHttpServletResponse siteHost(String uriAfterContext) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", ctx + uriAfterContext);
        request.setContextPath(ctx);
        MockHttpServletResponse response = new MockHttpServletResponse();
        mapper.handleRequest(request, response);
        return response;
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void nestedBlogFrontPageRendersAtRootNoLoop(String contextPath) throws Exception {
        context(contextPath);
        WeblogPage photography = save(weblog, "photography", save(weblog, "services", null));
        frontPage(photography);

        MockHttpServletResponse root = page("/" + handle, false);
        assertEquals(200, root.getStatus());
        assertNull(root.getHeader("Location"));
        assertTrue(root.getContentAsString().contains("Body of photography"));

        MockHttpServletResponse own = page("/" + handle + "/services/photography", false);
        assertEquals(200, own.getStatus(), "its own path still renders it, as a top-level front page's does");
        assertTrue(own.getContentAsString().contains(
                "<link rel=\"canonical\" href=\"" + ABSOLUTE_HOST + contextPath + "/" + handle + "/\""),
                "with the root as its canonical");

        MockHttpServletResponse old = page("/" + handle + "/photography", false);
        assertEquals(301, old.getStatus(), "its old top-level address answers 301 to its one address, the root");
        assertEquals(ABSOLUTE_HOST + contextPath + "/" + handle + "/", old.getHeader("Location"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void nestedSiteFrontDoorRendersAtRootNoLoop(String contextPath) throws Exception {
        context(contextPath);
        save(site, "berlin", save(site, "guides", null));
        setProperty("site.frontpage.page", "berlin");

        String forward = FrontDoor.forwardPath(TestUtils.weblogger());
        assertEquals("/pressroom-ui/rendering/page/site-space/guides/berlin", forward,
                "the front door forwards to the page's full path");

        MockHttpServletResponse root = page(forward.substring(SERVLET.length()), true);
        assertEquals(200, root.getStatus());
        assertNull(root.getHeader("Location"));
        assertTrue(root.getContentAsString().contains("Body of berlin"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void siteFrontDoorPageAtDepthAnswers301ToRoot(String contextPath) throws Exception {
        context(contextPath);
        save(site, "berlin", save(site, "guides", null));
        setProperty("site.frontpage.page", "berlin");

        MockHttpServletResponse response = siteHost("/guides/berlin");

        assertEquals(301, response.getStatus());
        assertEquals(contextPath + "/", response.getHeader("Location"));
        assertNull(response.getForwardedUrl());
        assertEquals(301, siteHost("/berlin").getStatus(), "its top-level slug too, as before");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void childOfFrontPageHomeServedAtHomeChild(String contextPath) throws Exception {
        context(contextPath);
        WeblogPage home = save(weblog, "home", null);
        save(weblog, "x", home);
        frontPage(home);

        MockHttpServletResponse child = page("/" + handle + "/home/x", false);
        assertEquals(200, child.getStatus());
        assertTrue(child.getContentAsString().contains("Body of x"));

        WeblogPage siteHome = save(site, "home", null);
        save(site, "y", siteHome);
        setProperty("site.frontpage.page", "home");
        assertEquals(SERVLET + "/site-space/home/y", siteHost("/home/y").getForwardedUrl(),
                "a site front door's child is served at /home/<child>");
    }

    /** Characterisation: a top-level site front door still forwards by its slug alone. */
    @Test
    void aTopLevelSiteFrontDoorForwardsAsBefore() throws Exception {
        save(site, "our story", null);
        setProperty("site.frontpage.page", "our story");

        assertEquals("/pressroom-ui/rendering/page/site-space/our+story", FrontDoor.forwardPath(TestUtils.weblogger()));
    }
}
