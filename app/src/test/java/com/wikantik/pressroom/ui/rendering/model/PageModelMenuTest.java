/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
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
import com.wikantik.pressroom.business.MultiWeblogURLStrategy;
import com.wikantik.pressroom.business.PropertiesManager;
import com.wikantik.pressroom.business.WeblogMenuManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.config.RuntimeConfigAttachment;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.MenuKind;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.wrapper.WeblogWrapper;
import com.wikantik.pressroom.ui.rendering.model.PageModel.MenuLink;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link PageModel#getMenu}: the blog owner's menu, resolved at render into
 * links (sites phase 1, Task 7). Managers are mocks; the rendering of the
 * links is {@code MenuNavRenderingTest}'s.
 */
class PageModelMenuTest {

    private static final String ROOT = "http://localhost:8080/pressroom/menublog/";

    private RuntimeConfigAttachment runtimeConfig;
    private Weblogger weblogger;
    private WeblogMenuManager menus;
    private WeblogPageManager pages;
    private Weblog weblog;
    private String previousRelative;
    private String previousAbsolute;

    @BeforeEach
    void setUp() {
        weblogger = mock(Weblogger.class);
        menus = mock(WeblogMenuManager.class);
        pages = mock(WeblogPageManager.class);
        when(weblogger.getWeblogMenuManager()).thenReturn(menus);
        when(weblogger.getWeblogPageManager()).thenReturn(pages);
        runtimeConfig = RuntimeConfigAttachment.of(mock(PropertiesManager.class));
        previousRelative = WebloggerRuntimeConfig.getRelativeContextURL();
        WebloggerRuntimeConfig.setRelativeContextURL("/pressroom");
        previousAbsolute = WebloggerRuntimeConfig.getAbsoluteContextURL();
        WebloggerRuntimeConfig.setAbsoluteContextURL("http://localhost:8080/pressroom");
        weblog = new Weblog("menublog", "menuuser", "Menu Blog", "a test blog",
                "blog@example.com", "journal", "en_US", "UTC");
    }

    @AfterEach
    void tearDown() {
        WebloggerRuntimeConfig.setRelativeContextURL(previousRelative);
        WebloggerRuntimeConfig.setAbsoluteContextURL(previousAbsolute);
        runtimeConfig.close();
    }

    @Test
    void noRowsMeansEmptyMenu() throws Exception {
        when(menus.getMenu(weblog)).thenReturn(List.of());

        assertEquals(List.of(), menu(request()));
    }

    @Test
    void itemsComeBackInPositionOrderWithLabels() throws Exception {
        WeblogCategory hills = category("c1", "Hills");
        publish(page("p1", "about", "About us"));
        when(menus.getMenu(weblog)).thenReturn(List.of(
                row(MenuKind.URL, "Elsewhere", null, null, "https://example.org/x?a=1&b=2"),
                row(MenuKind.PAGE, null, "p1", null, null),
                row(MenuKind.CATEGORY, null, null, hills.getId(), null),
                row(MenuKind.POSTS, null, null, null, null)));

        List<MenuLink> links = menu(request());

        assertEquals(List.of("Elsewhere", "About us", "Hills", "Posts"),
                links.stream().map(MenuLink::getLabel).toList());
        assertEquals("https://example.org/x?a=1&b=2", links.get(0).getHref());
        assertTrue(links.get(0).isExternal());
        assertFalse(links.get(1).isExternal());
        assertEquals("/pressroom/menublog/about", links.get(1).getHref());
        assertEquals(ROOT + "category/Hills", links.get(2).getHref());
    }

    @Test
    void labelOverrideBeatsPageTitle() throws Exception {
        publish(page("p1", "about", "About us"));
        when(menus.getMenu(weblog)).thenReturn(List.of(row(MenuKind.PAGE, "The story", "p1", null, null)));

        assertEquals("The story", menu(request()).get(0).getLabel());
    }

    @Test
    void trashedDraftOrDeletedPageIsSkipped() throws Exception {
        // only the published list is consulted: p1 is not in it (trashed, draft or deleted alike)
        publish(page("p2", "visit", "Visit"));
        when(menus.getMenu(weblog)).thenReturn(List.of(
                row(MenuKind.PAGE, null, "p1", null, null),
                row(MenuKind.PAGE, null, "p2", null, null)));

        assertEquals(List.of("Visit"), menu(request()).stream().map(MenuLink::getLabel).toList());
    }

    @Test
    void removedCategoryIsSkipped() throws Exception {
        category("c1", "Hills");
        when(menus.getMenu(weblog)).thenReturn(List.of(
                row(MenuKind.CATEGORY, null, null, "gone", null),
                row(MenuKind.CATEGORY, null, null, "c1", null)));

        assertEquals(List.of("Hills"), menu(request()).stream().map(MenuLink::getLabel).toList());
    }

