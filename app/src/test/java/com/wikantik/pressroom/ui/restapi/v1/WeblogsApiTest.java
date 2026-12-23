package com.wikantik.pressroom.ui.restapi.v1;

import java.math.BigDecimal;
import java.util.List;
import com.wikantik.pressroom.business.BusinessManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.GlobalPermission;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.WeblogPermission;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.ui.controllers.editor.WeblogConfigBean;
import com.wikantik.pressroom.ui.restapi.ApiException;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.ui.restapi.dto.AdminDtos;
import com.wikantik.pressroom.ui.restapi.auth.AdminScoped;
import com.wikantik.pressroom.util.cache.CacheManager;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import com.wikantik.pressroom.ui.controllers.WeblogSettingsRules;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static com.wikantik.pressroom.ui.restapi.ErrorFieldMatchers.errorFieldIs;

/**
 * Controller-level tests for {@link WeblogsApi} (the site-wide list) and
 * {@link WeblogSettingsApi} (one weblog by handle): routing, and the guards
 * between raw client input and a manager call. Who may call which is
 * {@code WeblogSettingsApiDispatchTest}. {@code actionWeblog} is injected as a request attribute
 * rather than resolved by a real interceptor, matching {@code
 * CategoriesApiTest}'s standalone style -- these do not touch the DB; they
 * run against a Mockito-mocked {@code Weblogger}.
 */
class WeblogsApiTest {

    private MockMvc mockMvc(Object... controllers) {
        return MockMvcBuilders.standaloneSetup(controllers)
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    private Weblogger mockedWeblogger() {
        Weblogger weblogger = mock(Weblogger.class);
        WeblogManager weblogManager = mock(WeblogManager.class);
        when(weblogger.getWeblogManager()).thenReturn(weblogManager);
        when(weblogger.getBusinessManager()).thenReturn(mock(BusinessManager.class));
        when(weblogger.getWeblogPageManager()).thenReturn(mock(WeblogPageManager.class));
        // a save that turns related blogs on or off (more from the site, a custom domain) queues a match
        when(weblogger.getRelatedPostsManager())
                .thenReturn(mock(com.wikantik.pressroom.business.related.RelatedPostsManager.class));
        com.wikantik.pressroom.business.URLStrategy urls = mock(com.wikantik.pressroom.business.URLStrategy.class);
        when(urls.getWeblogURL(any(Weblog.class), any(), org.mockito.ArgumentMatchers.eq(true)))
                .thenAnswer(call -> "https://blog.example.com/" + ((Weblog) call.getArgument(0)).getHandle());
        when(weblogger.getUrlStrategy()).thenReturn(urls);
        return weblogger;
    }

    /** The two site settings every PATCH reads through the shared settings rules. */
    private static org.mockito.MockedStatic<WebloggerRuntimeConfig> siteConfig() {
        var config = mockStatic(WebloggerRuntimeConfig.class);
        config.when(() -> WebloggerRuntimeConfig.getIntProperty("site.pages.maxEntries")).thenReturn(30);
        config.when(() -> WebloggerRuntimeConfig.getPropertyWithConfigFallback("site.absoluteurl"))
                .thenReturn("https://blog.example.com");
        return config;
    }

    private org.springframework.test.web.servlet.ResultActions doPatch(Weblogger weblogger, Weblog weblog,
            String json) throws Exception {
        try (var _ = siteConfig(); var _ = mockStatic(CacheManager.class)) {
            return mockMvc(controllerFor(weblogger))
                    .perform(patch("/v1/weblogs/{handle}", weblog.getHandle())
                            .requestAttr("actionWeblog", weblog)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json));
        }
    }

    private static tools.jackson.databind.JsonNode json(org.springframework.test.web.servlet.ResultActions r)
            throws Exception {
        return new tools.jackson.databind.ObjectMapper().readTree(r.andReturn().getResponse().getContentAsString());
    }

    /** The list ({@link WeblogsApi}) and the by-handle routes ({@link WeblogSettingsApi}). */
    private Object[] controllerFor(Weblogger weblogger) {
        WeblogsApi list = new WeblogsApi();
        list.weblogger = weblogger;
        WeblogSettingsApi settings = new WeblogSettingsApi();
        settings.weblogger = weblogger;
        WeblogReadApi reader = new WeblogReadApi();
        reader.weblogger = weblogger;
        return new Object[] {list, settings, reader};
    }

    private static Weblog aWeblog(String handle) {
        Weblog weblog = new Weblog();
        weblog.setId(handle + "-id");
        weblog.setHandle(handle);
        weblog.setName("Name " + handle);
        weblog.setActive(Boolean.TRUE);
        weblog.setEntryDisplayCount(15);
        return weblog;
    }

    /** The settings read and the list carry the address readers reach the weblog at (the frame's weblog link). */
    @Test
    void theViewCarriesTheWeblogsAbsoluteUrl() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        when(weblogger.getWeblogManager().getWeblogs(null, null, null, null, 0, 51)).thenReturn(List.of(weblog));

