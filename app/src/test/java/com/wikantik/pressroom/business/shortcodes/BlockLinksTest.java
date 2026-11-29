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
package com.wikantik.pressroom.business.shortcodes;

import java.util.ArrayList;
import java.util.List;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Where a block's link may point: the web, a mail address, or one of this weblog's published pages. */
class BlockLinksTest {

    private static final String ABOUT_URL = "http://example.com/blog/page/about";

    private Weblogger weblogger;
    private WeblogPageManager pages;
    private Weblog weblog;
    private WeblogPage about;
    private final List<Weblog> reads = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        weblog = new Weblog();
        weblog.setHandle("blog");
        about = new WeblogPage();
        about.setWeblog(weblog);
        about.setSlug("about");
        about.setStatus(WeblogPage.PubStatus.PUBLISHED);

        pages = mock(WeblogPageManager.class);
        when(pages.getPageBySlug(weblog, "about")).thenReturn(about);
        URLStrategy urls = mock(URLStrategy.class);
        when(urls.getWeblogStaticPageURL(weblog, about, true)).thenReturn(ABOUT_URL);
        weblogger = mock(Weblogger.class);
        when(weblogger.getWeblogPageManager()).thenReturn(pages);
        when(weblogger.getUrlStrategy()).thenReturn(urls);
    }

    private String resolve(String href) {
        return BlockLinks.resolve(weblogger, weblog, href, reads::add);
    }

    @Test
    void httpsAndMailtoPass() {
        assertEquals("https://example.com/a?b=c", resolve("  https://example.com/a?b=c "));
        assertEquals("http://example.com", resolve("http://example.com"));
        assertEquals("mailto:hello@example.com", resolve("mailto:hello@example.com"));
        assertEquals("MAILTO:hello@example.com?subject=Hi", resolve("MAILTO:hello@example.com?subject=Hi"));
        assertTrue(reads.isEmpty());
    }

    @Test
    void aMailtoWithoutAnAddressOrWithMarkupIsRefused() {
        assertNull(resolve("mailto:"));
        assertNull(resolve("mailto:a b@example.com"));
        assertNull(resolve("mailto:a\"@example.com"));
        assertNull(resolve("mailto:<a>@example.com"));
    }

    @Test
    void javascriptAndDataSchemesAreRefused() throws Exception {
        assertNull(resolve("javascript:alert(1)"));
        assertNull(resolve("JavaScript:alert(1)"));
        assertNull(resolve("data:text/html,<script>x</script>"));
        assertNull(resolve("ftp://example.com/file"));
        assertNull(resolve("https://"));
        verify(pages, never()).getPageBySlug(any(), anyString());
    }

    @Test
    void aPublishedPageSlugBecomesItsUrl() {
        assertEquals(ABOUT_URL, resolve("about"));
        assertEquals(ABOUT_URL, resolve(" about "));
        assertTrue(reads.isEmpty(), "a page of the block's own weblog is not a foreign read");
    }

    /** Authors and the card snippet write a page as "/about": one leading slash is the same slug. */
    @Test
    void aSlashLedSlugIsThePage() {
        assertEquals(ABOUT_URL, resolve("/about"));
        assertEquals(ABOUT_URL, resolve(" /about "));
        assertNull(resolve("//about"), "only one slash is taken off; //host is no slug");
        assertNull(resolve("/"));
    }

    /** A fragment is a place on the page the block is on; the sanitizer keeps it (no protocol). */
    @Test
    void aFragmentPasses() {
        assertEquals("#contact", resolve("#contact"));
        assertEquals("#section-2", resolve(" #section-2 "));
        assertNull(resolve("#"));
        assertNull(resolve("#a b"));
        assertNull(resolve("#a\"onclick"));
        assertTrue(reads.isEmpty());
    }

    /**
     * {@code tel:} is not a link a block may carry: the sanitizer allows http, https and mailto
     * only, so a phone link would lose its href on every untrusted-authors install. The block
     * form refuses it with a message instead of writing it.
     */
    @Test
    void aTelLinkIsRefused() throws Exception {
        assertNull(resolve("tel:+15551234567"));
        verify(pages, never()).getPageBySlug(any(), anyString());
    }

    @Test
    void aDraftTrashedOrUnknownSlugIsNull() {
        about.setStatus(WeblogPage.PubStatus.DRAFT);
        assertNull(resolve("about"));
        about.setStatus(WeblogPage.PubStatus.TRASHED);
        assertNull(resolve("about"));
        assertNull(resolve("nowhere"));
    }

    @Test
    void blankIsNull() {
        assertNull(resolve(null));
        assertNull(resolve(""));
        assertNull(resolve("   "));
    }

    @Test
    void aSlugOutsideAnyWeblogIsNull() throws Exception {
        assertNull(BlockLinks.resolve(weblogger, null, "about", reads::add));
        assertEquals("https://example.com", BlockLinks.resolve(weblogger, null, "https://example.com", reads::add));
        verify(pages, never()).getPageBySlug(any(), anyString());
    }

    /** A handler never throws: a runtime fault in the lookup or the url strategy drops the link and is not kept. */
    @Test
    void aRuntimeFailureIsNullAndReportsNullToReads() throws Exception {
        when(weblogger.getUrlStrategy().getWeblogStaticPageURL(weblog, about, true))
                .thenThrow(new IllegalStateException("no url strategy"));
        when(pages.getPageBySlug(weblog, "broken")).thenThrow(new IllegalStateException("closed"));

        assertNull(resolve("about"));
        assertNull(resolve("broken"));
        List<Weblog> expected = new ArrayList<>();
        expected.add(null);
        expected.add(null);
        assertEquals(expected, reads);
    }

    /** A degraded render (the button dropped because the lookup failed) must not be kept by the entry cache. */
    @Test
    void aFailedPageLookupIsNullAndReportsNullToReads() throws Exception {
        when(pages.getPageBySlug(weblog, "about")).thenThrow(new WebloggerException("db down"));

        assertNull(resolve("about"));
        List<Weblog> expected = new ArrayList<>();
        expected.add(null);
        assertEquals(expected, reads);
    }

    // --- sites phase 6: a page's full path ---

    private WeblogPage photography() throws Exception {
        WeblogPage services = new WeblogPage();
        services.setId("services-id");
        services.setWeblog(weblog);
        services.setSlug("services");
        WeblogPage photography = new WeblogPage();
        photography.setWeblog(weblog);
        photography.setSlug("photography");
        photography.setParent(services);
        photography.setStatus(WeblogPage.PubStatus.PUBLISHED);
        when(pages.getPageBySlug(weblog, "photography")).thenReturn(photography);
        when(weblogger.getUrlStrategy().getWeblogStaticPageURL(weblog, photography, true))
                .thenReturn(NESTED_URL);
        return photography;
    }

    private static final String NESTED_URL = "http://example.com/blog/services/photography";

    /** A child's full path, with or without its leading slash, links the page when it is the page's real path. */
    @Test
    void aPagesFullPathLinksIt() throws Exception {
        photography();

        assertEquals(NESTED_URL, resolve("/services/photography"));
        assertEquals(NESTED_URL, resolve("services/photography"));
        assertTrue(reads.isEmpty());
    }

    /** A bare child slug keeps resolving, to the nested address. */
    @Test
    void aBareChildSlugLinksItsNestedAddress() throws Exception {
        photography();

        assertEquals(NESTED_URL, resolve("photography"));
        assertEquals(NESTED_URL, resolve("/photography"));
    }

    /** A path whose ancestors are not the page's own is dropped, as an unknown slug is. */
    @Test
    void aPathThatIsNotThePagesRealPathIsDropped() throws Exception {
        photography();

        assertNull(resolve("/x/photography"));
        assertNull(resolve("services/photography/"));
        assertNull(resolve("a/services/photography"));
        assertNull(resolve("services//photography"));
        assertNull(resolve("/about/x"), "an unknown last segment");
        assertEquals(ABOUT_URL, resolve("about"), "a top-level page is unchanged");
        assertNull(resolve("x/about"), "a top-level page has no ancestors");
    }
}
