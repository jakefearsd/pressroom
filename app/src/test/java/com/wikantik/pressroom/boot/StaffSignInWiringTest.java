package com.wikantik.pressroom.boot;

import static org.mockito.Mockito.mock;
import com.wikantik.pressroom.ui.core.security.sso.SsoSessions;
import com.wikantik.pressroom.ui.core.security.sso.SsoConnections;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.ui.restapi.v1.MeSignInsApi;
import com.wikantik.pressroom.business.comments.CommentService;
import com.wikantik.pressroom.business.comments.CommentNotifier;
import com.wikantik.pressroom.business.jpa.JPAPersistenceStrategy;
import com.wikantik.pressroom.business.reader.ReaderStateService;
import com.wikantik.pressroom.business.sso.ReaderMerge;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import com.wikantik.pressroom.ui.core.security.sso.SsoCeremony;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import java.util.function.Supplier;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.BootstrapException;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.business.sso.SsoIdentityStore;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.ui.controllers.PressroomHandlerInterceptor;
import com.wikantik.pressroom.ui.controllers.SecurityRequirements;
import com.wikantik.pressroom.ui.controllers.UISecurityEnforced;
import com.wikantik.pressroom.ui.controllers.core.AdminLockedController;
import com.wikantik.pressroom.ui.controllers.core.RedirectController;
import com.wikantik.pressroom.ui.core.security.sso.PressroomAuthorizationRequestResolver;
import com.wikantik.pressroom.ui.core.security.sso.ReaderAccounts;
import com.wikantik.pressroom.ui.core.security.sso.ReaderClaims;
import com.wikantik.pressroom.ui.core.security.sso.ReaderOidcUserService;
import com.wikantik.pressroom.ui.core.security.sso.SessionRights;
import com.wikantik.pressroom.ui.core.security.sso.SsoCeremonyFilter;
import com.wikantik.pressroom.ui.core.security.sso.SsoFailureHandler;
import com.wikantik.pressroom.ui.core.security.sso.SsoLogCapture;
import com.wikantik.pressroom.ui.core.security.sso.SsoLogin;
import com.wikantik.pressroom.ui.core.security.sso.BackChannelLogoutFilter;
import com.wikantik.pressroom.ui.core.security.sso.LogoutTokens;
import com.wikantik.pressroom.ui.core.security.sso.SsoSessionIndex;
import com.wikantik.pressroom.ui.core.security.sso.SsoSettings;
import com.wikantik.pressroom.ui.core.security.sso.SsoSignOut;
import com.wikantik.pressroom.ui.core.security.sso.SsoStartFilter;
import com.wikantik.pressroom.ui.core.security.sso.SsoStubProvider;
import com.wikantik.pressroom.ui.core.security.sso.SsoSuccessHandler;
import com.wikantik.pressroom.ui.core.security.sso.SsoTestRegistrations;
import com.wikantik.pressroom.ui.core.security.sso.SsoUnlock;
import com.wikantik.pressroom.ui.core.security.sso.StaffSignIns;
import com.wikantik.pressroom.ui.core.security.sso.UnlockRedirectHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.ObjectMapper;

/**
 * The staff sign-in and the unlock, end to end: the real UI chain, the real interceptor and the real
 * account store, against two stub realms ({@link SsoStubProvider}) that nothing ever contacts. The
 * pattern is {@link SsoLoginWiringTest}'s.
 */
class StaffSignInWiringTest {

    private static final String HOST = "https://blog.example:443";
    private static final String APP = "/pressroom-ui/app/weblogs/x?tab=a%26b&q=1";
    private static final String LOCKED = "/pressroom-ui/admin-locked.rol";
    private static final String EMAIL = "staff.person@mail.example";

    static final SsoStubProvider REALMS = new SsoStubProvider();
    static boolean staffRealmUp = true;
    static boolean expiryDown;

    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mvc;

    private final List<String> accounts = new ArrayList<>();
    private MockHttpSession session = new MockHttpSession();
    private String id;
    private User admin;

    @Controller
    static class Pages {

        @GetMapping({"/pressroom-ui/app/**", "/blog/", "/"})
        @ResponseBody
        String page() {
            return "page";
        }

        /** Who the session is, and the rights this request runs with. */
        @GetMapping("/pressroom-ui/whoami.rol")
        @ResponseBody
        String whoami() {
            Authentication now = SecurityContextHolder.getContext().getAuthentication();
            return now.getName() + now.getAuthorities().stream().map(GrantedAuthority::getAuthority).sorted().toList();
        }
    }

    /** Kept by the interceptor alone: the UI chain lets this path through. */
    @Controller
    static class SecuredPage implements UISecurityEnforced {

        @Override
        public SecurityRequirements securityRequirements() {
            return SecurityRequirements.GLOBAL_ADMIN;
        }

        @GetMapping("/pressroom-ui/secured.rol")
        @ResponseBody
        String page() {
            return "secured";
        }
    }

    @Configuration
    @EnableWebSecurity
    @EnableWebMvc
    @Import({SecurityConfig.class, Pages.class, SecuredPage.class, AdminLockedController.class,
            SsoIdentityStore.class, ReaderStateService.class, ReaderMerge.class,
            MeSignInsApi.class, ApiExceptionHandler.class, RedirectController.class})
    static class TestConfig {

        private final ClientRegistrationRepository both = id ->
                SsoSettings.STAFF_ID.equals(id) && !staffRealmUp ? null
                        : SsoTestRegistrations.both().findByRegistrationId(id);
        private final Supplier<String> absoluteUrl = () -> "https://blog.example";

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        /** Not itself disposable: closing this context must leave the suite's tier alone. */
        @Bean
        WebloggerProvider webloggerProvider() {
            return new WebloggerProvider() {
                @Override
                public boolean isBootstrapped() {
                    return TestUtils.provider().isBootstrapped();
                }

                @Override
                public void bootstrap() throws BootstrapException {
                    TestUtils.provider().bootstrap();
                }

                @Override
                public Weblogger getWeblogger() {
                    return TestUtils.weblogger();
                }
            };
        }

        @Bean(destroyMethod = "")
        Weblogger weblogger() {
            return TestUtils.weblogger();
        }

        @Bean
        SessionRights sessionRights(WebloggerProvider provider) {
            return new SessionRights(provider, SsoSessions.STAFF_REALM, Clock.systemUTC());
        }

        @Bean
        StaffSignIns staffSignIns(WebloggerProvider provider) {
            return new StaffSignIns(new SsoSettings("id", "s", SsoTestRegistrations.STAFF_PROVIDER, ""), provider,
                    StaffSignInWiringTest::identities);
        }

