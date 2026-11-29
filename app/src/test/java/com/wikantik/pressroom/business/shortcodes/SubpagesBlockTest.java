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
package com.wikantik.pressroom.business.shortcodes;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The {@code [subpages]} block against a mocked tier (sites phase 6, criterion 18): the markup
 * the base block styles style, the published show-in-nav filter and order, and the empty
 * outcomes (a post, no children, a failed lookup). The real tier is SubpagesBlockRealTierTest.
 */
class SubpagesBlockTest {

    private Weblog weblog;
    private WeblogPage services;
    private WeblogPageManager pages;
    private SubpagesShortcode shortcode;
    private final List<Weblog> reads = new ArrayList<>();
    private final List<WeblogPage> children = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        weblog = new Weblog();
        weblog.setHandle("blog");
        services = page("services", "Services", null);
        pages = mock(WeblogPageManager.class);
        when(pages.getPublishedChildren(any())).thenAnswer(call -> List.copyOf(children));
        URLStrategy urls = mock(URLStrategy.class);
        when(urls.getWeblogStaticPageURL(any(Weblog.class), any(WeblogPage.class), org.mockito.ArgumentMatchers.eq(true)))
                .thenAnswer(call -> "http://example.com/blog/" + call.<WeblogPage>getArgument(1).getPath());
        Weblogger weblogger = mock(Weblogger.class);
        when(weblogger.getWeblogPageManager()).thenReturn(pages);
        when(weblogger.getUrlStrategy()).thenReturn(urls);
        shortcode = new SubpagesShortcode(weblogger);
    }

    private WeblogPage page(String slug, String title, WeblogPage parent) {
        WeblogPage page = new WeblogPage();
        page.setId(slug);
        page.setWeblog(weblog);
        page.setSlug(slug);
        page.setTitle(title);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        page.setParent(parent);
        return page;
    }

    private WeblogPage child(String slug, String title, String description) {
        WeblogPage child = page(slug, title, services);
        child.setSearchDescription(description);
        children.add(child);
        return child;
    }

    private String render(ShortcodeContext context) {
        return shortcode.render(Map.of(), null, context, reads::add);
    }

    @Test
    void cardInsertsTheBareTagAndHasNoForm() {
        ShortcodeCard card = shortcode.getCard();
        assertEquals("subpages", card.name());
        assertEquals("[subpages]", card.snippet());
        assertEquals("shortcode.subpages.label", card.labelKey());
        assertEquals(null, card.schema());
        assertEquals("subpages", shortcode.getName());
    }

    @Test
    void listsTheChildrenInOrderWithTitleLinkAndDescription() {
        child("photography", "Photography", "Weddings & <portraits>");
        child("video", "Video", null);

        String html = render(services);

        assertEquals("\n\n<div class=\"pb-subpages\"><ul class=\"pb-subpages-list\">"
                + "<li class=\"pb-subpage\"><a class=\"pb-subpage-title\" href=\"http://example.com/blog/services/photography\">"
                + "Photography</a><p class=\"pb-subpage-desc\">Weddings & &lt;portraits&gt;</p></li>"
                + "<li class=\"pb-subpage\"><a class=\"pb-subpage-title\" href=\"http://example.com/blog/services/video\">"
                + "Video</a></li></ul></div>\n\n", html);
        BlockAssertions.assertSurvivesSanitizer(html);
        assertTrue(reads.isEmpty(), "it reads only its own weblog: " + reads);
    }

    @Test
    void aChildNotShownInTheNavOrNotPublishedIsLeftOut() {
        child("shown", "Shown", null);
        child("hidden", "Hidden", null).setShowInNav(false);
        child("draft", "Draft", null).setStatus(WeblogPage.PubStatus.DRAFT);
        child("trash", "Trash", null).setStatus(WeblogPage.PubStatus.TRASHED);
        child("legacy", "Legacy", null).setShowInNav(null);

        String html = render(services);

        assertTrue(html.contains("Shown") && html.contains("Legacy"), html);
        assertEquals(2, html.split("class=\"pb-subpage\"", -1).length - 1, html);
        assertEquals(false, html.contains("Hidden") || html.contains("Draft") || html.contains("Trash"), html);
    }

    @Test
    void hostileTitlesAreEscapedAndABlankOneFallsBackToTheSlug() {
        child("a", "<b>\"x\"&</b>", null);
        child("untitled", " ", null);

        String html = render(services);

        assertTrue(html.contains(">&lt;b&gt;&quot;x&quot;&&lt;/b&gt;</a>"), html);
        assertTrue(html.contains(">untitled</a>"), html);
        BlockAssertions.assertSurvivesSanitizer(html);
    }

    @Test
    void unknownAttributesAreKept() {
        child("photography", "Photography", null);

        String html = shortcode.render(Map.of("columns", "3", "x", "y"), "ignored", services, reads::add);

        assertTrue(html.contains("Photography"), html);
    }

    @Test
    void aPostAndAPageWithNoChildrenRenderTheEmptyString() throws Exception {
        WeblogEntry post = new WeblogEntry();
        post.setWebsite(weblog);

        assertEquals("", render(post));
        verify(pages, never()).getPublishedChildren(any());
        assertEquals("", render(services), "no children");
        assertEquals("", render(null));
        assertEquals("", render(new WeblogPage()), "a page not stored has no children");
        assertTrue(reads.isEmpty());
    }

    @Test
    void aFailedLookupIsEmptyAndKeepsTheRenderOutOfTheCache() throws Exception {
        org.mockito.Mockito.doThrow(new WebloggerException("db down")).when(pages).getPublishedChildren(any());
        assertEquals("", render(services));
        assertEquals(1, reads.size());
        assertEquals(null, reads.get(0), "readFrom(null)");

        reads.clear();
        org.mockito.Mockito.doThrow(new IllegalStateException("boom")).when(pages).getPublishedChildren(any());
        assertEquals("", render(services));
        assertEquals(1, reads.size());
    }

    @Test
    void thePreviewScratchPageAsksForTheStoredPagesChildren() throws Exception {
        child("photography", "Photography", null);
        WeblogPage scratch = com.wikantik.pressroom.ui.controllers.PageRules.previewScratch(weblog, services,
                "[subpages]");

        assertTrue(render(scratch).contains("Photography"));
        verify(pages).getPublishedChildren(scratch);
    }

    @Test
    void theThreeArgumentRenderDelegatesToo() {
        child("photography", "Photography", null);
        assertTrue(shortcode.render(Map.of(), null, services).contains("Photography"));
    }
}
