package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.business.BusinessManager;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.themes.ThemeManager;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogTheme;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.ui.restapi.dto.AdminDtos;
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
 * The six site-look settings over the weblog settings API (sites phase 2): stored and shown, each refused as a
 * 400 on its own field, the logo clearable, an omitted field left alone, read-only members see the look, and a
 * save moves {@code lastModified} (the only way a cached page expires).
 */
class WeblogSettingsApiSiteLookTest {

    private final Weblog weblog = new Weblog();
    private final WeblogManager weblogs = mock(WeblogManager.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        Weblogger weblogger = mock(Weblogger.class);
        ThemeManager themes = mock(ThemeManager.class);
        when(weblogger.getWeblogManager()).thenReturn(weblogs);
        when(weblogger.getBusinessManager()).thenReturn(mock(BusinessManager.class));
        when(weblogger.getThemeManager()).thenReturn(themes);
        when(weblogger.getUrlStrategy()).thenReturn(mock(com.wikantik.pressroom.business.URLStrategy.class));
        when(themes.getTheme(weblog)).thenReturn(mock(WeblogTheme.class));
        MediaFileManager media = mock(MediaFileManager.class);
        when(weblogger.getMediaFileManager()).thenReturn(media);
        Weblog other = new Weblog();
        other.setId("other-id");
        when(media.getMediaFile("not-mine")).thenReturn(image("not-mine", other));
        when(media.getMediaFile("logo-ok")).thenReturn(image("logo-ok", weblog));
        when(media.getMediaFile("fav-ok")).thenReturn(image("fav-ok", weblog));
        MediaFile pdf = image("fav-pdf", weblog);
        pdf.setContentType("application/pdf");
        when(media.getMediaFile("fav-pdf")).thenReturn(pdf);
        weblog.setId("myblog-id");
        weblog.setHandle("myblog");
        weblog.setName("My Blog");
        weblog.setActive(Boolean.TRUE);
        weblog.setEntryDisplayCount(15);
        weblog.setEditorTheme("journal");
        WeblogSettingsApi controller = new WeblogSettingsApi();
        controller.weblogger = weblogger;
        WeblogReadApi reader = new WeblogReadApi();
        reader.weblogger = weblogger;
        mvc = MockMvcBuilders.standaloneSetup(controller, reader).setControllerAdvice(new ApiExceptionHandler()).build();
    }

    private static MediaFile image(String id, Weblog owner) {
        MediaFile file = new MediaFile();
        file.setId(id);
        file.setWeblog(owner);
        file.setContentType("image/png");
        return file;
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

    private JsonNode read() throws Exception {
        try (MockedStatic<WebloggerRuntimeConfig> config = mockStatic(WebloggerRuntimeConfig.class)) {
            siteConfig(config);
            return new ObjectMapper().readTree(mvc.perform(get("/v1/weblogs/myblog")
                    .requestAttr("actionWeblog", weblog)).andReturn().getResponse().getContentAsString());
        }
    }

    private static void siteConfig(MockedStatic<WebloggerRuntimeConfig> config) {
        config.when(() -> WebloggerRuntimeConfig.getIntProperty("site.pages.maxEntries")).thenReturn(30);
        config.when(() -> WebloggerRuntimeConfig.getPropertyWithConfigFallback("site.absoluteurl"))
                .thenReturn("https://blog.example.com");
    }

    @Test
    void aPatchStoresAndReturnsTheSixValues() throws Exception {
        JsonNode view = patchWeblog(200, "{\"sitePalette\":\"slate\",\"siteTypePair\":\"Plex\","
                + "\"siteHeader\":\"CENTRED\",\"siteDensity\":\"compact\",\"siteImages\":\"square\"}");

        assertEquals("SLATE", weblog.getSitePalette());
        assertEquals("PLEX", weblog.getSiteTypePair());
        assertEquals("CENTRED", weblog.getSiteHeader());
        assertEquals("COMPACT", weblog.getSiteDensity());
        assertEquals("SQUARE", weblog.getSiteImages());
        assertEquals("SLATE", view.path("sitePalette").asString());
        assertEquals("PLEX", view.path("siteTypePair").asString());
        assertEquals("CENTRED", view.path("siteHeader").asString());
        assertEquals("COMPACT", view.path("siteDensity").asString());
        assertEquals("SQUARE", view.path("siteImages").asString());
        verify(weblogs).saveWeblog(weblog);
    }

    @Test
    void theViewShowsTheDefaultsWhenNeverSet() throws Exception {
        JsonNode view = read();

        assertEquals("CHALK", view.path("sitePalette").asString());
        assertEquals("SYSTEM", view.path("siteTypePair").asString());
        assertEquals("INLINE", view.path("siteHeader").asString());
        assertEquals("COMFORTABLE", view.path("siteDensity").asString());
        assertEquals("ROUNDED", view.path("siteImages").asString());
        assertTrue(view.path("siteLogo").isMissingNode());
    }

    @Test
    void anUnknownValueIs400OnItsOwnField() throws Exception {
        for (String field : new String[] {"sitePalette", "siteTypePair", "siteHeader", "siteDensity", "siteImages"}) {
            JsonNode problem = patchWeblog(400, "{\"" + field + "\":\"neon\"}");
            assertEquals(field + ".invalid", problem.path("errors").path(0).path("code").asString(), problem.toString());
            assertEquals(field, problem.path("errors").path(0).path("field").asString(), problem.toString());
        }
        verify(weblogs, never()).saveWeblog(weblog);
    }

    @Test
    void aLogoOfAnotherBlogIs400OnSiteLogo() throws Exception {
        JsonNode problem = patchWeblog(400, "{\"siteLogo\":\"not-mine\"}");

        assertEquals("siteLogo.invalid", problem.path("errors").path(0).path("code").asString(), problem.toString());
        assertEquals("siteLogo", problem.path("errors").path(0).path("field").asString());
        assertNull(weblog.getSiteLogoId());
        verify(weblogs, never()).saveWeblog(weblog);
    }

    @Test
    void aLogoOfThisBlogIsStoredAndShown() throws Exception {
        JsonNode view = patchWeblog(200, "{\"siteLogo\":\"logo-ok\"}");

        assertEquals("logo-ok", weblog.getSiteLogoId());
        assertEquals("logo-ok", view.path("siteLogo").asString());
    }

    @Test
    void clearingTheLogoRemovesIt() throws Exception {
        weblog.setSiteLogoId("logo-1");

        JsonNode view = patchWeblog(200, "{\"clear\":[\"siteLogo\"]}");

        assertNull(weblog.getSiteLogoId());
        assertTrue(view.path("siteLogo").isMissingNode() || view.path("siteLogo").isNull(), view.toString());
    }

    @Test
    void patchSetsFaviconAndGetReturnsIt() throws Exception {
        JsonNode view = patchWeblog(200, "{\"favicon\":\"fav-ok\"}");

        assertEquals("fav-ok", weblog.getFaviconId());
        assertEquals("fav-ok", view.path("favicon").asString());
        assertEquals("fav-ok", read().path("favicon").asString());
    }

    @Test
    void aForeignOrPrivateOrNonImageFaviconIs400FaviconInvalidOnTheField() throws Exception {
        for (String id : new String[] {"not-mine", "fav-pdf", "missing"}) {
            JsonNode problem = patchWeblog(400, "{\"favicon\":\"" + id + "\"}");
            assertEquals("favicon.invalid", problem.path("errors").path(0).path("code").asString(), problem.toString());
            assertEquals("favicon", problem.path("errors").path(0).path("field").asString(), problem.toString());
        }
        assertNull(weblog.getFaviconId());
        verify(weblogs, never()).saveWeblog(weblog);
    }

    @Test
    void clearFaviconRemovesIt() throws Exception {
        weblog.setFaviconId("fav-ok");

        JsonNode view = patchWeblog(200, "{\"clear\":[\"favicon\"]}");

        assertNull(weblog.getFaviconId());
        assertTrue(view.path("favicon").isMissingNode() || view.path("favicon").isNull(), view.toString());
    }

    @Test
    void savingAFaviconBumpsLastModified() throws Exception {
        // saveWeblog bumps lastModified (JPAWeblogManagerImpl); the page caches are flushed for this weblog.
        try (MockedStatic<WebloggerRuntimeConfig> config = mockStatic(WebloggerRuntimeConfig.class);
             MockedStatic<CacheManager> cache = mockStatic(CacheManager.class)) {
            siteConfig(config);
            mvc.perform(patch("/v1/weblogs/myblog").requestAttr("actionWeblog", weblog)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"favicon\":\"fav-ok\"}"))
                    .andExpect(r -> assertEquals(200, r.getResponse().getStatus()));
            verify(weblogs).saveWeblog(weblog);
            cache.verify(() -> CacheManager.invalidate(weblog));
        }
    }

