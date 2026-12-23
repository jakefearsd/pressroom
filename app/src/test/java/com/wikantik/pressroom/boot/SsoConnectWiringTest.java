package com.wikantik.pressroom.boot;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.sso.SsoIdentityStore;
import com.wikantik.pressroom.business.sso.SsoIdentityStore.SsoIdentity;
import com.wikantik.pressroom.pojos.ReaderComment;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.ui.core.PressroomContext;
import com.wikantik.pressroom.ui.core.security.CredentialStampFilter;
import com.wikantik.pressroom.ui.core.security.sso.LogoutTokens;
import com.wikantik.pressroom.ui.core.security.sso.ReaderClaims;
import com.wikantik.pressroom.ui.core.security.sso.SsoCeremony;
import com.wikantik.pressroom.ui.core.security.sso.SsoConnectPermit;
import com.wikantik.pressroom.ui.core.security.sso.SsoConnections;
import com.wikantik.pressroom.ui.core.security.sso.SsoLogCapture;
import com.wikantik.pressroom.ui.core.security.sso.SsoSessions;
import com.wikantik.pressroom.ui.core.security.sso.SsoSessionIndex;
import com.wikantik.pressroom.ui.core.security.sso.SsoSignOut;
import com.wikantik.pressroom.ui.core.security.sso.SsoStubProvider;
import com.wikantik.pressroom.ui.core.security.sso.SsoTestRegistrations;
import com.wikantik.pressroom.ui.core.security.sso.SsoUnlock;
import com.wikantik.pressroom.ui.restapi.auth.ApiPrincipal;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.RememberMeAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.URLDecoder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/**
 * Connecting a sign-in to a password account, through the real UI chain and against the real account store.
 * The context, with its two stub realms, is {@link StaffSignInWiringTest}'s.
 */
class SsoConnectWiringTest {

    private static final String HOST = "https://blog.example:443";
    private static final String PROFILE = "/pressroom-ui/app/profile";
    private static final String CONNECT = "/pressroom-ui/sso/start?connect=1";
    private static final String PUBLIC = SsoTestRegistrations.PROVIDER;
    private static final String STAFF = SsoTestRegistrations.STAFF_PROVIDER;
    private static final String GOOGLE = ReaderClaims.GOOGLE_ISSUER;
    private static final String EMAIL = "connecting.person@mail.example";
    private static final SsoStubProvider REALMS = StaffSignInWiringTest.REALMS;

    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mvc;

    private final List<String> accounts = new ArrayList<>();
    private final List<String> weblogs = new ArrayList<>();
    private MockHttpSession session = new MockHttpSession();
    private String id;
    private User admin;
    private User author;