        @Bean(destroyMethod = "")
        JPAPersistenceStrategy persistenceStrategy() {
            return TestUtils.persistenceStrategy();
        }

        @Bean
        SsoConnections ssoConnections(WebloggerProvider provider, SsoIdentityStore identities, ReaderMerge merge) {
            CommentService comments = new CommentService(TestUtils.weblogger(), mock(CommentNotifier.class));
            return new SsoConnections(new SsoSettings("id", "s", SsoTestRegistrations.PROVIDER, "Google"),
                    new SsoSettings("id", "s", SsoTestRegistrations.STAFF_PROVIDER, ""), provider,
                    () -> identities, () -> merge, () -> {
                        if (expiryDown) {
                            throw new IllegalStateException("no comment service");
                        }
                        return comments;
                    }, Clock.systemUTC());
        }

        @Bean
        UnlockRedirectHandler unlockRedirectHandler(StaffSignIns staff, WebloggerProvider provider) {
            return new UnlockRedirectHandler(staff, provider);
        }

        @Bean
        SsoCeremonyFilter ssoCeremonyFilter(StaffSignIns staff, SsoConnections connections, SessionRights rights,
                SsoSessionIndex sessions, WebloggerProvider provider, ApplicationEventPublisher events) {
            return new SsoCeremonyFilter(both,
                    SsoLogin.oidcManager(REALMS::exchange, REALMS::decoder, SsoCeremonyFilter.ID_TOKEN_ONLY),
                    staff, connections, rights, sessions, provider, events, Clock.systemUTC());
        }

        @Bean
        SsoSessionIndex ssoSessionIndex() {
            return new SsoSessionIndex(Clock.systemUTC());
        }

        @Bean
        BackChannelLogoutFilter backChannelLogoutFilter(SsoSessionIndex sessions) {
            return new BackChannelLogoutFilter(new LogoutTokens(both, REALMS::keys, Clock.systemUTC()), sessions, true);
        }

        @Bean
        SsoSignOut ssoSignOut() {
            return new SsoSignOut(both, absoluteUrl, Clock.systemUTC());
        }

        @Bean
        SsoLogin ssoLogin(WebloggerProvider provider, SessionRights rights, SsoConnections connections,
                SsoSessionIndex sessions) {
            return new SsoLogin(SsoTestRegistrations.present(),
                    new PressroomAuthorizationRequestResolver(both, absoluteUrl, provider, "", true),
                    new ReaderOidcUserService(new ReaderAccounts(TestUtils.weblogger(), identities(),
                            new SsoSettings("id", "s", SsoTestRegistrations.PROVIDER, "Google", "google"))),
                    new SsoSuccessHandler(provider, sessions), new SsoFailureHandler(provider),
                    new SsoStartFilter(absoluteUrl, both, provider, rights, true, connections),
                    REALMS::exchange, REALMS::decoder);
        }

        @Bean
        PressroomHandlerInterceptor pressroomHandlerInterceptor(WebloggerProvider provider,
                ObjectProvider<UnlockRedirectHandler> unlock) {
            return new PressroomHandlerInterceptor(provider, TestUtils.weblogger(), unlock);
        }

        @Bean
        WebMvcConfig webMvcConfig(PressroomHandlerInterceptor interceptor) {
            return new WebMvcConfig(interceptor);
        }
    }

    private static SsoIdentityStore identities() {
        return new SsoIdentityStore(TestUtils.persistenceStrategy());
    }

    @BeforeAll
    static void setUpContext() throws Exception {
        TestUtils.setupWeblogger();
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class);
        context.refresh();
        mvc = webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterAll
    static void tearDownContext() {
        context.close();
    }

    /** An administrator connected at both realms and known to Google, whom both realms have signed in. */
    @BeforeEach
    void setUp() throws Exception {
        id = UUID.randomUUID().toString().substring(0, 8);
        admin = account("boss" + id, "admin", "reader");
        connect(admin, SsoTestRegistrations.PROVIDER, "pub-" + id);
        connect(admin, SsoTestRegistrations.STAFF_PROVIDER, "staff-" + id);
        connect(admin, ReaderClaims.GOOGLE_ISSUER, "g-" + id);
        TestUtils.endSession(true);
        atPublic("pub-" + id, "g-" + id);
        atStaff("staff-" + id, "g-" + id);
    }

    @AfterEach
    void tearDown() throws Exception {
        staffRealmUp = true;
        REALMS.failWith(null);
        REALMS.forge(null);
        TestUtils.endSession(false);
        for (String name : accounts) {
            TestUtils.teardownUser(name);
        }
        TestUtils.endSession(true);
    }

    // ------------------------------------------------------------------ signing out

    /** Criterion 15, through the real chain: staff, then public, then the login page, each token at its own realm. */
    @Test
    void signingOutOfAnUnlockedSessionVisitsBothRealms() throws Exception {
        signInPublicly();
        String publicToken = REALMS.lastIdToken();
        callback(authorize("/pressroom-ui/sso/start?via=staff&return=/"));
        String staffToken = REALMS.lastIdToken();

        MvcResult out = perform("/pressroom-ui/logout.rol");
        assertTrue(session.isInvalid(), "ended here first");
        UriComponents staff = uri(out);
        assertEquals("staff.test", staff.getHost());
        assertEquals(staffToken, param(staff, "id_token_hint"));
        assertEquals("https://blog.example/pressroom-ui/sso/signed-out", param(staff, "post_logout_redirect_uri"));

        MockHttpSession fresh = (MockHttpSession) out.getRequest().getSession(false);
        MvcResult back = mvc.perform(get(HOST + "/pressroom-ui/sso/signed-out").session(fresh)).andReturn();
        UriComponents open = uri(back);
        assertEquals("provider.test", open.getHost());
        assertEquals(publicToken, param(open, "id_token_hint"));

        assertEquals("/pressroom-ui/login.rol",
                redirect(get(HOST + "/pressroom-ui/sso/signed-out").session(fresh)));
    }

    @Test
    void signingOutOfALimitedSessionVisitsThePublicRealmOnly() throws Exception {
        signInPublicly();
        assertEquals(admin.getUserName() + "[reader]", whoami(), "limited");

        MvcResult out = perform("/pressroom-ui/logout.rol");

        assertTrue(session.isInvalid());
        assertEquals("provider.test", uri(out).getHost());
        assertNull(out.getRequest().getSession(false));
    }

