package com.wikantik.pressroom.ui.core.security.sso;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which providers a sign-out visits, with what, and in which order. {@code RedirectControllerTest} has the rest. */
class SsoSignOutTest {

    private static final String BLOG = "https://blog.example/pressroom";
    private static final String PUBLIC_LOGOUT = SsoTestRegistrations.PROVIDER + "/logout";
    private static final String STAFF_LOGOUT = SsoTestRegistrations.STAFF_PROVIDER + "/logout";

    private final MockHttpSession session = new MockHttpSession();
    private final SsoTestClock clock = new SsoTestClock();
    private final SsoSignOut signOut = new SsoSignOut(SsoTestRegistrations.both(), () -> BLOG + "/ ", clock);

    private static Authentication signedInAt(String registrationId, String idToken) {
        OidcIdToken token = OidcIdToken.withTokenValue(idToken).subject("s").claim("email", "a@mail.example").build();
        PressroomOidcUser person = new PressroomOidcUser(new DefaultOidcUser(List.of(), token), "boss",
                AuthorityUtils.createAuthorityList("reader"), false);
        return new OAuth2AuthenticationToken(person, person.getAuthorities(), registrationId);
    }

    private static Authentication byPassword() {
        return UsernamePasswordAuthenticationToken.authenticated("boss", null, List.of());
    }

    private void beenAtTheStaffRealm() {
        session.setAttribute(SsoSignOut.STAFF_ID_TOKEN, "staff.token");
    }

    private static void assertAddress(String endpoint, String token, String clientId, String address) {
        UriComponents uri = UriComponentsBuilder.fromUriString(address).build();
        assertEquals(endpoint, address.substring(0, address.indexOf('?')));
        assertEquals(Map.of("id_token_hint", List.of(token), "client_id", List.of(clientId),
                "post_logout_redirect_uri", List.of("https%3A%2F%2Fblog.example%2Fpressroom%2Fpressroom-ui%2Fsso%2Fsigned-out")),
                uri.getQueryParams());
    }

    @Test
    void aPasswordSessionHasNoAddress() {
        assertEquals(List.of(), signOut.addresses(byPassword(), session));
        assertEquals(List.of(), signOut.addresses(null, session));
        assertEquals(List.of(), signOut.addresses(null, null));
    }

    @Test
    void googleDirectlyHasNoAddress() {
        SsoSignOut google = new SsoSignOut(id -> SsoTestRegistrations.withoutSignOut(), () -> BLOG, Clock.systemUTC());

        assertEquals(List.of(), google.addresses(signedInAt("oidc", "public.token"), session));
    }

    @Test
    void aPublicSignInEndsAtThePublicRealm() {
        List<String> addresses = signOut.addresses(signedInAt("oidc", "public.token"), session);

        assertEquals(1, addresses.size());
        assertAddress(PUBLIC_LOGOUT, "public.token", SsoTestRegistrations.CLIENT_ID, addresses.get(0));
    }

    @Test
    void aStaffSignInEndsAtTheStaffRealmOnce() {
        beenAtTheStaffRealm();
        List<String> addresses = signOut.addresses(signedInAt("internal", "older.token"), session);

        assertEquals(1, addresses.size());
        assertAddress(STAFF_LOGOUT, "staff.token", SsoTestRegistrations.STAFF_CLIENT_ID, addresses.get(0));
    }

    @Test
    void aStaffSignInWithoutItsUnlockStillEndsThere() {
        List<String> addresses = signOut.addresses(signedInAt("internal", "own.token"), session);

        assertEquals(1, addresses.size());
        assertAddress(STAFF_LOGOUT, "own.token", SsoTestRegistrations.STAFF_CLIENT_ID, addresses.get(0));
    }

    /** The realm's own session may well be over too; asking costs nothing, and not asking could leave it open. */
    @Test
    void theStaffRealmIsEndedFirst() {
        beenAtTheStaffRealm();
        List<String> addresses = signOut.addresses(signedInAt("oidc", "public.token"), session);

        assertEquals(2, addresses.size());
        assertAddress(STAFF_LOGOUT, "staff.token", SsoTestRegistrations.STAFF_CLIENT_ID, addresses.get(0));
        assertAddress(PUBLIC_LOGOUT, "public.token", SsoTestRegistrations.CLIENT_ID, addresses.get(1));
    }

    /** A reader who then signed in as staff, or with a password, in the same browser session. */
    @Test
    void aPublicSignInThatAnotherReplacedIsEndedToo() {
        session.setAttribute(SsoSignOut.PUBLIC_ID_TOKEN, "earlier.token");

        List<String> staff = signOut.addresses(signedInAt("internal", "own.token"), session);
        assertEquals(2, staff.size());
        assertAddress(PUBLIC_LOGOUT, "earlier.token", SsoTestRegistrations.CLIENT_ID, staff.get(1));

        assertEquals(1, signOut.addresses(byPassword(), session).size());
    }

