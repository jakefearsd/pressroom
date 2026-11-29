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
package com.wikantik.pressroom.ui.rendering.util;

import java.util.List;

import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A nested page path in the page request (spec 2026-11-28-sites-phase6-page-hierarchy,
 * "Resolving a request"): the default branch reads {@code <parent>/<slug>} as the
 * requested path, the last segment as the slug; the slug is resolved among the
 * PUBLISHED pages as before, and its real path must equal the requested one. A
 * mismatch is no content (the servlet's decided 404) and remembers the page, which
 * the servlet answers with a 301.
 */
class WeblogPageRequestPathTest {

    private static final String PAGE_SERVLET = "/pressroom-ui/rendering/page";

    private static WeblogPageRequest parse(String pathInfo) throws InvalidRequestException {
        return new WeblogPageRequest(mock(Weblogger.class), MockRequest.with(PAGE_SERVLET, pathInfo));
    }

    private static WeblogPage page(Weblog weblog, String slug, WeblogPage parent) {
        WeblogPage page = new WeblogPage();
        page.setId("id-" + slug);
        page.setWeblog(weblog);
        page.setSlug(slug);
        page.setParent(parent);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        return page;
    }

    /** A request on {@code weblog} whose page manager answers {@code pages} by slug and as the published list. */
    private static WeblogPageRequest parseFor(Weblog weblog, String pathInfo, WeblogPage... pages) throws Exception {
        Weblogger weblogger = mock(Weblogger.class);
        WeblogPageManager manager = mock(WeblogPageManager.class);
        when(weblogger.getWeblogPageManager()).thenReturn(manager);
        for (WeblogPage page : pages) {
            when(manager.getPageBySlug(weblog, page.getSlug())).thenReturn(page);
        }
        when(manager.getPublishedPages(weblog)).thenReturn(List.of(pages));
        WeblogPageRequest request = new WeblogPageRequest(weblogger, MockRequest.with(PAGE_SERVLET, pathInfo));
        request.setWeblog(weblog);
        return request;
    }

    private static Weblog blog() {
        Weblog weblog = new Weblog();
        weblog.setHandle("myblog");
        return weblog;
    }

    @Test
    void defaultBranchSetsPagePathAndLastSegmentSlug() throws Exception {
        WeblogPageRequest request = parse("/myblog/services/photography");

        assertEquals("services/photography", request.getPagePath());
        assertEquals("photography", request.getPageSlug());
        assertTrue(request.isOtherPageHit());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/myblog/services/entry", "/myblog/services/ENTRY", "/myblog/media/x",
            "/myblog/rsd/x", "/myblog//x", "/myblog/a//b", "/myblog/a/b/c", "/myblog/a/b%zz",
            "/myblog/a/+", "/myblog/a/%20"})
    void reservedOrBlankSegmentIsInvalidRequest(String pathInfo) {
        assertThrows(InvalidRequestException.class, () -> parse(pathInfo), pathInfo);
    }

    /**
     * Each segment is decoded once more after the container, as a top-level slug
     * always was. A segment that decodes to a slash is no page's slug, at either
     * depth: kept, {@code a%2Fb} and {@code a/b} would read as one path and share a
     * cache key.
     */
    @Test
    void encodedSegments() throws Exception {
        assertThrows(InvalidRequestException.class, () -> parse("/myblog/a%2Fb/c"));
        assertThrows(InvalidRequestException.class, () -> parse("/myblog/services/a%2fb"));
        assertThrows(InvalidRequestException.class, () -> parse("/myblog/a%2Fb"),
                "a top-level segment that decodes to a slash is no slug either");

        assertEquals("Services/Photography", parse("/myblog/Services/Photography").getPagePath(),
                "case is kept; the comparison is exact, as slugs are");
        assertEquals("café/münchen", parse("/myblog/caf%C3%A9/m%C3%BCnchen").getPagePath());
        assertEquals("café/münchen", parse("/myblog/café/münchen").getPagePath());
        WeblogPageRequest spaced = parse("/myblog/my+services/a%26b");
        assertEquals("my services/a&b", spaced.getPagePath());
        assertEquals("a&b", spaced.getPageSlug());
    }

    @Test
    void matchReturnsPage() throws Exception {
        Weblog weblog = blog();
        WeblogPage services = page(weblog, "services", null);
        WeblogPage photography = page(weblog, "photography", services);
        WeblogPageRequest request = parseFor(weblog, "/myblog/services/photography", services, photography);

        assertSame(photography, request.getWeblogPageContent());
        assertNull(request.getMovedPage());
    }

    @Test
    void mismatchReturnsNullContentAndRemembersMovedPage() throws Exception {
        Weblog weblog = blog();
        WeblogPage services = page(weblog, "services", null);
        WeblogPage photography = page(weblog, "photography", services);

        WeblogPageRequest wrongParent = parseFor(weblog, "/myblog/x/photography", services, photography);
        assertNull(wrongParent.getWeblogPageContent());
        assertSame(photography, wrongParent.getMovedPage());

        WeblogPageRequest oldTopLevel = parseFor(weblog, "/myblog/photography", services, photography);
        assertSame(photography, oldTopLevel.getMovedPage(), "asked before the content: resolved the same");
        assertNull(oldTopLevel.getWeblogPageContent());

        WeblogPageRequest movedBack = parseFor(weblog, "/myblog/services/about", services,
                page(weblog, "about", null));
        assertNull(movedBack.getWeblogPageContent());
        assertEquals("about", movedBack.getMovedPage().getPath());
    }

    /** A draft holds its slug but has no address: never content, and never a 301 that would reveal one. */
    @Test
    void aDraftIsNeitherContentNorAMovedPage() throws Exception {
        Weblog weblog = blog();
        WeblogPage services = page(weblog, "services", null);
        WeblogPage draft = page(weblog, "photography", services);
        draft.setStatus(WeblogPage.PubStatus.DRAFT);

        WeblogPageRequest request = parseFor(weblog, "/myblog/photography", services, draft);

        assertNull(request.getWeblogPageContent());
        assertNull(request.getMovedPage());
    }

    @Test
    void anUnknownSlugIsNeitherContentNorAMovedPage() throws Exception {
        Weblog weblog = blog();
        WeblogPageRequest request = parseFor(weblog, "/myblog/services/nope", page(weblog, "services", null));

        assertNull(request.getWeblogPageContent());
        assertNull(request.getMovedPage());
    }

    @Test
    void topLevelPathEqualsSlug() throws Exception {
        Weblog weblog = blog();
        WeblogPage about = page(weblog, "about", null);
        WeblogPageRequest request = parseFor(weblog, "/myblog/about", about);

        assertEquals("about", request.getPagePath());
        assertEquals("about", request.getPageSlug());
        assertSame(about, request.getWeblogPageContent());
        assertNull(request.getMovedPage());
    }

    @Test
    void frontDoorSetsFrontPagePath() throws Exception {
        Weblog weblog = blog();
        WeblogPage services = page(weblog, "services", null);
        WeblogPage photography = page(weblog, "photography", services);
        weblog.setFrontPageId(photography.getId());
        WeblogPageRequest request = parseFor(weblog, "/myblog", services, photography);

        assertTrue(request.resolveFrontDoor());
        assertEquals("services/photography", request.getPagePath(),
                "the root takes the cache key of the page's own address");
        assertEquals("photography", request.getPageSlug());
        assertSame(photography, request.getWeblogPageContent());
        assertNull(request.getMovedPage());
    }

    /** Neither a page path nor a slug: no path, so the key and template never take the page branch. */
    @Test
    void otherViewsHaveNoPagePath() throws Exception {
        assertNull(parse("/myblog").getPagePath());
        assertNull(parse("/myblog/entry/x").getPagePath());
        assertNull(parse("/myblog/posts").getPagePath());
        assertNull(parse("/myblog/page/archive").getPagePath());
    }

    /** A slug set without a path (older callers) answers that slug as its path. */
    @Test
    void aSlugSetAloneIsItsOwnPath() throws Exception {
        WeblogPageRequest request = parse("/myblog");
        request.setPageSlug("about");

        assertEquals("about", request.getPagePath());
    }
}