    /** A reader's public session that then signed in as staff used both realms, though it holds one sign-in. */
    @Test
    void aStaffSignInOverAReadersEndsBothOnTheWayOut() throws Exception {
        User reader = account("reader" + id, "reader");
        connect(reader, SsoTestRegistrations.PROVIDER, "pub-reader-" + id);
        TestUtils.endSession(true);
        atPublic("pub-reader-" + id, null);
        signInPublicly();
        String publicToken = REALMS.lastIdToken();
        staffSignIn();
        assertEquals(SsoSettings.STAFF_ID, storedRegistration());

        MvcResult out = perform("/pressroom-ui/logout.rol");
        assertEquals("staff.test", uri(out).getHost());
        MvcResult back = mvc.perform(get(HOST + "/pressroom-ui/sso/signed-out")
                .session((MockHttpSession) out.getRequest().getSession(false))).andReturn();
        assertEquals(publicToken, param(uri(back), "id_token_hint"));
    }

    /** The staff realm signed the browser in, whatever came of it here; the token grants nothing and names no session. */
    private void assertSigningOutEndsTheStaffRealm(String sub) throws Exception {
        String token = REALMS.lastIdToken();
        assertEquals(Set.of(), context.getBean(SsoSessionIndex.class).find(new LogoutTokens.Logout(
                SsoTestRegistrations.STAFF_PROVIDER, sub, null, Instant.now().plusSeconds(5))));

        UriComponents staff = uri(perform("/pressroom-ui/logout.rol"));

        assertEquals("staff.test", staff.getHost());
        assertEquals(token, param(staff, "id_token_hint"));
        assertTrue(session.isInvalid());
    }

    @Test
    void signingOutAfterARefusedUnlockEndsTheStaffRealmToo() throws Exception {
        signInPublicly();
        atStaff("staff-" + id, "g-someone-else");
        assertRefused("refused", unlock());
        assertSigningOutEndsTheStaffRealm("staff-" + id);

        session = new MockHttpSession();
        atStaff("staff-" + id, "g-" + id);
        identities().remove(admin.getId(), SsoTestRegistrations.STAFF_PROVIDER);
        TestUtils.endSession(true);
        signInPublicly();
        assertRefused("not_connected", unlock());
        assertSigningOutEndsTheStaffRealm("staff-" + id);
    }

    @Test
    void signingOutAfterARefusedStaffSignInEndsTheStaffRealm() throws Exception {
        atStaff("staff-nobody-" + id, null);
        assertEquals("/pressroom-ui/login.rol?sso=unknown_staff", staffSignIn());
        assertNull(stored());
        assertSigningOutEndsTheStaffRealm("staff-nobody-" + id);

        session = new MockHttpSession();
        atStaff("staff-" + id, "g-" + id);
        setEnabled(admin, false);
        assertEquals("/pressroom-ui/login.rol?sso=refused", staffSignIn());
        assertNull(stored());
        assertSigningOutEndsTheStaffRealm("staff-" + id);
    }

    /** Whoever made it, it is not the realm's word, so it is not sent there as a hint either. */
    @ParameterizedTest
    @EnumSource(SsoStubProvider.Forgery.class)
    void aTokenThatDoesNotCheckOutIsNotKept(SsoStubProvider.Forgery wrong) throws Exception {
        REALMS.forge(wrong);
        assertEquals("/pressroom-ui/login.rol?sso=failed", staffSignIn());
        assertEquals("/pressroom-ui/login.rol", redirect(at("/pressroom-ui/logout.rol")));

        session = new MockHttpSession();
        REALMS.forge(null);
        signInPublicly();
        String state = authorize(open(APP));
        REALMS.forge(wrong);
        assertRefused("refused", callback(state));
        assertEquals("provider.test", uri(perform("/pressroom-ui/logout.rol")).getHost());
    }

    /** Given up at the staff realm's page, then signed in again in the browser session it left. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void signingInAgainForgetsAHalfDoneSignOut(boolean staff) throws Exception {
        signInPublicly();
        callback(authorize("/pressroom-ui/sso/start?via=staff&return=/"));
        MvcResult out = perform("/pressroom-ui/logout.rol");
        session = (MockHttpSession) out.getRequest().getSession(false);

        if (staff) {
            staffSignIn();
        } else {
            signInPublicly();
        }

        assertEquals("/pressroom-ui/login.rol",
                redirect(get(HOST + "/pressroom-ui/sso/signed-out").session(session)));
    }

    // ------------------------------------------------------------------ sign-out calls from the realms

    private static int call(String path, String token) throws Exception {
        return mvc.perform(post(HOST + path).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .content("logout_token=" + token)).andReturn().getResponse().getStatus();
    }

    private static int staffSignsOut(String sub, String sid) throws Exception {
        return call("/pressroom-ui/sso/backchannel/staff",
                SsoStubProvider.logoutToken(SsoTestRegistrations.staff(), sub, sid));
    }

    /** Criterion 18, then 16: the session changed its id between signing in and each call. */
    @Test
    void theRealmsEndWhatTheirSignInsStarted() throws Exception {
        signInPublicly();
        callback(authorize("/pressroom-ui/sso/start?via=staff&return=/"));
        assertEquals(admin.getUserName() + "[admin, reader]", whoami());

        assertEquals(200, staffSignsOut("staff-" + id, "another-browser"));
        assertEquals(admin.getUserName() + "[admin, reader]", whoami(), "not this browser's");

        assertEquals(200, staffSignsOut("staff-" + id, "sid-" + id));
        assertEquals(admin.getUserName() + "[reader]", whoami(), "locked again, and still signed in");
        assertTrue(open(APP).startsWith("/pressroom-ui/sso/start?via=staff&return="), "and may unlock again");

        assertEquals(200, call("/pressroom-ui/sso/backchannel/public",
                SsoStubProvider.logoutToken(SsoTestRegistrations.registration(), "pub-" + id, null)));
        assertTrue(session.isInvalid());
    }

    @Test
    void aStaffSignOutEndsASessionThatBeganThere() throws Exception {
        staffSignIn();

        assertEquals(200, staffSignsOut("staff-" + id, "sid-" + id));

        assertTrue(session.isInvalid());
    }

    @Test
    void otherPostsStillNeedCsrf() throws Exception {
        for (String path : List.of("/pressroom-ui/sso/backchannel/publicx", "/pressroom-ui/sso/backchannel/staffx",
                "/pressroom-ui/sso/backchannel/public/", "/pressroom-ui/sso/backchannel", "/pressroom-ui/sso/signed-out")) {
            assertEquals(403, call(path, "x"), path);
        }
        assertEquals(400, call("/pressroom-ui/sso/backchannel/public", "x"));
        assertEquals(404, status("/pressroom-ui/sso/backchannel/public"), "a GET is not answered");
    }

    // ------------------------------------------------------------------ the unlock

