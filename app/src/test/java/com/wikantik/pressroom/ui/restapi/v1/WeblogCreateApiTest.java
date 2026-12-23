package com.wikantik.pressroom.ui.restapi.v1;

import java.util.List;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.themes.SharedTheme;
import com.wikantik.pressroom.business.themes.ThemeManager;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static com.wikantik.pressroom.ui.restapi.ErrorFieldMatchers.errorFieldIs;
import static com.wikantik.pressroom.ui.restapi.ErrorFieldMatchers.errorFieldsAre;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Standalone tests for {@link WeblogCreateApi}: the rules themselves are WeblogCreationRules'. */
class WeblogCreateApiTest {

    private final WeblogManager weblogManager = mock(WeblogManager.class);
    private final Weblogger weblogger = mock(Weblogger.class);

    WeblogCreateApiTest() {
        ThemeManager themes = mock(ThemeManager.class);
        SharedTheme journal = theme("journal");
        SharedTheme frontpage = theme("frontpage");
        when(themes.getEnabledThemesList()).thenReturn(List.of(journal, frontpage));
        when(weblogger.getThemeManager()).thenReturn(themes);
        when(weblogger.getWeblogManager()).thenReturn(weblogManager);
        when(weblogger.getUrlStrategy()).thenReturn(mock(com.wikantik.pressroom.business.URLStrategy.class));
        when(weblogger.getUserManager()).thenReturn(mock(UserManager.class));
    }

    private static SharedTheme theme(String id) {
        SharedTheme theme = mock(SharedTheme.class);
        when(theme.getId()).thenReturn(id);
        return theme;
    }

    private static User jake() {
        User user = new User();
        user.setUserName("jake");
        user.setEmailAddress("jake@example.com");
        user.setLocale("en_US");
        user.setTimeZone("America/New_York");
        return user;
    }

    private ResultActions send(String json, boolean creationAllowed) throws Exception {
        return send(json, creationAllowed, jake(), "admin@example.com");
    }