    @BeforeAll
    static void setUpContext() throws Exception {
        TestUtils.setupWeblogger();
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(StaffSignInWiringTest.TestConfig.class);
        context.refresh();
        mvc = webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterAll
    static void tearDownContext() {
        context.close();
    }

    @BeforeEach
    void setUp() throws Exception {
        id = UUID.randomUUID().toString().substring(0, 8);
        admin = account("boss" + id, "admin", "editor");
        author = account("author" + id, "editor");
        at(PUBLIC, "pub-" + id, "g-" + id);
        at(STAFF, "staff-" + id, "g-" + id);
    }

    @AfterEach
    void tearDown() throws Exception {
        StaffSignInWiringTest.staffRealmUp = true;
        StaffSignInWiringTest.expiryDown = false;
        REALMS.failWith(null);
        REALMS.forge(null);
        TestUtils.endSession(false);
        for (String weblog : weblogs) {
            TestUtils.teardownWeblog(weblog);
        }
        for (String name : accounts) {
            if (users().getUserByUserName(name, null) != null) {
                TestUtils.teardownUser(name);
            }
        }
        TestUtils.endSession(true);
    }

    // ------------------------------------------------------------------ connecting

    @ParameterizedTest
    @CsvSource({"admin, internal", "author, oidc"})
    void connectingStoresBothRowsAndThePasswordStillWorks(String who, String realm) throws Exception {
        User account = "admin".equals(who) ? admin : author;
        signInWithPassword(account);
        Session before = new Session();

        MvcResult authorize = startConnecting("&return=/blog/&via=staff");

        assertTrue(target(authorize).startsWith("internal".equals(realm) ? STAFF : PUBLIC), target(authorize));
        assertEquals("login", param(authorize, "prompt"));
        assertEquals("0", param(authorize, "max_age"));
        assertEquals(PROFILE + "?signin=connected", callback(realm, authorize), "whatever return the browser sent");

        assertEquals(List.of(new SsoIdentity(GOOGLE, "g-" + id),
                "internal".equals(realm) ? new SsoIdentity(STAFF, "staff-" + id) : new SsoIdentity(PUBLIC, "pub-" + id)),
                rows(account));
        before.assertUnchanged();
        assertEquals(Set.of(), context.getBean(SsoSessionIndex.class).find(new LogoutTokens.Logout(
                "internal".equals(realm) ? STAFF : PUBLIC, ("internal".equals(realm) ? "staff-" : "pub-") + id, null,
                Instant.now().plusSeconds(5))), "the password session is not the provider's to end");
        User now = user(account.getUserName());
        assertNull(now.getSsoSubject(), "rows only: the columns are a reader account's");
        assertEquals("TestUser@dev.null", now.getEmailAddress(), "a provider never moves the address");
        assertNotNull(formLogin(account.getUserName()), "the password still works");
    }

    @Test
    void connectingTheSameIdentityAgainIsQuiet() throws Exception {
        signInWithPassword(admin);
        assertEquals(PROFILE + "?signin=connected", connect());
        List<String> before = stored();

        assertEquals(PROFILE + "?signin=connected", connect());

        assertEquals(before, stored());
    }

    @Test
    void aStaffIdentityWithoutAGoogleIdIsNotConnected() throws Exception {
        signInWithPassword(admin);
        at(STAFF, "staff-" + id, null);

        assertFailsAndChangesNothing(this::connect);
    }

    @Test
    void aPublicIdentityWithoutAGoogleIdIsConnectedByItself() throws Exception {
        signInWithPassword(author);
        at(PUBLIC, "pub-" + id, null);

        assertEquals(PROFILE + "?signin=connected", connect());

        assertEquals(List.of(new SsoIdentity(PUBLIC, "pub-" + id)), rows(author));
    }

    // ------------------------------------------------------------------ signing out after it

    /** Criterion 15: connecting signed the browser in at that realm, whatever came of it here. */
    private void assertSigningOutEnds(String realm) throws Exception {
        String token = REALMS.lastIdToken();
        MvcResult out = mvc.perform(on(session, "/pressroom-ui/logout.rol")).andReturn();

        assertTrue(target(out).startsWith(realm + "/logout?"), target(out));
        assertEquals(token, param(out, "id_token_hint"));
        assertTrue(session.isInvalid());
        assertNull(out.getRequest().getSession(false), "one realm, so nothing waits");
    }

    @ParameterizedTest
    @CsvSource({"admin, internal", "author, oidc"})
    void signingOutAfterConnectingEndsThatRealmToo(String who, String realm) throws Exception {
        signInWithPassword("admin".equals(who) ? admin : author);
        assertEquals(PROFILE + "?signin=connected", connect());

        assertSigningOutEnds("internal".equals(realm) ? STAFF : PUBLIC);
    }

    @Test
    void signingOutAfterARefusedConnectEndsThatRealmToo() throws Exception {
        identities().add(author.getId(), STAFF, "staff-" + id);
        TestUtils.endSession(true);
        signInWithPassword(admin);
        assertEquals(PROFILE + "?signin=taken", connect());
        assertSigningOutEnds(STAFF);

        signInWithPassword(admin);
        signedInAtTheStaffRealm(-3600L);
        assertEquals(PROFILE + "?signin=failed", connect());
        assertSigningOutEnds(STAFF);
    }

    /** Someone else unlocked in this browser session before; the realm's session is the connecting person's now. */
    @Test
    void connectingAfterAnotherPersonsUnlockEndsTheLaterOne() throws Exception {
        signInWithPassword(admin);
        session.setAttribute(SsoUnlock.SESSION_ATTRIBUTE, new SsoUnlock("someone", Instant.now(), "sid", "staff-1", 7L));
        assertEquals(PROFILE + "?signin=connected", connect());

        assertSigningOutEnds(STAFF);
    }

    @Test
    void withoutConnectingAPasswordSessionJustSignsOut() throws Exception {
        signInWithPassword(admin);
        startConnecting();

        assertEquals("/pressroom-ui/login.rol", redirect("/pressroom-ui/logout.rol"));
        assertTrue(session.isInvalid());
    }

    /** Given up at the first realm's page, then signed in with the password in the browser session it left. */
    @Test
    void aPasswordSignInForgetsAHalfDoneSignOut() throws Exception {
        MockHttpServletRequest signingOut = new MockHttpServletRequest();
        context.getBean(SsoSignOut.class).begin(signingOut, new MockHttpServletResponse(),
                List.of(STAFF + "/logout", PUBLIC + "/logout"));

        MockHttpSession signedIn = formLogin(author.getUserName(), (MockHttpSession) signingOut.getSession(false));

        assertNotNull(signedIn);
        assertEquals("/pressroom-ui/login.rol",
                target(mvc.perform(on(signedIn, "/pressroom-ui/sso/signed-out")).andReturn()));
    }

    @Test
    void aPasswordSignInEndsAnUnlockTheBrowserStillHolds() throws Exception {
        MockHttpSession held = new MockHttpSession();
        held.setAttribute(SsoUnlock.SESSION_ATTRIBUTE, new SsoUnlock(admin.getUserName(), Instant.now(), "sid", "staff-1", 7L));

        MockHttpSession signedIn = formLogin(admin.getUserName(), held);

        assertNotNull(signedIn);
        assertNull(signedIn.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
    }

    // ------------------------------------------------------------------ the merge

    @Test
    void theReaderAccountOfThatIdentityIsMerged() throws Exception {
        MockHttpSession readers = signInPublicly();
        User reader = holder(PUBLIC, "pub-" + id);
        assertTrue(whoami(readers).startsWith(reader.getUserName()));
        Weblog blog = TestUtils.setupWeblog("connect" + id, author);
        weblogs.add(blog.getId());
        String comment = comment(reader, TestUtils.setupWeblogEntry("entry" + id, blog, author));
        Date before = new Date(0);
        blog.setLastModified(before);
        TestUtils.endSession(true);
        signInWithPassword(admin);
        Session held = new Session();

        assertEquals(PROFILE + "?signin=merged", connect());

        held.assertUnchanged();
        TestUtils.endSession(false);
        assertNull(users().getUserByUserName(reader.getUserName(), null));
        assertEquals(admin.getId(), TestUtils.weblogger().getCommentManager().getComment(comment).getAuthor().getId());
        assertTrue(TestUtils.weblogger().getWeblogManager().getWeblog(blog.getId()).getLastModified().after(before),
                "its pages show the new name");
        assertEquals(List.of(new SsoIdentity(GOOGLE, "g-" + id), new SsoIdentity(PUBLIC, "pub-" + id),
                new SsoIdentity(STAFF, "staff-" + id)), rows(admin));

        // The reader's open session is nobody's now, and does not make the account again.
        long people = users().getUserCount();
        assertFalse(whoami(readers).contains("editor"));
        assertTrue(target(mvc.perform(on(readers, PROFILE)).andReturn())
                .startsWith("/pressroom-ui/admin-locked.rol?reason=not_connected&"), "the page that never redirects");
        assertEquals(people, users().getUserCount());

        // Its next sign-in is the main account's, with a reader's rights until it is unlocked.
        assertEquals(admin.getUserName() + "[reader]", whoami(signInPublicly()));
        assertEquals(people, users().getUserCount());
    }

    /** It is done, and cannot be undone: pages that keep the old name for a while are no reason to deny it. */
    @Test
    void aMergeWhosePagesCannotBeExpiredIsStillAMerge() throws Exception {
        signInPublicly();
        User reader = holder(PUBLIC, "pub-" + id);
        signInWithPassword(admin);
        StaffSignInWiringTest.expiryDown = true;

        assertEquals(PROFILE + "?signin=merged", connect());

        TestUtils.endSession(false);
        assertNull(users().getUserByUserName(reader.getUserName(), null));
        assertEquals(3, rows(admin).size());
    }

    @Test
    void aReaderWhoWritesForABlogIsLeftAlone() throws Exception {
        signInPublicly();
        User reader = holder(PUBLIC, "pub-" + id);
        users().grantRole("editor", reader);
        TestUtils.endSession(true);
        signInWithPassword(admin);

        assertAnswersAndChangesNothing("taken", this::connect);
    }

    // ------------------------------------------------------------------ what is refused at the callback

    @ParameterizedTest
    @ValueSource(strings = {STAFF, GOOGLE})
    void anIdentityOfAnotherPasswordAccountIsTaken(String issuer) throws Exception {
        identities().add(author.getId(), issuer, (GOOGLE.equals(issuer) ? "g-" : "staff-") + id);
        TestUtils.endSession(true);
        signInWithPassword(admin);

        assertAnswersAndChangesNothing("taken", this::connect);
    }

    @Test
    void twoAccountsHoldingTheTwoHalvesAreBothLeftAlone() throws Exception {
        signInPublicly();
        holder(PUBLIC, "pub-" + id);
        at(PUBLIC, "pub-other-" + id, "g-other-" + id);
        signInPublicly();
        identities().add(holder(PUBLIC, "pub-other-" + id).getId(), STAFF, "staff-" + id);
        TestUtils.endSession(true);
        signInWithPassword(admin);

        assertAnswersAndChangesNothing("taken", this::connect);
    }

    @Test
    void aConnectWhoseSessionChangedPersonFails() throws Exception {
        signInWithPassword(admin);
        MvcResult authorize = startConnecting();
        hold(session, password(author));

        assertFailsAndChangesNothing(() -> callback("internal", authorize));
    }

    /** What was decided at the start is decided again at the end. */
    @Test
    void whatChangedMeanwhileFails() throws Exception {
        signInWithPassword(author);
        MvcResult authorize = startConnecting();
        users().grantRole("admin", users().getUser(author.getId()));
        TestUtils.endSession(true);
        assertFailsAndChangesNothing(() -> callback("oidc", authorize));

        signInWithPassword(admin);
        MvcResult second = startConnecting();
        User changed = user(admin.getUserName());
        changed.setPassword(changed.getPassword() + "x");
        users().saveUser(changed);
        TestUtils.endSession(true);
        assertFailsAndChangesNothing(() -> callback("internal", second));

        User gone = account("disabled" + id, "editor");
        signInWithPassword(gone);
        MvcResult third = startConnecting();
        gone = user(gone.getUserName());
        gone.setEnabled(Boolean.FALSE);
        users().saveUser(gone);
        TestUtils.endSession(true);
        assertFailsAndChangesNothing(() -> callback("oidc", third));
    }

    /** Long ago, not said, or not yet: none shows that whoever is at the browser has just signed in there. */
    @ParameterizedTest
    @CsvSource(value = {"-3600", "-330", "none", "90"}, nullValues = "none")
    void aSignInThatIsNotFreshFails(Long secondsFromNow) throws Exception {
        signInWithPassword(admin);
        signedInAtTheStaffRealm(secondsFromNow);
        assertFailsAndChangesNothing(this::connect);
    }

    /** The clocks may differ by what the ID token's own times are allowed. */
    @ParameterizedTest
    @ValueSource(longs = {-20, 30})
    void aFreshOneConnects(long secondsFromNow) throws Exception {
        signInWithPassword(admin);
        signedInAtTheStaffRealm(secondsFromNow);
        assertEquals(PROFILE + "?signin=connected", connect());
    }

    private void signedInAtTheStaffRealm(Long secondsFromNow) {
        Map<String, Object> claims = person("g-" + id);
        claims.put("auth_time", secondsFromNow == null ? null : Instant.now().getEpochSecond() + secondsFromNow);
        REALMS.signedInAt(STAFF, "staff-" + id, claims);
    }

    // ------------------------------------------------------------------ one identity at each provider

    /** Otherwise whoever is signed in there at the time could be added beside the owner. */
    @ParameterizedTest
    @ValueSource(strings = {STAFF, GOOGLE})
    void aSecondIdentityAtAProviderIsRefused(String issuer) throws Exception {
        identities().add(admin.getId(), issuer, "first-" + id);
        TestUtils.endSession(true);
        signInWithPassword(admin);

        assertFailsAndChangesNothing(this::connect);
    }

    @Test
    void norDoesAMergeBringOneAlong() throws Exception {
        signInPublicly();
        holder(PUBLIC, "pub-" + id);
        identities().add(admin.getId(), PUBLIC, "first-" + id);
        TestUtils.endSession(true);
        signInWithPassword(admin);

        assertFailsAndChangesNothing(this::connect);
    }

    @Test
    void aPairInTheColumnsCountsAsHeld() throws Exception {
        User mine = user(admin.getUserName());
        mine.setSsoIssuer(GOOGLE);
        mine.setSsoSubject("first-" + id);
        users().saveUser(mine);
        TestUtils.endSession(true);
        signInWithPassword(admin);

        assertFailsAndChangesNothing(this::connect);
    }

    @ParameterizedTest
    @EnumSource(SsoStubProvider.Forgery.class)
    void aTokenThatDoesNotCheckOutConnectsNothing(SsoStubProvider.Forgery wrong) throws Exception {
        signInWithPassword(admin);
        REALMS.forge(wrong);

        assertFailsAndChangesNothing(this::connect);
    }

    @Test
    void theProvidersOwnRefusalAndSilenceFail() throws Exception {
        signInWithPassword(admin);
        MvcResult authorize = startConnecting();
        assertFailsAndChangesNothing(() -> redirect("/pressroom-ui/sso/internal/callback?error=access_denied&state="
                + param(authorize, "state")));

        REALMS.failWith(new OAuth2AuthorizationException(new OAuth2Error("invalid_token_response")));
        assertFailsAndChangesNothing(this::connect);
    }

    /** Spring's own sign-in answers that path too, and would swap the password session for the provider's. */
    @Test
    void aSpentCallbackNeverReachesTheOrdinarySignIn() throws Exception {
        signInWithPassword(author);
        MvcResult authorize = startConnecting();
        session.removeAttribute(SsoCeremony.SESSION_ATTRIBUTE);
        assertFailsAndChangesNothing(() -> callback("oidc", authorize));

        MvcResult overtaken = startConnecting();
        MvcResult current = startConnecting();
        assertFailsAndChangesNothing(() -> callback("oidc", overtaken));
        assertEquals(PROFILE + "?signin=connected", callback("oidc", current));
        assertInstanceOfPassword(author);
    }

    /** One identity, two accounts, one moment: one gets it, the other changes nothing. */
    @Test
    void twoAccountsConnectingOneIdentityAtOnceEndSafely() throws Exception {
        signInPublicly();
        User reader = holder(PUBLIC, "pub-" + id);
        User second = account("boss2" + id, "admin");
        signInWithPassword(admin);
        MockHttpSession first = session;
        MvcResult one = startConnecting();
        session = new MockHttpSession();
        signInWithPassword(second);
        MockHttpSession other = session;
        MvcResult two = startConnecting();

        FutureTask<String> a = new FutureTask<>(() -> callback(first, "internal", one));
        FutureTask<String> b = new FutureTask<>(() -> callback(other, "internal", two));
        Thread.ofPlatform().daemon().start(a);
        Thread.ofPlatform().daemon().start(b);
        List<String> answers = List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));

        TestUtils.endSession(false);
        assertEquals(1, answers.stream().filter((PROFILE + "?signin=merged")::equals).count(), answers.toString());
        assertTrue(answers.contains(PROFILE + "?signin=failed") || answers.contains(PROFILE + "?signin=taken"),
                answers.toString());
        assertNull(users().getUserByUserName(reader.getUserName(), null));
        assertEquals(3, rows(admin).size() + rows(second).size(), "all three rows, with one of them");
        assertTrue(rows(admin).isEmpty() || rows(second).isEmpty());
    }