    /** Whichever way the session came by the staff realm's word: by an unlock, or by signing in there. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void disconnectingTheStaffSignInElsewhereLimitsTheSessionAtItsNextRequest(boolean unlock) throws Exception {
        if (unlock) {
            signInPublicly();
        }
        callback(authorize("/pressroom-ui/sso/start?via=staff&return=/"));
        assertEquals(admin.getUserName() + "[admin, reader]", whoami());

        context.getBean(SsoConnections.class).disconnect(
                TestUtils.weblogger().getUserManager().getUserByUserName(admin.getUserName()),
                SsoConnections.Kind.STAFF);
        TestUtils.endSession(true);

        assertEquals(admin.getUserName() + "[reader]", whoami());
        assertNotEquals(200, status("/pressroom-ui/secured.rol"));
    }

    /** The old session may be a thief's, whom disconnecting was to end: no later connection may let it back in. */
    @ParameterizedTest
    @CsvSource({"true, true", "true, false", "false, true", "false, false"})
    void anUnlockDoesNotComeBackWithANewConnection(boolean unlock, boolean sameIdentity) throws Exception {
        if (unlock) {
            signInPublicly();
        }
        callback(authorize("/pressroom-ui/sso/start?via=staff&return=/"));
        assertEquals(admin.getUserName() + "[admin, reader]", whoami());
        disconnect(admin, SsoConnections.Kind.STAFF);
        assertEquals(admin.getUserName() + "[reader]", whoami());

        String staff = sameIdentity ? "staff-" + id : "staff-other-" + id;
        connect(admin, SsoTestRegistrations.STAFF_PROVIDER, staff);
        TestUtils.endSession(true);

        assertEquals(admin.getUserName() + "[reader]", whoami(), "the old unlock was the old connection's");
        atStaff(staff, "g-" + id);
        assertEquals(APP, callback(authorize(open(APP))));
        assertEquals(admin.getUserName() + "[admin, reader]", whoami(), "a new unlock is the new one's");
    }

    private static void disconnect(User account, SsoConnections.Kind kind) throws Exception {
        context.getBean(SsoConnections.class).disconnect(user(account.getUserName()), kind);
        TestUtils.endSession(true);
    }

    // ------------------------------------------------------------------ an author's public session

    /** An author with a password, connected at the public realm, whom it has signed in. */
    private User author() throws Exception {
        User author = account("author" + id, "editor");
        connect(author, SsoTestRegistrations.PROVIDER, "pub-author-" + id);
        TestUtils.endSession(true);
        atPublic("pub-author-" + id, null);
        return author;
    }

    @Test
    void disconnectingThePublicSignInLimitsAnAuthorsOpenSession() throws Exception {
        User author = author();
        signInPublicly();
        assertEquals(author.getUserName() + "[editor]", whoami());

        disconnect(author, SsoConnections.Kind.PUBLIC);
        assertEquals(author.getUserName() + "[reader]", whoami());
        assertLocked("not_connected", open(APP));

        connect(author, SsoTestRegistrations.PROVIDER, "pub-someone-else-" + id);
        TestUtils.endSession(true);
        assertEquals(author.getUserName() + "[reader]", whoami(), "another identity there is not this session's");
    }

    /** The same hole through the other door: a staff sign-in of an account that is no administrator. */
    @Test
    void disconnectingTheStaffSignInLimitsAnAuthorWhoCameThroughIt() throws Exception {
        User author = account("author" + id, "editor");
        connect(author, SsoTestRegistrations.STAFF_PROVIDER, "staff-author-" + id);
        TestUtils.endSession(true);
        atStaff("staff-author-" + id, null);
        staffSignIn();
        assertEquals(author.getUserName() + "[editor]", whoami());

        disconnect(author, SsoConnections.Kind.STAFF);

        assertEquals(author.getUserName() + "[reader]", whoami());
    }

    /** Nobody is limited for a row that was never there: every way of finding the account has written it by then. */
    @ParameterizedTest
    @ValueSource(strings = {"google row", "google columns", "own columns"})
    void anAuthorFoundInAnotherWayKeepsTheirRights(String how) throws Exception {
        User author = account("author" + id, "editor");
        if ("google row".equals(how)) {
            connect(author, ReaderClaims.GOOGLE_ISSUER, "g-author-" + id);
        } else {
            boolean google = "google columns".equals(how);
            author.setSsoIssuer(google ? ReaderClaims.GOOGLE_ISSUER : SsoTestRegistrations.PROVIDER);
            author.setSsoSubject(google ? "g-author-" + id : "pub-author-" + id);
            users().saveUser(author);
        }
        TestUtils.endSession(true);
        atPublic("pub-author-" + id, "g-author-" + id);

        signInPublicly();

        assertEquals(author.getUserName() + "[editor]", whoami());
    }

    /** It has no other way in, and nobody can disconnect it. */
    @Test
    void anAccountWithoutAPasswordIsNotAskedForItsRow() throws Exception {
        User author = author();
        User managed = user(author.getUserName());
        managed.setPassword(User.SSO_PASSWORD_MARKER);
        users().saveUser(managed);
        TestUtils.endSession(true);
        signInPublicly();
        identities().remove(author.getId(), SsoTestRegistrations.PROVIDER);
        TestUtils.endSession(true);

        assertEquals(author.getUserName() + "[editor]", whoami());
    }

    // ------------------------------------------------------------------ a public sign-in that is refused

    private String signInPubliclyAs() throws Exception {
        redirect(at("/pressroom-ui/sso/start").param("return", "/blog/"));
        String state = state(perform("/pressroom-ui/sso/authorize/oidc"));
        return redirect(at("/pressroom-ui/sso/callback").param("code", "c").param("state", state));
    }

    /** What the next click on the provider's button asks of the provider. */
    private String nextPrompt() throws Exception {
        redirect(at("/pressroom-ui/sso/start").param("return", "/blog/"));
        return uri(perform("/pressroom-ui/sso/authorize/oidc")).getQueryParams().getFirst("prompt");
    }

    /** The provider has signed the browser in all the same: at a shared one, the next person would be them. */
    @Test
    void afterARefusedPublicSignInTheProviderAsksWhoIsThereOnce() throws Exception {
        setEnabled(admin, false);
        assertEquals("/pressroom-ui/login.rol?sso=refused", signInPubliclyAs());
        String token = REALMS.lastIdToken();
        assertNull(stored());

        assertEquals("login", nextPrompt());
        assertNull(nextPrompt(), "one attempt");

        UriComponents out = uri(perform("/pressroom-ui/logout.rol"));
        assertEquals("provider.test", out.getHost());
        assertEquals(token, param(out, "id_token_hint"));
    }