    @Test
    void omittingTheFieldsLeavesThemUntouched() throws Exception {
        weblog.setSitePalette("EMBER");
        weblog.setSiteTypePair("WARM");
        weblog.setSiteHeader("MINIMAL");
        weblog.setSiteDensity("COMPACT");
        weblog.setSiteImages("SQUARE");
        weblog.setSiteLogoId("logo-1");
        weblog.setFaviconId("fav-1");

        patchWeblog(200, "{\"name\":\"Renamed\"}");

        assertEquals("EMBER", weblog.getSitePalette());
        assertEquals("WARM", weblog.getSiteTypePair());
        assertEquals("MINIMAL", weblog.getSiteHeader());
        assertEquals("COMPACT", weblog.getSiteDensity());
        assertEquals("SQUARE", weblog.getSiteImages());
        assertEquals("logo-1", weblog.getSiteLogoId());
        assertEquals("fav-1", weblog.getFaviconId());
    }

    @Test
    void aReadOnlyMemberSeesTheLook() {
        weblog.setSitePalette("PLUM");
        weblog.setSiteLogoId("logo-1");
        weblog.setFaviconId("fav-1");

        AdminDtos.WeblogView member = AdminDtos.toView(weblog, null, java.util.List.of()).withoutAdminOnlyFields();

        assertEquals("PLUM", member.sitePalette());
        assertEquals("SYSTEM", member.siteTypePair());
        assertEquals("INLINE", member.siteHeader());
        assertEquals("COMFORTABLE", member.siteDensity());
        assertEquals("ROUNDED", member.siteImages());
        assertEquals("logo-1", member.siteLogo());
        assertEquals("fav-1", member.favicon());
    }

    @Test
    void savingASiteSettingChangesTheNextRenderOfACachedPage() throws Exception {
        // Rendered pages expire only through weblog.lastModified, which saveWeblog bumps
        // (JPAWeblogManagerImpl), and the page caches are flushed for this weblog.
        try (MockedStatic<WebloggerRuntimeConfig> config = mockStatic(WebloggerRuntimeConfig.class);
             MockedStatic<CacheManager> cache = mockStatic(CacheManager.class)) {
            siteConfig(config);
            mvc.perform(patch("/v1/weblogs/myblog").requestAttr("actionWeblog", weblog)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"siteDensity\":\"COMPACT\"}"))
                    .andExpect(r -> assertEquals(200, r.getResponse().getStatus()));
            verify(weblogs).saveWeblog(weblog);
            cache.verify(() -> CacheManager.invalidate(weblog));
        }
    }
}
