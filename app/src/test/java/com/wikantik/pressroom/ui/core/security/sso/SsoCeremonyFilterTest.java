package com.wikantik.pressroom.ui.core.security.sso;

import java.time.Instant;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.business.sso.SsoIdentityStore;
import com.wikantik.pressroom.business.sso.SsoIdentityStore.SsoIdentity;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.ui.core.security.CredentialStampFilter;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Which callbacks the filter answers, and what it leaves alone. What the realm's answer leads to is
 * {@code StaffSignInWiringTest}'s, through the whole chain.
 */
class SsoCeremonyFilterTest {

    private static final String NAME = "jake";

    private final MockWeblogger tier = MockWeblogger.create();
    private final WebloggerProvider provider = mock(WebloggerProvider.class);
    private final SsoIdentityStore identities = mock(SsoIdentityStore.class);
    private final AtomicInteger exchanges = new AtomicInteger();
    private final MockHttpSession session = new MockHttpSession();
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private SsoSessionIndex sessions = new SsoSessionIndex(Clock.systemUTC());
    private final MockFilterChain chain = new MockFilterChain();
    private final Authentication signedIn = SsoSessions.publicSignIn(NAME, "admin");

    @BeforeEach
    void signedInPublicly() {
        when(provider.isBootstrapped()).thenReturn(true);
        when(provider.getWeblogger()).thenReturn(tier.weblogger());
        SecurityContextHolder.setContext(new SecurityContextImpl(signedIn));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private SsoCeremonyFilter filter(boolean staffOn) {
        SsoSettings staff = new SsoSettings(staffOn ? "id" : "", "s", SsoTestRegistrations.STAFF_PROVIDER, "");
        return new SsoCeremonyFilter(SsoTestRegistrations.both(), authentication -> {
            exchanges.incrementAndGet();
            throw new IllegalStateException("not reached in these tests");
        }, new StaffSignIns(staff, provider, () -> identities), SsoConnections.off(provider),
                new SessionRights(provider, SsoSessions.STAFF_REALM, Clock.systemUTC()), sessions, provider, event -> { }, Clock.systemUTC());
    }

    private MockHttpServletRequest callback(String path, String registrationId) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.setSession(session);
        request.setParameter("code", "c");
        request.setParameter("state", "st");
        new HttpSessionOAuth2AuthorizationRequestRepository().saveAuthorizationRequest(
                OAuth2AuthorizationRequest.authorizationCode().authorizationUri("http://staff.test/a").clientId("c")
                        .redirectUri("http://blog.example" + path).state("st")
                        .attributes(Map.of(OAuth2ParameterNames.REGISTRATION_ID, registrationId)).build(),
                request, response);
        return request;
    }

    /** A ceremony whose request is the one {@link #callback} answers. */
    private void started(SsoCeremony.Kind kind) {
        session.setAttribute(SsoCeremony.SESSION_ATTRIBUTE, new SsoCeremony(kind, NAME, "/pressroom-ui/app/").sentWith("st"));
    }

    /** Connecting at the provider that answers on {@code path}. */
    private SsoCeremony connecting(String path, String state) {
        SsoCeremony connecting = SsoCeremony.connect(SsoPaths.CALLBACK.equals(path) ? SsoSettings.PUBLIC_ID
                : SsoSettings.STAFF_ID, NAME, "/pressroom-ui/app/profile").sentWith(state);
        session.setAttribute(SsoCeremony.SESSION_ATTRIBUTE, connecting);
        return connecting;
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNLOCK", "STAFF_SIGN_IN"})
    void thePublicCallbackIsSpringsUnlessTheSessionIsConnecting(SsoCeremony.Kind kind) throws Exception {
        started(kind);
        filter(true).doFilter(callback(SsoPaths.CALLBACK, SsoSettings.PUBLIC_ID), response, chain);

        assertNotNull(chain.getRequest(), "passed on");
        assertNotNull(session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE));
        verify(tier.weblogger(), never()).release();
    }

