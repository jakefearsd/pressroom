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

import java.util.ArrayList;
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
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.wrapper.WeblogPageWrapper;
import com.wikantik.pressroom.pojos.wrapper.WeblogWrapper;
import com.wikantik.pressroom.ui.rendering.model.PageModel.MenuLink;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Sites phase 6, Task 3: the nav and menu models for a page tree. The fallback
 * nav lists top-level pages only and {@code getNavChildren} gives each one's
 * dropdown; a menu PAGE item with {@code showChildren} carries its children
 * as {@code MenuLink}s (and {@code currentSection} when one is served).
 * Managers are mocks; the markup is {@code NavDropdownThemeRenderingTest}'s.
 */
class PageModelNavChildrenTest {

    private RuntimeConfigAttachment runtimeConfig;
    private Weblogger weblogger;
    private WeblogMenuManager menus;
    private WeblogPageManager pages;
    private Weblog weblog;
    private List<WeblogPage> published = new ArrayList<>();
    private String previousRelative;
    private String previousAbsolute;

    @BeforeEach
    void setUp() throws Exception {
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
        weblog = new Weblog("navblog", "navuser", "Nav Blog", "a test blog",
                "blog@example.com", "journal", "en_US", "UTC");
        when(pages.getPublishedPages(weblog)).thenAnswer(call -> List.copyOf(published));
        when(pages.getPublishedChildren(ArgumentMatchers.any())).thenAnswer(call -> {
            WeblogPage parent = call.getArgument(0);
            return published.stream()
                    .filter(page -> page.getParent() != null && parent.getId().equals(page.getParent().getId()))
                    .toList();
        });
        when(menus.getMenu(weblog)).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        WebloggerRuntimeConfig.setRelativeContextURL(previousRelative);
        WebloggerRuntimeConfig.setAbsoluteContextURL(previousAbsolute);
        runtimeConfig.close();
    }

    @Test
    void navPagesExcludesChildren() throws Exception {
        WeblogPage services = add("p1", "services", "Services", null, true);
        add("p2", "photography", "Photography", services, true);
        WeblogPage about = add("p3", "about", "About", null, true);

        assertEquals(List.of("p1", "p3"), ids(model(request()).getNavPages(wrapper())));
        assertEquals(about.getId(), model(request()).getNavPages(wrapper()).get(1).getId());
    }

    @Test
    void childrenAreCorrectPublishedShowInNavInNavOrder() throws Exception {
        WeblogPage services = add("p1", "services", "Services", null, true);
        add("p2", "weddings", "Weddings", services, true);
        add("p3", "thanks", "Thank you", services, false);
        add("p4", "portraits", "Portraits", services, true);
        WeblogPage other = add("p5", "about", "About", null, true);
        add("p6", "team", "Team", other, true);

        List<WeblogPageWrapper> children = model(request()).getNavChildren(wrapper(), services);

        assertEquals(List.of("p2", "p4"), children.stream().map(WeblogPageWrapper::getId).toList());
    }

    @Test
    void frontPageChildExcluded() throws Exception {
        WeblogPage services = add("p1", "services", "Services", null, true);
        add("p2", "home", "Home", services, true);
        add("p3", "photography", "Photography", services, true);
        weblog.setFrontPageId("p2");

        assertEquals(List.of("p3"),
                model(request()).getNavChildren(wrapper(), services).stream().map(WeblogPageWrapper::getId).toList());
    }

    @Test
    void aParentWithNoVisibleChildrenHasNone() throws Exception {
        WeblogPage services = add("p1", "services", "Services", null, true);
        add("p2", "thanks", "Thank you", services, false);

        assertEquals(List.of(), model(request()).getNavChildren(wrapper(), services));
    }

    @Test
    void draftTrashedHiddenChildAbsent() throws Exception {
        WeblogPage services = add("p1", "services", "Services", null, true);
        // the manager hands back published pages only: a draft or trashed child is not in the list
        add("p2", "visible", "Visible", services, true);
        add("p3", "hidden", "Hidden", services, false);

        assertEquals(List.of("p2"),
                model(request()).getNavChildren(wrapper(), services).stream().map(WeblogPageWrapper::getId).toList());
    }

    @Test
    void childOfDraftParentAbsentFromFallbackNav() throws Exception {
        WeblogPage draftParent = page("p1", "services", "Services", null, true);
        draftParent.setStatus(WeblogPage.PubStatus.DRAFT);
        // not in the published list; its published child still is
        add("p2", "photography", "Photography", draftParent, true);
        add("p3", "about", "About", null, true);

        assertEquals(List.of("p3"), ids(model(request()).getNavPages(wrapper())));
    }

    @Test
    void noParentsAnywhereByteIdentical() throws Exception {
        add("p1", "services", "Services", null, true);
        add("p2", "about", "About", null, true);
        add("p3", "hidden", "Hidden", null, false);
        weblog.setFrontPageId("p2");

        assertEquals(List.of("p1"), ids(model(request()).getNavPages(wrapper())));
        assertEquals(List.of(), model(request()).getNavChildren(wrapper(), published.get(0)));
    }

    @Test
    void oneGetPublishedPagesReadServesTheWholeMenu() throws Exception {
        WeblogPage services = add("p1", "services", "Services", null, true);
        add("p2", "photography", "Photography", services, true);
        WeblogPage about = add("p3", "about", "About", null, true);
        add("p4", "team", "Team", about, true);
        when(menus.getMenu(weblog)).thenReturn(List.of(
                row("p1", true, null), row("p3", true, null)));

        List<MenuLink> links = model(request()).getMenu(wrapper());

        assertEquals(2, links.size());
        verify(pages, times(1)).getPublishedPages(weblog);
    }

