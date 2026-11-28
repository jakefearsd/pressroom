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
import com.wikantik.pressroom.business.PropertiesManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.pojos.RuntimeConfigProperty;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.core.filters.ControlPlaneHostFilter;
import com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;
import com.wikantik.pressroom.ui.rendering.util.cache.RenderCache;
import com.wikantik.pressroom.ui.rendering.util.cache.RenderCaches;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Characterisation test, written for sites phase 1 (AC 2: one blog, one
 * address) and passing against the code as it stood: a blog with a custom
 * domain answers on the main address only with a permanent redirect to that
 * domain, so a site page is never rendered, nor cached, in its platform form
 * on the main address; and the admin, asked for on the domain, is sent to
 * the main address ({@code site.absoluteurl}). Chrome mode is read off the
 * weblog, so this is what keeps a cached page from ever being seen at the
 * other address.
 */
class OneBlogOneAddressTest {

    private static final String HANDLE = "oneaddressblog";
    private static final String DOMAIN = "one-address.example.com";
    private static final String MAIN_HOST = "blog.example.com";
    private static final String SITE_URL = "https://" + MAIN_HOST + "/pressroom";
    private static final RenderCache.Basis ANY = new RenderCache.Basis(0L, 0L);

    private User user;
    private Weblog weblog;
    private final Map<String, String> originalProperties = new LinkedHashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        RenderCaches.forPage(false).clear();
        RenderCaches.forPage(true).clear();
        user = TestUtils.setupUser("oneaddressuser");
        weblog = TestUtils.setupWeblog(HANDLE, user);
        TestUtils.endSession(true);
        Weblog stored = TestUtils.getManagedWebsite(weblog);
        stored.setCustomDomain(DOMAIN);
        TestUtils.weblogger().getWeblogManager().saveWeblog(stored);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        TestUtils.weblogger().getVirtualHostRegistry().invalidate();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (!originalProperties.isEmpty()) {
            PropertiesManager pmgr = TestUtils.weblogger().getPropertiesManager();
            Map<String, RuntimeConfigProperty> config = pmgr.getProperties();
            originalProperties.forEach((name, value) -> config.get(name).setValue(value));
            pmgr.saveProperties(config);
            TestUtils.weblogger().flush();
            TestUtils.endSession(true);
        }
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
        TestUtils.weblogger().getVirtualHostRegistry().invalidate();
        RenderingTestSupport.clearRenderCaches();
    }

    @Test
    void aCustomDomainBlogsPathFormAnswers301AndIsNeverRenderedOrCached() throws Exception {
        WeblogRequestMapper mapper = new WeblogRequestMapper(bootstrapped(), TestUtils.weblogger());
        Map<String, String> answers = new LinkedHashMap<>();
        answers.put("/" + HANDLE + "/entry/x", "https://" + DOMAIN + "/pressroom/entry/x");
        answers.put("/" + HANDLE + "/", "https://" + DOMAIN + "/pressroom/");
        answers.put("/" + HANDLE + "/page/x", "https://" + DOMAIN + "/pressroom/page/x");
        for (Map.Entry<String, String> answer : answers.entrySet()) {
            String path = answer.getKey();
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom" + path);
            request.setContextPath("/pressroom");
            request.addHeader("Host", MAIN_HOST);
            request.setServerName(MAIN_HOST);
            MockHttpServletResponse response = new MockHttpServletResponse();

            assertTrue(mapper.handleRequest(request, response), path + ": the mapper answers it");
            assertEquals(301, response.getStatus(), path);
            assertEquals(answer.getValue(), response.getRedirectedUrl(), path);
            assertNull(response.getForwardedUrl(), path + ": never forwarded to a renderer");

            String key = pageKey(path);
            assertNull(RenderCaches.forPage(false).get(key, ANY), path + ": nothing cached under " + key);
            assertNull(RenderCaches.forPage(true).get(key, ANY), path + ": nothing cached under " + key);
        }
    }

    @Test
    void theAdminOnTheCustomDomainAnswers301ToTheMainAddress() throws Exception {
        setProperty("site.absoluteurl", SITE_URL);
        ControlPlaneHostFilter filter = new ControlPlaneHostFilter(bootstrapped(), TestUtils.weblogger());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom/pressroom-ui/app/");
        request.setContextPath("/pressroom");
        request.addHeader("Host", DOMAIN);
        request.setServerName(DOMAIN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(301, response.getStatus());
        assertEquals(SITE_URL + "/pressroom-ui/app/", response.getHeader("Location"));
        assertNull(chain.getRequest(), "the admin is never served on the domain");
    }

    /** The key the page servlet would cache this public path under, had the mapper forwarded it. */
    private static String pageKey(String path) throws Exception {
        MockHttpServletRequest forwarded = RenderingTestSupport.anonymousGet("/pressroom-ui/rendering/page", path);
        return RenderCaches.forPage(false).generateKey(new WeblogPageRequest(TestUtils.weblogger(), forwarded));
    }

    private static WebloggerProvider bootstrapped() {
        Weblogger tier = TestUtils.weblogger();
        WebloggerProvider provider = mock(WebloggerProvider.class);
        when(provider.isBootstrapped()).thenReturn(true);
        when(provider.getWeblogger()).thenReturn(tier);
        return provider;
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
}
