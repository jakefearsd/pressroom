package com.wikantik.pressroom.ui.core.security.sso;

import org.springframework.security.authentication.TestingAuthenticationToken;
import java.util.Optional;
import com.wikantik.pressroom.WebloggerException;
import org.springframework.security.core.Authentication;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.RememberMeAuthenticationToken;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.business.UserManager;
import java.time.Instant;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.ArgumentMatchers.any;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.core.context.SecurityContextHolder;
import org.junit.jupiter.api.AfterEach;
import java.time.Clock;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.apache.logging.log4j.Level;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

/** Spec flow step 2, criteria 3, 6, 7 and 32. */
class SsoStartFilterTest {

    private final WebloggerProvider provider = mock(WebloggerProvider.class);
    private final Weblogger weblogger = mock(Weblogger.class);

    @BeforeEach
    void bootstrapped() {
        when(provider.isBootstrapped()).thenReturn(true);
        when(provider.getWeblogger()).thenReturn(weblogger);
    }

    /** A start request on the Absolute URL's own host, {@code https://blog.example}. */
    private static MockHttpServletRequest get(String ctx, String uri, String returnPath) {
        return on("https", "blog.example", 443, ctx, uri, returnPath);
    }

    /** A start request as the browser addressed it: scheme, host and port. */
    private static MockHttpServletRequest on(String scheme, String host, int port, String ctx, String uri,
            String returnPath) {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", uri);
        req.setScheme(scheme);
        req.setSecure("https".equals(scheme));
        req.setServerName(host);
        req.setServerPort(port);
        req.setContextPath(ctx);
        if (returnPath != null) {
            req.setParameter("return", returnPath);
        }
        return req;
    }

    private SsoStartFilter filter(Supplier<String> absoluteUrl, ClientRegistrationRepository repo) {
        return new SsoStartFilter(absoluteUrl, repo, provider);
    }

    private static ClientRegistrationRepository registrationPresent() {
        return SsoTestRegistrations.present();
    }

    @Test
    void storesTheReturnPathAndRedirectsToTheAuthorizationEndpoint() throws Exception {
        MockHttpServletRequest req = get("/pressroom", "/pressroom/pressroom-ui/sso/start", "/pressroom/blog/");
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter(() -> "https://blog.example", registrationPresent()).doFilter(req, res, chain);
        assertEquals("/pressroom/pressroom-ui/sso/authorize/oidc", res.getRedirectedUrl());
        assertEquals("/pressroom/blog/", req.getSession().getAttribute(ReturnPaths.SESSION_ATTRIBUTE));
        assertNull(chain.getRequest(), "the start step ends the request");
    }

    @Test
    void atTheRootContextTheAuthorizationEndpointHasNoPrefix() throws Exception {
        MockHttpServletRequest req = get("", "/pressroom-ui/sso/start", null);
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter(() -> "https://blog.example", registrationPresent()).doFilter(req, res, new MockFilterChain());
        assertEquals("/pressroom-ui/sso/authorize/oidc", res.getRedirectedUrl());
        assertEquals("/", req.getSession().getAttribute(ReturnPaths.SESSION_ATTRIBUTE));
    }

    @Test
    void aReturnOffThisSiteIsStoredAsTheSiteRoot() throws Exception {
        MockHttpServletRequest req = get("/pressroom", "/pressroom/pressroom-ui/sso/start", "https://evil.example/");
        filter(() -> "https://blog.example", registrationPresent())
                .doFilter(req, new MockHttpServletResponse(), new MockFilterChain());
        assertEquals("/pressroom/", req.getSession().getAttribute(ReturnPaths.SESSION_ATTRIBUTE));
    }

    // ------------------------------------------- the Absolute URL's own host (I1)
    //
    // Spring keeps the authorization request, and this filter the return path, in
    // the session of the host the browser used; the provider always returns the
    // browser to the Absolute URL's host. A sign-in started anywhere else would
    // arrive at a session holding neither, so it moves there before it starts.

