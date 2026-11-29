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
package com.wikantik.pressroom.business.jsonld;

import java.util.List;

import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.jsonld.BreadcrumbJsonLd.Crumb;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The one producer of a static page's trail (the JSON-LD and the visible
 * crumbs read it): site front page in PLATFORM mode only, the blog (not the
 * site space), each PUBLISHED ancestor top first, the page.
 */
class PageTrailTest {

    private static final Crumb SITE = new Crumb("Front page", "https://site.example/");

    private Weblog blog;
    private URLStrategy urls;

    @BeforeEach
    void setUp() {
        blog = new Weblog();
        blog.setHandle("blog");
        blog.setName("Fish & \"Chips\"");
        urls = mock(URLStrategy.class);
        when(urls.getWeblogURL(any(Weblog.class), any(), eq(true)))
                .thenAnswer(call -> call.<Weblog>getArgument(0).isSiteSpace() ? "https://site.example/"
                        : "https://site.example/blog/");
        // the real strategy's rule, in short: the blog's front page is the root, any other page its path
        when(urls.getWeblogStaticPageURL(any(Weblog.class), any(WeblogPage.class), anyBoolean()))
                .thenAnswer(call -> {
                    Weblog w = call.getArgument(0);
                    WeblogPage p = call.getArgument(1);
                    String root = w.isSiteSpace() ? "https://site.example/" : "https://site.example/blog/";
                    return p.getId().equals(w.getFrontPageId()) ? root : root + p.getPath();
                });
    }

    private WeblogPage page(String id, String title, WeblogPage parent, WeblogPage.PubStatus status) {
        WeblogPage page = new WeblogPage();
        page.setId(id);
        page.setSlug(id);
        page.setTitle(title);
        page.setWeblog(blog);
        page.setStatus(status);
        page.setParent(parent);
        return page;
    }

    private WeblogPage published(String id, String title, WeblogPage parent) {
        return page(id, title, parent, WeblogPage.PubStatus.PUBLISHED);
    }

    private static List<String> names(List<Crumb> steps) {
        return steps.stream().map(Crumb::name).toList();
    }

    @Test
    void platformChildIsSiteBlogParentPage() {
        WeblogPage parent = published("services", "Services", null);
        WeblogPage child = published("photo", "Photography", parent);

        List<Crumb> steps = PageTrail.steps(blog, child, urls, SITE, null);

        assertEquals(List.of("Front page", "Fish & \"Chips\"", "Services", "Photography"), names(steps));
        assertEquals("https://site.example/blog/services", steps.get(2).url());
        assertEquals("https://site.example/blog/services/photo", steps.get(3).url());
    }

    @Test
    void siteModeStartsAtTheBlog() {
        WeblogPage child = published("photo", "Photography", published("services", "Services", null));

        assertEquals(List.of("Fish & \"Chips\"", "Services", "Photography"),
                names(PageTrail.steps(blog, child, urls, null, null)));
    }

    @Test
    void siteSpaceHasNoBlogStep() {
        blog.setSiteSpace(true);
        WeblogPage child = published("photo", "Photography", published("services", "Services", null));

        assertEquals(List.of("Front page", "Services", "Photography"),
                names(PageTrail.steps(blog, child, urls, SITE, null)));
    }

    @Test
    void aFrontPageParentMergesIntoTheBlogStep() {
        WeblogPage home = published("home", "Home", null);
        blog.setFrontPageId("home");
        WeblogPage child = published("x", "Child", home);

        List<Crumb> steps = PageTrail.steps(blog, child, urls, SITE, null);

        assertEquals(List.of("Front page", "Fish & \"Chips\"", "Child"), names(steps));
    }

    @Test
    void anUnpublishedOrTrashedAncestorIsOmitted() {
        WeblogPage top = published("top", "Top", null);
        WeblogPage draft = page("mid", "Middle", top, WeblogPage.PubStatus.DRAFT);
        WeblogPage child = published("leaf", "Leaf", draft);
        assertEquals(List.of("Fish & \"Chips\"", "Top", "Leaf"),
                names(PageTrail.steps(blog, child, urls, null, null)));

        WeblogPage trashed = page("gone", "Gone", null, WeblogPage.PubStatus.TRASHED);
        assertEquals(List.of("Fish & \"Chips\"", "Orphan"),
                names(PageTrail.steps(blog, published("orphan", "Orphan", trashed), urls, null, null)));
    }

    @Test
    void aTopLevelPageHasNoTrail() {
        assertEquals(List.of(), PageTrail.steps(blog, published("about", "About", null), urls, SITE, null));
    }

    @Test
    void theFrontPageServedAtTheRootHasNoTrailEvenWithAParent() {
        WeblogPage parent = published("services", "Services", null);
        WeblogPage front = published("home", "Home", parent);
        blog.setFrontPageId("home");

        assertEquals(List.of(), PageTrail.steps(blog, front, urls, SITE, null));
    }

    @Test
    void theLastStepIsTheCanonicalAndTitlesAreRaw() {
        WeblogPage child = published("photo", "<script>\"&", published("services", "Services", null));

        List<Crumb> steps = PageTrail.steps(blog, child, urls, null, "https://custom.example/services/photo");

        assertEquals("<script>\"&", steps.get(2).name());
        assertEquals("https://custom.example/services/photo", steps.get(2).url());
    }

    @Test
    void degenerateInputsGiveNoTrail() {
        assertEquals(List.of(), PageTrail.steps(null, published("a", "A", null), urls, null, null));
        assertEquals(List.of(), PageTrail.steps(blog, null, urls, null, null));
        assertEquals(List.of(), PageTrail.steps(blog, published("a", "A", published("b", "B", null)), null, null, null));
    }

    @Test
    void aTrailOfOneIsNothing() {
        blog.setSiteSpace(true);
        WeblogPage child = published("photo", "Photography", published("services", "Services", null));

        // the site space with no site step: services + photo is two, but blank names are dropped
        WeblogPage nameless = published("n", " ", published("services", "Services", null));
        assertEquals(List.of(), PageTrail.steps(blog, nameless, urls, null, null));
        assertEquals(2, PageTrail.steps(blog, child, urls, null, null).size());
    }
}