    @Test
    void aCancelledOrFailedPublicSignInIsNoRefusal() throws Exception {
        String state = state(perform("/pressroom-ui/sso/authorize/oidc"));
        assertEquals("/pressroom-ui/login.rol?sso=failed", redirect(at("/pressroom-ui/sso/callback")
                .param("error", "access_denied").param("state", state)));
        assertNull(nextPrompt());

        REALMS.forge(SsoStubProvider.Forgery.KEY);
        assertEquals("/pressroom-ui/login.rol?sso=failed", signInPubliclyAs());
        assertNull(nextPrompt());
        assertEquals("/pressroom-ui/login.rol", redirect(at("/pressroom-ui/logout.rol")), "and no token is kept");
    }

    /** Going to Google fills the claim in; until then the reader must not get a second account. */
    @Test
    void aReaderWithoutTheirGoogleIdIsSentToGoogleNotGivenAnAccount() throws Exception {
        User reader = account("reader" + id, "reader");
        connect(reader, ReaderClaims.GOOGLE_ISSUER, "g-reader-" + id);
        TestUtils.endSession(true);
        long before = users().getUserCount();
        atPublic("pub-reader-" + id, null);

        try (SsoLogCapture log = SsoLogCapture.start()) {
            assertEquals("/pressroom-ui/login.rol?sso=no_google_id", signInPubliclyAs());
            assertEquals(List.of("Reader sign-in refused or failed: no_google_id (sso_refused: no Google id)"),
                    log.lines(org.apache.logging.log4j.Level.WARN));
        }
        assertNull(stored());
        assertEquals(before, users().getUserCount());

        assertEquals("login", nextPrompt());
        atPublic("pub-reader-" + id, "g-reader-" + id);
        signInPublicly();
        assertEquals(reader.getUserName() + "[reader]", whoami());
        assertEquals(before, users().getUserCount());
        assertNull(nextPrompt());
    }

    /** Another person's sign-in, or the same one's anew: what was unlocked before is not theirs to find open. */
    @Test
    void aNewPublicSignInEndsTheUnlock() throws Exception {
        signInPublicly();
        callback(authorize("/pressroom-ui/sso/start?via=staff&return=/"));
        assertEquals(admin.getUserName() + "[admin, reader]", whoami());

        signInPublicly();

        assertNull(session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
        assertEquals(admin.getUserName() + "[reader]", whoami());
    }

    @Test
    void openingAnAdminPageUnlocksItAndLandsThere() throws Exception {
        signInPublicly();
        String before = session.getId();
        assertEquals(admin.getUserName() + "[reader]", whoami(), "limited");

        String start = open(APP);
        assertTrue(start.startsWith("/pressroom-ui/sso/start?via=staff&return="), start);
        assertEquals(APP, callback(authorize(start)));

        assertEquals(200, status(APP));
        assertEquals(admin.getUserName() + "[admin, reader]", whoami(), "the same person, unlocked");
        assertNotEquals(before, session.getId(), "the session id changes");
        SsoUnlock unlock = (SsoUnlock) session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE);
        assertEquals("sid-" + id, unlock.sid(), "for the realm's sign-out calls");
        assertEquals(SsoSettings.PUBLIC_ID, storedRegistration(), "the stored sign-in is still the public one");
    }

    @Test
    void aPageTheInterceptorKeepsUnlocksToo() throws Exception {
        signInPublicly();

        assertEquals("/pressroom-ui/secured.rol?a=1", callback(authorize(open("/pressroom-ui/secured.rol?a=1"))));

        assertEquals(200, status("/pressroom-ui/secured.rol?a=1"));
    }

    @Test
    void aReaderOpeningAnAdminPageGetsWhatItGetsToday() throws Exception {
        User reader = account("reader" + id, "reader");
        connect(reader, SsoTestRegistrations.PROVIDER, "pub-reader-" + id);
        TestUtils.endSession(true);
        atPublic("pub-reader-" + id, null);
        signInPublicly();

        assertEquals(403, status(APP));
        assertEquals("/pressroom-ui/access-denied.rol", open("/pressroom-ui/secured.rol"));
    }

    @Test
    void aDifferentGoogleAccountDoesNotUnlock() throws Exception {
        signInPublicly();
        atStaff("staff-" + id, "g-someone-else");
        assertRefused("refused", unlock());

        atStaff("staff-" + id, null);
        assertRefused("refused", unlock());
    }

    @Test
    void anotherStaffPersonDoesNotUnlock() throws Exception {
        signInPublicly();
        atStaff("staff-someone-else", "g-" + id);

        assertRefused("refused", unlock());
    }

    @Test
    void anUnconnectedAccountDoesNotUnlock() throws Exception {
        identities().remove(admin.getId(), SsoTestRegistrations.STAFF_PROVIDER);
        TestUtils.endSession(true);
        signInPublicly();

        String page = open(APP);
        assertLocked("not_connected", page);

        // Started by hand all the same: the realm's word alone connects nobody.
        assertRefused("not_connected", unlock());
        assertEquals(List.of(), identities().of(admin.getId()).stream()
                .filter(row -> SsoTestRegistrations.STAFF_PROVIDER.equals(row.issuer())).toList());
    }

    @Test
    void aDisabledAccountDoesNotUnlock() throws Exception {
        signInPublicly();
        String state = authorize(open(APP));
        setEnabled(admin, false);

        assertRefused("refused", callback(state));
    }

    @Test
    void aRefusedUnlockIsNotRetried() throws Exception {
        signInPublicly();
        atStaff("staff-" + id, "g-someone-else");
        String locked = unlock();
        assertLocked("refused", locked);

        MvcResult page = lockedPage(locked);
        assertEquals(200, page.getResponse().getStatus());
        assertNull(page.getResponse().getRedirectedUrl(), "the explanation never redirects by itself");
        assertEquals(APP, page.getModelAndView().getModel().get("tryAgainUrl"));
        assertEquals("/pressroom-ui/sso/start?via=staff&return=" + encoded(APP), open(APP), "which unlocks it");
    }

    @Test
    void theRealmsOwnRefusalLeavesTheSessionAlone() throws Exception {
        signInPublicly();
        String state = authorize(open(APP));

        assertRefused("refused", redirect(at("/pressroom-ui/sso/internal/callback")
                .param("error", "access_denied").param("state", state)));
    }

