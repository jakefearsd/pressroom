package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.ApiToken;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPermission;
import com.wikantik.pressroom.ui.core.security.sso.SsoConnections;
import com.wikantik.pressroom.ui.core.security.sso.SsoConnections.Kind;
import java.sql.Timestamp;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** {@code GET /v1/admin/accounts}: what accounts exist, how each gets in and what it can do. */
class AccountsApiTest {

    private static final String HASH = "$2a$10$abcdefghijklmnopqrstuv";

    private SessionOnlyApiSupport support;
    private SsoConnections connections;
    private User ada;
    private User bot;
    private User rae;

    @BeforeEach
    void setUp() throws Exception {
        connections = mock(SsoConnections.class);
        support = new SessionOnlyApiSupport(new AccountsApi(connections));
        ada = account("ada", User.Kind.PERSON, HASH);
        ada.setLastLogin(new Date(5_000L));
        bot = account("bot", User.Kind.AGENT, null);
        rae = account("rae", User.Kind.PERSON, User.SSO_PASSWORD_MARKER);
        rae.setEnabled(Boolean.FALSE);
        when(support.tier.userManager().getAccounts(null, null)).thenReturn(List.of(ada, bot, rae));
        when(support.tier.userManager().getRolesByUserName())
                .thenReturn(Map.of("ada", List.of("admin", "editor"), "bot", List.of("editor")));
        Weblog travel = weblog("travel", "Travel notes");
        Weblog art = weblog("art", null);
        when(support.tier.weblogManager().getWeblogs(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(List.of(travel, art));
        when(support.tier.userManager().getMembershipsByUserName()).thenReturn(Map.of("ada", List.of(
                new WeblogPermission(travel, List.of("admin")), new WeblogPermission(art, List.of("post")),
                new WeblogPermission(weblog("deleted", "Gone"), List.of("admin")))));
        when(connections.connectedKinds(List.of(ada, bot, rae)))
                .thenReturn(Map.of("id-ada", Set.of(Kind.PUBLIC, Kind.STAFF), "id-rae", Set.of(Kind.PUBLIC)));
        when(connections.label(Kind.PUBLIC)).thenReturn("Google");
        when(connections.isConfigured(Kind.STAFF)).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        support.detach();
    }

    private static User account(String name, User.Kind kind, String password) {
        User user = new User();
        user.setId("id-" + name);
        user.setUserName(name);
        user.setScreenName("Screen " + name);
        user.setKind(kind);
        user.setEnabled(Boolean.TRUE);
        user.setPassword(password);
        user.setDateCreated(new Date(1_000L));
        return user;
    }

    private static Weblog weblog(String handle, String name) {
        Weblog weblog = new Weblog();
        weblog.setHandle(handle);
        weblog.setName(name);
        return weblog;
    }

    private static ApiToken token(String id, User owner, Long usedAt) {
        ApiToken token = new ApiToken();
        token.setId(id);
        token.setUser(owner);
        token.setLabel("label-" + id);
        token.setScopeRole(ApiToken.Role.ADMIN);
        token.setScopeWeblog("travel");
        token.setTokenSha256("digest-" + id);
        token.setCreated(new Timestamp(1_000L));
        token.setLastUsedAt(usedAt == null ? null : new Timestamp(usedAt));
        return token;
    }

    @Test
    void anAdministratorIsShownWithEveryWayInAndEveryRole() throws Exception {
        JsonNode page = SessionOnlyApiSupport.body(support.send(get("/v1/admin/accounts"), null));

        assertEquals("Google", page.path("publicSignInLabel").asString());
        assertTrue(page.path("staffSignInConfigured").asBoolean());
        JsonNode view = page.path("items").path(0);
        assertEquals("ada", view.path("userName").asString());
        assertEquals("PERSON", view.path("kind").asString());
        for (String yes : List.of("enabled", "siteAdmin", "writer", "password", "publicSignIn", "staffSignIn")) {
            assertTrue(view.path(yes).asBoolean(), yes);
        }
        assertEquals("1970-01-01T00:00:05Z", view.path("lastActive").asString());
        assertEquals("1970-01-01T00:00:01Z", view.path("created").asString());
        // By handle, an unnamed weblog with an empty name, and none that no longer exists.
        assertEquals(2, view.path("weblogs").size());
        assertEquals("art", view.path("weblogs").path(0).path("handle").asString());
        assertEquals("", view.path("weblogs").path(0).path("name").asString("missing"));
        assertEquals("POST", view.path("weblogs").path(0).path("permission").asString());
        assertEquals("ADMIN", view.path("weblogs").path(1).path("permission").asString());
    }

    @Test
    void aReaderHasNeitherAPasswordNorRights() throws Exception {
        JsonNode view = SessionOnlyApiSupport.body(support.send(get("/v1/admin/accounts"), null))
                .path("items").path(2);

        for (String no : List.of("enabled", "siteAdmin", "writer", "password", "staffSignIn")) {
            assertFalse(view.path(no).asBoolean(true), no);
        }
        assertTrue(view.path("publicSignIn").asBoolean());
        assertTrue(view.path("lastActive").isMissingNode());
        assertEquals(0, view.path("weblogs").size());
    }

    /** An agent's last activity is its newest token use, a revoked token's too; only live tokens are listed. */
    @Test
    void anAgentIsShownWithItsLiveTokensAndNoSecret() throws Exception {
        ApiToken live = token("live", bot, 2_000L);
        when(support.tier.apiTokenManager().getAllTokens(false)).thenReturn(List.of(live, token("adas", ada, null)));
        when(support.tier.apiTokenManager().getAllTokens(true))
                .thenReturn(List.of(live, token("revoked", bot, 9_000L), token("unused", bot, null)));

        ResultActions result = support.send(get("/v1/admin/accounts"), null);

        JsonNode view = SessionOnlyApiSupport.body(result).path("items").path(1);
        assertEquals("1970-01-01T00:00:09Z", view.path("lastActive").asString());
        assertEquals(1, view.path("tokens").size());
        assertEquals("label-live", view.path("tokens").path(0).path("label").asString());
        assertEquals("travel", view.path("tokens").path(0).path("scopeWeblog").asString());
        String text = result.andReturn().getResponse().getContentAsString();
        assertFalse(text.contains("digest-") || text.contains(HASH) || text.contains(User.SSO_PASSWORD_MARKER), text);
    }

    /** However many accounts there are, nothing is asked per account. */
    @Test
    void nothingIsReadPerAccount() throws Exception {
        support.send(get("/v1/admin/accounts"), null);

        verify(support.tier.userManager(), never()).getRoles(any());
        verify(support.tier.userManager(), never()).getWeblogPermissions(any(User.class));
        verify(support.tier.apiTokenManager(), never()).getTokens(any());
        verify(support.tier.weblogManager(), never()).getWeblogByHandle(any(), any());
    }

    /** A list that left the sign-ins out would say an account cannot get in when it can. */
    @Test
    void aReadThatFailsIsAnErrorAndNotAShorterList() throws Exception {
        when(connections.connectedKinds(any())).thenThrow(new WebloggerException("down"));

        assertEquals(500, SessionOnlyApiSupport.status(support.send(get("/v1/admin/accounts"), null)));
    }
}
