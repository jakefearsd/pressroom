package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.comments.CommentService;
import com.wikantik.pressroom.business.jpa.JPAPersistenceStrategy;
import com.wikantik.pressroom.business.sso.ReaderMerge;
import com.wikantik.pressroom.business.sso.SsoIdentityStore;
import com.wikantik.pressroom.business.sso.SsoIdentityStore.SsoIdentity;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.ui.core.security.sso.ReaderClaims;
import com.wikantik.pressroom.ui.core.security.sso.SsoConnections;
import com.wikantik.pressroom.ui.core.security.sso.SsoSessions;
import com.wikantik.pressroom.ui.core.security.sso.SsoSettings;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.ui.restapi.auth.ApiPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.RememberMeAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** What Profile is told about a sign-in and how it is disconnected, over the real account store. */
class MeSignInsApiTest {

    private static final String PUBLIC = "https://accounts.test/realms/public";
    private static final String STAFF = "https://accounts.test/realms/staff";
    private static final String GOOGLE = ReaderClaims.GOOGLE_ISSUER;
    private static final SsoSettings OFF = new SsoSettings("", "", "", "");
    private static final SsoSettings OPEN = new SsoSettings("id", "s", PUBLIC, "Google", "google");
    private static final SsoSettings INTERNAL = new SsoSettings("id", "s", STAFF, "internal", "google");