    @Test
    void aSignInStartedOnAnotherHostMovesToTheAbsoluteUrlFirst() throws Exception {
        AtomicInteger lookups = new AtomicInteger();
        ClientRegistrationRepository repo = id -> {
            lookups.incrementAndGet();
            return SsoTestRegistrations.registration();
        };
        MockHttpServletRequest req = on("http", "blog-host.lan", 8080, "", "/pressroom-ui/sso/start", "/blog/?p=1&q=a b");
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter(() -> "https://blog.example", repo).doFilter(req, res, chain);

        assertEquals("https://blog.example/pressroom-ui/sso/start?return=%2Fblog%2F%3Fp%3D1%26q%3Da+b",
                res.getRedirectedUrl());
        assertNull(req.getSession(false), "no session on a host the provider never returns to");
        assertEquals(0, lookups.get(), "the start on the Absolute URL's host resolves the provider");
        assertNull(chain.getRequest(), "the start step ends the request");
        verify(weblogger, times(1)).release();
    }

    @Test
    void theSchemeAloneDifferingIsAnotherHost() throws Exception {
        MockHttpServletRequest req = on("http", "blog.example", 80, "", "/pressroom-ui/sso/start", "/blog/");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter(() -> "https://blog.example", registrationPresent()).doFilter(req, res, new MockFilterChain());
        assertEquals("https://blog.example/pressroom-ui/sso/start?return=%2Fblog%2F", res.getRedirectedUrl());
        assertNull(req.getSession(false));
    }

    @Test
    void thePortAloneDifferingIsAnotherHost() throws Exception {
        MockHttpServletRequest req = on("https", "blog.example", 8443, "", "/pressroom-ui/sso/start", "/blog/");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter(() -> "https://blog.example", registrationPresent()).doFilter(req, res, new MockFilterChain());
        assertEquals("https://blog.example/pressroom-ui/sso/start?return=%2Fblog%2F", res.getRedirectedUrl());
        assertNull(req.getSession(false));
    }

    @Test
    void aDefaultPortIsTheSameAsNoPort() throws Exception {
        String[][] cases = {
            {"https://blog.example", "https", "443"},
            {"https://blog.example:443", "https", "443"},
            {"http://blog.example", "http", "80"},
            {"http://blog.example:80/", "http", "80"},
            {"https://BLOG.example", "https", "443"},
        };
        for (String[] c : cases) {
            MockHttpServletRequest req = on(c[1], "blog.example", Integer.parseInt(c[2]), "",
                    "/pressroom-ui/sso/start", "/blog/");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter(() -> c[0], registrationPresent()).doFilter(req, res, new MockFilterChain());
            assertEquals("/pressroom-ui/sso/authorize/oidc", res.getRedirectedUrl(), c[0]);
            assertEquals("/blog/", req.getSession().getAttribute(ReturnPaths.SESSION_ATTRIBUTE), c[0]);
        }
    }

    @Test
    void aTrailingSlashOnTheAbsoluteUrlIsNotDoubled() throws Exception {
        MockHttpServletRequest req = on("http", "blog-host.lan", 8080, "", "/pressroom-ui/sso/start", "/blog/");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter(() -> " https://blog.example/ ", registrationPresent()).doFilter(req, res, new MockFilterChain());
        assertEquals("https://blog.example/pressroom-ui/sso/start?return=%2Fblog%2F", res.getRedirectedUrl());
    }

    @Test
    void anAbsoluteUrlCarryingTheContextPathKeepsIt() throws Exception {
        MockHttpServletRequest req = on("http", "127.0.0.1", 8080, "/pressroom", "/pressroom/pressroom-ui/sso/start",
                "/pressroom/blog/");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter(() -> "http://localhost:8080/pressroom/", registrationPresent())
                .doFilter(req, res, new MockFilterChain());
        assertEquals("http://localhost:8080/pressroom/pressroom-ui/sso/start?return=%2Fpressroom%2Fblog%2F",
                res.getRedirectedUrl());
        assertNull(req.getSession(false));
    }

    @Test
    void onTheAbsoluteUrlsOwnHostUnderAContextPathTheStartIsUnchanged() throws Exception {
        MockHttpServletRequest req = on("http", "localhost", 8080, "/pressroom", "/pressroom/pressroom-ui/sso/start",
                "/pressroom/blog/");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter(() -> "http://localhost:8080/pressroom", registrationPresent())
                .doFilter(req, res, new MockFilterChain());
        assertEquals("/pressroom/pressroom-ui/sso/authorize/oidc", res.getRedirectedUrl());
        assertEquals("/pressroom/blog/", req.getSession().getAttribute(ReturnPaths.SESSION_ATTRIBUTE));
    }