    /** Somebody else was refused in this browser since, and the realm's session is theirs now. */
    @Test
    void theLatestPublicTokenDecidesNotTheSignInItself() {
        session.setAttribute(SsoSignOut.PUBLIC_ID_TOKEN, "latest.token");

        List<String> addresses = signOut.addresses(signedInAt("oidc", "own.token"), session);

        assertEquals(1, addresses.size());
        assertAddress(PUBLIC_LOGOUT, "latest.token", SsoTestRegistrations.CLIENT_ID, addresses.get(0));
    }

    /** A password session that connected: its own sign-in names no realm, and the staff one is ended first. */
    @Test
    void whatConnectingSignedInToIsEndedToo() {
        session.setAttribute(SsoSignOut.STAFF_ID_TOKEN, "connected.staff");
        session.setAttribute(SsoSignOut.PUBLIC_ID_TOKEN, "connected.public");

        List<String> addresses = signOut.addresses(byPassword(), session);

        assertEquals(2, addresses.size());
        assertAddress(STAFF_LOGOUT, "connected.staff", SsoTestRegistrations.STAFF_CLIENT_ID, addresses.get(0));
        assertAddress(PUBLIC_LOGOUT, "connected.public", SsoTestRegistrations.CLIENT_ID, addresses.get(1));
    }

    /** The realm has one session with a browser, and it is whoever passed there last: not the unlock's holder. */
    @Test
    void theLatestStaffTokenDecidesNotTheUnlock() {
        session.setAttribute(SsoUnlock.SESSION_ATTRIBUTE, new SsoUnlock("someone", Instant.now(), "sid", "staff-1", 7L));
        session.setAttribute(SsoSignOut.STAFF_ID_TOKEN, "latest.staff");

        for (Authentication signedIn : List.of(byPassword(), signedInAt("internal", "own.token"))) {
            List<String> addresses = signOut.addresses(signedIn, session);
            assertEquals(1, addresses.size());
            assertAddress(STAFF_LOGOUT, "latest.staff", SsoTestRegistrations.STAFF_CLIENT_ID, addresses.get(0));
        }
    }

    @Test
    void anEndpointWithAQueryKeepsIt() {
        ClientRegistration odd = ClientRegistration.withClientRegistration(SsoTestRegistrations.registration())
                .providerConfigurationMetadata(Map.of("end_session_endpoint", "https://p.test/out?a=1")).build();

        String address = new SsoSignOut(id -> odd, () -> BLOG, Clock.systemUTC()).addresses(signedInAt("oidc", "t"), session).get(0);

        assertTrue(address.startsWith("https://p.test/out?a=1&id_token_hint=t&"), address);
    }

    @ParameterizedTest
    @ValueSource(strings = {"javascript:alert(1)", "/logout", "not a uri", ""})
    void anEndpointThatIsNoWebAddressIsNotUsed(String endpoint) {
        ClientRegistration odd = ClientRegistration.withClientRegistration(SsoTestRegistrations.registration())
                .providerConfigurationMetadata(Map.of("end_session_endpoint", endpoint)).build();

        assertEquals(List.of(), new SsoSignOut(id -> odd, () -> BLOG, Clock.systemUTC()).addresses(signedInAt("oidc", "t"), session));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void withoutAnAbsoluteUrlThereIsNowhereToComeBackTo(String absoluteUrl) {
        assertEquals(List.of(), new SsoSignOut(SsoTestRegistrations.both(), () -> absoluteUrl, Clock.systemUTC())
                .addresses(signedInAt("oidc", "t"), session));
    }

    /** One realm unknown since a restart, or failing in any way, does not keep the other from its sign-out. */
    @Test
    void oneRealmsTroubleLeavesTheOther() {
        beenAtTheStaffRealm();
        Authentication reader = signedInAt("oidc", "public.token");
        ClientRegistrationRepository unknownStaff = SsoTestRegistrations.present();
        ClientRegistrationRepository brokenStaff = id -> {
            if ("internal".equals(id)) {
                throw new IllegalStateException("staff.token");
            }
            return SsoTestRegistrations.registration();
        };
        try (SsoLogCapture log = SsoLogCapture.everyLogger()) {
            for (ClientRegistrationRepository registrations : List.of(unknownStaff, brokenStaff)) {
                List<String> addresses = new SsoSignOut(registrations, () -> BLOG, Clock.systemUTC()).addresses(reader, session);
                assertEquals(1, addresses.size());
                assertTrue(addresses.get(0).startsWith(PUBLIC_LOGOUT), "the public one");
            }
            assertTrue(log.everything().stream().noneMatch(line -> line.contains(".token")), "never a token");
        }
    }

    @Test
    void aSessionThatEndedMeanwhileHasNoAddressAndNoError() {
        session.invalidate();

        assertEquals(List.of(), signOut.addresses(null, session));
        assertNull(StoredSignIn.of(session));
    }

    // ------------------------------------------------------------- the way back

    private MockHttpServletResponse signedOut(String method, String path, MockHttpSession session,
            MockFilterChain chain) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/pressroom" + path);
        request.setContextPath("/pressroom");
        request.setParameter("next", "https://evil.example/");
        request.setSession(session);
        MockHttpServletResponse response = new MockHttpServletResponse();
        new SsoSignedOutFilter(signOut).doFilter(request, response, chain);
        return response;
    }

