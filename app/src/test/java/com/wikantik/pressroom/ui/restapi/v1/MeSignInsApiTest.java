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
import com.wikantik.pressroom.ui.core.security.sso.SsoConnectPermit;
import com.wikantik.pressroom.ui.core.security.sso.SsoConnections;
import com.wikantik.pressroom.ui.core.security.sso.SsoLogCapture;
import com.wikantik.pressroom.ui.core.security.sso.SsoSessions;
import com.wikantik.pressroom.ui.core.security.sso.SsoSettings;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.ui.restapi.auth.ApiPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.RememberMeAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import com.wikantik.pressroom.ui.core.PressroomContext;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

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

    private PasswordEncoder previousEncoder;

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
        previousEncoder = PressroomContext.getPasswordEncoder();
        PressroomContext.setPasswordEncoder(PasswordEncoderFactories.createDelegatingPasswordEncoder());
        signIn("password");
    }

    @AfterEach
    void tearDown() throws Exception {
        SecurityContextHolder.clearContext();
        PressroomContext.setPasswordEncoder(previousEncoder);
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

    /**
     * The accounts screen's question, for everybody at once. A Google identity is the public sign-in whatever its
     * provider is today: the realm that took over from Google finds the account by it.
     */
    @Test
    void theAccountsScreenLearnsWhichSignInsEachAccountHolds() throws Exception {
        identities.add(me.getId(), GOOGLE, "g-" + id);
        TestUtils.endSession(true);
        SsoConnections both = connections(OPEN, INTERNAL);
        assertEquals(Set.of(SsoConnections.Kind.PUBLIC), both.connectedKinds(List.of(now())).get(me.getId()));

        identities.add(me.getId(), STAFF, "s-" + id);
        TestUtils.endSession(true);
        assertEquals(Set.of(SsoConnections.Kind.PUBLIC, SsoConnections.Kind.STAFF),
                both.connectedKinds(List.of(now())).get(me.getId()));
        assertEquals(Set.of(SsoConnections.Kind.PUBLIC),
                connections(OPEN, OFF).connectedKinds(List.of(now())).get(me.getId()));

        // The two columns of an account made by a sign-in count as well.
        User bound = new User();
        bound.setId("no-rows");
        bound.setSsoIssuer(PUBLIC);
        User local = new User();
        local.setId("neither");
        assertEquals(Map.of("no-rows", Set.of(SsoConnections.Kind.PUBLIC), "neither", Set.of()),
                both.connectedKinds(List.of(bound, local)));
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
        MockHttpSession session = new MockHttpSession();
        assertProblem(403, "signIn.passwordRequired", askToConnect(OPEN, session));
        assertNull(session.getAttribute(SsoConnectPermit.SESSION_ATTRIBUTE));
    }

    // ------------------------------------------------------------------ asking to connect

    @Test
    void askingLeavesAPermitInTheSessionForWhatIsOffered() throws Exception {
        MockHttpSession session = new MockHttpSession();

        assertEquals(204, askToConnect(OPEN, session).getStatus());

        SsoConnectPermit permit = (SsoConnectPermit) session.getAttribute(SsoConnectPermit.SESSION_ATTRIBUTE);
        assertEquals(me.getUserName(), permit.userName());
        assertEquals(SsoConnections.Kind.PUBLIC, permit.kind());
    }

    @Test
    void whereNothingIsOfferedAskingIsA404() throws Exception {
        MockHttpSession session = new MockHttpSession();
        assertProblem(404, "signIn.notFound", askToConnect(OFF, session));
        assertNull(session.getAttribute(SsoConnectPermit.SESSION_ATTRIBUTE));
        assertProblem(404, "signIn.notFound", send(OPEN, INTERNAL, withMe(post("/v1/me/sign-ins"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"currentPassword\":\"password\"}")));
    }

    private MockHttpServletResponse askToConnect(SsoSettings open, MockHttpSession session) throws Exception {
        return askToConnect(open, session, TestUtils.TEST_PASSWORD);
    }

    private MockHttpServletResponse askToConnect(SsoSettings open, MockHttpSession session, String password)
            throws Exception {
        return send(open, INTERNAL, withMe(post("/v1/me/sign-ins")).session(session)
                .contentType(MediaType.APPLICATION_JSON).content("{\"currentPassword\":" + password(password) + "}"));
    }

    private static String password(String value) {
        return value == null ? "null" : '"' + value + '"';
    }

    /** An open session must not be a way to find the password out; the right one waits as well. */
    @Test
    void aSessionThatGuessesIsStopped() throws Exception {
        MockHttpSession session = new MockHttpSession();
        for (int i = 0; i < 3; i++) {
            assertProblem(400, "profile.currentPasswordWrong", askToConnect(OPEN, session, "guess" + i));
        }
        assertProblem(429, "request.throttled", askToConnect(OPEN, session));

        assertEquals(204, askToConnect(OPEN, new MockHttpSession()).getStatus(), "another session is not stopped");
    }

    /**
     * As for a new password: a session somebody left open must not be enough to give them a way in of their own, which
     * would outlast it and every change of the password.
     */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "wrong"})
    void askingTakesThePasswordAgain(String wrong) throws Exception {
        MockHttpSession session = new MockHttpSession();
        MockHttpServletResponse answer = askToConnect(OPEN, session, wrong);

        assertEquals(400, answer.getStatus(), answer.getContentAsString());
        assertTrue(answer.getContentAsString().contains("profile.currentPasswordWrong"), answer.getContentAsString());
        assertNull(session.getAttribute(SsoConnectPermit.SESSION_ATTRIBUTE));
    }

    @Test
    void withNobodySignedInEachIsA401() throws Exception {
        assertEquals(401, send(OPEN, INTERNAL, get("/v1/me/sign-ins")).getStatus());
        assertEquals(401, send(OPEN, INTERNAL, post("/v1/me/sign-ins")).getStatus());
        assertEquals(401, send(OPEN, INTERNAL, delete("/v1/me/sign-ins/public")).getStatus());
    }

    // ------------------------------------------------------------------ disconnecting

    /** Google's row stays for the public sign-in, and goes with it. */
    @Test
    void theGoogleRowGoesWithTheLastSignInThatNeedsIt() throws Exception {
        hold(PUBLIC, "p-" + id, STAFF, "s-" + id, GOOGLE, "g-" + id);

        assertEquals(204, drop("staff").getStatus());
        assertEquals(List.of(new SsoIdentity(GOOGLE, "g-" + id), new SsoIdentity(PUBLIC, "p-" + id)),
                identities.of(me.getId()));

        assertEquals(204, drop("public").getStatus());
        assertEquals(List.of(), identities.of(me.getId()));

        assertEquals(204, drop("public").getStatus(), "again changes nothing");
        assertEquals(TestUtils.TEST_PASSWORD_HASH, now().getPassword());
    }

    /**
     * A public sign-in finds the account through Google's row too, and an unlock needs that row. So with the
     * public one goes the staff one, whichever the public provider is, and Profile is told beforehand.
     */
    @ParameterizedTest
    @ValueSource(strings = {PUBLIC, GOOGLE})
    void withThePublicSignInGoesTheStaffOneThatSharesItsGoogleIdentity(String issuer) throws Exception {
        SsoSettings open = new SsoSettings("id", "s", issuer, "Google", "google");
        hold(STAFF, "s-" + id, GOOGLE, "g-" + id);
        if (PUBLIC.equals(issuer)) {
            hold(PUBLIC, "p-" + id);
        }
        assertTrue(body(ask(open, INTERNAL)).get("disconnectsStaff").asBoolean());

        assertEquals(204, send(open, INTERNAL, withMe(delete("/v1/me/sign-ins/public"))).getStatus());
        TestUtils.endSession(false);

        assertNull(users().getUserBySsoIdentity(GOOGLE, "g-" + id), "so no sign-in there is this account's");
        assertNull(users().getUserBySsoIdentity(PUBLIC, "p-" + id));
        assertEquals(List.of(), identities.of(me.getId()));
        assertFalse(body(ask(open, INTERNAL)).get("disconnectsStaff").asBoolean());
    }

    /**
     * With Google itself as the public provider, its row is the public sign-in, and it goes with the staff one.
     * With a realm in between, the public sign-in of an account with no row there finds it through Google's too,
     * and stops with it.
     */
    @ParameterizedTest
    @CsvSource({GOOGLE + ", ''", PUBLIC + ", google"})
    void profileIsToldWhenThePublicSignInGoesWithTheStaffOne(String issuer, String hint) throws Exception {
        SsoSettings open = new SsoSettings("id", "s", issuer, "Google", hint);
        users().grantRole("admin", now());
        TestUtils.endSession(true);
        assertFalse(body(ask(open, INTERNAL)).get("disconnectsPublic").asBoolean(), "nothing is connected");
        hold(STAFF, "s-" + id, GOOGLE, "g-" + id);
        JsonNode view = body(ask(open, INTERNAL));
        assertEquals("staff", view.get("offered").asString());
        assertTrue(view.get("disconnectsPublic").asBoolean());
        assertFalse(view.get("disconnectsStaff").asBoolean(), "that is the one it asks about");

        try (SsoLogCapture log = SsoLogCapture.start()) {
            assertEquals(204, send(open, INTERNAL, withMe(delete("/v1/me/sign-ins/staff"))).getStatus());
            assertEquals(List.of("Connect: " + me.getUserName() + " disconnected the staff sign-in"
                    + " and the public one"), log.lines(org.apache.logging.log4j.Level.INFO));
        }
        TestUtils.endSession(false);
        assertEquals(List.of(), identities.of(me.getId()));
    }

    /** A public sign-in at the realm, connected in its own right, keeps Google's row and stays. */
    @Test
    void aPublicSignInOfItsOwnStaysWhenTheStaffOneGoes() throws Exception {
        users().grantRole("admin", now());
        TestUtils.endSession(true);
        hold(PUBLIC, "p-" + id, STAFF, "s-" + id, GOOGLE, "g-" + id);

        JsonNode view = body(ask(OPEN, INTERNAL));
        assertEquals("staff", view.get("offered").asString());
        assertFalse(view.get("disconnectsPublic").asBoolean());
    }

    @Test
    void whatThePublicSignInDoesNotShareStays() throws Exception {
        hold(PUBLIC, "p-" + id, STAFF, "s-" + id);
        assertFalse(body(ask(OPEN, INTERNAL)).get("disconnectsStaff").asBoolean());
        assertEquals(204, drop("public").getStatus());
        assertEquals(List.of(new SsoIdentity(STAFF, "s-" + id)), identities.of(me.getId()));

        hold(GOOGLE, "g-" + id);
        assertFalse(body(ask(OPEN, INTERNAL)).get("disconnectsStaff").asBoolean(), "it is not connected");
        assertEquals(204, drop("public").getStatus());
        assertEquals(2, identities.of(me.getId()).size(), "one that is not connected takes nothing along");
    }

    /** By username and nothing else, and only when something went. */
    @Test
    void aDisconnectIsLogged() throws Exception {
        hold(PUBLIC, "p-" + id, STAFF, "s-" + id, GOOGLE, "g-" + id);
        try (SsoLogCapture log = SsoLogCapture.start()) {
            drop("public");
            drop("public");
            assertEquals(List.of("Connect: " + me.getUserName() + " disconnected the public sign-in and the staff one"),
                    log.lines(org.apache.logging.log4j.Level.INFO));
        }
    }

    private void hold(String... issuersAndSubjects) throws Exception {
        for (int i = 0; i < issuersAndSubjects.length; i += 2) {
            identities.add(me.getId(), issuersAndSubjects[i], issuersAndSubjects[i + 1]);
        }
        TestUtils.endSession(true);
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
        return MockMvcBuilders.standaloneSetup(new MeSignInsApi(connections(open, staff)))
                .setControllerAdvice(new ApiExceptionHandler()).build().perform(request).andReturn().getResponse();
    }

    private SsoConnections connections(SsoSettings open, SsoSettings staff) {
        return new SsoConnections(open, staff, TestUtils.provider(), () -> identities,
                () -> mock(ReaderMerge.class), () -> mock(CommentService.class), Clock.systemUTC());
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
