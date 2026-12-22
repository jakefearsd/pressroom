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
package com.wikantik.pressroom.ui.rendering.servlets;

import com.wikantik.pressroom.ui.core.security.sso.SsoSessions;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;
import com.wikantik.pressroom.ui.rendering.util.cache.RenderCache;
import com.wikantik.pressroom.ui.rendering.util.cache.RenderCaches;
import com.wikantik.pressroom.util.DiscoveryGeneration;
import com.wikantik.pressroom.util.cache.CachedContent;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What {@link PageServlet} does before it renders anything: conditional GETs,
 * the page cache, and the way both of them change for a signed-in reader.
 *
 * <p>The existing rendering tests all take the render path. These take the ones
 * that avoid it, which is most requests on a live site -- and where the
 * failures are silent by construction. A cache key that stops varying serves
 * one reader the page built for another; a 304 handed to a signed-in author
 * shows them a page with no edit links and no way to tell why.
 */
class PageServletCachingTest {

    private static final DateTimeFormatter HTTP_DATE = DateTimeFormatter
            .ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            .withZone(ZoneOffset.UTC);

    private User user;
    private Weblog weblog;
    private WeblogEntry entry;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        clearPageCaches();

        user = TestUtils.setupUser("pagecacheuser");
        weblog = TestUtils.setupWeblog("pagecacheblog", user);
        entry = TestUtils.setupWeblogEntry("cached-entry", weblog, user);
        TestUtils.endSession(true);