    private ResultActions send(String json, boolean creationAllowed, User creator, String siteEmail)
            throws Exception {
        WeblogCreateApi controller = new WeblogCreateApi();
        controller.weblogger = weblogger;
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ApiExceptionHandler()).build();
        try (MockedStatic<WebloggerRuntimeConfig> runtime = mockStatic(WebloggerRuntimeConfig.class);
             MockedStatic<WebloggerConfig> config = mockStatic(WebloggerConfig.class)) {
            runtime.when(() -> WebloggerRuntimeConfig.getBooleanProperty("site.allowUserWeblogCreation"))
                    .thenReturn(creationAllowed);
            runtime.when(() -> WebloggerRuntimeConfig.getBooleanProperty("groupblogging.enabled"))
                    .thenReturn(true);
            runtime.when(() -> WebloggerRuntimeConfig.getProperty("site.adminemail")).thenReturn(siteEmail);
            config.when(() -> WebloggerConfig.getProperty("username.allowedChars")).thenReturn("A-Za-z0-9");
            config.when(() -> WebloggerConfig.getProperty("rendering.weblogMapper.pressroomProtectedUrls"))
                    .thenReturn("api,page,search");
            config.when(() -> WebloggerConfig.getProperty("rendering.weblogMapper.userProtectedUrls"))
                    .thenReturn("");
            return mvc.perform(post("/v1/weblogs").requestAttr("authenticatedUser", creator)
                    .contentType(MediaType.APPLICATION_JSON).content(json));
        }
    }

    private String detailOf(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        return new tools.jackson.databind.ObjectMapper().readTree(body).path("detail").asString();
    }

    @Test
    void createsTheWeblogWithTheUserAsCreatorAndAnswers201() throws Exception {
        send("{\"handle\":\"travels\",\"name\":\"Travels\",\"theme\":\"journal\","
                + "\"timeZone\":\"Europe/Berlin\"}", true)
                .andExpect(status().isCreated())
                .andExpect(r -> assertTrue(r.getResponse().getHeader("Location").endsWith("/v1/weblogs/travels")))
                .andExpect(r -> assertEquals("travels", new tools.jackson.databind.ObjectMapper()
                        .readTree(r.getResponse().getContentAsString()).path("handle").asString()));
        ArgumentCaptor<Weblog> added = ArgumentCaptor.forClass(Weblog.class);
        verify(weblogManager).addWeblog(added.capture());
        Weblog weblog = added.getValue();
        assertEquals("travels", weblog.getHandle());
        assertEquals("jake", weblog.getCreatorUserName());
        assertEquals("journal", weblog.getEditorTheme());
        assertEquals("Europe/Berlin", weblog.getTimeZone());
        assertEquals("en_US", weblog.getLocale());
        assertEquals("jake@example.com", weblog.getEmailAddress());
    }

    @Test
    void createWithCopyrightStoresItAndTheViewShowsIt() throws Exception {
        send("{\"handle\":\"travels\",\"name\":\"Travels\",\"theme\":\"journal\","
                + "\"copyright\":\"  \u00a9 2024\u20132026 Maiia \"}", true)
                .andExpect(status().isCreated())
                .andExpect(r -> assertEquals("\u00a9 2024\u20132026 Maiia", new tools.jackson.databind.ObjectMapper()
                        .readTree(r.getResponse().getContentAsString()).path("copyright").asString()));
        ArgumentCaptor<Weblog> added = ArgumentCaptor.forClass(Weblog.class);
        verify(weblogManager).addWeblog(added.capture());
        assertEquals("\u00a9 2024\u20132026 Maiia", added.getValue().getCopyright());
    }

    @Test
    void createWithBlankCopyrightStoresNull() throws Exception {
        send("{\"handle\":\"travels\",\"name\":\"Travels\",\"theme\":\"journal\",\"copyright\":\"   \"}", true)
                .andExpect(status().isCreated());
        ArgumentCaptor<Weblog> added = ArgumentCaptor.forClass(Weblog.class);
        verify(weblogManager).addWeblog(added.capture());
        assertNull(added.getValue().getCopyright());
    }

    @Test
    void createWithCopyrightOver255IsAFieldError() throws Exception {
        send("{\"handle\":\"travels\",\"name\":\"Travels\",\"theme\":\"journal\",\"copyright\":\""
                + "c".repeat(256) + "\"}", true)
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("copyright"));
        verify(weblogManager, never()).addWeblog(any());
    }

    private static User agent() {
        User agent = jake();
        agent.setUserName("bot1");
        agent.setKind(User.Kind.AGENT);
        agent.setEmailAddress("bot1@agents.invalid");
        return agent;
    }

    private static final String BODY = "{\"handle\":\"travels\",\"name\":\"Travels\",\"theme\":\"journal\"}";

    /** Final review I2: contact messages are mailed to the weblog's address, never to an agent. */
    @Test
    void aWeblogAnAgentCreatesTakesTheSitesAddressNotTheAgents() throws Exception {
        send(BODY, true, agent(), " admin@example.com ").andExpect(status().isCreated());

        ArgumentCaptor<Weblog> added = ArgumentCaptor.forClass(Weblog.class);
        verify(weblogManager).addWeblog(added.capture());
        assertEquals("admin@example.com", added.getValue().getEmailAddress());
    }

    @Test
    void anAgentWithNoSiteAddressToFallBackOnMustGiveOne() throws Exception {
        ResultActions result = send(BODY, true, agent(), "  ")
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("emailAddress"));
        assertTrue(detailOf(result).contains("emailAddress is required"), detailOf(result));
        verify(weblogManager, never()).addWeblog(any());
    }

    @Test
    void anAddressTheAgentGivesIsKept() throws Exception {
        send("{\"handle\":\"travels\",\"name\":\"Travels\",\"theme\":\"journal\","
                + "\"emailAddress\":\"desk@example.com\"}", true, agent(), "").andExpect(status().isCreated());

        ArgumentCaptor<Weblog> added = ArgumentCaptor.forClass(Weblog.class);
        verify(weblogManager).addWeblog(added.capture());
        assertEquals("desk@example.com", added.getValue().getEmailAddress());
    }

    private String storedAddress(String json, User creator) throws Exception {
        send(json, true, creator, "").andExpect(status().isCreated());
        ArgumentCaptor<Weblog> added = ArgumentCaptor.forClass(Weblog.class);
        verify(weblogManager).addWeblog(added.capture());
        return added.getValue().getEmailAddress();
    }

    private static String withAddress(String address) {
        return "{\"handle\":\"travels\",\"name\":\"Travels\",\"theme\":\"journal\",\"emailAddress\":\"" + address + "\"}";
    }

    @Test
    void anAddressThatIsNoneCreatesNothing() throws Exception {
        send(withAddress("not-an-address"), true)
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("emailAddress"));
        send(withAddress("bot1@agents.invalid"), true, agent(), "")
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("emailAddress"));
        verify(weblogManager, never()).addWeblog(any());
    }

    @Test
    void aGivenAddressIsStoredTrimmed() throws Exception {
        assertEquals("desk@example.com", storedAddress(withAddress(" desk@example.com "), jake()));
    }

    /** Characterisation: passed before the rule. The form sends back the account's own address it was filled with. */
    @Test
    void aPersonsOwnAddressIsNotJudgedAgain() throws Exception {
        User local = jake();
        local.setEmailAddress("jake@localhost");
        assertEquals("jake@localhost", storedAddress(withAddress("jake@localhost"), local));
    }

    @Test
    void aReservedHandleIsA400() throws Exception {
        ResultActions result = send("{\"handle\":\"API\",\"name\":\"x\",\"theme\":\"journal\"}", true)
                .andExpect(status().isBadRequest());
        assertTrue(detailOf(result).contains("reserved"));
        verify(weblogManager, never()).addWeblog(any());
    }

    @Test
    void aTakenHandleIsA409() throws Exception {
        when(weblogManager.getWeblogByHandle("travels", null)).thenReturn(new Weblog());
        send("{\"handle\":\"travels\",\"name\":\"Travels\",\"theme\":\"journal\"}", true)
                .andExpect(status().isConflict());
        verify(weblogManager, never()).addWeblog(any());
    }

    /** A disabled weblog's handle is as taken as any other: 409, not addWeblog meeting ws_handle_uq. */
    @Test
    void aDisabledWeblogsHandleIsA409() throws Exception {
        Weblog disabled = new Weblog();
        disabled.setVisible(Boolean.FALSE);
        when(weblogManager.getWeblogByHandle("travels", null)).thenReturn(disabled);
        ResultActions result = send("{\"handle\":\"travels\",\"name\":\"Travels\",\"theme\":\"journal\"}", true)
                .andExpect(status().isConflict());
        assertEquals("A weblog with that handle already exists.", detailOf(result));
        verify(weblogManager, never()).addWeblog(any());
    }

    @Test
    void theSitewideThemeIsRefusedWithTheValidIds() throws Exception {
        ResultActions result = send("{\"handle\":\"travels\",\"name\":\"Travels\",\"theme\":\"frontpage\"}", true)
                .andExpect(status().isBadRequest());
        assertEquals("theme must be one of: journal.", detailOf(result));
    }

    @Test
    void missingFieldsAreA400NamingThem() throws Exception {
        ResultActions result = send("{}", true).andExpect(status().isBadRequest());
        String detail = detailOf(result);
        assertTrue(detail.contains("handle is required."), detail);
        assertTrue(detail.contains("name is required."), detail);
        assertTrue(detail.contains("theme must be one of"), detail);
    }

    @Test
    void creationTurnedOffIsA403() throws Exception {
        ResultActions result = send("{\"handle\":\"travels\",\"name\":\"Travels\",\"theme\":\"journal\"}", false)
                .andExpect(status().isForbidden());
        assertTrue(detailOf(result).contains("Weblog creation is turned off on this site."));
        verify(weblogManager, never()).addWeblog(any());
    }

    @Test
    void aBlankHandleNamesTheHandleField() throws Exception {
        send("{\"handle\":\"\",\"name\":\"Travels\",\"theme\":\"journal\"}", true)
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("handle"));
    }

    @Test
    void aReservedHandleNamesTheHandleField() throws Exception {
        send("{\"handle\":\"API\",\"name\":\"x\",\"theme\":\"journal\"}", true)
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("handle"));
    }

    @Test
    void aTakenHandleNamesTheHandleField() throws Exception {
        when(weblogManager.getWeblogByHandle("travels", null)).thenReturn(new Weblog());
        send("{\"handle\":\"travels\",\"name\":\"Travels\",\"theme\":\"journal\"}", true)
                .andExpect(status().isConflict())
                .andExpect(errorFieldIs("handle"));
    }

    /** Two 400 violations at once: both are reported, in the order WeblogCreationRules.check runs its rules (handle, then theme). */
    @Test
    void twoBadFieldsAreReportedInRuleOrder() throws Exception {
        send("{\"handle\":\"API\",\"name\":\"x\",\"theme\":\"frontpage\"}", true)
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldsAre("handle", "theme"));
    }

    @Test
    void anAddressOverTheColumnIsAFieldErrorOnEmailAddress() throws Exception {
        ResultActions result = send("{\"handle\":\"travels\",\"name\":\"Travels\",\"theme\":\"journal\","
                + "\"emailAddress\":\"" + "a".repeat(250) + "@x.com\"}", true)
                .andExpect(status().isBadRequest())
                .andExpect(errorFieldIs("emailAddress"));
        org.junit.jupiter.api.Assertions.assertTrue(
                result.andReturn().getResponse().getContentAsString().contains("field.tooLong"));
        verify(weblogManager, never()).addWeblog(any());
    }

    @Test
    void aCreatedWeblogIsCommitted() throws Exception {
        send(BODY, true).andExpect(status().isCreated());

        verify(weblogger).flush();
    }
}