    private SsoIdentityStore identities;
    private String id;
    private User me;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        beans.registerSingleton("strategy", TestUtils.persistenceStrategy());
        identities = new SsoIdentityStore(beans.getBeanProvider(JPAPersistenceStrategy.class));
        id = UUID.randomUUID().toString().substring(0, 8);
        me = TestUtils.setupUser("me" + id);
        // The first account of an empty store is made an administrator.
        for (String role : List.copyOf(users().getRoles(me))) {
            users().revokeRole(role, me);
        }
        users().grantRole("editor", me);
        TestUtils.endSession(true);
        signIn("password");
    }

    @AfterEach
    void tearDown() throws Exception {
        SecurityContextHolder.clearContext();
        TestUtils.endSession(false);
        TestUtils.teardownUser(me.getUserName());
        TestUtils.endSession(true);
    }

    // ------------------------------------------------------------------ what is offered

    @Test
    void anAuthorIsOfferedThePublicSignInAndAnAdministratorTheStaffOne() throws Exception {
        assertOffered("public", "Google", false, ask(OPEN, INTERNAL));
        identities.add(me.getId(), PUBLIC, "p-" + id);
        TestUtils.endSession(true);
        assertOffered("public", "Google", true, ask(OPEN, INTERNAL));

        users().grantRole("admin", now());
        TestUtils.endSession(true);
        assertOffered("staff", null, false, ask(OPEN, INTERNAL));
        identities.add(me.getId(), STAFF, "s-" + id);
        TestUtils.endSession(true);
        assertOffered("staff", null, true, ask(OPEN, INTERNAL));
        assertOffered(null, null, false, ask(OPEN, OFF));
        assertOffered(null, null, false, ask(OFF, INTERNAL));
    }

    /** Until the operator sets one of the new settings, Profile is as it was. */
    @Test
    void withTheNewSettingsBlankNothingIsOffered() throws Exception {
        SsoSettings asToday = new SsoSettings("id", "s", PUBLIC, "Google");

        assertOffered(null, null, false, ask(asToday, OFF));
        assertOffered("public", "Google", false, ask(asToday, INTERNAL));
        assertOffered("public", "Google", false, ask(OPEN, OFF));
        assertOffered(null, null, false, ask(OFF, OFF));
    }

    @Test
    void anAccountWithoutAPasswordIsOfferedNothingAndKeepsItsSignIn() throws Exception {
        User user = now();
        user.setPassword(User.SSO_PASSWORD_MARKER);
        user.setSsoIssuer(PUBLIC);
        user.setSsoSubject("p-" + id);
        users().saveUser(user);
        identities.add(me.getId(), PUBLIC, "p-" + id);
        TestUtils.endSession(true);

        assertOffered(null, null, false, ask(OPEN, INTERNAL));
        assertProblem(403, "signIn.passwordRequired", drop("public"));
        assertEquals(List.of(new SsoIdentity(PUBLIC, "p-" + id)), identities.of(me.getId()));
        assertEquals("p-" + id, now().getSsoSubject());
    }

    /** Profile still loads there: the answer is that there is nothing to connect. */
    @ParameterizedTest
    @ValueSource(strings = {"remember-me", "public", "token"})
    void anyOtherSessionIsOfferedNothingAndMayNotDisconnect(String how) throws Exception {
        identities.add(me.getId(), PUBLIC, "p-" + id);
        TestUtils.endSession(true);
        signIn(how);

        assertOffered(null, null, false, ask(OPEN, INTERNAL));
        assertProblem(403, "signIn.passwordRequired", drop("public"));
        assertEquals(List.of(new SsoIdentity(PUBLIC, "p-" + id)), identities.of(me.getId()));
    }

    @Test
    void withNobodySignedInBothAre401() throws Exception {
        assertEquals(401, send(OPEN, INTERNAL, get("/v1/me/sign-ins")).getStatus());
        assertEquals(401, send(OPEN, INTERNAL, delete("/v1/me/sign-ins/public")).getStatus());
    }

    // ------------------------------------------------------------------ disconnecting

    @Test
    void theGoogleRowGoesWithTheLastSignInThatNeedsIt() throws Exception {
        identities.add(me.getId(), PUBLIC, "p-" + id);
        identities.add(me.getId(), PUBLIC, "p2-" + id);
        identities.add(me.getId(), STAFF, "s-" + id);
        identities.add(me.getId(), GOOGLE, "g-" + id);
        TestUtils.endSession(true);

        assertEquals(204, drop("staff").getStatus());
        assertEquals(3, identities.of(me.getId()).size(), "the public sign-in still has its two and Google's");

        assertEquals(204, drop("public").getStatus());
        assertEquals(List.of(), identities.of(me.getId()));

        assertEquals(204, drop("public").getStatus(), "again changes nothing");
        assertEquals(TestUtils.TEST_PASSWORD_HASH, now().getPassword());
    }

    /** The columns are looked in as well as the rows, so a pair left there would connect it all again. */
    @Test
    void aPairInTheColumnsGoesToo() throws Exception {
        for (String issuer : List.of(PUBLIC, GOOGLE)) {
            User user = now();
            user.setSsoIssuer(issuer);
            user.setSsoSubject("c-" + id);
            users().saveUser(user);
            identities.add(me.getId(), PUBLIC, "p-" + id);
            identities.add(me.getId(), GOOGLE, "g-" + id);
            TestUtils.endSession(true);

            assertEquals(204, drop("public").getStatus());

            assertNull(users().getUserBySsoIdentity(issuer, "c-" + id), issuer);
            assertNull(users().getUserBySsoIdentity(PUBLIC, "p-" + id));
            assertNull(users().getUserBySsoIdentity(GOOGLE, "g-" + id));
            assertNull(now().getSsoIssuer());
        }
    }

    @Test
    void aPairInTheColumnsAloneIsAConnectionToo() throws Exception {
        User user = now();
        user.setSsoIssuer(PUBLIC);
        user.setSsoSubject("c-" + id);
        users().saveUser(user);
        TestUtils.endSession(true);

        assertOffered("public", "Google", true, ask(OPEN, INTERNAL));
        assertEquals(204, drop("public").getStatus());
        assertOffered("public", "Google", false, ask(OPEN, INTERNAL));
    }

    @Test
    void onlyASignInThisSiteHasCanBeDisconnected() throws Exception {
        assertProblem(404, "signIn.notFound", drop("facebook"));
        assertProblem(404, "signIn.notFound", drop("PUBLIC"));
        assertProblem(404, "signIn.notFound", send(OPEN, OFF, withMe(delete("/v1/me/sign-ins/staff"))));
    }

    // ------------------------------------------------------------------ fixtures

    private void signIn(String how) {
        List<org.springframework.security.core.GrantedAuthority> roles = AuthorityUtils.createAuthorityList("editor");
        AbstractAuthenticationToken signedIn = switch (how) {
            case "remember-me" -> new RememberMeAuthenticationToken("key", me.getUserName(), roles);
            case "public" -> SsoSessions.publicSignIn(me.getUserName(), "editor");
            default -> UsernamePasswordAuthenticationToken.authenticated(me.getUserName(), null, roles);
        };
        signedIn.setDetails("token".equals(how) ? mock(ApiPrincipal.class)
                : new WebAuthenticationDetailsSource().buildDetails(new MockHttpServletRequest()));
        SecurityContextHolder.setContext(new SecurityContextImpl(signedIn));
    }

    private static UserManager users() {
        return TestUtils.weblogger().getUserManager();
    }

    private User now() throws Exception {
        TestUtils.endSession(false);
        return users().getUser(me.getId());
    }

    private MockHttpServletRequestBuilder withMe(MockHttpServletRequestBuilder request) throws Exception {
        return request.requestAttr("authenticatedUser", now());
    }

    private MockHttpServletResponse ask(SsoSettings open, SsoSettings staff) throws Exception {
        return send(open, staff, withMe(get("/v1/me/sign-ins")));
    }

    private MockHttpServletResponse drop(String kind) throws Exception {
        MockHttpServletResponse answer = send(OPEN, INTERNAL, withMe(delete("/v1/me/sign-ins/" + kind)));
        TestUtils.endSession(false);
        return answer;
    }

    private MockHttpServletResponse send(SsoSettings open, SsoSettings staff, MockHttpServletRequestBuilder request)
            throws Exception {
        SsoConnections connections = new SsoConnections(open, staff, TestUtils.provider(), () -> identities,
                () -> mock(ReaderMerge.class), () -> mock(CommentService.class));
        return MockMvcBuilders.standaloneSetup(new MeSignInsApi(connections))
                .setControllerAdvice(new ApiExceptionHandler()).build().perform(request).andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse answer) throws Exception {
        return new ObjectMapper().readTree(answer.getContentAsString());
    }

    private static void assertOffered(String offered, String label, boolean connected, MockHttpServletResponse answer)
            throws Exception {
        assertEquals(200, answer.getStatus());
        JsonNode view = body(answer);
        assertTrue(view.has("offered") && view.has("label"), "null is said, not left out");
        assertEquals(offered, view.get("offered").isNull() ? null : view.get("offered").asString());
        assertEquals(label, view.get("label").isNull() ? null : view.get("label").asString());
        assertEquals(connected, view.get("connected").asBoolean());
    }

    private static void assertProblem(int status, String code, MockHttpServletResponse answer) throws Exception {
        assertEquals(status, answer.getStatus());
        assertEquals(code, body(answer).get("code").asString());
        assertFalse(answer.getContentAsString().contains("Exception"));
    }
}