    // ---------------------------------------------------------- menu links

    @Test
    void aShowChildrenItemCarriesItsChildrenAsLinksInOrder() throws Exception {
        WeblogPage services = add("p1", "services", "Services", null, true);
        add("p2", "weddings", "Weddings & <b>more</b>", services, true);
        add("p3", "thanks", "Thank you", services, false);
        add("p4", "portraits", "Portraits", services, true);
        when(menus.getMenu(weblog)).thenReturn(List.of(row("p1", true, "Our work")));

        MenuLink link = model(request()).getMenu(wrapper()).get(0);

        assertEquals("Our work", link.getLabel());
        assertEquals(List.of("Weddings & <b>more</b>", "Portraits"),
                link.getChildren().stream().map(MenuLink::getLabel).toList());
        assertTrue(link.getChildren().get(0).getHref().endsWith("/services/weddings"), link.getChildren().toString());
        assertEquals(List.of(), link.getChildren().get(0).getChildren());
        assertFalse(link.isCurrentSection());
    }

    @Test
    void anItemWithoutShowChildrenHasNoChildren() throws Exception {
        WeblogPage services = add("p1", "services", "Services", null, true);
        add("p2", "weddings", "Weddings", services, true);
        when(menus.getMenu(weblog)).thenReturn(List.of(row("p1", false, null)));

        assertEquals(List.of(), model(request()).getMenu(wrapper()).get(0).getChildren());
    }

    @Test
    void aShowChildrenItemWithNoVisibleChildrenIsPlain() throws Exception {
        WeblogPage services = add("p1", "services", "Services", null, true);
        add("p2", "thanks", "Thank you", services, false);
        when(menus.getMenu(weblog)).thenReturn(List.of(row("p1", true, null)));

        assertEquals(List.of(), model(request()).getMenu(wrapper()).get(0).getChildren());
    }

    @Test
    void anUnpublishedParentItemIsSkippedWithItsDropdown() throws Exception {
        WeblogPage draft = page("p1", "services", "Services", null, true);
        draft.setStatus(WeblogPage.PubStatus.DRAFT);
        add("p2", "weddings", "Weddings", draft, true);
        when(menus.getMenu(weblog)).thenReturn(List.of(row("p1", true, null)));

        assertEquals(List.of(), model(request()).getMenu(wrapper()));
    }

    @Test
    void servingAChildMarksTheParentsSectionAndTheChildCurrentOnly() throws Exception {
        WeblogPage services = add("p1", "services", "Services", null, true);
        WeblogPage weddings = add("p2", "weddings", "Weddings", services, true);
        add("p3", "portraits", "Portraits", services, true);
        when(menus.getMenu(weblog)).thenReturn(List.of(row("p1", true, null)));
        WeblogPageRequest onChild = request();
        onChild.setPageSlug("weddings");
        onChild.setWeblogPageContent(weddings);

        MenuLink link = model(onChild).getMenu(wrapper()).get(0);

        assertFalse(link.isCurrent(), "aria-current stays on the exact page");
        assertTrue(link.isCurrentSection());
        assertEquals(List.of(true, false), link.getChildren().stream().map(MenuLink::isCurrent).toList());
    }

    @Test
    void servingTheParentIsCurrentButNotItsSectionOfAChild() throws Exception {
        WeblogPage services = add("p1", "services", "Services", null, true);
        add("p2", "weddings", "Weddings", services, true);
        when(menus.getMenu(weblog)).thenReturn(List.of(row("p1", true, null)));
        WeblogPageRequest onParent = request();
        onParent.setPageSlug("services");
        onParent.setWeblogPageContent(services);

        MenuLink link = model(onParent).getMenu(wrapper()).get(0);

        assertTrue(link.isCurrent());
        assertFalse(link.isCurrentSection());
    }

    // ---------------------------------------------------------------- helpers

    private WeblogPage add(String id, String slug, String title, WeblogPage parent, boolean inNav) {
        WeblogPage page = page(id, slug, title, parent, inNav);
        published.add(page);
        return page;
    }

    private WeblogPage page(String id, String slug, String title, WeblogPage parent, boolean inNav) {
        WeblogPage page = new WeblogPage();
        page.setId(id);
        page.setSlug(slug);
        page.setTitle(title);
        page.setWeblog(weblog);
        page.setParent(parent);
        page.setShowInNav(inNav);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        return page;
    }

    private static WeblogMenuItem row(String pageId, boolean showChildren, String label) {
        WeblogMenuItem row = new WeblogMenuItem();
        row.setKind(MenuKind.PAGE);
        row.setPageId(pageId);
        row.setShowChildren(showChildren);
        row.setLabel(label);
        return row;
    }

    private static List<String> ids(List<WeblogPage> list) {
        return list.stream().map(WeblogPage::getId).toList();
    }

    private WeblogWrapper wrapper() {
        return WeblogWrapper.wrap(weblog, new MultiWeblogURLStrategy(), weblogger);
    }

    private WeblogPageRequest request() {
        WeblogPageRequest request = new WeblogPageRequest();
        request.setWeblog(weblog);
        request.setWeblogHandle(weblog.getHandle());
        return request;
    }

    private PageModel model(WeblogPageRequest request) throws WebloggerException {
        Map<String, Object> initData = new HashMap<>();
        initData.put("parsedRequest", request);
        initData.put("weblogger", weblogger);
        initData.put("urlStrategy", new MultiWeblogURLStrategy());
        PageModel model = new PageModel();
        model.init(initData);
        return model;
    }
}