    // ------------------------------------------------------------------ who may start one

    @ParameterizedTest
    @ValueSource(strings = {"public", "staff", "remember-me", "token"})
    void onlyAPasswordSessionMayConnect(String how) throws Exception {
        List<GrantedAuthority> roles = AuthorityUtils.createAuthorityList("admin");
        AbstractAuthenticationToken signedIn = switch (how) {
            case "remember-me" -> new RememberMeAuthenticationToken("key", admin.getUserName(), roles);
            case "token" -> UsernamePasswordAuthenticationToken.authenticated(admin.getUserName(), null, roles);
            default -> SsoSessions.publicSignIn(admin.getUserName(), "admin");
        };
        signedIn.setDetails("token".equals(how) ? org.mockito.Mockito.mock(ApiPrincipal.class)
                : new WebAuthenticationDetailsSource().buildDetails(new MockHttpServletRequest()));
        hold(session, signedIn);
        if ("staff".equals(how)) {
            session.setAttribute(SsoUnlock.SESSION_ATTRIBUTE,
                    new SsoUnlock(admin.getUserName(), Instant.now(), "sid", "staff-1", 7L));
        }
        mvc.perform(on(session, "/pressroom-ui/whoami.rol")).andReturn();
        List<String> before = stored();

        // Whatever a password sign-in left in the session.
        permit(admin, SsoConnections.Kind.STAFF, Instant.now());
        MvcResult start = mvc.perform(on(session, CONNECT)).andReturn();

        assertEquals(PROFILE, target(start));
        assertNull(session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE));
        // Nor may it ask to.
        int asked = askToConnect(true).getStatus();
        assertTrue(asked == 401 || asked == 403, "answered " + asked);
        assertNull(session.getAttribute(SsoConnectPermit.SESSION_ATTRIBUTE));

