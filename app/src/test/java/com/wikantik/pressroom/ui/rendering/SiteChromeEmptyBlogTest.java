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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport;
import com.wikantik.pressroom.ui.rendering.velocity.InvalidReferenceRecorder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A site with nothing in it yet (sites phase 1, acceptance criterion 8): a
 * blog with a custom domain and no logo, no menu, no pages, no posts and no
 * tagline renders every page type on every bundled theme without an error,
 * answering 200 or the page type's normal empty answer (404 for a page or
 * post that does not exist), with no platform piece and no Velocity source
 * left in the output: no literal reference or directive in the markup, and
 * nothing unresolved beyond what the shipped templates test for on purpose
 * ({@link StrictReferences}).
 *
 * <p>The search is for a word nothing on the install contains, so it is this
 * blog's empty answer; other blogs' hits are {@link SiteChromeRenderingTest}'s
 * to hold.
 */
class SiteChromeEmptyBlogTest {

    /** What the shipped templates leave unresolved on these renders, each with its reason. */
    private static final Set<String> EXPECTED_REFERENCES = Set.of(
            "frontpage:Weblog|standard: $pager.nextLink", // null on the last page; tested with #if
            "frontpage:Weblog|standard: $pager.prevLink", // null on the first page; tested with #if
            "frontpage:_header|standard: $fdMetaTitle", // null unless a static page has a meta title; tested with #if in frontpage _header.vm
            "frontpage:_header|standard: $fdPageTitle", // unset on the home view; tested with #elseif in frontpage _header.vm
            "frontpage:_header|standard: $fdReading", // unset except on a page whose title is the h1; tested with #if in frontpage _header.vm
            "frontpage:_header|standard: $fdTab", // unset on a static page and a 404; compared with == in frontpage _header.vm
            "journal:Weblog|standard: $model.tags", // null when the view is not a tag view; tested with #if/#elseif
            "journal:Weblog|standard: $model.weblogCategory", // null when the view is not a category view; tested with #if/#elseif
            "journal:Weblog|standard: $model.weblogDateLabel", // null when the view is not a date archive; tested with #elseif
            "journal:Weblog|standard: $pager.nextLink", // null on the last page; tested with #if
            "journal:Weblog|standard: $pager.prevLink", // null on the first page; tested with #if
            "portfolio:Weblog|standard: $model.tags", // null when the view is not a tag view; tested with #if/#elseif
            "portfolio:Weblog|standard: $model.weblogCategory", // null when the view is not a category view; tested with #if/#elseif
            "portfolio:Weblog|standard: $model.weblogDateLabel", // null when the view is not a date archive; tested with #elseif
            "portfolio:Weblog|standard: $pager.nextLink", // null on the last page; tested with #if
            "portfolio:Weblog|standard: $pager.prevLink", // null on the first page; tested with #if
            "site:Weblog|standard: $model.tags", // null when the view is not a tag view; tested with #if/#elseif
            "site:Weblog|standard: $model.weblogCategory", // null when the view is not a category view; tested with #if/#elseif
            "site:Weblog|standard: $model.weblogDateLabel", // null when the view is not a date archive; tested with #elseif
            "site:Weblog|standard: $pager.nextLink", // null on the last page; tested with #if
            "site:Weblog|standard: $pager.prevLink", // null on the first page; tested with #if
            "site:_header|standard: $model.getSiteLogo()", // null when the blog has no usable logo (PageModel#getSiteLogo); assigned to $stLogo, which is tested with #if
            "site:_header|standard: $stLogo", // unset when the blog has no usable logo; tested with #if($stLogo), and the wordmark shows the name alone
            "site:_header|standard: stLogo", // #set of a null logo (no usable logo)
            "travel:Weblog|standard: $model.tags", // null when the view is not a tag view; tested with #if/#elseif
            "travel:Weblog|standard: $model.weblogCategory", // null when the view is not a category view; tested with #if/#elseif
            "travel:Weblog|standard: $model.weblogDateLabel", // null when the view is not a date archive; tested with #elseif
            "travel:Weblog|standard: $pager.nextLink", // null on the last page; tested with #if
            "travel:Weblog|standard: $pager.prevLink", // null on the first page; tested with #if
            "weblog.vm: $model.getFavicon()", // null when the blog names no usable favicon (PageModel#getFavicon); assigned to $faviconImage, which is tested with #if
            "weblog.vm: $faviconImage", // unset when the blog names no usable favicon; tested with #if($faviconImage), and the head carries the platform tag
            "weblog.vm: faviconImage", // #set of a null favicon (no usable favicon)
            "weblog.vm: $analytics.websiteId()", // null unless the weblog is registered with Umami; tested with $utils.isNotEmpty
            "weblog.vm: $colophonFacts.copyrightText", // null unless the weblog sets copyright text; tested with $utils.isNotEmpty
            "weblog.vm: $colophonFacts.privacyUrl", // null unless a privacy URL is configured; tested with $utils.isNotEmpty
            "weblog.vm: $model.canonicalUrl", // null when no canonical URL applies; assigned to $seoCanonical, which is tested with #if
            "weblog.vm: $model.page", // null when the view is not a static page; tested with #if / negated in #set
            "weblog.vm: $model.tags", // null when the view is not a tag view; tested with #if/#elseif
            "weblog.vm: $model.term", // null outside a search; tested with $utils.isNotEmpty
            "weblog.vm: $model.weblogCategory", // null when the view is not a category view; tested with #if/#elseif
            "weblog.vm: $model.weblogDate", // null when the view is not a date archive; tested with #if / negated in #set
            "weblog.vm: $seoBusinessJson", // null when the weblog has no business profile; tested with #if
            "weblog.vm: $seoCanonical", // null when no canonical URL applies; tested with #if
            "weblog.vm: $site", // bound only on the aggregated front page; absence is the test in #if(!$site && ...) in showWeblogSearchAgainForm
            "weblog.vm: $trackerSiteId", // #set of a null website id; tested with $utils.isNotEmpty
            "weblog.vm: $utils.businessJsonLd()", // returns null when the weblog has no business profile; the result is tested with #if($seoBusinessJson)
            "weblog.vm: seoBusinessJson", // #set of a null business JSON-LD; tested with #if
            "weblog.vm: seoCanonical", // #set of a null canonical URL; tested with #if
            "weblog.vm: trackerSiteId" // #set of a null website id; tested with $utils.isNotEmpty
    );