    @Test
    void theReturnCarriedToTheAbsoluteUrlIsSanitisedFirst() throws Exception {
        MockHttpServletRequest req = on("http", "blog-host.lan", 8080, "/pressroom", "/pressroom/pressroom-ui/sso/start",
                "https://evil.example/");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter(() -> "https://blog.example/pressroom", registrationPresent())
                .doFilter(req, res, new MockFilterChain());
        assertEquals("https://blog.example/pressroom/pressroom-ui/sso/start?return=%2Fpressroom%2F", res.getRedirectedUrl());
    }

    @Test
    void anAbsoluteUrlWithNoSchemeOrHostAnswersUnavailable() throws Exception {
        for (String absolute : new String[] {"blog.example", "/pressroom", "https://", "http://bad host/"}) {
            try (SsoLogCapture log = SsoLogCapture.start()) {
                MockHttpServletRequest req = get("", "/pressroom-ui/sso/start", "/blog/");
                MockHttpServletResponse res = new MockHttpServletResponse();
                filter(() -> absolute, registrationPresent()).doFilter(req, res, new MockFilterChain());
                assertEquals("/pressroom-ui/login.rol?sso=unavailable", res.getRedirectedUrl(),
                        absolute + ": a host that cannot be compared is not a host that matched");
                assertNull(req.getSession(false), absolute);
                assertEquals(1, log.lines(Level.WARN).size(), absolute + " " + log.lines(Level.WARN));
            }
        }
    }

    @Test
    void noAbsoluteUrlAnswersUnavailableAndRedirectsToNoProvider() throws Exception {
        for (String absolute : new String[] {"", "   ", null}) {
            AtomicInteger lookups = new AtomicInteger();
            ClientRegistrationRepository repo = id -> {
                lookups.incrementAndGet();
                return SsoTestRegistrations.registration();
            };
            MockHttpServletRequest req = get("/pressroom", "/pressroom/pressroom-ui/sso/start", "/pressroom/blog/");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter(() -> absolute, repo).doFilter(req, res, new MockFilterChain());
            assertEquals("/pressroom/pressroom-ui/login.rol?sso=unavailable", res.getRedirectedUrl());
            assertNull(req.getSession(false), "no session is created for a sign-in that cannot start");
            assertEquals(0, lookups.get(), "no discovery for a sign-in that cannot complete");
        }
    }

    @Test
    void unresolvableRegistrationAnswersUnavailable() throws Exception {
        MockHttpServletRequest req = get("", "/pressroom-ui/sso/start", "/blog/");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter(() -> "https://blog.example", id -> null).doFilter(req, res, new MockFilterChain());
        assertEquals("/pressroom-ui/login.rol?sso=unavailable", res.getRedirectedUrl());
    }

    @Test
    void otherPathsPassThroughWithoutReadingConfiguration() throws Exception {
        AtomicInteger reads = new AtomicInteger();
        MockHttpServletRequest req = get("/pressroom", "/pressroom/pressroom-ui/login.rol", null);
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter(() -> {
            reads.incrementAndGet();
            return "https://blog.example";
        }, registrationPresent()).doFilter(req, res, chain);
        assertNotNull(chain.getRequest(), "the chain continues");
        assertNull(res.getRedirectedUrl());
        assertEquals(0, reads.get(), "an ordinary request never reads the Absolute URL");
        verify(weblogger, never()).release();
    }

    @Test
    void theStartPathUnderAnotherPrefixIsNotTheStartPath() throws Exception {
        MockHttpServletRequest req = get("", "/x/pressroom-ui/sso/start", null);
        MockFilterChain chain = new MockFilterChain();
        filter(() -> "https://blog.example", registrationPresent())
                .doFilter(req, new MockHttpServletResponse(), chain);
        assertNotNull(chain.getRequest());
    }