        // Nor by a ceremony begun under a password sign-in that this one has replaced.
        hold(session, password(admin));
        MvcResult authorize = startConnecting();
        hold(session, signedIn);
        assertEquals(PROFILE + "?signin=failed", callback("internal", authorize));
        assertEquals(before, stored());
    }

    @Test
    void aSessionWhosePasswordHasChangedMayNotStart() throws Exception {
        signInWithPassword(admin);
        askToConnect(true);
        User changed = user(admin.getUserName());
        changed.setPassword(changed.getPassword() + "x");
        users().saveUser(changed);
        TestUtils.endSession(true);

        assertStartsNothing();
    }

    // ------------------------------------------------------------------ only from Profile's button

    /** Any page can send a signed-in browser there: the session cookie goes along. */
    @Test
    void aLinkToTheStartStartsNothing() throws Exception {
        signInWithPassword(admin);

        assertStartsNothing();
    }

    @Test
    void askingOnceStartsOnce() throws Exception {
        signInWithPassword(admin);
        Session before = new Session();
        MockHttpServletResponse asked = askToConnect(true);
        assertEquals(204, asked.getStatus(), asked.getContentAsString());
        assertEquals("", asked.getContentAsString());
        before.assertUnchanged();

        assertEquals("/pressroom-ui/sso/authorize/internal", redirect(CONNECT));

        session.removeAttribute(SsoCeremony.SESSION_ATTRIBUTE);
        assertStartsNothing();
    }

    @Test
    void askingWithoutTheCsrfTokenIsRefused() throws Exception {
        signInWithPassword(admin);

        assertEquals(403, askToConnect(false).getStatus());

        assertNull(session.getAttribute(SsoConnectPermit.SESSION_ATTRIBUTE));
        assertStartsNothing();
    }

    @Test
    void aPermitCountsForItsMinutesItsPersonAndWhatWasOffered() throws Exception {
        signInWithPassword(admin);
        Instant now = Instant.now();
        permit(admin, SsoConnections.Kind.STAFF, now.minus(SsoConnectPermit.LIFETIME));
        assertStartsNothing();
        permit(admin, SsoConnections.Kind.STAFF, now.plusSeconds(60));
        assertStartsNothing();
        permit(author, SsoConnections.Kind.STAFF, now);
        assertStartsNothing();
        permit(admin, SsoConnections.Kind.PUBLIC, now);
        assertStartsNothing();

        permit(admin, SsoConnections.Kind.STAFF, now.minus(SsoConnectPermit.LIFETIME).plusSeconds(30));
        assertEquals("/pressroom-ui/sso/authorize/internal", redirect(CONNECT));
    }

    @Test
    void anOfferThatChangedSinceStartsNothing() throws Exception {
        signInWithPassword(author);
        assertEquals(204, askToConnect(true).getStatus());
        users().grantRole("admin", users().getUser(author.getId()));
        TestUtils.endSession(true);

        assertStartsNothing();
    }

    private void permit(User who, SsoConnections.Kind kind, Instant at) {
        session.setAttribute(SsoConnectPermit.SESSION_ATTRIBUTE, new SsoConnectPermit(who.getUserName(), kind, at));
    }

    /** It leads to Profile, where the notice and the button are, and uses up whatever permit there was. */
    private void assertStartsNothing() throws Exception {
        assertEquals(PROFILE, redirect(CONNECT));
        assertNull(session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE));
        assertNull(session.getAttribute(SsoConnectPermit.SESSION_ATTRIBUTE));
    }

    @Test
    void withNobodySignedInItLeadsToTheProfileWhichAsksForASignIn() throws Exception {
        assertStartsNothing();
    }

    /** Where the session may be another one, so Profile there asks again. */
    @Test
    void itStartsOnTheAbsoluteUrlsHost() throws Exception {
        signInWithPassword(admin);
        askToConnect(true);

        assertEquals("https://blog.example" + CONNECT, mvc.perform(get(URI.create("http://blog-host.lan:8080"
                + CONNECT + "&return=/a")).session(session)).andReturn().getResponse().getRedirectedUrl());

        assertStartsNothing();
    }

    @Test
    void aRealmThatCannotBeReachedSaysItFailed() throws Exception {
        signInWithPassword(admin);
        askToConnect(true);
        StaffSignInWiringTest.staffRealmUp = false;

        assertFailsAndChangesNothing(() -> redirect(CONNECT));
    }

    /** At every level of every logger, over a connection, a merge, two refusals and a disconnect. */
    @Test
    void noSecretTokenOrEmailIsLogged() throws Exception {
        List<String> never = new ArrayList<>(List.of(EMAIL, "g-" + id, "staff-" + id, "pub-" + id,
                SsoTestRegistrations.STAFF_CLIENT_SECRET, SsoTestRegistrations.CLIENT_SECRET));
        signInPublicly();
        String reader = holder(PUBLIC, "pub-" + id).getUserName();
        signInWithPassword(admin);
        try (SsoLogCapture log = SsoLogCapture.everyLogger()) {
            assertEquals(PROFILE + "?signin=merged", connect());
            never.add(REALMS.lastIdToken());
            assertEquals(PROFILE + "?signin=connected", connect());
            signInWithPassword(account("late" + id, "admin"));
            assertEquals(PROFILE + "?signin=taken", connect());
            at(STAFF, "staff-late-" + id, null);
            assertEquals(PROFILE + "?signin=failed", connect());
            context.getBean(SsoConnections.class).disconnect(user(admin.getUserName()), SsoConnections.Kind.STAFF);

            List<String> lines = log.everything().stream()
                    // Parameters bound to SQL, which production never turns on.
                    .filter(line -> !line.contains("bind =>")).toList();
            assertTrue(lines.contains("Connect: " + admin.getUserName() + " connected a sign-in (merged from " + reader + ")"));
            assertTrue(lines.contains("Connect: " + admin.getUserName() + " connected a sign-in (connected)"));
            assertTrue(lines.contains("Connect: " + admin.getUserName() + " disconnected the staff sign-in"));
            assertTrue(lines.stream().anyMatch(l -> l.startsWith("Connect refused or failed: taken")));
            for (String line : lines) {
                for (String secret : never) {
                    assertFalse(line.contains(secret), "a log line carries what it must not: " + line);
                }
            }
        }
    }

    // ------------------------------------------------------------------ fixtures

    /** What must be the same after any connect: who is signed in, the session's id and its CSRF token. */
    private final class Session {

        private final Authentication signedIn = signedIn();
        private final String sessionId = session.getId();
        private final String csrf = csrfToken();

        void assertUnchanged() {
            assertSame(signedIn, signedIn());
            assertEquals(sessionId, session.getId());
            assertEquals(csrf, csrfToken());
            assertNull(session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE), "and nothing is unlocked");
        }
    }

    private void assertFailsAndChangesNothing(Callable<String> step) throws Exception {
        assertAnswersAndChangesNothing("failed", step);
    }

    private void assertAnswersAndChangesNothing(String result, Callable<String> step) throws Exception {
        List<String> before = stored();
        Session held = new Session();
        assertEquals(PROFILE + "?signin=" + result, step.call());
        held.assertUnchanged();
        assertEquals(before, stored());
    }

    /** Every account, role and identity there is, as text. */
    private static List<String> stored() throws Exception {
        TestUtils.endSession(false);
        List<String> rows = new ArrayList<>();
        for (String table : List.of("pressroom_user", "userrole", "pressroom_sso_identity")) {
            for (Object row : TestUtils.persistenceStrategy().getNativeQuery("SELECT CAST(to_jsonb(t) AS text) FROM "
                    + table + " t ORDER BY 1").getResultList()) {
                rows.add((String) row);
            }
        }
        TestUtils.endSession(false);
        return rows;
    }

    private void assertInstanceOfPassword(User who) {
        assertTrue(signedIn() instanceof UsernamePasswordAuthenticationToken);
        assertEquals(who.getUserName(), signedIn().getName());
    }

    private Authentication signedIn() {
        return session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)
                instanceof SecurityContext held ? held.getAuthentication() : null;
    }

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

    private static void hold(MockHttpSession session, Authentication signedIn) {
        SecurityContext held = SecurityContextHolder.createEmptyContext();
        held.setAuthentication(signedIn);
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, held);
    }

    private static Authentication password(User who) throws Exception {
        UsernamePasswordAuthenticationToken token = UsernamePasswordAuthenticationToken.authenticated(
                who.getUserName(), null, AuthorityUtils.createAuthorityList(users().getRoles(who)));
        token.setDetails(new WebAuthenticationDetailsSource().buildDetails(new MockHttpServletRequest()));
        return token;
    }

    /** As the login form leaves a session once its first page has been served. */
    private void signInWithPassword(User who) throws Exception {
        session = new MockHttpSession();
        hold(session, password(who));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(session);
        CredentialStampFilter.restamp(request, user(who.getUserName()));
    }

    /** @return the session a real form login with the test password makes, or null when it is refused */
    private static MockHttpSession formLogin(String userName) throws Exception {
        return formLogin(userName, new MockHttpSession());
    }

    private static MockHttpSession formLogin(String userName, MockHttpSession in) throws Exception {
        PasswordEncoder previous = PressroomContext.getPasswordEncoder();
        PressroomContext.setPasswordEncoder(context.getBean(PasswordEncoder.class));
        try {
            MvcResult result = mvc.perform(post("/pressroom_j_security_check").session(in)
                    .param("j_username", userName).param("j_password", TestUtils.TEST_PASSWORD)
                    .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                            .csrf())).andReturn();
            MockHttpSession made = (MockHttpSession) result.getRequest().getSession(false);
            return made != null && made.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)
                    != null ? made : null;
        } finally {
            PressroomContext.setPasswordEncoder(previous);
        }
    }

    private static UserManager users() {
        return TestUtils.weblogger().getUserManager();
    }

    private static User user(String name) throws Exception {
        TestUtils.endSession(false);
        return users().getUserByUserName(name, null);
    }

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

    private static SsoIdentityStore identities() {
        return context.getBean(SsoIdentityStore.class);
    }

    private static List<SsoIdentity> rows(User who) throws Exception {
        TestUtils.endSession(false);
        return identities().of(who.getId()).stream().sorted(java.util.Comparator.comparing(SsoIdentity::subject)).toList();
    }

    /** The account holding an identity, removed with the rest at the end. */
    private User holder(String issuer, String subject) throws Exception {
        TestUtils.endSession(false);
        User holder = users().getUserBySsoIdentity(issuer, subject);
        assertNotNull(holder);
        accounts.add(holder.getUserName());
        return holder;
    }

    private static String comment(User by, WeblogEntry entry) throws Exception {
        ReaderComment c = new ReaderComment();
        c.setEntry(TestUtils.getManagedWeblogEntry(entry));
        c.setAuthor(users().getUser(by.getId()));
        c.setBody("Lovely.");
        c.setStatus(ReaderComment.Status.PUBLISHED);
        c.setCreated(new Date());
        c.setStatusChanged(new Date());
        TestUtils.weblogger().getCommentManager().saveComment(c);
        TestUtils.weblogger().flush();
        return c.getId();
    }

    private static void at(String issuer, String sub, String googleSub) {
        REALMS.signedInAt(issuer, sub, person(googleSub));
    }

    private static Map<String, Object> person(String googleSub) {
        Map<String, Object> claims = new HashMap<>(Map.of("email", EMAIL, "email_verified", true, "name", "Pat"));
        if (googleSub != null) {
            claims.put("google_sub", googleSub);
        }
        return claims;
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder on(MockHttpSession in,
            String path) {
        return get(URI.create(HOST + path)).session(in)
                .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8");
    }

    private String redirect(String path) throws Exception {
        return target(mvc.perform(on(session, path)).andReturn());
    }

    private static String target(MvcResult result) {
        String to = result.getResponse().getRedirectedUrl();
        assertNotNull(to, "no redirect but " + result.getResponse().getStatus());
        return to;
    }

    /** Follows the start step as far as the provider; returns the redirect to it. */
    private MvcResult follow(String start) throws Exception {
        String authorize = redirect(start);
        assertTrue(authorize.startsWith("/pressroom-ui/sso/authorize/"), authorize);
        return mvc.perform(on(session, authorize)).andReturn();
    }

    /** As Profile's button does it: asks, then goes to the start. */
    private MvcResult startConnecting(String... more) throws Exception {
        MockHttpServletResponse asked = askToConnect(true);
        assertEquals(204, asked.getStatus(), asked.getContentAsString());
        return follow(CONNECT + String.join("", more));
    }

    private MockHttpServletResponse askToConnect(boolean withToken) throws Exception {
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder ask =
                post(URI.create(HOST + "/api/v1/me/sign-ins")).servletPath("/api").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + TestUtils.TEST_PASSWORD + "\"}");
        if (withToken) {
            String token = csrfToken();
            MockHttpServletRequest page = new MockHttpServletRequest();
            new XorCsrfTokenRequestAttributeHandler().handle(page, new MockHttpServletResponse(),
                    () -> new DefaultCsrfToken(SecurityConfig.CSRF_HEADER_NAME, "_csrf", token));
            ask.header(SecurityConfig.CSRF_HEADER_NAME, ((CsrfToken) page.getAttribute("_csrf")).getToken());
        }
        PasswordEncoder previous = PressroomContext.getPasswordEncoder();
        PressroomContext.setPasswordEncoder(context.getBean(PasswordEncoder.class));
        try {
            return mvc.perform(ask).andReturn().getResponse();
        } finally {
            PressroomContext.setPasswordEncoder(previous);
        }
    }

    private String callback(String realm, MvcResult authorize) throws Exception {
        return callback(session, realm, authorize);
    }

    private static String callback(MockHttpSession in, String realm, MvcResult authorize) throws Exception {
        return target(mvc.perform(on(in, "/pressroom-ui/sso/" + ("internal".equals(realm) ? "internal/" : "")
                + "callback?code=c&state=" + URLEncoded.of(param(authorize, "state")))).andReturn());
    }

    /** The whole of it, at whichever provider this account is offered. */
    private String connect() throws Exception {
        MvcResult authorize = startConnecting();
        return callback(target(authorize).startsWith(STAFF) ? "internal" : "oidc", authorize);
    }

    private static String param(MvcResult authorize, String name) {
        String value = UriComponentsBuilder.fromUriString(target(authorize)).build().getQueryParams().getFirst(name);
        return value == null ? null : URLDecoder.decode(value, UTF_8);
    }

    private static final class URLEncoded {
        static String of(String value) {
            return java.net.URLEncoder.encode(value, UTF_8);
        }
    }

    private static String whoami(MockHttpSession in) throws Exception {
        return mvc.perform(on(in, "/pressroom-ui/whoami.rol")).andReturn().getResponse().getContentAsString();
    }

    /** An ordinary public sign-in, in a session of its own. */
    private MockHttpSession signInPublicly() throws Exception {
        MockHttpSession own = new MockHttpSession();
        mvc.perform(on(own, "/pressroom-ui/sso/start?return=/blog/")).andReturn();
        MvcResult authorize = mvc.perform(on(own, "/pressroom-ui/sso/authorize/oidc")).andReturn();
        assertEquals("/blog/", callback(own, "oidc", authorize));
        return own;
    }
}