    @Test
    void keycloakDownSaysUnavailable() throws Exception {
        signInPublicly();
        staffRealmUp = false;
        assertRefused("unavailable", redirect(at(open(APP))));

        staffRealmUp = true;
        String state = authorize(open(APP));
        REALMS.failWith(new OAuth2AuthorizationException(new OAuth2Error("invalid_token_response"),
                new ResourceAccessException("connect", new IOException("refused"))));
        assertRefused("unavailable", callback(state));

        assertRefused("unavailable", redirect(at("/pressroom-ui/sso/internal/callback")
                .param("error", "temporarily_unavailable").param("state", authorize(open(APP)))));
    }

    @Test
    void anotherPersonSignedInMeanwhileIsNotUnlocked() throws Exception {
        signInPublicly();
        String state = authorize(open(APP));
        User other = account("other" + id, "admin", "reader");
        connect(other, SsoTestRegistrations.PROVIDER, "pub-other-" + id);
        TestUtils.endSession(true);
        SecurityContext context = (SecurityContext) session.getAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        context.setAuthentication(com.wikantik.pressroom.ui.core.security.sso.SsoSessions
                .publicSignIn(other.getUserName(), "admin", "reader"));

        assertLocked("refused", callback(state));

        assertNull(session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
        assertEquals(other.getUserName() + "[reader]", whoami());
    }

    // ------------------------------------------------- old callbacks and two tabs (Review Focus 1, 2)

    @Test
    void anOldCallbackAfterUnlockingKeepsTheSession() throws Exception {
        signInPublicly();
        String state = authorize(open(APP));
        assertEquals(APP, callback(state));

        assertEquals("/", callback(state), "no error page, and nowhere that starts it again");

        assertEquals(admin.getUserName() + "[admin, reader]", whoami());
    }

    /** "Unlock it here" on the page of a tab that waits. */
    private static final String PEOPLE_BY_HAND = "/pressroom-ui/sso/start?via=staff&return=" + encoded("/pressroom-ui/app/people");

    /** A browser opening its tabs again: one asks the realm, the rest wait, and all of them open. */
    @Test
    void ofSeveralPagesOneUnlocksAndTheOthersOpenAfterIt() throws Exception {
        signInPublicly();
        String state = authorize(open(APP));
        assertLocked("waiting", open("/pressroom-ui/app/people"));
        assertLocked("waiting", open("/pressroom-ui/app/profile"));

        assertEquals(APP, callback(state));
        assertEquals(200, perform("/pressroom-ui/whoami.rol").getResponse().getStatus());
        assertEquals(admin.getUserName() + "[admin, reader]", whoami());
    }

    /** What ends the first one's round trip lets the next page try, whatever the answer was. */
    @Test
    void aRefusedUnlockLetsTheNextPageTry() throws Exception {
        signInPublicly();
        authorize(open(APP));
        String state = state(perform("/pressroom-ui/sso/authorize/internal"));
        assertLocked("waiting", open("/pressroom-ui/app/people"));
        assertLocked("waiting", callback(state));
        assertLocked("refused", redirect(at("/pressroom-ui/sso/internal/callback").param("error", "access_denied")
                .param("state", authorize(PEOPLE_BY_HAND))));

        assertEquals(APP, callback(authorize(open(APP))));
    }

    @Test
    void twoUnlocksAtOnceBothLeaveASession() throws Exception {
        signInPublicly();
        String first = authorize(open(APP));
        assertLocked("waiting", open("/pressroom-ui/app/people"));
        String second = authorize(PEOPLE_BY_HAND);

        assertLocked("waiting", callback(first));
        assertEquals(admin.getUserName() + "[reader]", whoami());
        assertEquals("/pressroom-ui/app/people", callback(second), "the overtaken one did not spend this one's turn");
        assertEquals(admin.getUserName() + "[admin, reader]", whoami());

        session.removeAttribute(SsoUnlock.SESSION_ATTRIBUTE);
        first = authorize(open(APP));
        second = authorize(PEOPLE_BY_HAND);
        assertEquals("/pressroom-ui/app/people", callback(second));
        assertEquals("/", callback(first));
        assertEquals(admin.getUserName() + "[admin, reader]", whoami());
    }

    @Test
    void anOldCallbackWithNobodySignedInGoesToTheLoginPage() throws Exception {
        assertEquals("/pressroom-ui/login.rol?sso=failed", callback("forged"));
    }

    /**
     * Tab 1's unlock is overtaken and lands on the explanation; tab 2 unlocks. "Try again" in tab 1 must
     * open the page and no more: a staff sign-in there would swap the session's owner and tab 2's CSRF token.
     */
    @Test
    void tryAgainInAnUnlockedSessionChangesNothing() throws Exception {
        signInPublicly();
        String first = authorize(open(APP));
        String second = authorize(PEOPLE_BY_HAND);
        String locked = callback(first);
        assertLocked("waiting", locked);
        assertEquals("/pressroom-ui/app/people", callback(second));
        String csrf = csrfToken();
        Object unlock = session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE);
        String sessionId = session.getId();

        assertTryAgainOpens(locked);

        assertEquals(APP, open("/pressroom-ui/sso/start?via=staff&return=" + encoded(APP)), "nor does the start");
        assertEquals(SsoSettings.PUBLIC_ID, storedRegistration());
        assertEquals(csrf, csrfToken());
        assertEquals(unlock, session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
        assertEquals(sessionId, session.getId());
        assertNull(session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE), "nothing is under way");
    }

