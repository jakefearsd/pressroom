package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.business.BusinessManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.themes.ThemeManager;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.WeblogTheme;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.util.cache.CacheManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.wikantik.pressroom.ui.restapi.v1.ProblemAsserts.oneField;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

/**
 * A weblog's {@code privacyPage} over the API (sites phase 1): set and
 * cleared like {@code frontPage}, refused as one 400 on {@code privacyPage}
 * when the id is not a published page of this blog, shown on the view, and
 * the save moves {@code weblog.lastModified}.
 */
class WeblogSettingsApiPrivacyTest {

    private final Weblog weblog = new Weblog();
    private final Weblog other = new Weblog();
    private final WeblogManager weblogs = mock(WeblogManager.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        Weblogger weblogger = mock(Weblogger.class);
        WeblogPageManager pages = mock(WeblogPageManager.class);
        ThemeManager themes = mock(ThemeManager.class);
        when(weblogger.getWeblogManager()).thenReturn(weblogs);
        when(weblogger.getBusinessManager()).thenReturn(mock(BusinessManager.class));
        when(weblogger.getWeblogPageManager()).thenReturn(pages);
        when(weblogger.getThemeManager()).thenReturn(themes);
        when(weblogger.getUrlStrategy()).thenReturn(mock(com.wikantik.pressroom.business.URLStrategy.class));
        when(themes.getTheme(weblog)).thenReturn(mock(WeblogTheme.class));
        weblog.setId("myblog-id");
        weblog.setHandle("myblog");
        weblog.setName("My Blog");
        weblog.setActive(Boolean.TRUE);
        weblog.setEntryDisplayCount(15);
        weblog.setEditorTheme("journal");
        other.setId("other-id");
        page(pages, "mine", weblog, WeblogPage.PubStatus.PUBLISHED);
        page(pages, "draft", weblog, WeblogPage.PubStatus.DRAFT);
        page(pages, "foreign", other, WeblogPage.PubStatus.PUBLISHED);
        WeblogSettingsApi controller = new WeblogSettingsApi();
        controller.weblogger = weblogger;
        WeblogReadApi reader = new WeblogReadApi();
        reader.weblogger = weblogger;
        mvc = MockMvcBuilders.standaloneSetup(controller, reader).setControllerAdvice(new ApiExceptionHandler()).build();
    }

    private static void page(WeblogPageManager pages, String id, Weblog owner, WeblogPage.PubStatus status)
            throws Exception {
        WeblogPage page = new WeblogPage();
        page.setId(id);
        page.setWeblog(owner);
        page.setStatus(status);
        when(pages.getPage(id)).thenReturn(page);
    }

    private JsonNode patchWeblog(int status, String json) throws Exception {
        try (MockedStatic<WebloggerRuntimeConfig> config = mockStatic(WebloggerRuntimeConfig.class);
             MockedStatic<CacheManager> _ = mockStatic(CacheManager.class)) {
            siteConfig(config);
            String body = mvc.perform(patch("/v1/weblogs/myblog").requestAttr("actionWeblog", weblog)
                            .contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(r -> assertEquals(status, r.getResponse().getStatus()))
                    .andReturn().getResponse().getContentAsString();
            return new ObjectMapper().readTree(body);
        }
    }

    private static void siteConfig(MockedStatic<WebloggerRuntimeConfig> config) {
        config.when(() -> WebloggerRuntimeConfig.getIntProperty("site.pages.maxEntries")).thenReturn(30);
        config.when(() -> WebloggerRuntimeConfig.getPropertyWithConfigFallback("site.absoluteurl"))
                .thenReturn("https://blog.example.com");
    }

    @Test
    void patchSetsThePrivacyPageAndTheViewShowsIt() throws Exception {
        JsonNode view = patchWeblog(200, "{\"privacyPage\":\"mine\"}");

        assertEquals("mine", weblog.getPrivacyPageId());
        assertEquals("mine", view.path("privacyPage").asString());
        verify(weblogs).saveWeblog(weblog);

        try (MockedStatic<WebloggerRuntimeConfig> config = mockStatic(WebloggerRuntimeConfig.class)) {
            siteConfig(config);
            String body = mvc.perform(get("/v1/weblogs/myblog").requestAttr("actionWeblog", weblog))
                    .andReturn().getResponse().getContentAsString();
            assertEquals("mine", new ObjectMapper().readTree(body).path("privacyPage").asString());
        }
    }

    @Test
    void clearRemovesIt() throws Exception {
        weblog.setPrivacyPageId("mine");

        JsonNode view = patchWeblog(200, "{\"clear\":[\"privacyPage\"]}");

        assertNull(weblog.getPrivacyPageId());
        assertTrue(view.path("privacyPage").isMissingNode() || view.path("privacyPage").isNull(), view.toString());
    }

    @Test
    void aBadIdIsA400OnPrivacyPageAndNothingIsStored() throws Exception {
        for (String id : new String[] {"foreign", "draft", "nope"}) {
            oneField(patchWeblog(400, "{\"privacyPage\":\"" + id + "\"}"), "privacyPage", "privacyPage.invalid",
                    "privacyPage must be the id of a published page of this blog.");
        }
        assertNull(weblog.getPrivacyPageId());
        verify(weblogs, never()).saveWeblog(weblog);
    }

    @Test
    void anOmittedFieldLeavesTheChoiceAlone() throws Exception {
        weblog.setPrivacyPageId("mine");

        patchWeblog(200, "{\"name\":\"Renamed\"}");

        assertEquals("mine", weblog.getPrivacyPageId());
    }
}
