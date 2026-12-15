package com.wikantik.pressroom.ui.restapi.v1;

import java.util.Date;
import com.wikantik.pressroom.business.BusinessManager;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPermission;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

/**
 * The weblog's {@code version} and the PATCH's {@code expectedVersion} (admin UI robustness wave, 3.3): the
 * version is a hash of the settings the PATCH can change, so a publish (which moves {@code lastModified}) leaves
 * it alone; a stale one is a 409 {@code weblog.changed} with {@code currentVersion}, and nothing is stored.
 */
class WeblogSettingsVersionTest {

    private final Weblogger weblogger = mock(Weblogger.class);
    private final WeblogManager weblogs = mock(WeblogManager.class);
    private final Weblog weblog = new Weblog();
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        when(weblogger.getWeblogManager()).thenReturn(weblogs);
        when(weblogger.getUrlStrategy()).thenReturn(mock(URLStrategy.class));
        when(weblogger.getBusinessManager()).thenReturn(mock(BusinessManager.class));
        // The version is an admin-only field (a lower role's view leaves it out), so the reads come from a weblog admin.
        UserManager users = mock(UserManager.class);
        when(weblogger.getUserManager()).thenReturn(users);
        when(users.checkPermission(any(WeblogPermission.class), any(User.class))).thenReturn(true);
        weblog.setId("myblog-id");
        weblog.setHandle("myblog");
        weblog.setName("My Blog");
        weblog.setActive(Boolean.TRUE);
        weblog.setEntryDisplayCount(15);
        weblog.setEditorTheme("journal");
        weblog.setLastModified(new Date(1000));
        WeblogSettingsApi controller = new WeblogSettingsApi();
        controller.weblogger = weblogger;
        WeblogReadApi reader = new WeblogReadApi();
        reader.weblogger = weblogger;
        mvc = MockMvcBuilders.standaloneSetup(controller, reader).setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    private static MockedStatic<WebloggerRuntimeConfig> siteConfig() {
        MockedStatic<WebloggerRuntimeConfig> config = mockStatic(WebloggerRuntimeConfig.class);
        config.when(() -> WebloggerRuntimeConfig.getIntProperty("site.pages.maxEntries")).thenReturn(30);
        config.when(() -> WebloggerRuntimeConfig.getPropertyWithConfigFallback("site.absoluteurl"))
                .thenReturn("https://blog.example.com");
        return config;
    }

    private JsonNode read() throws Exception {
        try (var _ = siteConfig()) {
            return new ObjectMapper().readTree(mvc.perform(get("/v1/weblogs/myblog")
                    .requestAttr("actionWeblog", weblog).requestAttr("authenticatedUser", new User())).andReturn().getResponse().getContentAsString());
        }
    }

    private JsonNode patchWith(String json) throws Exception {
        try (var _ = siteConfig(); var _ = mockStatic(CacheManager.class)) {
            return new ObjectMapper().readTree(mvc.perform(patch("/v1/weblogs/myblog")
                    .requestAttr("actionWeblog", weblog).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andReturn().getResponse().getContentAsString());
        }
    }

    @Test
    void theViewCarriesAVersionThatPublishingDoesNotMove() throws Exception {
        String version = read().path("version").asString();
        assertTrue(version.matches("[0-9a-f]{64}"), version);

        weblog.setLastModified(new Date(999_999_000L));

        assertEquals(version, read().path("version").asString(), "lastModified is not part of the version");
    }

    @Test
    void aSettingsChangeMovesTheVersion() throws Exception {
        String version = read().path("version").asString();
        weblog.setName("Renamed");
        assertNotEquals(version, read().path("version").asString());
    }

    @Test
    void aMatchingExpectedVersionSavesAndTheAnswerCarriesTheNewVersion() throws Exception {
        String version = read().path("version").asString();

        JsonNode saved = patchWith("{\"name\":\"New name\",\"expectedVersion\":\"" + version + "\"}");

        assertEquals("New name", weblog.getName());
        assertEquals(weblog.getName(), saved.path("name").asString());
        assertNotEquals(version, saved.path("version").asString());
        verify(weblogs).saveWeblog(weblog);
    }

    @Test
    void aStaleExpectedVersionIs409AndStoresNothing() throws Exception {
        String stale = read().path("version").asString();
        weblog.setTagline("changed elsewhere");
        String current = read().path("version").asString();

        JsonNode problem = patchWith("{\"name\":\"Mine\",\"expectedVersion\":\"" + stale + "\"}");

        assertEquals(409, problem.path("status").asInt(), problem.toString());
        assertEquals("weblog.changed", problem.path("code").asString());
        assertEquals("https://pressroom.invalid/problems/conflict", problem.path("type").asString());
        assertEquals(current, problem.path("currentVersion").asString());
        assertEquals("My Blog", weblog.getName());
        verify(weblogs, never()).saveWeblog(any());
    }

    @Test
    void anOmittedExpectedVersionSavesAsBefore() throws Exception {
        weblog.setTagline("changed elsewhere");

        patchWith("{\"name\":\"Mine\"}");

        assertEquals("Mine", weblog.getName());
        verify(weblogs).saveWeblog(weblog);
    }
}