        assertEquals("https://blog.example.com/myblog", json(mockMvc(controllerFor(weblogger))
                .perform(get("/v1/weblogs/{handle}", "myblog").requestAttr("actionWeblog", weblog)))
                .get("absoluteUrl").asString());
        assertEquals("https://blog.example.com/myblog", json(mockMvc(controllerFor(weblogger))
                .perform(get("/v1/weblogs"))).get("items").get(0).get("absoluteUrl").asString());
    }

    @Test
    void listReturnsEveryWeblogRegardlessOfOwnership() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog mine = aWeblog("mine");
        Weblog theirs = aWeblog("theirs");
        when(weblogger.getWeblogManager().getWeblogs(null, null, null, null, 0, 51))
                .thenReturn(List.of(mine, theirs));

        String body = mockMvc(controllerFor(weblogger))
                .perform(get("/v1/weblogs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        tools.jackson.databind.JsonNode json = new tools.jackson.databind.ObjectMapper().readTree(body);
        assertEquals(2, json.get("items").size());
        assertEquals("mine", json.get("items").get(0).get("handle").asString());
        assertEquals("theirs", json.get("items").get(1).get("handle").asString());
        assertEquals(0, json.get("offset").asInt());
        assertEquals(50, json.get("limit").asInt());
        assertFalse(json.get("hasMore").asBoolean());
    }

    /**
     * Task 1 (owner decisions): the one page envelope. hasMore comes from ONE query of limit + 1 rows (no
     * count query): the extra row is read and dropped, and limit=500 is reported as the cap, 200.
     */
    @Test
    void listAnswersTheEnvelopeWithHasMoreFromOneExtraRow() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        when(weblogger.getWeblogManager().getWeblogs(null, null, null, null, 10, 3))
                .thenReturn(List.of(aWeblog("a"), aWeblog("b"), aWeblog("c")));
        when(weblogger.getWeblogManager().getWeblogs(null, null, null, null, 20, 3))
                .thenReturn(List.of(aWeblog("d"), aWeblog("e")));
        when(weblogger.getWeblogManager().getWeblogs(null, null, null, null, 0, 201)).thenReturn(List.of());

        tools.jackson.databind.ObjectMapper mapper = new tools.jackson.databind.ObjectMapper();
        tools.jackson.databind.JsonNode first = mapper.readTree(mockMvc(controllerFor(weblogger))
                .perform(get("/v1/weblogs").param("offset", "10").param("limit", "2"))
                .andReturn().getResponse().getContentAsString());
        assertEquals(2, first.get("items").size(), "the extra row is dropped");
        assertTrue(first.get("hasMore").asBoolean());
        assertEquals(10, first.get("offset").asInt());
        assertEquals(2, first.get("limit").asInt());

        tools.jackson.databind.JsonNode last = mapper.readTree(mockMvc(controllerFor(weblogger))
                .perform(get("/v1/weblogs").param("offset", "20").param("limit", "2"))
                .andReturn().getResponse().getContentAsString());
        assertEquals(2, last.get("items").size());
        assertFalse(last.get("hasMore").asBoolean());

        tools.jackson.databind.JsonNode capped = mapper.readTree(mockMvc(controllerFor(weblogger))
                .perform(get("/v1/weblogs").param("limit", "500"))
                .andReturn().getResponse().getContentAsString());
        assertEquals(200, capped.get("limit").asInt());
        verify(weblogger.getWeblogManager()).getWeblogs(null, null, null, null, 0, 201);
    }

    @Test
    void listRejectsANegativeOffset() throws Exception {
        Weblogger weblogger = mockedWeblogger();

        mockMvc(controllerFor(weblogger))
                .perform(get("/v1/weblogs").param("offset", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        verify(weblogger.getWeblogManager(), never())
                .getWeblogs(any(), any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    void listRejectsANonPositiveLimit() throws Exception {
        Weblogger weblogger = mockedWeblogger();

        mockMvc(controllerFor(weblogger))
                .perform(get("/v1/weblogs").param("limit", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        verify(weblogger.getWeblogManager(), never())
                .getWeblogs(any(), any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    void getReturnsAWeblogViewForAResolvedHandle() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        String body = mockMvc(controllerFor(weblogger))
                .perform(get("/v1/weblogs/{handle}", "myblog").requestAttr("actionWeblog", weblog))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        tools.jackson.databind.JsonNode json = new tools.jackson.databind.ObjectMapper().readTree(body);
        assertEquals("myblog", json.get("handle").asString());
        assertEquals("myblog-id", json.get("id").asString());
    }

    /**
     * No {@code actionWeblog} attribute is what a real interceptor leaves
     * behind for an unknown or blank handle -- {@code
     * BaseApiController.requireActionWeblog} must turn that into a clean
     * 404, never an NPE two lines later against a null weblog.
     */
    @Test
    void getIsNotFoundWhenNoActionWeblogWasResolved() throws Exception {
        Weblogger weblogger = mockedWeblogger();

        mockMvc(controllerFor(weblogger))
                .perform(get("/v1/weblogs/{handle}", "nosuch"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    /**
     * WeblogPageCache has no CacheHandler and expires only lazily against
     * weblog.lastModified -- CacheManager.invalidate is the only thing that
     * bumps it (see WeblogSettingsApi.update's javadoc), so a save with no
     * corresponding invalidate call would leave a cached home page serving
     * stale content indefinitely. CacheManager.invalidate is a static call,
     * so it is verified with a MockedStatic rather than a Mockito mock.
     */
    @Test
    void patchUpdatesTheGivenFieldsAndLeavesOthersAlone() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        weblog.setTagline("original tagline");

        String body;
        try (var _ = siteConfig(); var cache = mockStatic(CacheManager.class)) {
            body = mockMvc(controllerFor(weblogger))
                    .perform(patch("/v1/weblogs/{handle}", "myblog")
                            .requestAttr("actionWeblog", weblog)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"New Name\",\"active\":false}"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();

            cache.verify(() -> CacheManager.invalidate(weblog));
        }

        verify(weblogger.getWeblogManager()).saveWeblog(weblog);
        assertEquals("New Name", weblog.getName());
        assertFalse(weblog.getActive());
        assertEquals("original tagline", weblog.getTagline(), "an omitted field must be left untouched");
        verify(weblogger).flush();

        tools.jackson.databind.JsonNode json = new tools.jackson.databind.ObjectMapper().readTree(body);
        assertEquals("New Name", json.get("name").asString());
        assertFalse(json.get("active").asBoolean());
    }

    /** Criterion 25 (settings half): the comment settings are patchable, shown, and null leaves them alone. */
    @Test
    void patchSetsTheCommentSettingsAndNullLeavesThemAlone() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        var result = doPatch(weblogger, weblog, "{\"commentsEnabled\":true,\"commentNotify\":false}")
                .andExpect(status().isOk());

        assertEquals(Boolean.TRUE, weblog.getCommentsEnabled());
        assertEquals(Boolean.FALSE, weblog.getCommentNotify());
        tools.jackson.databind.JsonNode json = json(result);
        assertTrue(json.get("commentsEnabled").asBoolean());
        assertFalse(json.get("commentNotify").asBoolean());

        doPatch(weblogger, weblog, "{\"name\":\"Other\"}").andExpect(status().isOk());
        assertEquals(Boolean.TRUE, weblog.getCommentsEnabled());
        assertEquals(Boolean.FALSE, weblog.getCommentNotify());
    }

    @Test
    void patchShowMoreFromSiteFalse() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        var result = doPatch(weblogger, weblog, "{\"showMoreFromSite\":false}").andExpect(status().isOk());
        assertEquals(Boolean.FALSE, weblog.getShowMoreFromSite());
        assertFalse(json(result).get("showMoreFromSite").asBoolean());
        org.mockito.Mockito.verify(weblogger.getRelatedPostsManager()).requestMatch();

        doPatch(weblogger, weblog, "{\"name\":\"Other\"}").andExpect(status().isOk());
        assertEquals(Boolean.FALSE, weblog.getShowMoreFromSite());
    }

    /** 0.9.1 criterion 20: the share row switch is in the API's blog settings, default on. */
    @Test
    void patchShareRowEnabledFalseAndViewDefaultsTrue() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        assertTrue(com.wikantik.pressroom.ui.restapi.dto.AdminDtos.toView(weblog, null, java.util.List.of()).shareRowEnabled());
        weblog.setShareRowEnabled(null);
        assertTrue(com.wikantik.pressroom.ui.restapi.dto.AdminDtos.toView(weblog, null, java.util.List.of()).shareRowEnabled());

        var result = doPatch(weblogger, weblog, "{\"shareRowEnabled\":false}").andExpect(status().isOk());
        assertEquals(Boolean.FALSE, weblog.getShareRowEnabled());
        assertFalse(json(result).get("shareRowEnabled").asBoolean());

        doPatch(weblogger, weblog, "{\"name\":\"Other\"}").andExpect(status().isOk());
        assertEquals(Boolean.FALSE, weblog.getShareRowEnabled(), "a patch that omits it leaves it alone");
    }

    @Test
    void entryOrderRoundTrips() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        assertEquals("NEWEST", com.wikantik.pressroom.ui.restapi.dto.AdminDtos.toView(weblog, null, java.util.List.of()).entryOrder());

        var result = doPatch(weblogger, weblog, "{\"entryOrder\":\"oldest\"}").andExpect(status().isOk());
        assertEquals("OLDEST", weblog.getEntryOrder());
        assertEquals("OLDEST", json(result).get("entryOrder").asString());

        doPatch(weblogger, weblog, "{\"name\":\"Other\"}").andExpect(status().isOk());
        assertEquals("OLDEST", weblog.getEntryOrder(), "a patch that omits it leaves it alone");
    }

    /** The API answers field errors with 400 (ApiException.validation); there is no 422 anywhere in it. */
    @Test
    void anUnknownEntryOrderIsAFieldError() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        weblog.setEntryOrder("OLDEST");

        doPatch(weblogger, weblog, "{\"entryOrder\":\"RANDOM\"}")
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("entryOrder"));

        assertEquals("OLDEST", weblog.getEntryOrder());
        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    @Test
    void pageWidthRoundTrips() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        assertEquals("WIDE", com.wikantik.pressroom.ui.restapi.dto.AdminDtos.toView(weblog, null, java.util.List.of()).pageWidth());

        var result = doPatch(weblogger, weblog, "{\"pageWidth\":\"standard\"}").andExpect(status().isOk());
        assertEquals("STANDARD", weblog.getPageWidth());
        assertEquals("STANDARD", json(result).get("pageWidth").asString());

        doPatch(weblogger, weblog, "{\"pageWidth\":\"wide\"}").andExpect(status().isOk());
        doPatch(weblogger, weblog, "{\"name\":\"Other\"}").andExpect(status().isOk());
        assertEquals("WIDE", weblog.getPageWidth(), "a patch that omits it leaves it alone");

        doPatch(weblogger, weblog, "{\"pageWidth\":\"HUGE\"}")
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("pageWidth"));
        assertEquals("WIDE", weblog.getPageWidth(), "a refused value changes nothing");
    }

    @Test
    void viewIncludesShowMoreFromSite() throws Exception {
        Weblog weblog = aWeblog("myblog");
        assertTrue(com.wikantik.pressroom.ui.restapi.dto.AdminDtos.toView(weblog, null, java.util.List.of()).showMoreFromSite());
        weblog.setShowMoreFromSite(null);
        assertTrue(com.wikantik.pressroom.ui.restapi.dto.AdminDtos.toView(weblog, null, java.util.List.of()).showMoreFromSite());
    }

    @Test
    void patchSetsTheNewSettingsAndGetShowsThem() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        var result = doPatch(weblogger, weblog, "{\"about\":\"A blog\",\"icon\":\"https://x/i.png\","
                + "\"placeType\":\"LodgingBusiness\",\"placeLocality\":\"Encinitas\",\"placeCountry\":\"us\","
                + "\"placeLat\":33.04,\"placeLng\":-117.29,\"bookingUrl\":\"https://book.example.com\"}")
                .andExpect(status().isOk());

        tools.jackson.databind.JsonNode json = json(result);
        assertEquals("A blog", json.get("about").asString());
        assertEquals("https://x/i.png", json.get("icon").asString());
        assertEquals("LodgingBusiness", json.get("placeType").asString());
        assertEquals("Encinitas", json.get("placeLocality").asString());
        assertEquals("US", json.get("placeCountry").asString());
        assertEquals(33.04, json.get("placeLat").asDouble(), 0.0001);
        assertEquals(-117.29, json.get("placeLng").asDouble(), 0.0001);
        assertEquals("https://book.example.com", json.get("bookingUrl").asString());

        assertEquals("A blog", weblog.getAbout());
        assertEquals("https://x/i.png", weblog.getIconPath());
        assertEquals("LodgingBusiness", weblog.getPlaceType());
        assertEquals("Encinitas", weblog.getPlaceLocality());
        assertEquals("US", weblog.getPlaceCountry());
        assertEquals(new BigDecimal("33.04"), weblog.getPlaceLat());
        assertEquals(new BigDecimal("-117.29"), weblog.getPlaceLng());
        assertEquals("https://book.example.com", weblog.getBookingUrl());
    }

    @Test
    void aCoordinateWithMorePrecisionThanTheColumnIsStoredAtTwoDecimals() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        var result = doPatch(weblogger, weblog, "{\"placeType\":\"LodgingBusiness\","
                + "\"placeLocality\":\"Berlin\",\"placeLat\":52.123456789,\"placeLng\":13.4049}")
                .andExpect(status().isOk());

        assertEquals(new BigDecimal("52.12"), weblog.getPlaceLat());
        assertEquals(new BigDecimal("13.40"), weblog.getPlaceLng());
        assertEquals(52.12, json(result).get("placeLat").asDouble(), 0.0001);
    }

    @Test
    void aNonFiniteCoordinateIsRefused() {
        AdminDtos.WeblogPatch patch = new AdminDtos.WeblogPatch(null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, Double.NaN, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);

        ApiException e = assertThrows(ApiException.class,
                () -> AdminDtos.applyPatch(new WeblogConfigBean(), patch, java.util.Set.of()));

        assertEquals(400, e.getStatus());
        assertEquals("placeLat must be a finite number.", e.getMessage());
    }

    @Test
    void aPatchWithSeveralBadFieldsNamesEveryOne() {
        AdminDtos.WeblogPatch patch = new AdminDtos.WeblogPatch(" ", "t".repeat(2000), null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, Double.NaN, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);

        ApiException e = assertThrows(ApiException.class,
                () -> AdminDtos.applyPatch(new WeblogConfigBean(), patch, java.util.Set.of()));

        assertEquals(400, e.getStatus());
        assertTrue(e.getFieldErrors().size() >= 2, e.getFieldErrors().toString());
    }

    @Test
    void aRuleTheRequestBreaksIsA400AndChangesNothing() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        var result = doPatch(weblogger, weblog, "{\"placeType\":\"Hotel\"}")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        assertEquals("placeType must be LodgingBusiness.", json(result).get("detail").asString());
        assertNull(weblog.getPlaceType());
        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    @Test
    void setsOnlyPlaceTypeOnAWeblogWithNoLocalityIsRefused() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        var result = doPatch(weblogger, weblog, "{\"placeType\":\"LodgingBusiness\"}")
                .andExpect(status().isBadRequest());

        assertEquals("A place needs a placeLocality (a town or city).", json(result).get("detail").asString());
        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    @Test
    void aStoredValueThatBreaksARuleDoesNotBlockAnUnrelatedChange() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        weblog.setNewsletterListUuid("legacy-not-a-uuid");

        doPatch(weblogger, weblog, "{\"tagline\":\"New\"}").andExpect(status().isOk());

        assertEquals("New", weblog.getTagline());
        verify(weblogger.getWeblogManager()).saveWeblog(weblog);
    }

    @Test
    void clearRemovesValuesAndPlacePairClearsTogether() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        weblog.setAbout("About");
        weblog.setPlaceType("LodgingBusiness");
        weblog.setPlaceLocality("Encinitas");
        weblog.setPlaceLat(new BigDecimal("33.04"));
        weblog.setPlaceLng(new BigDecimal("-117.29"));

        var result = doPatch(weblogger, weblog,
                "{\"clear\":[\"about\",\"placeType\",\"placeLocality\",\"placeLat\",\"placeLng\"]}")
                .andExpect(status().isOk());

        // Weblog.setAbout strips HTML and turns null into blank, for the form as much as the API.
        assertTrue(weblog.getAbout() == null || weblog.getAbout().isEmpty());
        assertNull(weblog.getPlaceType());
        assertNull(weblog.getPlaceLocality());
        assertNull(weblog.getPlaceLat());
        assertNull(weblog.getPlaceLng());
        tools.jackson.databind.JsonNode json = json(result);
        assertTrue(json.get("about") == null || json.get("about").asString().isEmpty());
        for (String name : List.of("placeType", "placeLocality", "placeLat", "placeLng")) {
            assertTrue(json.get(name) == null || json.get(name).isNull(), name + " must be gone");
        }
    }

    @Test
    void patchSetsCopyrightAndTheViewShowsIt() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        var result = doPatch(weblogger, weblog, "{\"copyright\":\"\u00a9 2024\u20132026 Maiia\"}")
                .andExpect(status().isOk());

        assertEquals("\u00a9 2024\u20132026 Maiia", weblog.getCopyright());
        assertEquals("\u00a9 2024\u20132026 Maiia", json(result).get("copyright").asString());
        verify(weblogger.getWeblogManager()).saveWeblog(weblog);
    }

    @Test
    void viewIncludesCopyright() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        weblog.setCopyright("Mine");

        String body = mockMvc(controllerFor(weblogger))
                .perform(get("/v1/weblogs/{handle}", "myblog").requestAttr("actionWeblog", weblog))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertEquals("Mine", new tools.jackson.databind.ObjectMapper().readTree(body).get("copyright").asString());
    }

    @Test
    void patchCopyrightOver255IsFieldError() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        doPatch(weblogger, weblog, "{\"copyright\":\"" + "c".repeat(256) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("copyright"));

        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    @Test
    void clearRemovesCopyright() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        weblog.setCopyright("Mine");

        doPatch(weblogger, weblog, "{\"clear\":[\"copyright\"]}").andExpect(status().isOk());

        assertNull(weblog.getCopyright());
    }

    static java.util.stream.Stream<String> clearableNames() {
        return AdminDtos.WEBLOG_CLEARABLE.stream();
    }

    private static void store(Weblog w, String name) {
        switch (name) {
            case "tagline" -> w.setTagline("T");
            case "copyright" -> w.setCopyright("(c) Me");
            case "customDomain" -> w.setCustomDomain("mine.example.com");
            case "icon" -> w.setIconPath("https://x/i.png");
            case "about" -> w.setAbout("About");
            case "newsletterListUuid" -> w.setNewsletterListUuid("0b5d3f9e-1c2a-4e7b-9a6d-2f1e0c9b8a7d");
            case "businessId" -> {
                com.wikantik.pressroom.pojos.Business b = new com.wikantik.pressroom.pojos.Business();
                b.setId("biz-1");
                w.setBusiness(b);
            }
            case "placeType" -> {
                w.setPlaceType("LodgingBusiness");
                w.setPlaceLocality("Encinitas");
            }
            case "placeLocality" -> w.setPlaceLocality("Encinitas");
            case "placeRegion" -> w.setPlaceRegion("CA");
            case "placeCountry" -> w.setPlaceCountry("US");
            case "placeLat", "placeLng" -> {
                w.setPlaceLat(new BigDecimal("33.04"));
                w.setPlaceLng(new BigDecimal("-117.29"));
            }
            case "bookingUrl" -> w.setBookingUrl("https://book.example.com");
            case "frontPage" -> w.setFrontPageId("p1");
            case "privacyPage" -> w.setPrivacyPageId("p1");
            case "siteLogo" -> w.setSiteLogoId("logo-1");
            case "favicon" -> w.setFaviconId("fav-1");
            default -> throw new IllegalArgumentException("No fixture for " + name);
        }
    }

    private static Object stored(Weblog w, String name) {
        return switch (name) {
            case "tagline" -> w.getTagline();
            case "copyright" -> w.getCopyright();
            case "customDomain" -> w.getCustomDomain();
            case "icon" -> w.getIconPath();
            case "about" -> w.getAbout();
            case "newsletterListUuid" -> w.getNewsletterListUuid();
            case "businessId" -> w.getBusiness();
            case "placeType" -> w.getPlaceType();
            case "placeLocality" -> w.getPlaceLocality();
            case "placeRegion" -> w.getPlaceRegion();
            case "placeCountry" -> w.getPlaceCountry();
            case "placeLat" -> w.getPlaceLat();
            case "placeLng" -> w.getPlaceLng();
            case "bookingUrl" -> w.getBookingUrl();
            case "frontPage" -> w.getFrontPageId();
            case "privacyPage" -> w.getPrivacyPageId();
            case "siteLogo" -> w.getSiteLogoId();
            case "favicon" -> w.getFaviconId();
            default -> throw new IllegalArgumentException(name);
        };
    }

    /** Every name in the clearable list has a working arm: a name without one would be a 500. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("clearableNames")
    void everyClearableFieldCanBeClearedThroughPatch(String name) throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        store(weblog, name);
        assertNotNull(stored(weblog, name), name + " fixture must store a value");
        if ("businessId".equals(name)) {
            when(weblogger.getBusinessManager().getBusiness("biz-1")).thenReturn(weblog.getBusiness());
        }
        String names = "placeLat".equals(name) || "placeLng".equals(name)
                ? "\"placeLat\",\"placeLng\"" : "\"" + name + "\"";

        var result = doPatch(weblogger, weblog, "{\"clear\":[" + names + "]}").andExpect(status().isOk());

        Object after = stored(weblog, name);
        assertTrue(after == null || "".equals(after), name + " must be gone, was " + after);
        tools.jackson.databind.JsonNode value = json(result).get(name);
        assertTrue(value == null || value.isNull() || value.asString().isEmpty(), name + " must be gone in JSON");
        verify(weblogger.getWeblogManager()).saveWeblog(weblog);
    }

    @Test
    void clearingTheLocalityWhileThePlaceTypeStaysIsRefused() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        weblog.setPlaceType("LodgingBusiness");
        weblog.setPlaceLocality("Encinitas");

        doPatch(weblogger, weblog, "{\"clear\":[\"placeLocality\"]}").andExpect(status().isBadRequest());

        assertEquals("Encinitas", weblog.getPlaceLocality());
        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    private static WeblogPage pageOf(Weblogger weblogger, String id, Weblog owner,
            WeblogPage.PubStatus status) throws Exception {
        var page = new WeblogPage();
        page.setId(id);
        page.setWeblog(owner);
        page.setStatus(status);
        when(weblogger.getWeblogPageManager().getPage(id)).thenReturn(page);
        return page;
    }

    @Test
    void frontPageIsShownSetAndCleared() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        pageOf(weblogger, "p1", weblog, WeblogPage.PubStatus.PUBLISHED);
        assertNull(AdminDtos.toView(weblog, null, java.util.List.of()).frontPage());

        var result = doPatch(weblogger, weblog, "{\"frontPage\":\"p1\"}").andExpect(status().isOk());
        assertEquals("p1", weblog.getFrontPageId());
        assertEquals("p1", json(result).get("frontPage").asString());

        doPatch(weblogger, weblog, "{\"name\":\"Other\"}").andExpect(status().isOk());
        assertEquals("p1", weblog.getFrontPageId(), "a patch that omits it leaves it alone");

        result = doPatch(weblogger, weblog, "{\"clear\":[\"frontPage\"]}").andExpect(status().isOk());
        assertNull(weblog.getFrontPageId());
        assertFalse(json(result).has("frontPage"));
    }

    @Test
    void aDraftForeignOrUnknownFrontPageIsA400OnFrontPage() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        pageOf(weblogger, "draft", weblog, WeblogPage.PubStatus.DRAFT);
        pageOf(weblogger, "foreign", aWeblog("other"), WeblogPage.PubStatus.PUBLISHED);
        for (String id : List.of("draft", "foreign", "nope")) {
            doPatch(weblogger, weblog, "{\"frontPage\":\"" + id + "\"}")
                    .andExpect(status().isBadRequest())
                    .andExpect(errorFieldIs("frontPage"));
        }
        assertNull(weblog.getFrontPageId());
        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    @Test
    void anUnknownBusinessIsA400() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        when(weblogger.getBusinessManager().getBusiness("nope")).thenReturn(null);

        var result = doPatch(weblogger, weblog, "{\"businessId\":\"nope\"}")
                .andExpect(status().isBadRequest());

        assertEquals("No such business.", json(result).get("detail").asString());
        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    @Test
    void anUnknownTimeZoneIsA400() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        var result = doPatch(weblogger, weblog, "{\"timeZone\":\"Mars/Olympus_Mons\"}")
                .andExpect(status().isBadRequest());

        assertEquals("timeZone must be a time zone id, for example Europe/Berlin.",
                json(result).get("detail").asString());
    }

    @Test
    void patchRejectsABlankName() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        mockMvc(controllerFor(weblogger))
                .perform(patch("/v1/weblogs/{handle}", "myblog")
                        .requestAttr("actionWeblog", weblog)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
        verify(weblogger, never()).flush();
    }

    /**
     * The lower half of the same guard {@code WeblogConfigController
     * .myValidate} applies to the JSP form (the upper half -- above {@code
     * site.pages.maxEntries} -- needs a bootstrapped runtime config to
     * exercise and is covered by the JSP controller's own tests; this
     * guard's shape is proven here at the boundary that does not need one).
     */
    @Test
    void patchRejectsAnEntryDisplayCountBelowOne() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        doPatch(weblogger, weblog, "{\"entryDisplayCount\":0}")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    /**
     * Review round 1, Important 2: weblog.locale is varchar(20) -- the
     * shortest-typed column any patchable field in this API lands in.
     * "pt-BR-x-something-plausible" clears 20 characters without looking
     * remotely hostile.
     */
    @Test
    void patchRejectsALocaleLongerThanTheColumn() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        String tooLong = "a".repeat(21);

        mockMvc(controllerFor(weblogger))
                .perform(patch("/v1/weblogs/{handle}", "myblog")
                        .requestAttr("actionWeblog", weblog)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"locale\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    @Test
    void patchRejectsATimeZoneLongerThanTheColumn() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        String tooLong = "a".repeat(51);

        mockMvc(controllerFor(weblogger))
                .perform(patch("/v1/weblogs/{handle}", "myblog")
                        .requestAttr("actionWeblog", weblog)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"timeZone\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    @Test
    void patchRejectsANameLongerThanTheColumn() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        String tooLong = "a".repeat(256);

        mockMvc(controllerFor(weblogger))
                .perform(patch("/v1/weblogs/{handle}", "myblog")
                        .requestAttr("actionWeblog", weblog)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    @Test
    void patchRejectsAnEmailAddressLongerThanTheColumn() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        String tooLong = "a".repeat(250) + "@example.test";

        mockMvc(controllerFor(weblogger))
                .perform(patch("/v1/weblogs/{handle}", "myblog")
                        .requestAttr("actionWeblog", weblog)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emailAddress\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    @Test
    void patchRejectsATaglineLongerThanTheColumn() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");
        String tooLong = "a".repeat(256);

        mockMvc(controllerFor(weblogger))
                .perform(patch("/v1/weblogs/{handle}", "myblog")
                        .requestAttr("actionWeblog", weblog)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tagline\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    @Test
    void patchIsNotFoundWhenNoActionWeblogWasResolved() throws Exception {
        Weblogger weblogger = mockedWeblogger();

        mockMvc(controllerFor(weblogger))
                .perform(patch("/v1/weblogs/{handle}", "nosuch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"whatever\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        verify(weblogger.getWeblogManager(), never()).saveWeblog(any());
    }

    @Test
    void declaresAdminAsTheRequiredGlobalPermissionAndNoWeblogRequirement() {
        assertEquals(List.of(GlobalPermission.ADMIN), new WeblogsApi().requiredGlobalPermissionActions());
        assertTrue(new WeblogsApi().isUserRequired());
        assertFalse(new WeblogsApi().isWeblogRequired(),
                "isWeblogRequired must be false -- GET /v1/weblogs (list) carries no {handle}, so a "
                        + "true value would make PressroomHandlerInterceptor 404 the list endpoint outright.");
    }

    /**
     * The Weblog Settings page's own declaration (BaseController's defaults): ADMIN on the
     * {handle} weblog, so the owner reaches it; the interceptor must resolve that weblog.
     */
    @Test
    void theSettingsRoutesDeclareTheSettingsPagesPermission() {
        WeblogSettingsApi settings = new WeblogSettingsApi();
        assertEquals(List.of(WeblogPermission.ADMIN), settings.requiredWeblogPermissionActions());
        assertEquals(List.of(GlobalPermission.LOGIN), settings.requiredGlobalPermissionActions());
        assertTrue(settings.isUserRequired());
        assertTrue(settings.isWeblogRequired());
        assertTrue(WeblogSettingsApi.class.isAnnotationPresent(AdminScoped.class),
                "the settings routes keep the ADMIN-role token requirement");
    }

    /**
     * The read of one weblog is the contributor's, not the owner's: the admin frame and the entry editor ask
     * for the weblog's name, time zone and locale as an Author or Limited member (MembersIT: the editor stayed
     * blank on a 403 there). Changing it stays the owner's, above.
     */
    @Test
    void theReadRouteDeclaresTheContributorLevel() {
        WeblogReadApi reader = new WeblogReadApi();
        assertEquals(List.of(WeblogPermission.EDIT_DRAFT), reader.requiredWeblogPermissionActions());
        assertEquals(List.of(GlobalPermission.LOGIN), reader.requiredGlobalPermissionActions());
        assertTrue(reader.isUserRequired());
        assertTrue(reader.isWeblogRequired());
        assertFalse(WeblogReadApi.class.isAnnotationPresent(AdminScoped.class),
                "a read-role token may read the weblog, as it reads entries");
    }

    /**
     * WeblogsApi is mapped at /v1/weblogs, not /v1/admin, so {@code
     * AdminScopedCoverageTest} does not force this -- see the class javadoc
     * for why it carries the annotation anyway: this lists EVERY weblog on
     * the site, the same reach {@code AdminApi} has over accounts, and a
     * token minted for routine single-weblog automation must not be able to
     * use it just because its user happens to hold GlobalPermission.ADMIN.
     */
    @Test
    void carriesAdminScoped() {
        assertTrue(WeblogsApi.class.isAnnotationPresent(AdminScoped.class),
                "WeblogsApi must carry @AdminScoped -- it lists every weblog on the site, not just "
                        + "the caller's own, and ApiScopeInterceptor otherwise never applies the "
                        + "ADMIN-role ceiling to it.");
    }

    @Test
    void patchWithABlankNameNamesTheNameField() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        mockMvc(controllerFor(weblogger))
                .perform(patch("/v1/weblogs/{handle}", "myblog")
                        .requestAttr("actionWeblog", weblog)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("name"));
    }

    @Test
    void aNonFiniteCoordinateNamesTheCoordinateField() {
        AdminDtos.WeblogPatch patch = new AdminDtos.WeblogPatch(null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, Double.NaN, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);

        ApiException e = assertThrows(ApiException.class,
                () -> AdminDtos.applyPatch(new WeblogConfigBean(), patch, java.util.Set.of()));

        assertEquals("placeLat", e.getFieldErrors().get(0).field());
    }

    @Test
    void aPlaceTypeWithNoLocalityNamesThePlaceLocalityField() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        doPatch(weblogger, weblog, "{\"placeType\":\"LodgingBusiness\"}")
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("placeLocality"));
    }

    @Test
    void anOverlongTextFieldNamesItsField() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        doPatch(weblogger, weblog, "{\"about\":\"" + "a".repeat(WeblogSettingsRules.MAX_TEXT + 1) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("about"));
    }

    /**
     * Every field a WeblogSettingsRules violation can name is a WeblogPatch component, so the
     * error's field is a name the caller sent. The list is the rules' own field names (grep
     * WeblogSettingsRules for new Violation / simple / tooLong / mustBeUuid); a new rule
     * on a new field must add its name here.
     */
    @Test
    void everyWeblogSettingsRuleFieldIsAWeblogPatchComponent() {
        List<String> ruleFields = List.of("entryDisplayCount", "locale", "timeZone", "icon", "about", "copyright",
                "newsletterListUuid", "businessId", "placeType",
                "placeLocality", "placeRegion", "placeCountry", "placeLat", "placeLng", "bookingUrl",
                "customDomain");
        Set<String> components = Arrays.stream(AdminDtos.WeblogPatch.class.getRecordComponents())
                .map(RecordComponent::getName)
                .collect(Collectors.toSet());
        for (String field : ruleFields) {
            assertTrue(components.contains(field), field + " is not a WeblogPatch component");
        }
    }

    @Test
    void apiNoLongerReturnsAnalyticsFields() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        tools.jackson.databind.JsonNode view = json(doPatch(weblogger, weblog, "{\"name\":\"Other\"}")
                .andExpect(status().isOk()));
        assertFalse(view.has("analyticsSiteId"));
        assertFalse(view.has("analyticsShareUrl"));
        assertFalse(AdminDtos.WEBLOG_CLEARABLE.contains("analyticsSiteId"));
        assertFalse(AdminDtos.WEBLOG_CLEARABLE.contains("analyticsShareUrl"));
        Set<String> viewFields = Arrays.stream(AdminDtos.WeblogView.class.getRecordComponents())
                .map(RecordComponent::getName).collect(Collectors.toSet());
        assertFalse(viewFields.contains("analyticsSiteId"));
        assertFalse(viewFields.contains("analyticsShareUrl"));
    }

    /**
     * The API's existing rule for a name it does not know: a body property that is not a
     * WeblogPatch component is ignored (never stored, never echoed), and a {@code clear} entry
     * that is not clearable is a 400 on the field "clear". The analytics names are now unknown.
     */
    @Test
    void apiPatchWithAnalyticsFieldIsRefused() throws Exception {
        Weblogger weblogger = mockedWeblogger();
        Weblog weblog = aWeblog("myblog");

        tools.jackson.databind.JsonNode view = json(doPatch(weblogger, weblog,
                "{\"tagline\":\"New\",\"analyticsSiteId\":\"0b5d3f9e-1c2a-4e7b-9a6d-2f1e0c9b8a7d\","
                        + "\"analyticsShareUrl\":\"https://share.example.com/x\"}")
                .andExpect(status().isOk()));
        assertFalse(view.has("analyticsSiteId"));
        assertFalse(view.has("analyticsShareUrl"));

        doPatch(weblogger, weblog, "{\"clear\":[\"analyticsSiteId\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("clear"));
        doPatch(weblogger, weblog, "{\"clear\":[\"analyticsShareUrl\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("clear"));
    }
}