    @Test
    void anOrdinaryRequestCreatesNoSession() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", SsoPaths.CALLBACK);
        filter(true).doFilter(request, response, chain);

        assertNotNull(chain.getRequest());
        assertNull(request.getSession(false));
    }

    /** With the staff settings blank nothing answers here, so the path is a 404. */
    @Test
    void withTheStaffSignInOffItsCallbackIsPassedOn() throws Exception {
        started(SsoCeremony.Kind.UNLOCK);
        filter(false).doFilter(callback(SsoPaths.STAFF_CALLBACK, SsoSettings.STAFF_ID), response, chain);

        assertNotNull(chain.getRequest());
    }

    @Test
    void onlyAGetIsACallback() throws Exception {
        MockHttpServletRequest post = callback(SsoPaths.STAFF_CALLBACK, SsoSettings.STAFF_ID);
        post.setMethod("POST");
        filter(true).doFilter(post, response, chain);

        assertNotNull(chain.getRequest());
    }

    /** A session with no password sign-in, here: whatever its provider then answers is never asked for. */
    @ParameterizedTest
    @ValueSource(strings = {SsoPaths.CALLBACK, SsoPaths.STAFF_CALLBACK})
    void aConnectCallbackFailsAndChangesNothing(String path) throws Exception {
        connecting(path, "st");
        String before = session.getId();
        filter(true).doFilter(callback(path,
                SsoPaths.CALLBACK.equals(path) ? SsoSettings.PUBLIC_ID : SsoSettings.STAFF_ID), response, chain);

        assertNull(chain.getRequest(), "never Spring's sign-in, which would replace the session's");
        assertEquals("/pressroom-ui/app/profile?signin=failed", response.getRedirectedUrl());
        assertEquals(0, exchanges.get());
        assertEquals(before, session.getId());
        assertNull(session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
        assertNull(session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE), "used once");
        assertSame(signedIn, SecurityContextHolder.getContext().getAuthentication());
        verify(tier.weblogger(), times(1)).release();
    }

    @Test
    void aFailureReleasesThePersistenceSessionOnce() throws Exception {
        started(SsoCeremony.Kind.UNLOCK);
        filter(true).doFilter(callback(SsoPaths.STAFF_CALLBACK, SsoSettings.STAFF_ID), response, chain);

        assertEquals("/pressroom-ui/admin-locked.rol?reason=unavailable&return=%2Fpressroom-ui%2Fapp%2F",
                response.getRedirectedUrl());
        verify(tier.weblogger(), times(1)).release();
    }

    /**
     * An unlock that would leave the session limited all the same must end at the explanation: sent back to
     * the page it would be sent here again, for ever.
     */
    @Test
    void anUnlockThatWouldNotLiftTheLimitIsRefused() throws Exception {
        User user = new User();
        user.setId("u1");
        user.setUserName(NAME);
        user.setEnabled(Boolean.TRUE);
        when(tier.userManager().getUserByUserName(NAME, null)).thenReturn(user);
        when(tier.userManager().getRoles(any(User.class))).thenThrow(new IllegalStateException("store down"));
        when(identities.of("u1")).thenReturn(List.of(
                new SsoIdentity(SsoTestRegistrations.STAFF_PROVIDER, "s1"),
                new SsoIdentity(ReaderClaims.GOOGLE_ISSUER, "g1")));
        when(identities.connectedAt("u1", SsoTestRegistrations.STAFF_PROVIDER, "s1")).thenReturn(Optional.of(7L));
        SsoStubProvider realm = new SsoStubProvider();
        realm.signedInAt(SsoTestRegistrations.STAFF_PROVIDER, "s1", Map.of("google_sub", "g1"));
        throughTheRealm(realm, new SsoCeremony(SsoCeremony.Kind.UNLOCK, NAME, "/pressroom-ui/app/"));

        assertEquals("/pressroom-ui/admin-locked.rol?reason=refused&return=%2Fpressroom-ui%2Fapp%2F",
                response.getRedirectedUrl());
        assertNull(session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
    }

    /** Disconnected in another tab between the check and the unlock: there is no connection left to tie it to. */
    @Test
    void aStaffIdentityGoneMeanwhileUnlocksNothing() throws Exception {
        SsoStubProvider realm = aConnectedAdministrator();
        when(identities.connectedAt("u1", SsoTestRegistrations.STAFF_PROVIDER, "s1")).thenReturn(Optional.empty());

        throughTheRealm(realm, new SsoCeremony(SsoCeremony.Kind.UNLOCK, NAME, "/pressroom-ui/app/"));

        assertEquals("/pressroom-ui/admin-locked.rol?reason=not_connected&return=%2Fpressroom-ui%2Fapp%2F",
                response.getRedirectedUrl());
        assertNull(session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
    }

    /** Refused, not "try again later": with no issuer there is no identity to look for. */
    @Test
    void anAnswerWithoutAnIssuerIsRefused() throws Exception {
        started(SsoCeremony.Kind.UNLOCK);
        OidcIdToken nameless = new OidcIdToken("t", null, null, Map.of("sub", "s1"));
        new SsoCeremonyFilter(SsoTestRegistrations.both(),
                sent -> new TestingAuthenticationToken(new DefaultOidcUser(List.of(), nameless), null),
                new StaffSignIns(new SsoSettings("id", "s", SsoTestRegistrations.STAFF_PROVIDER, ""), provider,
                        () -> identities),
                SsoConnections.off(provider), new SessionRights(provider, SsoSessions.STAFF_REALM, Clock.systemUTC()), sessions, provider, event -> { }, Clock.systemUTC())
                .doFilter(callback(SsoPaths.STAFF_CALLBACK, SsoSettings.STAFF_ID), response, chain);

        assertEquals("/pressroom-ui/admin-locked.rol?reason=refused&return=%2Fpressroom-ui%2Fapp%2F",
                response.getRedirectedUrl());
        assertNull(session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
    }

    /** The round trip as it is: the ceremony stored, the request made for it, the realm's answer. */
    private void throughTheRealm(SsoStubProvider realm, SsoCeremony ceremony) throws Exception {
        session.setAttribute(SsoCeremony.SESSION_ATTRIBUTE, ceremony);
        MockHttpServletRequest authorize =
                new MockHttpServletRequest("GET", SsoPaths.AUTHORIZE_BASE + "/" + SsoSettings.STAFF_ID);
        authorize.setSession(session);
        OAuth2AuthorizationRequest sent = new PressroomAuthorizationRequestResolver(SsoTestRegistrations.both(),
                () -> "https://blog.example", provider, "", true).resolve(authorize);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", SsoPaths.STAFF_CALLBACK);
        request.setSession(session);
        new HttpSessionOAuth2AuthorizationRequestRepository().saveAuthorizationRequest(sent, request, response);
        request.setParameter("code", "c");
        request.setParameter("state", sent.getState());
        clearInvocations(tier.weblogger());

        new SsoCeremonyFilter(SsoTestRegistrations.both(),
                SsoLogin.oidcManager(realm::exchange, realm::decoder, SsoCeremonyFilter.ID_TOKEN_ONLY),
                new StaffSignIns(new SsoSettings("id", "s", SsoTestRegistrations.STAFF_PROVIDER, ""), provider,
                        () -> identities),
                SsoConnections.off(provider), new SessionRights(provider, SsoSessions.STAFF_REALM, Clock.systemUTC()), sessions, provider, event -> { }, Clock.systemUTC())
                .doFilter(request, response, chain);
    }

    /** Connecting asks for a fresh sign-in; a request that did not must not be able to finish it. */
    @ParameterizedTest
    @ValueSource(strings = {SsoPaths.CALLBACK, SsoPaths.STAFF_CALLBACK})
    void aRequestTheCeremonyDidNotStartIsStrayAndUsesUpNothing(String path) throws Exception {
        for (String state : new String[] {null, "another"}) {
            SsoCeremony connecting = connecting(path, state);
            MockHttpServletResponse answer = new MockHttpServletResponse();
            MockHttpServletRequest request = callback(path,
                    SsoPaths.CALLBACK.equals(path) ? SsoSettings.PUBLIC_ID : SsoSettings.STAFF_ID);
            filter(true).doFilter(request, answer, chain);

            assertNull(chain.getRequest(), "nor is it Spring's");
            assertSame(connecting, session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE));
            assertNotNull(new HttpSessionOAuth2AuthorizationRequestRepository().loadAuthorizationRequest(request));
            assertEquals("/pressroom-ui/app/profile?signin=failed", answer.getRedirectedUrl());
            assertEquals(0, exchanges.get());
        }
    }

    // ------------------------------------------- one release, also where the session's rights are read

    private SsoStubProvider aConnectedAdministrator() throws Exception {
        User user = new User();
        user.setId("u1");
        user.setUserName(NAME);
        user.setEnabled(Boolean.TRUE);
        when(tier.userManager().getUserByUserName(NAME, null)).thenReturn(user);
        when(tier.userManager().getUser("u1")).thenReturn(user);
        when(tier.userManager().getRoles(any(User.class))).thenReturn(List.of("admin"));
        when(tier.userManager().ssoIdentityConnectedAt(any(), any(), any())).thenReturn(Optional.of(7L));
        when(identities.connectedAt("u1", SsoTestRegistrations.STAFF_PROVIDER, "s1")).thenReturn(Optional.of(7L));
        when(identities.of("u1")).thenReturn(List.of(
                new SsoIdentity(SsoTestRegistrations.STAFF_PROVIDER, "s1"),
                new SsoIdentity(ReaderClaims.GOOGLE_ISSUER, "g1")));
        when(identities.findUserId(SsoTestRegistrations.STAFF_PROVIDER, "s1")).thenReturn(Optional.of("u1"));
        SsoStubProvider realm = new SsoStubProvider();
        realm.signedInAt(SsoTestRegistrations.STAFF_PROVIDER, "s1", Map.of("google_sub", "g1"));
        return realm;
    }

    @Test
    void anUnlockReleasesOnce() throws Exception {
        throughTheRealm(aConnectedAdministrator(),
                new SsoCeremony(SsoCeremony.Kind.UNLOCK, NAME, "/pressroom-ui/app/"));

        assertEquals("/pressroom-ui/app/", response.getRedirectedUrl());
        assertNotNull(session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
        verify(tier.weblogger(), times(1)).release();
    }

    /** The staff realm's word that this person signed out there, so many seconds from now. */
    private static LogoutTokens.Logout signedOutThere(int seconds) {
        return new LogoutTokens.Logout(SsoTestRegistrations.STAFF_PROVIDER, "s1", null, Instant.now().plusSeconds(seconds));
    }

    /** Its call came while the code was being exchanged, so there was no unlock to end yet. */
    @Test
    void anUnlockSignedOutThereMeanwhileIsRefused() throws Exception {
        sessions.signedOut(signedOutThere(5));
        throughTheRealm(aConnectedAdministrator(),
                new SsoCeremony(SsoCeremony.Kind.UNLOCK, NAME, "/pressroom-ui/app/"));

        assertEquals("/pressroom-ui/admin-locked.rol?reason=refused&return=%2Fpressroom-ui%2Fapp%2F",
                response.getRedirectedUrl());
        assertNull(session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
        assertFalse(session.isInvalid(), "the reader stays signed in");
    }

    @Test
    void aStaffSignInSignedOutThereMeanwhileIsRefused() throws Exception {
        sessions.signedOut(signedOutThere(5));
        throughTheRealm(aConnectedAdministrator(),
                new SsoCeremony(SsoCeremony.Kind.STAFF_SIGN_IN, null, "/pressroom-ui/app/"));

        assertEquals(SsoPaths.loginError("", SsoPaths.ERROR_REFUSED), response.getRedirectedUrl());
        assertTrue(session.isInvalid());
        verify(tier.weblogger(), times(1)).release();
    }

    /** As above, but the call itself ended the session first: refused all the same, not "try again later". */
    @Test
    void aStaffSignInWhoseSessionThatCallHasJustEndedIsRefused() throws Exception {
        sessions = new SsoSessionIndex(Clock.systemUTC()) {
            @Override
            boolean register(HttpSession held, OidcIdToken idToken) {
                held.invalidate();
                return true;
            }
        };
        throughTheRealm(aConnectedAdministrator(),
                new SsoCeremony(SsoCeremony.Kind.STAFF_SIGN_IN, null, "/pressroom-ui/app/"));

        assertEquals(SsoPaths.loginError("", SsoPaths.ERROR_REFUSED), response.getRedirectedUrl());
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNLOCK", "STAFF_SIGN_IN"})
    void oneNewerThanThatSignOutStands(SsoCeremony.Kind kind) throws Exception {
        sessions.signedOut(signedOutThere(-5));
        throughTheRealm(aConnectedAdministrator(), new SsoCeremony(kind, NAME, "/pressroom-ui/app/"));

        assertEquals("/pressroom-ui/app/", response.getRedirectedUrl());
        assertNotNull(session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
    }

    /** The filter's own: {@code LastLoginRecorder}, told of the sign-in, ends its own work itself. */
    @Test
    void aStaffSignInReleasesOnce() throws Exception {
        throughTheRealm(aConnectedAdministrator(),
                new SsoCeremony(SsoCeremony.Kind.STAFF_SIGN_IN, null, "/pressroom-ui/app/"));

        assertEquals("/pressroom-ui/app/", response.getRedirectedUrl());
        verify(tier.weblogger(), times(1)).release();
    }

    @Test
    void aStrayCallbackOfALimitedSessionReleasesOnce() throws Exception {
        aConnectedAdministrator();
        filter(true).doFilter(callback(SsoPaths.STAFF_CALLBACK, SsoSettings.STAFF_ID), response, chain);

        assertEquals("/pressroom-ui/admin-locked.rol?reason=refused&return=%2F", response.getRedirectedUrl());
        verify(tier.weblogger(), times(1)).release();
    }

    // ------------------------------------------------------------------ connecting at Google itself

    /**
     * Google is not asked for a fresh sign-in, as it knows no {@code max_age}, and does not say when there was one.
     * With a realm as the provider the same answer is refused ({@code SsoConnectWiringTest}).
     */
    @Test
    void googleItselfConnectsWithoutSayingWhenThePersonSignedIn() throws Exception {
        User author = new User();
        author.setId("u2");
        author.setUserName(NAME);
        author.setPassword("{bcrypt}hash");
        author.setEnabled(Boolean.TRUE);
        when(tier.userManager().getUserByUserName(NAME, null)).thenReturn(author);
        when(tier.userManager().getRoles(author)).thenReturn(List.of("editor"));
        when(identities.of("u2")).thenReturn(List.of());
        UsernamePasswordAuthenticationToken byPassword = UsernamePasswordAuthenticationToken.authenticated(NAME, null, List.of());
        byPassword.setDetails(new WebAuthenticationDetailsSource().buildDetails(new MockHttpServletRequest()));
        SecurityContextHolder.setContext(new SecurityContextImpl(byPassword));
        session.setAttribute(SsoCeremony.SESSION_ATTRIBUTE,
                SsoCeremony.connect(SsoSettings.PUBLIC_ID, NAME, "/pressroom-ui/app/profile"));
        ClientRegistrationRepository registrations = id -> SsoTestRegistrations.google();
        MockHttpServletRequest authorize =
                new MockHttpServletRequest("GET", SsoPaths.AUTHORIZE_BASE + "/" + SsoSettings.PUBLIC_ID);
        authorize.setSession(session);
        CredentialStampFilter.restamp(authorize, author);
        OAuth2AuthorizationRequest sent = new PressroomAuthorizationRequestResolver(registrations,
                () -> "https://blog.example", provider, "", true).resolve(authorize);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", SsoPaths.CALLBACK);
        request.setSession(session);
        new HttpSessionOAuth2AuthorizationRequestRepository().saveAuthorizationRequest(sent, request, response);
        request.setParameter("code", "c");
        request.setParameter("state", sent.getState());
        SsoStubProvider google = new SsoStubProvider();
        Map<String, Object> claims = new HashMap<>(Map.of("email", "a@mail.example", "email_verified", true));
        claims.put("auth_time", null);
        google.signedInAt(ReaderClaims.GOOGLE_ISSUER, "g2", claims);

        new SsoCeremonyFilter(registrations,
                SsoLogin.oidcManager(google::exchange, google::decoder, SsoCeremonyFilter.ID_TOKEN_ONLY),
                new StaffSignIns(SsoSessions.STAFF_REALM, provider, () -> identities),
                new SsoConnections(new SsoSettings("id", "s", ReaderClaims.GOOGLE_ISSUER, "Google"), SsoSessions.STAFF_REALM,
                        provider, () -> identities, () -> null, () -> null, Clock.systemUTC()),
                new SessionRights(provider, SsoSessions.STAFF_REALM, Clock.systemUTC()), sessions, provider, event -> { },
                Clock.systemUTC()).doFilter(request, response, chain);

        assertEquals("select_account", sent.getAdditionalParameters().get("prompt"));
        assertEquals("/pressroom-ui/app/profile?signin=connected", response.getRedirectedUrl());
        verify(identities, atLeastOnce()).add("u2", ReaderClaims.GOOGLE_ISSUER, "g2");
        assertSame(byPassword, SecurityContextHolder.getContext().getAuthentication());
    }

    // ------------------------------------------------------------------ whose turn it is

    /** Unlocked or refused, the round trip is over and the pages that wait may go on. */
    @Test
    void aFinishedUnlockEndsItsTurn() throws Exception {
        UnlockTurn.take(session, Instant.now(), "/other");
        throughTheRealm(aConnectedAdministrator(), new SsoCeremony(SsoCeremony.Kind.UNLOCK, NAME, "/pressroom-ui/app/"));
        assertEquals("/pressroom-ui/app/", response.getRedirectedUrl());
        assertTrue(UnlockTurn.take(session, Instant.now(), "/other"), "the turn is free again");

        started(SsoCeremony.Kind.UNLOCK);
        filter(true).doFilter(callback(SsoPaths.STAFF_CALLBACK, SsoSettings.STAFF_ID), new MockHttpServletResponse(), chain);
        assertTrue(UnlockTurn.take(session, Instant.now(), "/other"), "and after a refusal");
    }

    /** Overtaken by another tab, whose unlock will open this page too. */
    @Test
    void aStrayCallbackWaitsForTheUnlockUnderWay() throws Exception {
        aConnectedAdministrator();
        UnlockTurn.take(session, Instant.now(), "/other");
        session.setAttribute(SsoCeremony.SESSION_ATTRIBUTE,
                new SsoCeremony(SsoCeremony.Kind.UNLOCK, NAME, "/pressroom-ui/app/").sentWith("another"));
        filter(true).doFilter(callback(SsoPaths.STAFF_CALLBACK, SsoSettings.STAFF_ID), response, chain);

        assertEquals("/pressroom-ui/admin-locked.rol?reason=waiting&return=%2Fpressroom-ui%2Fapp%2F",
                response.getRedirectedUrl());
        assertFalse(UnlockTurn.take(session, Instant.now(), "/other"), "the other tab's turn stays");
    }
}
