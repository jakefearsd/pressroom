package com.wikantik.pressroom.ui.rendering.servlets;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PreviewServlet is the authoring-side render of a weblog. It requires no
 * request principal (access control is URL-layer, in SecurityConfig's
 * authorization rules) — so these tests drive it exactly like the public
 * servlets.
 */
class PreviewServletRenderingTest {

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        user = TestUtils.setupUser("previewuser");
        RenderingTestSupport.signInAs(user.getUserName());
        weblog = TestUtils.setupWeblog("previewblog", user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        RenderingTestSupport.signOut();
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void frontPagePreviewRendersPublishedEntry() throws Exception {
        TestUtils.setupWeblogEntry("preview-entry", weblog, user);
        TestUtils.endSession(true);

        MockHttpServletRequest request = RenderingTestSupport
                .anonymousGet("/pressroom-ui/authoring/preview", "/previewblog");
        MockHttpServletResponse response = RenderingTestSupport
                .execute(RenderingTestSupport.previewServlet(), request);

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentType().startsWith("text/html"));
        assertTrue(response.getContentAsString().contains("preview-entry"),
                "preview must render the entry:\n" + response.getContentAsString());
    }

    @Test
    void themeParameterPreviewsAnotherTheme() throws Exception {
        TestUtils.setupWeblogEntry("themed-entry", weblog, user);
        TestUtils.endSession(true);

        MockHttpServletRequest request = RenderingTestSupport
                .anonymousGet("/pressroom-ui/authoring/preview", "/previewblog");
        request.setParameter("theme", "portfolio");
        MockHttpServletResponse response = RenderingTestSupport
                .execute(RenderingTestSupport.previewServlet(), request);

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("themed-entry"),
                "theme-preview must still render the weblog's entries");
    }

    @Test
    void permalinkPreviewRendersTheEntry() throws Exception {
        TestUtils.setupWeblogEntry("preview-permalink", weblog, user);
        TestUtils.endSession(true);

        MockHttpServletRequest request = RenderingTestSupport
                .anonymousGet("/pressroom-ui/authoring/preview", "/previewblog/entry/preview-permalink");
        MockHttpServletResponse response = RenderingTestSupport
                .execute(RenderingTestSupport.previewServlet(), request);

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("preview-permalink"));
    }

    @Test
    void unknownWeblogPreviewIsNotFound() throws Exception {
        MockHttpServletRequest request = RenderingTestSupport
                .anonymousGet("/pressroom-ui/authoring/preview", "/nosuchblog");
        MockHttpServletResponse response = RenderingTestSupport
                .execute(RenderingTestSupport.previewServlet(), request);

        assertEquals(404, response.getStatus());
    }

    @Test
    void anImageShortcodeExpandsInThePreviewToo() throws Exception {
        // The preview renders through the same wrapper/transformation chain as
        // the live site (PreviewPageModel wraps the same WeblogEntry), so the
        // unconditional shortcode expander must already be live here -- authors
        // see the responsive figure before publishing.
        com.wikantik.pressroom.pojos.MediaFile image =
                TestUtils.setupImageMediaFile(weblog, "preview-hawk.jpg");
        com.wikantik.pressroom.pojos.WeblogEntry entry =
                TestUtils.setupWeblogEntry("shortcode-preview", weblog, user);
        entry.setText("before [image id=" + image.getId() + " caption=\"A hawk\"] after");
        com.wikantik.pressroom.TestUtils.weblogger()
                .getWeblogEntryManager().saveWeblogEntry(entry);
        TestUtils.endSession(true);

        MockHttpServletRequest request = RenderingTestSupport
                .anonymousGet("/pressroom-ui/authoring/preview", "/previewblog/entry/shortcode-preview");
        MockHttpServletResponse response = RenderingTestSupport
                .execute(RenderingTestSupport.previewServlet(), request);

        assertEquals(200, response.getStatus());
        String body = response.getContentAsString();
        assertTrue(body.contains("<figure class=\"shortcode-image\">"),
                "the [image] shortcode must expand in the preview:\n" + body);
        assertTrue(decoded(body).contains("?w=480 480w"),
                "srcset must offer the 480w ladder rendition (hawk.jpg is 500w):\n" + body);
        assertTrue(body.contains("<figcaption>A hawk</figcaption>"), body);
        assertFalse(body.contains("[image id="),
                "the raw shortcode text must not leak into the preview:\n" + body);
    }

    @Test
    void draftEntryPreviewRendersViaPreviewEntryParam() throws Exception {
        // WeblogPreviewRequest reads ?previewEntry=<anchor> and
        // PreviewPageModel routes it through WeblogEntriesPreviewPager, which
        // (unlike the public pager PageModel uses) does not filter by
        // PubStatus -- so a DRAFT entry renders here. This is the inverse of
        // PageServletRenderingTest#draftEntryPermalinkIsNotFound.
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        WeblogCategory category = managed.getWeblogCategories().iterator().next();
        TestUtils.setupWeblogEntry("draft-preview-entry", category, PubStatus.DRAFT, managed, user);
        TestUtils.endSession(true);

        MockHttpServletRequest request = RenderingTestSupport
                .anonymousGet("/pressroom-ui/authoring/preview", "/previewblog");
        request.setParameter("previewEntry", "draft-preview-entry");
        MockHttpServletResponse response = RenderingTestSupport
                .execute(RenderingTestSupport.previewServlet(), request);

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("draft-preview-entry"),
                "draft preview must render the DRAFT entry:\n" + response.getContentAsString());
    }

    // --- a saved page, draft or published (?previewPage=<id>) ---------------

    /**
     * A draft page renders whole, in the theme's page template, from its saved text; the response is
     * kept out of search and out of every cache. The live address still 404s afterwards, read through
     * the page servlet with its cache on: a preview that left the draft in {@code WeblogPageCache} under
     * the page's key would be served to that reader.
     */
    @Test
    void anAuthorSeesTheirDraftPage() throws Exception {
        WeblogPage draft = givenAPage(weblog, "draft-page", "Draft Page", "The *saved* draft text.",
                WeblogPage.PubStatus.DRAFT);

        MockHttpServletResponse response = previewPage("/previewblog/", draft.getId());

        assertEquals(200, response.getStatus());
        String body = response.getContentAsString();
        assertTrue(body.contains("<em>saved</em> draft text"), "the draft's rendered text:\n" + body);
        assertTrue(body.contains("Draft Page"), "the draft's title:\n" + body);
        assertEquals("noindex", response.getHeader("X-Robots-Tag"));
        assertEquals("no-store", response.getHeader("Cache-Control"));

        MockHttpServletRequest live = RenderingTestSupport
                .anonymousGet("/pressroom-ui/rendering/page", "/previewblog/draft-page");
        live.removeAttribute("skipCache");
        RenderingTestSupport.signOut();
        assertEquals(404, RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), live).getStatus(),
                "the draft must not reach a reader through the page cache");
    }

    @Test
    void aPublishedPageRendersItsSavedText() throws Exception {
        WeblogPage page = givenAPage(weblog, "live-page", "Live Page", "Published **words** here.",
                WeblogPage.PubStatus.PUBLISHED);

        MockHttpServletResponse response = previewPage("/previewblog/", page.getId());

        assertEquals(200, response.getStatus());
        String body = response.getContentAsString();
        assertTrue(body.contains("Published <strong>words</strong> here."), body);
        assertEquals("noindex", response.getHeader("X-Robots-Tag"));
        assertEquals("no-store", response.getHeader("Cache-Control"));
    }

    /** A stylesheet named on the url does not make the page's HTML a stylesheet: the page is the preview. */
    @Test
    void aSavedPageIsHtmlWhateverTheUrlNames() throws Exception {
        WeblogPage page = givenAPage(weblog, "typed", "Typed", "Plain words.", WeblogPage.PubStatus.DRAFT);

        MockHttpServletResponse response = previewPage("/previewblog/page/journal-custom.css", page.getId());

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentType().startsWith("text/html"), response.getContentType());
        assertTrue(response.getContentAsString().contains("Plain words."));
    }

    /** The caller edits both weblogs; the id still has to belong to the one in the path. */
    @Test
    void anotherWeblogsPageIdIsA404() throws Exception {
        Weblog other = TestUtils.setupWeblog("previewotherblog", user);
        TestUtils.endSession(true);
        try {
            WeblogPage foreign = givenAPage(other, "elsewhere", "Elsewhere", "Not this blog's.",
                    WeblogPage.PubStatus.DRAFT);

            MockHttpServletResponse response = previewPage("/previewblog/", foreign.getId());

            assertEquals(404, response.getStatus());
            assertFalse(response.getContentAsString().contains("Not this blog"));
        } finally {
            TestUtils.teardownWeblog(other.getId());
            TestUtils.endSession(true);
        }
    }

    @Test
    void aTrashedPageIsA404() throws Exception {
        WeblogPage page = givenAPage(weblog, "binned", "Binned", "In the trash.", WeblogPage.PubStatus.DRAFT);
        TestUtils.weblogger().getWeblogPageManager()
                .trashPage(TestUtils.weblogger().getWeblogPageManager().getPage(page.getId()));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);

        assertEquals(404, previewPage("/previewblog/", page.getId()).getStatus());
    }

    @Test
    void anUnknownIdIsA404() throws Exception {
        assertEquals(404, previewPage("/previewblog/", "no-such-page-id").getStatus());
        assertEquals(404, previewPage("/previewblog/", "").getStatus());
    }

    /**
     * Pages are the blog's structure: the pages API asks for {@code POST} on the weblog, so a contributor
     * holding only {@code EDIT_DRAFT} never sees a page in the admin, and the preview may not show one
     * either. The same contributor still previews the blog itself, so the 404 is the page's, not the
     * blog's.
     */
    @Test
    void aLimitedContributorCannotPreviewAPage() throws Exception {
        WeblogPage draft = givenAPage(weblog, "structure", "Structure", "Only for page editors.",
                WeblogPage.PubStatus.DRAFT);
        User limited = TestUtils.setupUser("previewlimited");
        TestUtils.weblogger().getUserManager().grantWeblogPermission(TestUtils.getManagedWebsite(weblog),
                TestUtils.getManagedUser(limited), java.util.List.of(
                        com.wikantik.pressroom.pojos.WeblogPermission.EDIT_DRAFT));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        try {
            RenderingTestSupport.signInAs(limited.getUserName());
            MockHttpServletRequest blog = RenderingTestSupport
                    .anonymousGet("/pressroom-ui/authoring/preview", "/previewblog/");
            assertEquals(200, RenderingTestSupport.execute(RenderingTestSupport.previewServlet(), blog).getStatus(),
                    "a contributor previews the blog");

            MockHttpServletResponse response = previewPage("/previewblog/", draft.getId());

            assertEquals(404, response.getStatus());
            assertFalse(response.getContentAsString().contains("Only for page editors"));
        } finally {
            RenderingTestSupport.signOut();
            TestUtils.teardownUser(limited.getUserName());
            TestUtils.endSession(true);
        }
    }

    /**
     * Characterisation, passing before {@code previewPage} existed: the security filter chain sends an
     * anonymous caller to sign in before this servlet runs ({@code SecurityConfigTest}), and the servlet
     * refuses one on its own as well, with the 404 an unknown weblog gets.
     */
    @Test
    void anAnonymousCallerIsSentToSignIn() throws Exception {
        WeblogPage draft = givenAPage(weblog, "secret", "Secret", "Not for readers.", WeblogPage.PubStatus.DRAFT);
        RenderingTestSupport.signOut();

        MockHttpServletResponse response = previewPage("/previewblog/", draft.getId());

        assertEquals(404, response.getStatus());
        assertFalse(response.getContentAsString().contains("Not for readers"));
    }

    /** Characterisation: the entry preview beside it is unchanged, and carries none of the page's headers. */
    @Test
    void previewEntryStillWorks() throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        WeblogCategory category = managed.getWeblogCategories().iterator().next();
        TestUtils.setupWeblogEntry("still-an-entry", category, PubStatus.DRAFT, managed, user);
        TestUtils.endSession(true);

        MockHttpServletRequest request = RenderingTestSupport
                .anonymousGet("/pressroom-ui/authoring/preview", "/previewblog/");
        request.setParameter("previewEntry", "still-an-entry");
        MockHttpServletResponse response = RenderingTestSupport
                .execute(RenderingTestSupport.previewServlet(), request);

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("still-an-entry"));
        assertNull(response.getHeader("X-Robots-Tag"));
    }

    private static WeblogPage givenAPage(Weblog owner, String slug, String title, String text,
                                         WeblogPage.PubStatus status) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(owner));
        page.setSlug(slug);
        page.setTitle(title);
        page.setContent(text);
        page.setStatus(status);
        TestUtils.weblogger().getWeblogPageManager().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        return page;
    }

    private static MockHttpServletResponse previewPage(String pathInfo, String id) throws Exception {
        MockHttpServletRequest request = RenderingTestSupport
                .anonymousGet("/pressroom-ui/authoring/preview", pathInfo);
        request.setParameter("previewPage", id);
        return RenderingTestSupport.execute(RenderingTestSupport.previewServlet(), request);
    }

    /**
     * The rendered page with HTML entities decoded.
     *
     * <p>The sanitizer entity-encodes characters inside attribute values --
     * {@code ?w=480} is serialized as {@code ?w&#61;480}. A browser decodes
     * those before it parses a srcset or resolves a URL, so the page works;
     * an assertion written against the author's literal text would not.
     * Decoding first keeps the assertion about meaning rather than about the
     * serializer's choices.
     */
    private static String decoded(String body) {
        return org.apache.commons.text.StringEscapeUtils.unescapeHtml4(body);
    }
}