    @Test
    void anUnresolvableRowIsSkippedNotThrown() throws Exception {
        when(menus.getMenu(weblog)).thenReturn(List.of(
                row(MenuKind.URL, null, null, null, null),
                row(MenuKind.URL, "No address", null, null, " "),
                row(MenuKind.URL, "Script", null, null, "javascript:alert(1)"),
                row(MenuKind.URL, "Relative", null, null, "//evil.example/x"),
                row(MenuKind.PAGE, null, null, null, null)));

        assertEquals(List.of(), menu(request()));
    }

    /**
     * The render-side allow-list keeps what the save-time rules accept:
     * mailto, and http in any letter case, as the owner typed them.
     */
    @Test
    void mailtoAndUpperCaseHttpAreKept() throws Exception {
        when(menus.getMenu(weblog)).thenReturn(List.of(
                row(MenuKind.URL, "Write", null, null, "mailto:x@example.com"),
                row(MenuKind.URL, "Shout", null, null, "HTTP://Example.com/x")));

        List<MenuLink> links = menu(request());
        assertEquals(List.of("mailto:x@example.com", "HTTP://Example.com/x"),
                links.stream().map(MenuLink::getHref).toList());
        assertEquals(List.of(true, true), links.stream().map(MenuLink::isExternal).toList());
    }

    @Test
    void aManagerFailureDegradesToNoMenu() throws Exception {
        when(menus.getMenu(weblog)).thenThrow(new WebloggerException("boom"));

        assertEquals(List.of(), menu(request()));
    }

    @Test
    void postsItemUsesRootWhenNoFrontDoorAndPostsWhenFrontDoor() throws Exception {
        when(menus.getMenu(weblog)).thenReturn(List.of(row(MenuKind.POSTS, null, null, null, null)));

        assertEquals(ROOT, menu(request()).get(0).getHref());

        weblog.setFrontPageId("front");
        assertEquals(ROOT + "posts", menu(request()).get(0).getHref());
    }

    @Test
    void aLinkToTheFrontPageIsTheBlogRoot() throws Exception {
        weblog.setFrontPageId("front");
        publish(page("front", "welcome", "Welcome"));
        when(menus.getMenu(weblog)).thenReturn(List.of(row(MenuKind.PAGE, null, "front", null, null)));

        assertEquals("/pressroom/menublog/", menu(request()).get(0).getHref());
    }

    @Test
    void currentFlagMarksTheServedPage() throws Exception {
        WeblogCategory hills = category("c1", "Hills");
        WeblogPage about = page("p1", "about", "About");
        publish(about, page("p2", "visit", "Visit"));
        when(menus.getMenu(weblog)).thenReturn(List.of(
                row(MenuKind.PAGE, null, "p1", null, null),
                row(MenuKind.PAGE, null, "p2", null, null),
                row(MenuKind.CATEGORY, null, null, "c1", null),
                row(MenuKind.POSTS, null, null, null, null),
                row(MenuKind.URL, "Out", null, null, "https://example.org/")));

        WeblogPageRequest onPage = request();
        onPage.setPageSlug("about");
        onPage.setWeblogPageContent(about);
        assertEquals(List.of(true, false, false, false, false), currents(menu(onPage)));

        WeblogPageRequest onCategory = request();
        onCategory.setWeblogCategory(hills);
        assertEquals(List.of(false, false, true, false, false), currents(menu(onCategory)));

        assertEquals(List.of(false, false, false, true, false), currents(menu(request())));
    }

    // ---------------------------------------------------------------- helpers

    private static List<Boolean> currents(List<MenuLink> links) {
        return links.stream().map(MenuLink::isCurrent).toList();
    }

    private WeblogPageRequest request() {
        WeblogPageRequest request = new WeblogPageRequest();
        request.setWeblog(weblog);
        request.setWeblogHandle(weblog.getHandle());
        return request;
    }

    private List<MenuLink> menu(WeblogPageRequest request) throws WebloggerException {
        Map<String, Object> initData = new HashMap<>();
        initData.put("parsedRequest", request);
        initData.put("weblogger", weblogger);
        initData.put("urlStrategy", new MultiWeblogURLStrategy());
        PageModel model = new PageModel();
        model.init(initData);
        return model.getMenu(WeblogWrapper.wrap(weblog, new MultiWeblogURLStrategy(), weblogger));
    }

    private WeblogCategory category(String id, String name) {
        WeblogCategory cat = new WeblogCategory(weblog, name, null, null);
        cat.setId(id);
        return cat;
    }

    private WeblogPage page(String id, String slug, String title) {
        WeblogPage page = new WeblogPage();
        page.setId(id);
        page.setSlug(slug);
        page.setTitle(title);
        page.setWeblog(weblog);
        return page;
    }

    private void publish(WeblogPage... published) throws WebloggerException {
        when(pages.getPublishedPages(weblog)).thenReturn(List.of(published));
    }

    private static WeblogMenuItem row(MenuKind kind, String label, String pageId, String categoryId, String url) {
        WeblogMenuItem row = new WeblogMenuItem();
        row.setKind(kind);
        row.setLabel(label);
        row.setPageId(pageId);
        row.setCategoryId(categoryId);
        row.setOutsideUrl(url);
        return row;
    }
}
