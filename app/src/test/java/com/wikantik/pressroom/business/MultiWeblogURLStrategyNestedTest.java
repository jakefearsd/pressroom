package com.wikantik.pressroom.business;

import com.wikantik.pressroom.config.RuntimeConfigAttachment;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A nested page's address (spec 2026-11-28-sites-phase6-page-hierarchy, "Addresses";
 * criteria 1, 9 and 15): the page overload of {@code getWeblogStaticPageURL} is the one
 * builder, emitting the page's path with each segment encoded on its own, after the
 * front-door rules. Run at the root context and under {@code /pressroom}.
 */
class MultiWeblogURLStrategyNestedTest {

    private final MultiWeblogURLStrategy strategy = new MultiWeblogURLStrategy();
    private String previousRelative;
    private String previousAbsolute;
    private RuntimeConfigAttachment runtimeConfig;

    @BeforeEach
    void setUp() {
        previousRelative = WebloggerRuntimeConfig.getRelativeContextURL();
        previousAbsolute = WebloggerRuntimeConfig.getAbsoluteContextURL();
        runtimeConfig = RuntimeConfigAttachment.answering("site.frontpage.page", "berlin");
    }

    @AfterEach
    void tearDown() {
        runtimeConfig.close();
        WebloggerRuntimeConfig.setRelativeContextURL(previousRelative);
        WebloggerRuntimeConfig.setAbsoluteContextURL(previousAbsolute);
    }

    private static void context(String ctx) {
        WebloggerRuntimeConfig.setRelativeContextURL(ctx);
        WebloggerRuntimeConfig.setAbsoluteContextURL("http://example.com" + ctx);
    }

    private static Weblog blog(String handle, String customDomain) {
        Weblog weblog = new Weblog();
        weblog.setHandle(handle);
        weblog.setCustomDomain(customDomain);
        return weblog;
    }

    private static Weblog site() {
        Weblog site = blog(Weblog.SITE_SPACE_HANDLE, null);
        site.setSiteSpace(true);
        return site;
    }

    private static WeblogPage page(Weblog weblog, String slug, WeblogPage parent) {
        WeblogPage page = new WeblogPage();
        page.setId("id-" + slug);
        page.setWeblog(weblog);
        page.setSlug(slug);
        page.setParent(parent);
        return page;
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void onTheMainHostAChildIsHandleThenItsPath(String ctx) {
        context(ctx);
        Weblog blog = blog("myblog", null);
        WeblogPage photography = page(blog, "photography", page(blog, "services", null));

        assertEquals(ctx + "/myblog/services/photography", strategy.getWeblogStaticPageURL(blog, photography, false));
        assertEquals("http://example.com" + ctx + "/myblog/services/photography",
                strategy.getWeblogStaticPageURL(blog, photography, true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void onACustomDomainTheHandleIsDropped(String ctx) {
        context(ctx);
        Weblog blog = blog("vhostblog", "vhost.example.com");
        WeblogPage photography = page(blog, "photography", page(blog, "services", null));

        assertEquals("https://vhost.example.com" + ctx + "/services/photography",
                strategy.getWeblogStaticPageURL(blog, photography, true));
        assertEquals(ctx + "/services/photography", strategy.getWeblogStaticPageURL(blog, photography, false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void aSitePageChildHangsOffTheContextRoot(String ctx) {
        context(ctx);
        Weblog site = site();
        WeblogPage munich = page(site, "munich", page(site, "guides", null));

        assertEquals(ctx + "/guides/munich", strategy.getWeblogStaticPageURL(site, munich, false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void eachSegmentIsEncodedOnItsOwn(String ctx) {
        context(ctx);
        Weblog blog = blog("myblog", null);
        WeblogPage child = page(blog, "a&b c", page(blog, "x\"y", null));

        assertEquals(ctx + "/myblog/x%22y/a%26b+c", strategy.getWeblogStaticPageURL(blog, child, false));
    }

    /** A front page links the root wherever it sits in the tree: the blog's by id, the site's by its setting. */
    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void aNestedFrontPageLinksTheRoot(String ctx) {
        context(ctx);
        Weblog blog = blog("myblog", null);
        WeblogPage start = page(blog, "start", page(blog, "home", null));
        blog.setFrontPageId(start.getId());
        assertEquals(ctx + "/myblog/", strategy.getWeblogStaticPageURL(blog, start, false));

        Weblog site = site();
        WeblogPage berlin = page(site, "berlin", page(site, "guides", null));
        assertEquals(ctx + "/", strategy.getWeblogStaticPageURL(site, berlin, false));
    }

    /** A child of a front page has nothing special in its address: under front page "home" it is /home/x. */
    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void aChildOfAFrontPageKeepsTheFrontPagesSlugInItsPath(String ctx) {
        context(ctx);
        Weblog blog = blog("myblog", null);
        WeblogPage home = page(blog, "home", null);
        blog.setFrontPageId(home.getId());

        assertEquals(ctx + "/myblog/home/x", strategy.getWeblogStaticPageURL(blog, page(blog, "x", home), false));
    }

    /** A characterisation: the slug overload, kept for a slug that names no page yet, is unchanged. */
    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void theSlugOverloadIsUnchanged(String ctx) {
        context(ctx);
        assertEquals(ctx + "/myblog/photography", strategy.getWeblogStaticPageURL(blog("myblog", null),
                "photography", false));
        assertEquals(ctx + "/", strategy.getWeblogStaticPageURL(site(), "berlin", false));
        assertEquals(ctx + "/about", strategy.getWeblogStaticPageURL(site(), "about", false));
    }

    /** A characterisation: a top-level page's address is what it was. */
    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void aTopLevelPageIsUnchanged(String ctx) {
        context(ctx);
        Weblog blog = blog("myblog", null);
        assertEquals(ctx + "/myblog/about", strategy.getWeblogStaticPageURL(blog, page(blog, "about", null), false));
        assertEquals(ctx + "/about", strategy.getWeblogStaticPageURL(site(), page(site(), "about", null), false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void thePreviewStrategyInheritsTheNestedAddress(String ctx) {
        context(ctx);
        PreviewURLStrategy preview = new PreviewURLStrategy("journal");
        Weblog blog = blog("myblog", null);
        WeblogPage photography = page(blog, "photography", page(blog, "services", null));

        assertEquals(ctx + "/pressroom-ui/authoring/preview/myblog/services/photography",
                preview.getWeblogStaticPageURL(blog, photography, false));
    }

    /** A characterisation: a page with no slug has no address, as the slug overload it used to call answered. */
    @ParameterizedTest
    @ValueSource(strings = {"", "/pressroom"})
    void aPageWithNoSlugHasNoAddress(String ctx) {
        context(ctx);
        Weblog blog = blog("myblog", null);
        assertEquals(null, strategy.getWeblogStaticPageURL(blog, page(blog, null, null), false));
    }
}