    /** As ThemeReferenceLeakTest: a Velocity reference or directive left as literal text. */
    private static final Pattern LEAK = Pattern.compile(
            "\\$!?\\{?[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*"
                    + "|#(show[A-Za-z]+\\(|foreach\\b|if\\b|elseif\\b|else\\b|end\\b|set\\b|macro\\b|parse\\b)");

    /** A word no post or page on the install contains. */
    private static final String NOTHING = "zebrafinchquartz";

    private final SiteChromeFixture fixture = new SiteChromeFixture("chromeempty");
    private final List<Weblog> empties = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
    }

    @AfterEach
    void tearDown() throws Exception {
        for (Weblog empty : empties) {
            TestUtils.teardownWeblog(empty.getId());
        }
        TestUtils.endSession(true);
        fixture.tearDown();
    }

    @Test
    void emptyCustomDomainBlogRendersWithoutErrorOnEveryThemeAndPageType() throws Exception {
        List<String> failures = new ArrayList<>();
        InvalidReferenceRecorder.clear();
        try (var _ = SiteChromeFixture.ssoOn()) {
            for (String theme : SiteChromeFixture.THEMES) {
                Weblog empty = emptySite("chromeemptysite" + theme, theme);
                for (Map.Entry<String, MockHttpServletRequest> page : requests(empty).entrySet()) {
                    String label = theme + " " + page.getKey();
                    MockHttpServletRequest request = page.getValue();
                    boolean search = request.getServletPath().equals(SiteChromeFixture.SEARCH_SERVLET);
                    MockHttpServletResponse response = RenderingTestSupport.execute(search
                            ? RenderingTestSupport.searchServlet() : RenderingTestSupport.pageServlet(), request);
                    TestUtils.endSession(true);
                    int status = response.getStatus();
                    String body = response.getContentAsString();
                    if (status != 200 && status != 404) {
                        failures.add(label + ": status " + status);
                        continue;
                    }
                    List<String> pieces = SiteChromeFixture.platformPiecesIn(body);
                    if (!pieces.isEmpty()) {
                        failures.add(label + ": platform pieces " + pieces);
                    }
                    if (status == 200) {
                        List<String> links = SiteChromeFixture.foreignLinksIn(empty, body);
                        if (!links.isEmpty()) {
                            failures.add(label + ": links off the blog " + links);
                        }
                    }
                    Matcher leak = LEAK.matcher(SiteChromeFixture.markup(body));
                    if (leak.find()) {
                        failures.add(label + ": Velocity source in the output: " + leak.group());
                    }
                }
            }
        }
        assertTrue(failures.isEmpty(), "an empty site did not render cleanly:\n  " + String.join("\n  ", failures));
        StrictReferences.assertRecordedExactly("SiteChromeEmptyBlogTest", EXPECTED_REFERENCES);
    }

    /** One request for each page type of the blog, in the fixture's order; the page and the post do not exist. */
    private static Map<String, MockHttpServletRequest> requests(Weblog blog) {
        String handle = blog.getHandle();
        String category = blog.getWeblogCategories().iterator().next().getName();
        Map<String, MockHttpServletRequest> requests = new LinkedHashMap<>();
        requests.put("FRONT_DOOR", get("/" + handle + "/"));
        requests.put("PAGE", get("/" + handle + "/" + SiteChromeFixture.PAGE_SLUG));
        requests.put("POSTS", get("/" + handle + "/posts"));
        requests.put("ENTRY", get("/" + handle + "/entry/nothing-here"));
        requests.put("CATEGORY", get("/" + handle + "/category/" + category));
        MockHttpServletRequest search = RenderingTestSupport.anonymousGet(SiteChromeFixture.SEARCH_SERVLET, "/" + handle);
        search.setParameter("q", NOTHING);
        requests.put("SEARCH", search);
        return requests;
    }

    private static MockHttpServletRequest get(String pathInfo) {
        return RenderingTestSupport.anonymousGet(SiteChromeFixture.PAGE_SERVLET, pathInfo);
    }

    /** A blog with a custom domain and nothing else: no tagline, no icon, no pages, no posts, no menu. */
    private Weblog emptySite(String handle, String theme) throws Exception {
        Weblog blog = TestUtils.setupWeblog(handle,
                TestUtils.weblogger().getUserManager().getUserByUserName(fixture.ownerName()));
        TestUtils.endSession(true);
        Weblog managed = TestUtils.getManagedWebsite(blog);
        managed.setEditorTheme(theme);
        managed.setTagline(null);
        managed.setIconPath(null);
        managed.setCommentsEnabled(Boolean.TRUE);
        managed.setCustomDomain(SiteChromeFixture.customDomainOf(handle));
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        empties.add(managed);
        RenderingTestSupport.clearRenderCaches();
        return TestUtils.getManagedWebsite(managed);
    }
}
