package com.wikantik.pressroom.ui.rendering.servlets;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.pojos.CustomTemplateRendition;
import com.wikantik.pressroom.pojos.TemplateRendition.RenditionType;
import com.wikantik.pressroom.pojos.TemplateRendition.TemplateLanguage;
import com.wikantik.pressroom.pojos.ThemeTemplate.ComponentType;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogTemplate;
import java.util.Date;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which template the preview servlet picks, and what it refuses to preview.
 *
 * <p>PreviewServletRenderingTest covers the happy paths -- front page,
 * permalink, another theme. What was untested is the template <em>selection</em>
 * above them: preview has its own ladder (named page, then tags index, then
 * permalink, then the theme default, then 404) and each rung was reached only
 * incidentally, if at all.
 *
 * <p>The theme fixture is "journal", which ships a stylesheet template and no
 * tags-index template. Both facts are load-bearing below and are asserted
 * rather than assumed where they can be.
 */
class PreviewServletDecisionTest {

    private static final String PREVIEW_SERVLET = "/pressroom-ui/authoring/preview";

    private final String handle = "previewdecisionblog";
    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        user = TestUtils.setupUser("previewdecisionuser");
        RenderingTestSupport.signInAs(user.getUserName());
        weblog = TestUtils.setupWeblog(handle, user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        RenderingTestSupport.signOut();
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private MockHttpServletResponse preview(String pathInfo, String... params) throws Exception {
        MockHttpServletRequest request =
                RenderingTestSupport.anonymousGet(PREVIEW_SERVLET, pathInfo);
        for (int i = 0; i + 1 < params.length; i += 2) {
            request.setParameter(params[i], params[i + 1]);
        }
        return RenderingTestSupport.execute(RenderingTestSupport.previewServlet(), request);
    }

    // --- who may preview ----------------------------------------------------

    /**
     * Preview renders a weblog's unpublished drafts. The authoring path admits
     * any editor of any weblog, and this raw servlet sits outside
     * PressroomHandlerInterceptor, so it checks membership itself: only an
     * editor of this weblog previews it, and everyone else gets the 404 an
     * unknown weblog gets (code review, 2026-11-03).
     */
    @Test
    void anEditorOfAnotherWeblogCannotPreviewThisOne() throws Exception {
        User outsider = TestUtils.setupUser("previewoutsider");
        TestUtils.endSession(true);
        try {
            RenderingTestSupport.signInAs(outsider.getUserName());

            assertEquals(404, preview("/" + handle).getStatus());
        } finally {
            RenderingTestSupport.signOut();
            TestUtils.teardownUser(outsider.getUserName());
            TestUtils.endSession(true);
        }
    }

    @Test
    void nobodySignedInCannotPreview() throws Exception {
        RenderingTestSupport.signOut();

        assertEquals(404, preview("/" + handle).getStatus());
    }

    @Test
    void anEditorOfThisWeblogPreviewsIt() throws Exception {
        assertEquals(200, preview("/" + handle).getStatus());
    }

    // --- the template ladder ----------------------------------------------

    @Test
    void aNamedThemeTemplateCanBePreviewedDirectly() throws Exception {
        MockHttpServletResponse response =
                preview("/" + handle + "/page/journal-custom.css");

        assertEquals(200, response.getStatus(),
                "a template the theme actually ships must be previewable by name");
    }

    /**
     * A preview of a tag address shows what a reader gets there: the theme's
     * default template when it ships no tagsIndex template, with a tag or
     * without one ({@code PageServlet.selectTemplate}).
     */
    @Test
    void aTagAddressPreviewsLikeTheLivePageWhenTheThemeHasNoTagsTemplate() throws Exception {
        assertEquals(200, preview("/" + handle + "/tags").getStatus());
        assertEquals(200, preview("/" + handle + "/tags/spain").getStatus());
    }

    /** The theme's own tags template previews at a tag's address, as it serves there live. */
    @Test
    void aThemesTagsTemplatePreviewsAtATagsAddress() throws Exception {
        WeblogManager wmgr = TestUtils.weblogger().getWeblogManager();
        WeblogTemplate template = new WeblogTemplate();
        template.setWeblog(TestUtils.getManagedWebsite(weblog));
        template.setAction(ComponentType.TAGSINDEX);
        template.setName("tagsIndex");
        template.setLink("tagsIndex");
        template.setDescription("tagsIndex");
        template.setHidden(false);
        template.setNavbar(false);
        template.setLastModified(new Date());
        wmgr.saveTemplate(template);
        CustomTemplateRendition rendition = new CustomTemplateRendition(template, RenditionType.STANDARD);
        rendition.setTemplate("the tags template");
        rendition.setTemplateLanguage(TemplateLanguage.VELOCITY);
        wmgr.saveTemplateRendition(rendition);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();

        MockHttpServletResponse response = preview("/" + handle + "/tags/spain", "theme", "custom");

        assertEquals("200 the tags template", response.getStatus() + " " + response.getContentAsString().strip());
    }

    @Test
    void anUnknownPageNameFallsBackToTheThemeDefault() throws Exception {
        MockHttpServletResponse response =
                preview("/" + handle + "/page/no-such-template");

        assertEquals(200, response.getStatus(),
                "an unknown named page falls back to the theme's default template rather "
                        + "than 404ing");
    }

    // --- which theme gets previewed ---------------------------------------

    @Test
    void anUnknownThemeNameLeavesTheWeblogOnItsOwnTheme() throws Exception {
        MockHttpServletResponse response =
                preview("/" + handle, "theme", "nosuchtheme");

        assertEquals(200, response.getStatus(),
                "a theme name that resolves to nothing must not break the preview; the "
                        + "weblog stays on the theme it already has");
    }

    /**
     * "custom" is not a shared theme to look up; it is an instruction to
     * preview the weblog's OWN templates, and the servlet handles it as its own
     * branch for exactly that reason.
     *
     * <p>This weblog is on a shared theme and has defined no templates of its
     * own, so there is genuinely nothing for that branch to render and the
     * preview 404s. That is the correct answer rather than a defect -- but it
     * is worth pinning, because the branch is easy to read as "fall back to
     * whatever the weblog was already using", which would render the shared
     * theme and tell an author their custom templates work when they have
     * none.
     */
    @Test
    void previewingCustomTemplatesOnAWeblogThatHasNoneIsNotFound() throws Exception {
        MockHttpServletResponse response =
                preview("/" + handle, "theme", "custom");

        assertEquals(404, response.getStatus(),
                "nothing to preview, so nothing is rendered -- not the shared theme the "
                        + "weblog happens to be on");
    }

    @Test
    void aDisabledOrMissingThemeStillRendersTheWeblog() throws Exception {
        MockHttpServletResponse response = preview("/" + handle, "theme", "");

        assertEquals(200, response.getStatus(),
                "an empty theme parameter is no theme preview at all");
        assertTrue(response.getContentType().startsWith("text/html"));
    }

    // --- a theme that cannot be read ---------------------------------------

    private MockHttpServletResponse previewWithBrokenThemes(String pathInfo, String... params) throws Exception {
        com.wikantik.pressroom.business.themes.ThemeManager broken =
                org.mockito.Mockito.mock(com.wikantik.pressroom.business.themes.ThemeManager.class);
        org.mockito.Mockito.when(broken.getTheme(org.mockito.ArgumentMatchers.any(Weblog.class)))
                .thenThrow(new com.wikantik.pressroom.WebloggerException("theme directory unreadable"));
        com.wikantik.pressroom.business.Weblogger weblogger = org.mockito.Mockito.mock(
                com.wikantik.pressroom.business.Weblogger.class,
                org.mockito.AdditionalAnswers.delegatesTo(TestUtils.weblogger()));
        org.mockito.Mockito.doReturn(broken).when(weblogger).getThemeManager();
        PreviewServlet servlet = new PreviewServlet(weblogger);
        servlet.init(new org.springframework.mock.web.MockServletConfig(
                com.wikantik.pressroom.ui.core.PressroomContext.getServletContext()));
        MockHttpServletRequest request = RenderingTestSupport.anonymousGet(PREVIEW_SERVLET, pathInfo);
        for (int i = 0; i + 1 < params.length; i += 2) {
            request.setParameter(params[i], params[i + 1]);
        }
        return RenderingTestSupport.execute(servlet, request);
    }

    /**
     * Every rung of the ladder fails soft when the theme cannot be read, so
     * nothing is left to render: a 404, not a 500 with a stack trace.
     */
    @Test
    void aThemeThatCannotBeReadLeavesNothingToPreview() throws Exception {
        assertEquals(404, previewWithBrokenThemes("/" + handle).getStatus());
        assertEquals(404, previewWithBrokenThemes("/" + handle + "/entry/some-post").getStatus());
    }
}
