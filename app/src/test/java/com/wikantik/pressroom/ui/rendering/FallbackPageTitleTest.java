package com.wikantik.pressroom.ui.rendering;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.MenuKind;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.WeblogTheme;
import com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport;
import com.wikantik.pressroom.ui.rendering.velocity.InvalidReferenceRecorder;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shared static-page fallback ({@code templates/weblog/page.vm}) titles
 * a page the way the bundled themes do: "Page — Weblog", and an author's
 * meta title alone, as the whole title, since authors write a complete one
 * there. Reached through a CUSTOM theme with no templates of its own, so no
 * {@code _page} override can answer instead. Its nav is the blog's: with
 * menu rows exactly the menu's items (sites phase 1), else the posts link
 * of a blog whose root is a page and the show-in-nav pages.
 */
class FallbackPageTitleTest {

    /**
     * What the shipped templates leave unresolved on these renders, each with its reason.
     */
    private static final Set<String> EXPECTED_REFERENCES = Set.of(
            "templates/weblog/page.vm|standard: $model.weblog.stylesheet", // null for a custom theme with no stylesheet; the link is emitted only under #if (page.vm line 33)
            "templates/weblog/page.vm|standard: $model.page.metaTitle", // null when the page has no meta title; tested with $utils.isNotEmpty
            "weblog.vm: $model.pageOgImage", // null when the page has no OG image; assigned to $seoImage, which is tested with #if
            "weblog.vm: $model.tags", // null when the view is not a tag view; tested with #if/#elseif
            "weblog.vm: $model.weblogCategory", // null when the view is not a category view; tested with #if/#elseif
            "weblog.vm: $seoBusinessJson", // null when the weblog has no business profile; tested with #if
            "weblog.vm: $seoImage", // null when nothing supplies an image; tested with #if
            "weblog.vm: $seoPage.metaTitle", // null when the page has no meta title; tested with $utils.isNotEmpty
            "weblog.vm: $seoPage.searchDescription", // null when the page has no search description; tested with $utils.isNotEmpty
            "weblog.vm: $utils.businessJsonLd()", // returns null when the weblog has no business profile; the result is tested with #if($seoBusinessJson)
            "weblog.vm: $model.getFavicon()", // null when the blog names no usable favicon (PageModel#getFavicon); assigned to $faviconImage, which is tested with #if
            "weblog.vm: $faviconImage", // unset when the blog names no usable favicon; tested with #if($faviconImage), and the head carries the platform tag
            "weblog.vm: faviconImage", // #set of a null favicon (no usable favicon)
            "weblog.vm: $analytics.websiteId()", // null unless the weblog is registered with Umami; tested with $utils.isNotEmpty
            "weblog.vm: $trackerSiteId", // #set of a null website id; tested with $utils.isNotEmpty
            "weblog.vm: trackerSiteId", // #set of a null website id; tested with $utils.isNotEmpty
            "weblog.vm: seoBusinessJson", // #set of a null business JSON-LD; tested with #if
            "weblog.vm: $seoPageCrumbsJson", // null for a page with no parent (no trail); tested with #if
            "weblog.vm: seoPageCrumbsJson", // #set of a null trail JSON-LD; tested with #if
            "weblog.vm: $utils.pageBreadcrumbJsonLd()", // returns null for a page with no trail; the result is tested with #if($seoPageCrumbsJson)
            "templates/weblog/page.vm|standard: $model.page.parent", // null for a top-level page; tested with #if before the trail styles
            "weblog.vm: seoImage" // #set of a null image; tested with #if
    );

    @BeforeAll
    static void clearInvalidReferenceRecorder() {
        InvalidReferenceRecorder.clear();
    }

    @AfterAll
    static void onlyTheExpectedReferencesWereUnresolved() {
        StrictReferences.assertRecordedExactly("FallbackPageTitleTest", EXPECTED_REFERENCES);
    }

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        user = TestUtils.setupUser("fallbacktitleuser");
        weblog = TestUtils.setupWeblog("fallbacktitleblog", user);
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setEditorTheme(WeblogTheme.CUSTOM);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setFrontPageId(null);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        TestUtils.weblogger().getWeblogPageManager().removePages(TestUtils.getManagedWebsite(weblog));
        TestUtils.endSession(true);
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private void savePage(String slug, String title, String metaTitle) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(weblog));
        page.setSlug(slug);
        page.setTitle(title);
        page.setMetaTitle(metaTitle);
        page.setContent("Body of " + slug);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        TestUtils.weblogger().getWeblogPageManager().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }

    private String render(String slug) throws Exception {
        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(),
                RenderingTestSupport.anonymousGet("/pressroom-ui/rendering/page", "/fallbacktitleblog/" + slug));
        assertEquals(200, response.getStatus());
        return response.getContentAsString();
    }

    @Test
    void withMenuRowsTheNavIsExactlyTheMenuItems() throws Exception {
        savePage("home", "Home", null);
        savePage("about", "About", null);
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setFrontPageId(TestUtils.weblogger().getWeblogPageManager().getPageBySlug(managed, "home").getId());
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
        assertTrue(nav(render("about")).contains(">Posts</a>"), "without a menu, a front door's blog links its posts");

        WeblogMenuItem item = new WeblogMenuItem();
        item.setKind(MenuKind.PAGE);
        item.setPageId(TestUtils.weblogger().getWeblogPageManager()
                .getPageBySlug(TestUtils.getManagedWebsite(weblog), "about").getId());
        TestUtils.weblogger().getWeblogMenuManager().replaceMenu(TestUtils.getManagedWebsite(weblog), List.of(item));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();

        String nav = nav(render("about"));
        assertEquals(1, nav.split("<li", -1).length - 1, "one item, the menu's:\n" + nav);
        assertTrue(nav.contains("menu-item") && nav.contains(">About</a>"), nav);
        assertFalse(nav.contains(">Posts</a>"), "no posts link beside a menu:\n" + nav);
    }

    private static String nav(String body) {
        int start = body.indexOf("<nav><ul class=\"page-nav\">");
        assertTrue(start >= 0, "the fallback's nav:\n" + body);
        return body.substring(start, body.indexOf("</nav>", start));
    }

    @Test
    void aPageIsTitledPageThenWeblogWithAnEmDash() throws Exception {
        savePage("about", "About & Contact", null);

        String body = render("about");

        assertTrue(body.contains("<h1>About &amp; Contact</h1>"), "this is the fallback template:\n" + body);
        assertTrue(body.contains("<title>About &amp; Contact — Test Weblog</title>"), body);
    }

    @Test
    void aMetaTitleIsTheWholeTitle() throws Exception {
        savePage("rates", "Rates", "Rates & seasons in Lisbon");

        String body = render("rates");

        assertTrue(body.contains("<title>Rates &amp; seasons in Lisbon</title>"), body);
    }
}