    @Test
    void nonGetPassesThrough() throws Exception {
        MockHttpServletRequest req = get("", "/pressroom-ui/sso/start", "/blog/");
        req.setMethod("POST");
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter(() -> "https://blog.example", registrationPresent()).doFilter(req, res, chain);
        assertNotNull(chain.getRequest());
        assertNull(res.getRedirectedUrl());
        verify(weblogger, never()).release();
    }

    @Test
    void releasesThePersistenceSessionExactlyOnceOnSuccess() throws Exception {
        filter(() -> "https://blog.example", registrationPresent()).doFilter(
                get("", "/pressroom-ui/sso/start", "/blog/"), new MockHttpServletResponse(), new MockFilterChain());
        verify(weblogger, times(1)).release();
    }

    @Test
    void releasesThePersistenceSessionExactlyOnceEvenWhenTheSupplierThrows() throws Exception {
        try (SsoLogCapture log = SsoLogCapture.start()) {
            MockHttpServletRequest req = get("/pressroom", "/pressroom/pressroom-ui/sso/start", "/pressroom/blog/");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter(() -> {
                throw new IllegalStateException("database said: secret detail");
            }, registrationPresent()).doFilter(req, res, new MockFilterChain());

            assertEquals("/pressroom/pressroom-ui/login.rol?sso=unavailable", res.getRedirectedUrl(),
                    "a check that could not run is not a check that passed");
            verify(weblogger, times(1)).release();

            List<String> warns = log.lines(Level.WARN);
            assertEquals(1, warns.size(), warns.toString());
            assertTrue(warns.get(0).contains("unavailable"), warns.get(0));
            assertFalse(warns.get(0).contains("secret detail"), "never the exception's text");
            assertFalse(log.anyThrowable(), "never the exception itself");
        }
    }

    @Test
    void releasesThePersistenceSessionExactlyOnceWhenUnavailable() throws Exception {
        filter(() -> "", registrationPresent()).doFilter(
                get("", "/pressroom-ui/sso/start", null), new MockHttpServletResponse(), new MockFilterChain());
        verify(weblogger, times(1)).release();
    }

    @Test
    void beforeBootstrapThereIsNothingToRelease() throws Exception {
        when(provider.isBootstrapped()).thenReturn(false);
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter(() -> "https://blog.example", registrationPresent()).doFilter(
                get("", "/pressroom-ui/sso/start", null), res, new MockFilterChain());
        assertEquals("/pressroom-ui/sso/authorize/oidc", res.getRedirectedUrl());
        verify(provider, never()).getWeblogger();
    }

    // ------------------------------------------------------------- the staff sign-in

    private SsoStartFilter staffFilter(ClientRegistrationRepository repo, boolean staffOn) {
        return new SsoStartFilter(() -> "https://blog.example", repo, provider,
                new SessionRights(provider, SsoSessions.STAFF_REALM, Clock.systemUTC()), staffOn, SsoConnections.off(provider));
    }

    private static MockHttpServletRequest viaStaff(MockHttpServletRequest request) {
        request.setParameter("via", "staff");
        return request;
    }