    @Test
    void tryAgainInAPasswordSessionChangesNothing() throws Exception {
        SecurityContext held = SecurityContextHolder.createEmptyContext();
        held.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(admin.getUserName(), null,
                AuthorityUtils.createAuthorityList("admin", "reader")));
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, held);
        String csrf = csrfToken();

        assertTryAgainOpens(LOCKED + "?reason=refused&return=" + encoded(APP));

        assertEquals(APP, open("/pressroom-ui/sso/start?via=staff&return=" + encoded(APP)));
        assertInstanceOf(UsernamePasswordAuthenticationToken.class, stored());
        assertEquals(csrf, csrfToken());
        assertNull(session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
        assertNull(session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE));
    }

    /** The request in flight must be the one the ceremony started, not one asked for by hand since. */
    @Test
    void aRequestTheUnlockDidNotStartCannotFinishIt() throws Exception {
        signInPublicly();
        authorize(open(APP));
        Object ceremony = session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE);
        String byHand = state(perform("/pressroom-ui/sso/authorize/internal"));

        assertRefused("waiting", callback(byHand));

        assertEquals(ceremony, session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE), "and it uses up nothing");
        assertEquals(APP, unlock(), "a fresh start works");
    }

    // ------------------------------------------------------------------ tokens that do not check out

    /** Each differs from a good token in one way only: the same visit with a good one unlocks. */
    @ParameterizedTest
    @EnumSource(SsoStubProvider.Forgery.class)
    void aTokenThatDoesNotCheckOutUnlocksNothing(SsoStubProvider.Forgery wrong) throws Exception {
        signInPublicly();
        String state = authorize(open(APP));
        String before = session.getId();
        REALMS.forge(wrong);

        assertRefused("refused", callback(state));
        assertEquals(before, session.getId());

        REALMS.forge(null);
        assertEquals(APP, callback(authorize(open(APP))));
    }

    // ------------------------------------------------------------- the direct staff sign-in

    @Test
    void aStaffSignInStartsAnUnlockedSession() throws Exception {
        MockHttpServletRequestBuilder start = at("/pressroom-ui/sso/start").param("via", "staff").param("return", APP);
        String before = session.getId();

        assertEquals(APP, callback(authorize(redirect(start))));

        assertEquals(admin.getUserName() + "[admin, reader]", whoami());
        assertEquals(200, status(APP));
        assertNotEquals(before, session.getId());
        assertEquals(SsoSettings.STAFF_ID, storedRegistration());
        assertNotNull(user(admin.getUserName()).getLastLogin(), "it is a sign-in, so it is stamped as one");
        assertEquals("TestUser@dev.null", user(admin.getUserName()).getEmailAddress(), "the address is the account's");
    }

    @Test
    void aStaffPersonWithoutAdminSignsInWithTheirOwnRights() throws Exception {
        User editor = account("editor" + id, "editor");
        connect(editor, SsoTestRegistrations.STAFF_PROVIDER, "staff-editor-" + id);
        TestUtils.endSession(true);
        atStaff("staff-editor-" + id, null);

        assertEquals(APP, staffSignIn());

        assertEquals(editor.getUserName() + "[editor]", whoami());
    }

    @Test
    void anUnknownStaffPersonIsRefused() throws Exception {
        long before = users().getUserCount();
        atStaff("staff-nobody-" + id, "g-" + id);

        assertEquals("/pressroom-ui/login.rol?sso=unknown_staff", staffSignIn(), "known to Google is not enough");

        assertNull(stored(), "nobody is signed in");
        assertEquals(before, users().getUserCount(), "and no account was made");
    }

    @Test
    void aDisabledStaffPersonIsRefused() throws Exception {
        setEnabled(admin, false);

        assertEquals("/pressroom-ui/login.rol?sso=refused", staffSignIn());

        assertNull(stored());
    }

    @Test
    void aStaffSignInWithKeycloakDownSaysSoOnTheLoginPage() throws Exception {
        staffRealmUp = false;
        assertEquals("/pressroom-ui/login.rol?sso=unavailable",
                redirect(at("/pressroom-ui/sso/start").param("via", "staff")));

        staffRealmUp = true;
        REALMS.failWith(new IllegalStateException("odd"));
        assertEquals("/pressroom-ui/login.rol?sso=failed", staffSignIn());
    }

    /** The address bar is the visitor's: a staff code taken to the public callback would make an account. */
    @Test
    void aStaffCodeAtThePublicCallbackSignsNobodyIn() throws Exception {
        long before = users().getUserCount();
        atStaff("staff-nobody-" + id, "g-nobody-" + id);
        String state = authorize(redirect(at("/pressroom-ui/sso/start").param("via", "staff")));

        assertEquals("/pressroom-ui/login.rol?sso=failed",
                redirect(at("/pressroom-ui/sso/callback").param("code", "c").param("state", state)));

        assertNull(stored());
        assertEquals(before, users().getUserCount());
    }

    @Test
    void aPublicCodeAtTheStaffCallbackUnlocksNothing() throws Exception {
        signInPublicly();
        open(APP);
        String state = state(perform("/pressroom-ui/sso/authorize/oidc"));

        assertLocked("waiting", callback(state));

        assertEquals(admin.getUserName() + "[reader]", whoami());
    }

    // ------------------------------------------------------------------ what is sent, and logged

    @Test
    void eachRealmReturnsToItsOwnCallback() throws Exception {
        UriComponents staff = uri(perform("/pressroom-ui/sso/authorize/internal"));
        UriComponents open = uri(perform("/pressroom-ui/sso/authorize/oidc"));

        assertEquals("staff.test", staff.getHost());
        assertEquals("https://blog.example/pressroom-ui/sso/internal/callback", param(staff, "redirect_uri"));
        assertEquals("provider.test", open.getHost());
        assertEquals("https://blog.example/pressroom-ui/sso/callback", param(open, "redirect_uri"));
    }

    /** Criterion 21, at every level of every logger, over an unlock, a refusal and a staff sign-in. */
    @Test
    void noSecretTokenOrEmailIsLogged() throws Exception {
        List<String> never = new ArrayList<>(List.of(EMAIL, SsoTestRegistrations.STAFF_CLIENT_SECRET,
                Base64.getEncoder().encodeToString((SsoTestRegistrations.STAFF_CLIENT_ID + ":"
                        + SsoTestRegistrations.STAFF_CLIENT_SECRET).getBytes(UTF_8)), "sid-" + id));
        signInPublicly();
        try (SsoLogCapture log = SsoLogCapture.everyLogger()) {
            assertEquals(APP, unlock());
            never.add(REALMS.lastIdToken());
            session.removeAttribute(SsoUnlock.SESSION_ATTRIBUTE);
            atStaff("staff-" + id, "g-someone-else");
            assertLocked("refused", unlock());
            never.add(REALMS.lastIdToken());
            atStaff("staff-" + id, "g-" + id);
            session.invalidate();
            MockHttpSession fresh = new MockHttpSession();
            String start = redirect(get(URI.create(HOST + "/pressroom-ui/sso/start?via=staff")).session(fresh));
            String state = state(mvc.perform(get(URI.create(HOST + start)).session(fresh)).andReturn());
            assertEquals("/", redirect(get(HOST + "/pressroom-ui/sso/internal/callback").session(fresh)
                    .param("code", "c").param("state", state)));
            never.add(REALMS.lastIdToken());

            List<String> lines = log.everything();
            assertTrue(lines.stream().anyMatch(l -> l.equals("Staff sign-in: " + admin.getUserName()
                    + " unlocked the admin area")), "the unlock's own line");
            assertTrue(lines.stream().anyMatch(l -> l.startsWith("Staff sign-in refused or failed: refused")),
                    "the refusal's own line");
            assertTrue(lines.stream().anyMatch(l -> l.equals("Staff sign-in: " + admin.getUserName() + " signed in")),
                    "the sign-in's own line");
            for (String line : lines) {
                for (String secret : never) {
                    assertFalse(line.contains(secret), "a log line carries what it must not: " + line);
                }
            }
        }
    }

    // ------------------------------------------------------------------ fixtures

    /** The explanation page as it is with the staff sign-in configured; all else here was handed its settings. */
    private MvcResult lockedPage(String locked) throws Exception {
        try (MockedStatic<WebloggerConfig> config = mockStatic(WebloggerConfig.class, CALLS_REAL_METHODS)) {
            for (String key : List.of("client.id", "client.secret", "discovery.uri")) {
                config.when(() -> WebloggerConfig.getProperty("sso.internal.oidc." + key)).thenReturn("x");
            }
            return perform(locked);
        }
    }

    private void assertTryAgainOpens(String locked) throws Exception {
        MvcResult page = lockedPage(locked);
        assertNotEquals(Boolean.TRUE, page.getModelAndView().getModel().get("stillReader"));
        MvcResult again = perform((String) page.getModelAndView().getModel().get("tryAgainUrl"));
        assertNull(again.getResponse().getRedirectedUrl(), "it opens the page");
        assertEquals(200, again.getResponse().getStatus());
    }

    /** The session's CSRF token, as every open tab holds it. */
    private String csrfToken() {
        HttpSessionCsrfTokenRepository tokens = new HttpSessionCsrfTokenRepository();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(session);
        CsrfToken token = tokens.loadToken(request);
        if (token == null) {
            token = tokens.generateToken(request);
            tokens.saveToken(token, request, new MockHttpServletResponse());
        }
        return token.getToken();
    }

    private static UserManager users() {
        return TestUtils.weblogger().getUserManager();
    }

    private static User user(String name) throws Exception {
        TestUtils.endSession(false);
        return users().getUserByUserName(name, null);
    }

    /** A password account holding exactly these roles. */
    private User account(String name, String... roles) throws Exception {
        User user = TestUtils.setupUser(name);
        accounts.add(user.getUserName());
        for (String held : List.copyOf(users().getRoles(user))) {
            users().revokeRole(held, user);
        }
        for (String role : roles) {
            users().grantRole(role, user);
        }
        TestUtils.endSession(true);
        return user(user.getUserName());
    }

    private static void connect(User user, String issuer, String subject) throws Exception {
        identities().add(user.getId(), issuer, subject);
    }

    private static void setEnabled(User user, boolean enabled) throws Exception {
        User managed = user(user.getUserName());
        managed.setEnabled(enabled);
        users().saveUser(managed);
        TestUtils.endSession(true);
    }

    private static void atPublic(String sub, String googleSub) {
        REALMS.signedInAt(SsoTestRegistrations.PROVIDER, sub, person(googleSub));
    }

    private void atStaff(String sub, String googleSub) {
        Map<String, Object> claims = person(googleSub);
        claims.put("sid", "sid-" + id);
        REALMS.signedInAt(SsoTestRegistrations.STAFF_PROVIDER, sub, claims);
    }

    private static Map<String, Object> person(String googleSub) {
        Map<String, Object> claims = new HashMap<>(Map.of("email", EMAIL, "email_verified", true, "name", "Pat"));
        if (googleSub != null) {
            claims.put("google_sub", googleSub);
        }
        return claims;
    }

    /** A request on the Absolute URL's host, in the test's session; {@code path} may carry a query. */
    private MockHttpServletRequestBuilder at(String path) {
        return get(URI.create(HOST + path)).session(session)
                .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8");
    }

    private MvcResult perform(String path) throws Exception {
        return mvc.perform(at(path)).andReturn();
    }

    private int status(String path) throws Exception {
        return perform(path).getResponse().getStatus();
    }

    private String whoami() throws Exception {
        return perform("/pressroom-ui/whoami.rol").getResponse().getContentAsString();
    }

    private static String redirect(MockHttpServletRequestBuilder request) throws Exception {
        String to = mvc.perform(request).andReturn().getResponse().getRedirectedUrl();
        assertNotNull(to, "no redirect");
        return to;
    }

    /** Opens a page a limited session may not have; returns where it is sent. */
    private String open(String path) throws Exception {
        return redirect(at(path));
    }

    /** Follows the start step to the staff realm; returns the state sent there. */
    private String authorize(String start) throws Exception {
        String authorize = start.startsWith("/pressroom-ui/sso/authorize/") ? start : redirect(at(start));
        assertEquals("/pressroom-ui/sso/authorize/internal", authorize);
        return state(perform(authorize));
    }

    private String callback(String state) throws Exception {
        return redirect(at("/pressroom-ui/sso/internal/callback").param("code", "c").param("state", state));
    }

    /** The whole unlock, started by hand; returns where it ends. */
    private String unlock() throws Exception {
        return callback(authorize("/pressroom-ui/sso/start?via=staff&return=" + encoded(APP)));
    }

    private String staffSignIn() throws Exception {
        return unlock();
    }

    private void signInPublicly() throws Exception {
        redirect(at("/pressroom-ui/sso/start").param("return", "/blog/"));
        String state = state(perform("/pressroom-ui/sso/authorize/oidc"));
        assertEquals("/blog/", redirect(at("/pressroom-ui/sso/callback").param("code", "c").param("state", state)));
    }

    private Authentication stored() {
        return session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)
                instanceof SecurityContext held ? held.getAuthentication() : null;
    }

    private String storedRegistration() {
        return ((OAuth2AuthenticationToken) stored()).getAuthorizedClientRegistrationId();
    }

    private static void assertLocked(String reason, String url) {
        assertTrue(url.startsWith(LOCKED + "?reason=" + reason + "&return="), url);
    }

    /** The explanation page with this reason, and a session that is still the reader's. */
    private void assertRefused(String reason, String url) throws Exception {
        assertEquals(LOCKED + "?reason=" + reason + "&return=" + encoded(APP), url);
        assertNull(session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
        assertEquals(SsoSettings.PUBLIC_ID, storedRegistration());
        assertEquals(admin.getUserName() + "[reader]", whoami());
    }

    private static String encoded(String path) {
        return java.net.URLEncoder.encode(path, UTF_8);
    }

    private static UriComponents uri(MvcResult authorize) {
        String to = authorize.getResponse().getRedirectedUrl();
        assertNotNull(to, "no redirect to a realm");
        return UriComponentsBuilder.fromUriString(to).build();
    }

    private static String param(UriComponents uri, String name) {
        String value = uri.getQueryParams().getFirst(name);
        return value == null ? null : URLDecoder.decode(value, UTF_8);
    }

    private static String state(MvcResult authorize) {
        String state = param(uri(authorize), "state");
        assertNotNull(state);
        return state;
    }
}