        // saveWeblog stamps lastModified with "now" whatever it was set to, so
        // the backdating below does not survive the save. What matters is the
        // stored value: a sentinel planted in that same millisecond counts as
        // stale (LazyExpiringCacheEntry treats a same-millisecond change as
        // newer), so wait for the clock to pass it before any test plants one.
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setLastModified(new Timestamp(
                Instant.now().minusSeconds(3600).toEpochMilli()));
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        long stamped = TestUtils.getManagedWebsite(weblog).getLastModified().getTime();
        TestUtils.endSession(true);
        while (System.currentTimeMillis() <= stamped) {
            Thread.onSpinWait();
        }
    }

    /**
     * CacheManager.clear() does not reach the per-weblog page cache, and these
     * tests seed it with a sentinel under the key of a weblog whose handle every
     * method reuses: an entry left behind would be served to the next method.
     */
    private static void clearPageCaches() {
        RenderCaches.forPage(false).clear();
        RenderCaches.forPage(true).clear();
    }

    @AfterEach
    void tearDown() throws Exception {
        clearPageCaches();
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    // ------------------------------------------------------ conditional GETs

    @Test
    void aFirstRequestCarriesALastModifiedHeader() throws Exception {
        MockHttpServletResponse response = get(null);

        assertEquals(200, response.getStatus());
        assertTrue(response.getHeader("Last-Modified") != null,
                "without this header a reader can never make a conditional request");
    }

    /**
     * The saving that matters on a busy blog: a reader who already has the page
     * is told so rather than sent it again.
     */
    @Test
    void anUnchangedPageAnswersNotModified() throws Exception {
        MockHttpServletResponse first = get(null);
        String lastModified = first.getHeader("Last-Modified");

        MockHttpServletResponse second = get(lastModified);

        assertEquals(304, second.getStatus(),
                "the same page, unchanged, must not be sent twice");
        assertEquals(0, second.getContentAsByteArray().length,
                "and a 304 carries no body");
    }

    @Test
    void aPageModifiedSinceTheReadersCopyIsSentInFull() throws Exception {
        String longAgo = HTTP_DATE.format(Instant.now().minusSeconds(86_400 * 30));

        MockHttpServletResponse response = get(longAgo);

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("cached-entry")
                        || response.getContentAsByteArray().length > 0,
                "a stale conditional request must be answered with the page");
    }

    /**
     * Deliberately skipped for a signed-in reader. The scenario the servlet
     * guards against: an author views their weblog anonymously, signs in, and
     * would otherwise be handed the 304 for the anonymous copy -- a page with
     * none of their edit links, and no way to tell why.
     */
    @Test
    void aSignedInReaderIsNeverAnsweredNotModified() throws Exception {
        MockHttpServletResponse anonymous = get(null);
        String lastModified = anonymous.getHeader("Last-Modified");

        MockHttpServletResponse signedIn = get(lastModified, user.getUserName());

        assertNotEquals(304, signedIn.getStatus(),
                "a signed-in author must get the page built for them, not the "
                        + "anonymous copy's 304");
    }

    /**
     * Characterisation test: written before the refactor, passes against the old code.
     * A cache hit repeats the headers of the render it replays: the content type
     * and length come from the cached copy and Last-Modified is set before the read.
     */
    @Test
    void aCacheHitCarriesTheContentTypeLengthAndLastModifiedOfTheRender() throws Exception {
        MockHttpServletResponse first = get(null);
        MockHttpServletResponse second = get(null);

        assertEquals(first.getContentType(), second.getContentType());
        assertEquals(first.getContentLength(), second.getContentLength());
        assertEquals(first.getHeader("Last-Modified"), second.getHeader("Last-Modified"));
        assertTrue(second.getHeader("Last-Modified") != null);
    }

    /**
     * Characterisation test: written before the refactor, passes against the old code.
     * Last-Modified is set only for an anonymous reader; a signed-in render has none.
     */
    @Test
    void aSignedInResponseCarriesNoLastModified() throws Exception {
        MockHttpServletResponse signedIn = get(null, user.getUserName());

        assertEquals(200, signedIn.getStatus());
        assertEquals(null, signedIn.getHeader("Last-Modified"));
    }

    // ----------------------------------------------------------- page caching

    /**
     * A second anonymous request for the same page is served from the cache.
     * Asserted on the bytes rather than on a hit counter, because identical
     * output is the thing callers actually depend on.
     */
    @Test
    void aRepeatedAnonymousRequestIsServedFromCache() throws Exception {
        byte[] first = get(null).getContentAsByteArray();
        byte[] second = get(null).getContentAsByteArray();

        assertTrue(first.length > 0, "the first request must render something");
        assertEquals(new String(first), new String(second),
                "the cached copy must be byte-identical to what was rendered");
    }

    /**
     * The cache key has to separate a signed-in reader's view from the
     * anonymous one. If it stopped doing so, the first author to view their own
     * weblog would poison the cache with a page carrying edit links for every
     * anonymous reader after them.
     */
    @Test
    void aSignedInViewIsCachedSeparatelyFromTheAnonymousOne() throws Exception {
        String anonymous = get(null).getContentAsString();
        String authored = get(null, user.getUserName()).getContentAsString();
        String anonymousAgain = get(null).getContentAsString();

        assertEquals(anonymous, anonymousAgain,
                "an author's visit must not change what the next anonymous reader "
                        + "is served -- that is a cache key that stopped varying by user");
        assertFalse(authored.isEmpty());
    }

    /**
     * {@code skipCache} lets an author of the weblog see a fresh render rather
     * than a cached one.
     */
    @Test
    void skipCacheBypassesTheCacheEntirely() throws Exception {
        get(null, user.getUserName());

        MockHttpServletRequest request = pageRequest(null, user.getUserName());
        request.setParameter("skipCache", "true");
        MockHttpServletResponse response = RenderingTestSupport.execute(
                RenderingTestSupport.pageServlet(), request);

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsByteArray().length > 0,
                "the page still renders, just not from the cache");
    }

    /**
     * A change to the weblog has to reach readers. WeblogPageCache has no
     * CacheHandler, so nothing evicts it -- entries expire lazily against
     * weblog.lastModified, and saveWeblog bumping that is the only thing
     * standing between an edit and a stale page.
     */
    @Test
    void bumpingTheWeblogsLastModifiedExpiresTheCachedPage() throws Exception {
        String before = get(null).getContentAsString();
        assertFalse(before.isEmpty());

        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setName("Renamed while cached");
        managed.setLastModified(new Timestamp(Instant.now().toEpochMilli()));
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);

        String after = get(null).getContentAsString();

        assertTrue(after.contains("Renamed while cached"),
                "a cached page must expire once the weblog it belongs to changes");
    }

    /**
     * A POST reaches the same rendering as a GET but never from the cache. The
     * comment servlet forwards here after a post so the reader sees their own
     * comment, or the moderation message about it -- serving that from the
     * cache would show them the page as it was before they wrote anything.
     */
    @Test
    void aPostRendersLikeAGetButAlwaysSkipsTheCache() throws Exception {
        get(null);

        MockHttpServletRequest request = pageRequest(null, null);
        request.setMethod("POST");
        MockHttpServletResponse response = RenderingTestSupport.execute(
                RenderingTestSupport.pageServlet(), request);

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsByteArray().length > 0,
                "a POST must still render the page");
        assertEquals("true", request.getAttribute("skipCache"),
                "and must have marked the request as bypassing the cache");
    }

    // ------------------------------------------- what the cache really does

    private static final String SENTINEL = "SERVED-FROM-THE-CACHE";

    /** A sentinel's basis: current for any request. */
    private static final RenderCache.Basis FRESH = new RenderCache.Basis(Long.MAX_VALUE, Long.MAX_VALUE);

    /** A basis every entry is current against: "is anything cached here?". */
    private static final RenderCache.Basis ANY = new RenderCache.Basis(0L, 0L);

    private static CachedContent sentinel() throws Exception {
        CachedContent content = new CachedContent(64, "text/html; charset=utf-8");
        content.getCachedWriter().print(SENTINEL);
        content.flush();
        return content;
    }

    private String keyFor(MockHttpServletRequest request) throws Exception {
        return RenderCaches.forPage(false).generateKey(
                new WeblogPageRequest(TestUtils.weblogger(), request));
    }

    private boolean cacheHolds(String key) {
        RenderCache<WeblogPageRequest> cache = RenderCaches.forPage(false);
        return cache.get(key, ANY) != null;
    }

    /** Characterisation of the shipped read path, with the cache genuinely in play. */
    @Test
    void anAnonymousRequestIsAnsweredFromTheEntryHoldingItsKey() throws Exception {
        RenderCaches.forPage(false).put(keyFor(pageRequest(null, null)), sentinel(), FRESH);

        MockHttpServletResponse response = get(null);

        assertEquals(SENTINEL, response.getContentAsString());
        assertEquals(SENTINEL.length(), response.getContentLength());
        assertEquals("text/html; charset=utf-8", response.getContentType());
    }

    @Test
    void aSignedInReaderIsNotHandedTheEntryKeptForAnonymousReaders() throws Exception {
        MockHttpServletRequest anonymous = pageRequest(null, null);
        MockHttpServletRequest signedIn = pageRequest(null, user.getUserName());
        RenderCaches.forPage(false).put(keyFor(anonymous), sentinel(), FRESH);

        assertNotEquals(keyFor(anonymous), keyFor(signedIn));
        assertTrue(keyFor(signedIn).contains("/user=" + user.getUserName()), keyFor(signedIn));
        assertNotEquals(SENTINEL, get(null, user.getUserName()).getContentAsString());
    }

    /**
     * The parameter forces a fresh render for an author of the weblog (their
     * own preview of a published change), and that render replaces the entry
     * under their own key.
     */
    @Test
    void theSkipCacheParameterLetsAnAuthorIgnoreAnExistingEntryAndRepopulateIt() throws Exception {
        String key = keyFor(pageRequest(null, user.getUserName()));
        RenderCaches.forPage(false).put(key, sentinel(), FRESH);
        MockHttpServletRequest request = pageRequest(null, user.getUserName());
        request.setParameter("skipCache", "true");

        MockHttpServletResponse response = RenderingTestSupport.execute(
                RenderingTestSupport.pageServlet(), request);

        assertNotEquals(SENTINEL, response.getContentAsString());
        assertEquals(response.getContentAsString(),
                RenderCaches.forPage(false).get(key, ANY).getContentAsString(),
                "a parameter suppresses the read only; the fresh render replaces the entry");
    }

    /**
     * Anyone could add {@code ?skipCache} to any url: every such request was a
     * full render that then overwrote the shared entry, a free way to make the
     * server render on every hit (code review, 2026-11-03). An anonymous
     * reader's parameter is ignored.
     */
    @Test
    void anAnonymousSkipCacheParameterIsAnsweredFromTheCache() throws Exception {
        String key = keyFor(pageRequest(null, null));
        RenderCaches.forPage(false).put(key, sentinel(), FRESH);
        MockHttpServletRequest request = pageRequest(null, null);
        request.setParameter("skipCache", "true");

        MockHttpServletResponse response = RenderingTestSupport.execute(
                RenderingTestSupport.pageServlet(), request);

        assertEquals(SENTINEL, response.getContentAsString(), "the cached page is served");
        assertEquals(SENTINEL, RenderCaches.forPage(false).get(key, ANY).getContentAsString(),
                "and left in place");
    }

    /** A signed-in reader who cannot write to this weblog is no author of it. */
    @Test
    void aSignedInNonAuthorsSkipCacheParameterIsAnsweredFromTheCache() throws Exception {
        User reader = TestUtils.setupUser("pagecachereader");
        TestUtils.endSession(true);
        try {
            String key = keyFor(pageRequest(null, reader.getUserName()));
            RenderCaches.forPage(false).put(key, sentinel(), FRESH);
            MockHttpServletRequest request = pageRequest(null, reader.getUserName());
            request.setParameter("skipCache", "true");

            MockHttpServletResponse response = RenderingTestSupport.execute(
                    RenderingTestSupport.pageServlet(), request);

            assertEquals(SENTINEL, response.getContentAsString());
        } finally {
            TestUtils.teardownUser(reader.getUserName());
            TestUtils.endSession(true);
        }
    }

    /**
     * {@code ?skipCache} is an author's right, so a limited session's is ignored. It shapes no output: the
     * page rendered for the account is the same bytes under the same key, limited or not, edit links included.
     */
    @Test
    void aLimitedSessionCannotForceARenderAndIsServedTheSamePage() throws Exception {
        String name = user.getUserName();
        String key = keyFor(pageRequest(null, name));
        try {
            SecurityContextHolder.getContext().setAuthentication(SsoSessions.publicSignIn(name, "admin"));
            byte[] unlocked = get(null, name).getContentAsByteArray();
            RenderingTestSupport.clearRenderCaches();
            SecurityContextHolder.getContext().setAuthentication(SsoSessions.limited(name));
            assertArrayEquals(unlocked, get(null, name).getContentAsByteArray());

            RenderCaches.forPage(false).put(key, sentinel(), FRESH);
            MockHttpServletRequest request = pageRequest(null, name);
            request.setParameter("skipCache", "true");
            assertEquals(SENTINEL, RenderingTestSupport.execute(
                    RenderingTestSupport.pageServlet(), request).getContentAsString());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void theSkipCacheAttributeNeitherReadsNorWrites() throws Exception {
        String key = keyFor(pageRequest(null, null));
        RenderCaches.forPage(false).put(key, sentinel(), FRESH);
        MockHttpServletRequest request = pageRequest(null, null);
        request.setAttribute("skipCache", "true");

        MockHttpServletResponse response = RenderingTestSupport.execute(
                RenderingTestSupport.pageServlet(), request);

        assertNotEquals(SENTINEL, response.getContentAsString());
        assertEquals(SENTINEL, RenderCaches.forPage(false).get(key, ANY).getContentAsString(),
                "internally uncacheable content must leave the cache untouched");
    }

    @Test
    void aRenderPopulatesTheCacheAndAnEntryOlderThanTheWeblogIsNotServed() throws Exception {
        MockHttpServletRequest request = pageRequest(null, null);
        String key = keyFor(request);
        assertFalse(cacheHolds(key), "nothing is cached before the first request");

        String rendered = get(null).getContentAsString();

        assertTrue(cacheHolds(key), "the first render must be stored");
        assertEquals(rendered, RenderCaches.forPage(false).get(key, ANY).getContentAsString());
        long afterTheEntryWasStored = System.currentTimeMillis() + 60_000;
        assertEquals(null, RenderCaches.forPage(false).get(key,
                        new RenderCache.Basis(afterTheEntryWasStored, DiscoveryGeneration.current())),
                "an entry older than the weblog's lastModified is expired, not served");
    }

    /** With cache.excludeOwnerEditPages on, a signed-in render is neither read from nor written to the cache. */
    @Test
    void withOwnerPagesExcludedASignedInRenderIsNeverCached() throws Exception {
        com.wikantik.pressroom.ui.rendering.servlets.PageServlet servlet = RenderingTestSupport.pageServlet();
        ReflectionTestUtils.setField(servlet, "excludeOwnerPages", true);
        MockHttpServletRequest signedIn = pageRequest(null, user.getUserName());
        String key = keyFor(signedIn);
        RenderCaches.forPage(false).put(key, sentinel(), FRESH);

        MockHttpServletResponse response = RenderingTestSupport.execute(servlet, signedIn);

        assertNotEquals(SENTINEL, response.getContentAsString(), "the read side is closed to a signed-in reader");
        assertEquals(SENTINEL, RenderCaches.forPage(false).get(key, ANY).getContentAsString(),
                "and the write side leaves the existing entry alone");
    }

    // ------------------------------------------------------- the front door

    /** A published page named as the blog's front page; returns its slug request. */
    private MockHttpServletRequest givenAFrontPage() throws Exception {
        com.wikantik.pressroom.pojos.WeblogPage page = new com.wikantik.pressroom.pojos.WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(weblog));
        page.setSlug("start-here");
        page.setTitle("Start Here");
        page.setContent("Front page body");
        page.setStatus(com.wikantik.pressroom.pojos.WeblogPage.PubStatus.PUBLISHED);
        TestUtils.weblogger().getWeblogPageManager().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setFrontPageId(page.getId());
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        long stamped = TestUtils.getManagedWebsite(weblog).getLastModified().getTime();
        TestUtils.endSession(true);
        while (System.currentTimeMillis() <= stamped) {
            Thread.onSpinWait();
        }
        MockHttpServletRequest slug = RenderingTestSupport
                .anonymousGet("/pressroom-ui/rendering/page", "/pagecacheblog/start-here");
        slug.removeAttribute("skipCache");
        return slug;
    }

    /**
     * The front door is resolved before the key: the root is cached under the
     * key of /handle/slug (the same page, the same bytes), so the entry one
     * address stored answers the other.
     */
    @Test
    void theRootWithAFrontPageSharesTheKeyOfThePagesOwnAddress() throws Exception {
        MockHttpServletRequest slug = givenAFrontPage();
        RenderCaches.forPage(false).put(keyFor(slug), sentinel(), FRESH);

        assertEquals(SENTINEL, get(null).getContentAsString(),
                "the root is answered from the entry kept for /pagecacheblog/start-here");
    }

    @Test
    void aRootRenderOfTheFrontPageIsStoredUnderThePagesKey() throws Exception {
        MockHttpServletRequest slug = givenAFrontPage();

        String rendered = get(null).getContentAsString();

        assertTrue(rendered.contains("Front page body"), rendered);
        assertTrue(cacheHolds(keyFor(slug)), "stored under the page's key");
        assertFalse(cacheHolds(keyFor(pageRequest(null, null))),
                "not under the plain listing key, which /posts uses");
    }

    // ---------------------------------------------------------------- helpers

    private MockHttpServletResponse get(String ifModifiedSince) throws Exception {
        return get(ifModifiedSince, null);
    }

    private MockHttpServletResponse get(String ifModifiedSince, String signedInAs)
            throws Exception {
        return RenderingTestSupport.execute(RenderingTestSupport.pageServlet(),
                pageRequest(ifModifiedSince, signedInAs));
    }

    private MockHttpServletRequest pageRequest(String ifModifiedSince, String signedInAs) {
        MockHttpServletRequest request = RenderingTestSupport
                .anonymousGet("/pressroom-ui/rendering/page", "/pagecacheblog");
        // anonymousGet marks every request skipCache so the render tests never
        // see a stale page; this class is about the cache, so it must not.
        // Without this the "served from cache" tests below passed without the
        // cache ever being read or written.
        request.removeAttribute("skipCache");
        if (ifModifiedSince != null) {
            request.addHeader("If-Modified-Since", ifModifiedSince);
        }
        if (signedInAs != null) {
            request.setUserPrincipal(() -> signedInAs);
        }
        return request;
    }
}
