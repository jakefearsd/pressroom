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
package com.wikantik.pressroom.ui.rendering.model;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.config.RuntimeConfigAttachment;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.rendering.util.WeblogRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@code $utils.pageBreadcrumbJsonLd} and {@code $utils.pageTrail}: the static
 * page's BreadcrumbList and the macro's step list, both from PageTrail.
 */
class PageBreadcrumbJsonLdTest {

    private Weblog site;
    private Weblog blog;
    private Weblogger weblogger;

    @BeforeEach
    void setUp() throws WebloggerException {
        site = new Weblog("site", "u", "Site", "d", "s@example.com", "site", "en_US", "UTC");
        site.setSiteSpace(true);
        blog = new Weblog("testblog", "u", "Fish & \"Chips\"", "d", "b@example.com", "journal", "en_US", "UTC");
        weblogger = mock(Weblogger.class);
        URLStrategy urls = mock(URLStrategy.class);
        WeblogManager weblogs = mock(WeblogManager.class);
        when(weblogger.getUrlStrategy()).thenReturn(urls);
        when(weblogger.getWeblogManager()).thenReturn(weblogs);
        when(weblogs.getSiteSpace()).thenReturn(site);
        when(urls.getWeblogURL(any(Weblog.class), any(), eq(true))).thenAnswer(call ->
                call.<Weblog>getArgument(0).isSiteSpace() ? "https://site.example/" : "https://site.example/testblog/");
        when(urls.getWeblogStaticPageURL(any(Weblog.class), any(WeblogPage.class), anyBoolean())).thenAnswer(call ->
                (call.<Weblog>getArgument(0).isSiteSpace() ? "https://site.example/" : "https://site.example/testblog/")
                        + call.<WeblogPage>getArgument(1).getPath());
    }

    private UtilitiesModel model(Weblogger tier) {
        WeblogRequest request = new WeblogRequest();
        request.setWeblog(blog);
        Map<String, Object> init = new HashMap<>();
        init.put("parsedRequest", request);
        if (tier != null) {
            init.put(ModelLoader.WEBLOGGER, tier);
        }
        UtilitiesModel model = new UtilitiesModel();
        try {
            model.init(init);
        } catch (WebloggerException e) {
            throw new IllegalStateException(e);
        }
        return model;
    }

    private WeblogPage page(String slug, String title, WeblogPage parent) {
        WeblogPage page = new WeblogPage();
        page.setId(slug);
        page.setSlug(slug);
        page.setTitle(title);
        page.setWeblog(blog);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        page.setParent(parent);
        return page;
    }

    private static JsonNode items(String json) {
        assertNotNull(json);
        return new ObjectMapper().readTree(json).path("itemListElement");
    }

    @Test
    void aChildOfAPlatformBlogHasFourSteps() {
        WeblogPage child = page("photo", "Photo </script> \"&", page("services", "Services", null));

        JsonNode items = items(model(weblogger).pageBreadcrumbJsonLd(
                child, "https://site.example/testblog/services/photo", "Front page"));

        assertEquals(4, items.size());
        assertEquals("https://site.example/", items.get(0).path("item").asString());
        assertEquals("Fish & \"Chips\"", items.get(1).path("name").asString());
        assertEquals("Services", items.get(2).path("name").asString());
        assertEquals("Photo </script> \"&", items.get(3).path("name").asString(), "raw, escaped once by the writer");
        assertEquals("https://site.example/testblog/services/photo", items.get(3).path("item").asString());
    }

    @Test
    void theJsonKeepsAHostileTitleInsideItsString() {
        String json = model(weblogger).pageBreadcrumbJsonLd(
                page("photo", "x</script><b>", page("services", "Services", null)), null, "Front page");

        assertFalse(json.contains("</script>"), json);
    }

    @Test
    void aSiteBlogStartsAtTheBlog() {
        blog.setCustomDomain("harbour.sites.example.com");
        WeblogPage child = page("photo", "Photo", page("services", "Services", null));

        JsonNode items = items(model(weblogger).pageBreadcrumbJsonLd(child, null, "Front page"));

        assertEquals(3, items.size());
        assertEquals("https://site.example/testblog/", items.get(0).path("item").asString());
    }

    @Test
    void theSiteSpaceHasNoBlogStep() {
        WeblogPage child = page("photo", "Photo", page("services", "Services", null));
        child.setWeblog(site);
        blog = site;

        JsonNode items = items(model(weblogger).pageBreadcrumbJsonLd(child, null, "Front page"));

        assertEquals(3, items.size());
        assertEquals("https://site.example/", items.get(0).path("item").asString());
        assertEquals("Services", items.get(1).path("name").asString());
    }

    @Test
    void aTopLevelPageAndMissingInputsEmitNothing() {
        UtilitiesModel utils = model(weblogger);
        assertNull(utils.pageBreadcrumbJsonLd(page("about", "About", null), null, "Front page"));
        assertNull(utils.pageBreadcrumbJsonLd(null, null, "Front page"));
        assertNull(model(null).pageBreadcrumbJsonLd(
                page("photo", "Photo", page("services", "Services", null)), null, "Front page"));
        assertTrue(utils.pageTrail(page("about", "About", null), null, "Front page").isEmpty());
        assertTrue(utils.pageTrail(null, null, "Front page").isEmpty());
        assertTrue(model(null).pageTrail(page("photo", "Photo", page("services", "S", null)), null, "x").isEmpty());
    }

    /**
     * The front-page step is named {@code site.name}, else the label. The runtime config is attached
     * here: read from whatever an earlier class in the same JVM left attached, it named the step
     * "Pressroom Site" in a full run and "Front page" alone.
     */
    @Test
    void pageTrailGivesVelocityNameUrlMaps() {
        WeblogPage child = page("photo", "Photo", page("services", "Services", null));

        try (RuntimeConfigAttachment _ = RuntimeConfigAttachment.answering("site.name", "")) {
            List<Map<String, String>> trail = model(weblogger).pageTrail(child, null, "Front page");

            assertEquals(List.of("Front page", "Fish & \"Chips\"", "Services", "Photo"),
                    trail.stream().map(step -> step.get("name")).toList());
            assertEquals("https://site.example/testblog/services/photo", trail.get(3).get("url"));
        }
        try (RuntimeConfigAttachment _ = RuntimeConfigAttachment.answering("site.name", "Harbour Guides")) {
            assertEquals("Harbour Guides", model(weblogger).pageTrail(child, null, "Front page").get(0).get("name"));
        }
    }
}