    private static Object ceremony(MockHttpServletRequest request) {
        return request.getSession().getAttribute(SsoCeremony.SESSION_ATTRIBUTE);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aLimitedSessionStartsAnUnlockAndAnyoneElseAStaffSignIn() throws Exception {
        MockHttpServletRequest req = viaStaff(get("", "/pressroom-ui/sso/start", "/pressroom-ui/app/x"));
        MockHttpServletResponse res = new MockHttpServletResponse();
        staffFilter(SsoTestRegistrations.both(), true).doFilter(req, res, new MockFilterChain());
        assertEquals("/pressroom-ui/sso/authorize/internal", res.getRedirectedUrl());
        assertEquals(new SsoCeremony(SsoCeremony.Kind.STAFF_SIGN_IN, null, "/pressroom-ui/app/x"), ceremony(req));

        when(weblogger.getUserManager()).thenThrow(new IllegalStateException("roles unreadable, so limited"));
        SecurityContextHolder.setContext(new SecurityContextImpl(SsoSessions.publicSignIn("jake", "admin")));
        req = viaStaff(get("", "/pressroom-ui/sso/start", "https://evil.example/"));
        staffFilter(SsoTestRegistrations.both(), true)
                .doFilter(req, new MockHttpServletResponse(), new MockFilterChain());
        assertEquals(new SsoCeremony(SsoCeremony.Kind.UNLOCK, "jake", "/"), ceremony(req));
    }

    /** Otherwise the public callback that follows could be taken for an abandoned ceremony's. */
    @Test
    void anOrdinaryStartForgetsAnAbandonedCeremony() throws Exception {
        MockHttpServletRequest req = get("", "/pressroom-ui/sso/start", "/blog/");
        req.getSession().setAttribute(SsoCeremony.SESSION_ATTRIBUTE,
                new SsoCeremony(SsoCeremony.Kind.CONNECT, "jake", "/"));
        staffFilter(SsoTestRegistrations.both(), true)
                .doFilter(req, new MockHttpServletResponse(), new MockFilterChain());
        assertNull(ceremony(req));
    }

    @Test
    void movingToTheAbsoluteUrlKeepsTheStaffChoice() throws Exception {
        MockHttpServletRequest req = viaStaff(on("http", "blog-host.lan", 8080, "", "/pressroom-ui/sso/start", "/a"));
        MockHttpServletResponse res = new MockHttpServletResponse();
        staffFilter(SsoTestRegistrations.both(), true).doFilter(req, res, new MockFilterChain());
        assertEquals("https://blog.example/pressroom-ui/sso/start?return=%2Fa&via=staff", res.getRedirectedUrl());
        assertNull(req.getSession(false));
    }

    @Test
    void withTheStaffSignInOffItsStartIsPassedOn() throws Exception {
        MockHttpServletRequest req = viaStaff(get("", "/pressroom-ui/sso/start", "/a"));
        MockFilterChain chain = new MockFilterChain();
        staffFilter(SsoTestRegistrations.both(), false).doFilter(req, new MockHttpServletResponse(), chain);
        assertNotNull(chain.getRequest(), "a 404, not a public sign-in the visitor did not ask for");
        verify(weblogger, never()).release();
    }

    /** One release per answer, though the start reads the account's roles as well. */
    @Test
    void aStaffStartReleasesOnceWhoeverAsks() throws Exception {
        for (String role : List.of("admin", "reader")) {
            UserManager users = mock(UserManager.class);
            when(weblogger.getUserManager()).thenReturn(users);
            when(users.getUserByUserName("jake", null)).thenReturn(new User());
            when(users.getRoles(any(User.class))).thenReturn(List.of(role));
            SecurityContextHolder.setContext(new SecurityContextImpl(SsoSessions.publicSignIn("jake", role)));
            clearInvocations(weblogger);
            MockHttpServletRequest req = viaStaff(get("", "/pressroom-ui/sso/start", "/a"));

            staffFilter(SsoTestRegistrations.both(), true)
                    .doFilter(req, new MockHttpServletResponse(), new MockFilterChain());

            assertEquals("admin".equals(role) ? SsoCeremony.Kind.UNLOCK : SsoCeremony.Kind.STAFF_SIGN_IN,
                    ((SsoCeremony) ceremony(req)).kind());
            verify(weblogger, times(1)).release();
        }
    }

    /** Whoever has nothing to gain at the staff realm goes straight on, and an ongoing ceremony is left alone. */
    @Test
    void anUnlockedOrPasswordSessionGoesStraightToThePage() throws Exception {
        UserManager users = mock(UserManager.class);
        when(weblogger.getUserManager()).thenReturn(users);
        when(users.getUserByUserName("jake", null)).thenReturn(new User());
        when(users.getRoles(any(User.class))).thenReturn(List.of("admin"));
        when(users.ssoIdentityConnectedAt(any(), any(), any())).thenReturn(java.util.Optional.of(7L));
        List<Authentication> nothingToUnlock = List.of(SsoSessions.publicSignIn("jake", "admin"),
                UsernamePasswordAuthenticationToken.authenticated("jake", null, List.of()),
                new RememberMeAuthenticationToken("k", "jake", List.of()));
        for (Authentication signedIn : nothingToUnlock) {
            SecurityContextHolder.setContext(new SecurityContextImpl(signedIn));
            MockHttpServletRequest req = viaStaff(get("", "/pressroom-ui/sso/start", "/pressroom-ui/app/x"));
            req.getSession().setAttribute(SsoUnlock.SESSION_ATTRIBUTE,
                    new SsoUnlock("jake", Instant.now().minusSeconds(1), "s", "staff-1", 7L));
            MockHttpServletResponse res = new MockHttpServletResponse();
            staffFilter(SsoTestRegistrations.both(), true).doFilter(req, res, new MockFilterChain());
            assertEquals("/pressroom-ui/app/x", res.getRedirectedUrl(), signedIn.getClass().getSimpleName());
            assertNull(ceremony(req));
        }
    }

    // ------------------------------------------------------------- connecting

    private MockHttpServletResponse connect(SsoConnections connections, Authentication signedIn) throws Exception {
        SecurityContextHolder.setContext(new SecurityContextImpl(signedIn));
        MockHttpServletRequest req = get("/pressroom", "/pressroom/pressroom-ui/sso/start", "/pressroom/elsewhere");
        req.setParameter("connect", "1");
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        clearInvocations(weblogger);
        new SsoStartFilter(() -> "https://blog.example", SsoTestRegistrations.both(), provider,
                new SessionRights(provider, SsoSessions.STAFF_REALM, Clock.systemUTC()), true, connections).doFilter(req, res, chain);
        assertNull(chain.getRequest(), "answered here");
        verify(weblogger, times(1)).release();
        return res;
    }

    /** What is offered to whom is {@code SsoConnectWiringTest}'s; here, each way out and its one release. */
    @Test
    void everyWayOutOfConnectingReleasesOnce() throws Exception {
        SsoConnections offers = mock(SsoConnections.class);
        Authentication signedIn = new TestingAuthenticationToken("jake", null, "admin");

        when(offers.usePermit(any(), any())).thenReturn(Optional.empty());
        assertEquals("/pressroom/pressroom-ui/app/profile", connect(offers, null).getRedirectedUrl());
        assertEquals("/pressroom/pressroom-ui/app/profile", connect(offers, signedIn).getRedirectedUrl());

        when(offers.usePermit(any(), any())).thenReturn(Optional.of(SsoConnections.Kind.STAFF));
        assertEquals("/pressroom/pressroom-ui/sso/authorize/internal", connect(offers, signedIn).getRedirectedUrl());

        when(offers.usePermit(any(), any())).thenThrow(new WebloggerException("store down"));
        assertEquals("/pressroom/pressroom-ui/app/profile?signin=failed", connect(offers, signedIn).getRedirectedUrl());
    }

    /** The realm cannot be asked: the pages that wait for this unlock find that out for themselves. */
    @Test
    void anUnlockThatCannotStartEndsItsTurn() throws Exception {
        SecurityContextHolder.setContext(new SecurityContextImpl(SsoSessions.publicSignIn("jake", "admin")));
        MockHttpServletRequest request = viaStaff(get("", "/pressroom-ui/sso/start", "/pressroom-ui/app/"));
        UnlockTurn.take(request.getSession(), Instant.now(), "/other");
        MockHttpServletResponse response = new MockHttpServletResponse();
        staffFilter(id -> null, true).doFilter(request, response, new MockFilterChain());

        assertEquals("/pressroom-ui/admin-locked.rol?reason=unavailable&return=%2Fpressroom-ui%2Fapp%2F",
                response.getRedirectedUrl());
        assertTrue(UnlockTurn.take(request.getSession(), Instant.now(), "/other"));
    }

    /** "Unlock here" on the waiting page takes the turn over, so the other pages wait for this one. */
    @Test
    void anUnlockStartedByHandHasTheTurn() throws Exception {
        SecurityContextHolder.setContext(new SecurityContextImpl(SsoSessions.publicSignIn("jake", "admin")));
        MockHttpServletRequest request = viaStaff(get("", "/pressroom-ui/sso/start", "/pressroom-ui/app/"));
        staffFilter(SsoTestRegistrations.both(), true).doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertFalse(UnlockTurn.take(request.getSession(), Instant.now(), "/other"));
    }
}