    @Test
    void theWaitingAddressIsUsedOnce() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom/pressroom-ui/logout.rol");
        MockHttpServletResponse first = new MockHttpServletResponse();
        signOut.begin(request, first, List.of("https://staff.test/out?id_token_hint=a", "https://p.test/out?id_token_hint=b"));
        assertEquals("https://staff.test/out?id_token_hint=a", first.getRedirectedUrl());
        assertKeptPrivate(first);
        MockHttpSession waiting = (MockHttpSession) request.getSession(false);
        assertNotNull(waiting);

        MockHttpServletResponse second = signedOut("GET", SsoPaths.SIGNED_OUT, waiting, new MockFilterChain());
        assertEquals("https://p.test/out?id_token_hint=b", second.getRedirectedUrl());
        assertKeptPrivate(second);

        MockHttpServletResponse third = signedOut("GET", SsoPaths.SIGNED_OUT, waiting, new MockFilterChain());
        assertEquals("/pressroom/pressroom-ui/login.rol", third.getRedirectedUrl());
        assertEquals(List.of(), Collections.list(waiting.getAttributeNames()));
    }

    /** @return the session a sign-out leaves behind when a second address waits in it */
    private MockHttpSession waiting() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom-ui/logout.rol");
        signOut.begin(request, new MockHttpServletResponse(), List.of("https://staff.test/out", "https://p.test/out?b"));
        return (MockHttpSession) request.getSession(false);
    }

    /** A sign-out given up halfway must not be finished by whoever opens that path much later. */
    @Test
    void theWaitingAddressLastsFiveMinutes() throws Exception {
        MockHttpSession inTime = waiting();
        MockHttpSession tooLate = waiting();
        clock.pass(Duration.ofMinutes(5));
        assertEquals("https://p.test/out?b",
                signedOut("GET", SsoPaths.SIGNED_OUT, inTime, new MockFilterChain()).getRedirectedUrl());

        clock.pass(Duration.ofSeconds(1));
        assertEquals("/pressroom/pressroom-ui/login.rol",
                signedOut("GET", SsoPaths.SIGNED_OUT, tooLate, new MockFilterChain()).getRedirectedUrl());
        assertEquals(List.of(), Collections.list(tooLate.getAttributeNames()), "and it is not kept");
    }

    @Test
    void whatWaitsDoesNotPrintTheAddress() throws Exception {
        MockHttpSession waiting = waiting();

        for (String name : Collections.list(waiting.getAttributeNames())) {
            assertFalse(String.valueOf(waiting.getAttribute(name)).contains("https"), "it carries an ID token");
        }
    }

    @Test
    void signingInForgetsTheWaitingAddress() throws Exception {
        MockHttpSession waiting = waiting();

        SsoSignOut.forget(waiting);
        SsoSignOut.forget(null);

        assertEquals(List.of(), Collections.list(waiting.getAttributeNames()));
    }

    @Test
    void aSingleAddressStartsNoSession() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom-ui/logout.rol");
        signOut.begin(request, new MockHttpServletResponse(), List.of("https://p.test/out"));

        assertNull(request.getSession(false));
    }

    @Test
    void comingBackWithoutASessionLandsOnTheLoginPage() throws Exception {
        MockHttpServletResponse response = signedOut("GET", SsoPaths.SIGNED_OUT, null, new MockFilterChain());

        assertEquals("/pressroom/pressroom-ui/login.rol", response.getRedirectedUrl());
    }

    @Test
    void onlyThatPathAndOnlyAGetIsAnswered() throws Exception {
        for (String[] other : new String[][] {{"POST", SsoPaths.SIGNED_OUT}, {"GET", SsoPaths.SIGNED_OUT + "x"}}) {
            MockFilterChain chain = new MockFilterChain();
            MockHttpServletResponse response = signedOut(other[0], other[1], session, chain);
            assertNotNull(chain.getRequest(), "passed on");
            assertNull(response.getRedirectedUrl());
        }
    }

    private static void assertKeptPrivate(MockHttpServletResponse response) {
        assertEquals("no-referrer", response.getHeader("Referrer-Policy"));
        assertEquals("no-store", response.getHeader("Cache-Control"));
    }
}
