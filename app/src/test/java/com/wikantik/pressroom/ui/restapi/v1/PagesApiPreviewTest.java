package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.business.EntryRenderer;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.PreviewRendering;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.plugins.PluginManager;
import com.wikantik.pressroom.business.shortcodes.ShortcodeExpander;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Page preview: the API twin of {@code PageEditController#pageEditPreview}. It renders through
 * {@code EntryRenderer.pageContent} on a scratch page (the weblog, and the stored page's slug when an id
 * is given), never the stored row, and saves nothing.
 */
class PagesApiPreviewTest {

    private final Weblog weblog = weblog("myblog");
    private final WeblogPageManager pages = mock(WeblogPageManager.class);
    private final Weblogger weblogger = mock(Weblogger.class);
    private final EntryRenderer renderer = mock(EntryRenderer.class);
    private final MockMvc mvc;

    PagesApiPreviewTest() {
        when(weblogger.getWeblogPageManager()).thenReturn(pages);
        when(weblogger.getEntryRenderer()).thenReturn(renderer);
        when(renderer.pageContent(any())).thenAnswer(inv -> {
            WeblogPage scratch = inv.getArgument(0);
            return "<p>" + scratch.getContent() + "|" + scratch.getSlug() + "</p>";
        });
        PagesApi api = new PagesApi();
        when(weblogger.getUrlStrategy()).thenReturn(mock(com.wikantik.pressroom.business.URLStrategy.class));
        api.weblogger = weblogger;
        mvc = MockMvcBuilders.standaloneSetup(api).setControllerAdvice(new ApiExceptionHandler()).build();
    }

    private static Weblog weblog(String handle) {
        Weblog w = new Weblog();
        w.setId(handle + "-id");
        w.setHandle(handle);
        return w;
    }

    private static WeblogPage page(Weblog w, String id, String slug, String text) {
        WeblogPage p = new WeblogPage();
        p.setId(id);
        p.setWeblog(w);
        p.setSlug(slug);
        p.setContent(text);
        return p;
    }

    private JsonNode send(String path, String json, int expected) throws Exception {
        MockHttpServletResponse response = mvc.perform(post(path).requestAttr("actionWeblog", weblog)
                        .requestAttr("authenticatedUser", new User())
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andReturn().getResponse();
        assertEquals(expected, response.getStatus());
        return new ObjectMapper().readTree(response.getContentAsString());
    }

    @Test
    void anExistingPageRendersTheSentTextOnAScratchPageWithItsSlugAndSavesNothing() throws Exception {
        WeblogPage stored = page(weblog, "p1", "about", "stored text");
        when(pages.getPage("p1")).thenReturn(stored);

        JsonNode view = send("/v1/weblogs/myblog/pages/p1/preview", "{\"text\":\"new text\"}", 200);

        assertEquals("<p>new text|about</p>", view.get("html").asString());
        assertTrue(view.get("warnings").isArray());
        assertEquals("stored text", stored.getContent(), "the stored row is never touched");
        verify(pages, never()).savePage(any());
    }

    /**
     * The editor shows the preview on the main address, so the page renders as the owner's preview
     * there (a custom-domain blog's players then fetch from the preview's media route), and only for
     * the render.
     */
    @Test
    void thePreviewRendersAsTheOwnersPreview() throws Exception {
        doAnswer(inv -> "<p>" + PreviewRendering.active() + "</p>").when(renderer).pageContent(any());

        assertEquals("<p>true</p>", send("/v1/weblogs/myblog/pages/preview", "{\"text\":\"x\"}", 200)
                .get("html").asString());
        assertFalse(PreviewRendering.active());
    }

    @Test
    void editsApplyToTheStoredText() throws Exception {
        when(pages.getPage("p1")).thenReturn(page(weblog, "p1", "about", "The pier. The beach."));

        JsonNode view = send("/v1/weblogs/myblog/pages/p1/preview",
                "{\"edits\":[{\"find\":\"The pier.\",\"replace\":\"The jetty.\"}]}", 200);

        assertEquals("<p>The jetty. The beach.|about</p>", view.get("html").asString());
    }

    @Test
    void anUnsavedPageRendersOnTheWeblogWithNoSlug() throws Exception {
        JsonNode view = send("/v1/weblogs/myblog/pages/preview", "{\"text\":\"hello\"}", 200);

        assertEquals("<p>hello|null</p>", view.get("html").asString());
    }

    @Test
    void aMissingTextRendersAnEmptyDraft() throws Exception {
        JsonNode view = send("/v1/weblogs/myblog/pages/preview", "{}", 200);

        assertEquals("<p>|null</p>", view.get("html").asString());
    }

    @Test
    void editsWithoutAnIdAreA400() throws Exception {
        JsonNode problem = send("/v1/weblogs/myblog/pages/preview",
                "{\"edits\":[{\"find\":\"a\",\"replace\":\"b\"}]}", 400);

        assertEquals("edits", problem.get("errors").get(0).get("field").asString());
    }

    @Test
    void anotherWeblogsPageIsA404() throws Exception {
        when(pages.getPage("p9")).thenReturn(page(weblog("other"), "p9", "x", "t"));

        send("/v1/weblogs/myblog/pages/p9/preview", "{\"text\":\"t\"}", 404);
    }

    @Test
    void aTrashedPageIsA404LikeAnUnknownOne() throws Exception {
        WeblogPage trashed = page(weblog, "p8", "old", "t");
        trashed.setStatus(WeblogPage.PubStatus.TRASHED);
        when(pages.getPage("p8")).thenReturn(trashed);

        JsonNode problem = send("/v1/weblogs/myblog/pages/p8/preview", "{\"text\":\"t\"}", 404);

        assertEquals("page.notFound", problem.get("code").asString());
    }

    // ------------------------------------------------------------------ source marks

    /** The real pipeline, as the editor's preview runs it. */
    private void renderForReal() {
        when(weblogger.getEntryRenderer()).thenReturn(new EntryRenderer(
                ShortcodeExpander.builtIn(weblogger, mock(MediaFileManager.class)),
                mock(PluginManager.class)));
    }

    @Test
    void previewWithoutSourceMarksIsUnchanged() throws Exception {
        renderForReal();
        when(pages.getPage("p1")).thenReturn(page(weblog, "p1", "about", "stored"));
        String text = "# Title\\n\\nBody";

        for (String flag : new String[] {"", ",\"sourceMarks\":false", ",\"sourceMarks\":null"}) {
            for (String path : new String[] {"/v1/weblogs/myblog/pages/preview", "/v1/weblogs/myblog/pages/p1/preview"}) {
                JsonNode view = send(path, "{\"text\":\"" + text + "\"" + flag + "}", 200);
                assertEquals("<h1 id=\"title\">Title</h1>\n<p>Body</p>\n", view.get("html").asString(), path + flag);
            }
        }
    }

    @Test
    void previewWithSourceMarksCarriesTheClasses() throws Exception {
        renderForReal();
        when(pages.getPage("p1")).thenReturn(page(weblog, "p1", "about", "stored"));
        String body = "{\"text\":\"# Title\\n\\nBody\",\"sourceMarks\":true}";

        for (String path : new String[] {"/v1/weblogs/myblog/pages/preview", "/v1/weblogs/myblog/pages/p1/preview"}) {
            JsonNode view = send(path, body, 200);
            assertEquals("<h1 id=\"title\" class=\"pr-src-0\">Title</h1>\n<p class=\"pr-src-9\">Body</p>\n",
                    view.get("html").asString(), path);
            assertTrue(view.get("warnings").isArray(), path);
        }
    }

    @Test
    void previewWithSourceMarksMarksWhatTheEditsProduce() throws Exception {
        renderForReal();
        when(pages.getPage("p1")).thenReturn(page(weblog, "p1", "about", "One\n\nTwo"));

        JsonNode view = send("/v1/weblogs/myblog/pages/p1/preview",
                "{\"edits\":[{\"find\":\"One\",\"replace\":\"First\"}],\"sourceMarks\":true}", 200);

        assertEquals("<p class=\"pr-src-0\">First</p>\n<p class=\"pr-src-7\">Two</p>\n", view.get("html").asString());
    }
}
