package com.wikantik.pressroom.ui.core.security.sso;

import java.util.Map;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.mock.web.MockHttpSession;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;

/** Spec criterion 7 and Review Focus 2: the callback comes from the Absolute URL, never the request. */
class PressroomAuthorizationRequestResolverTest {

    private final WebloggerProvider provider = mock(WebloggerProvider.class);
    private final Weblogger weblogger = mock(Weblogger.class);

    @BeforeEach
    void bootstrapped() {
        when(provider.isBootstrapped()).thenReturn(true);
        when(provider.getWeblogger()).thenReturn(weblogger);
    }

    private PressroomAuthorizationRequestResolver resolver(Supplier<String> absoluteUrl) {
        return resolver(absoluteUrl, SsoTestRegistrations.present());
    }

    private PressroomAuthorizationRequestResolver resolver(Supplier<String> absoluteUrl,
            ClientRegistrationRepository repo) {
        return new PressroomAuthorizationRequestResolver(repo, absoluteUrl, provider);
    }

    private static MockHttpServletRequest authorize() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/pressroom-ui/sso/authorize/oidc");
        req.setServerName("blog-host.lan");          // a host the provider would refuse
        req.setServerPort(8080);
        return req;
    }

    @ParameterizedTest
    @CsvSource(value = {
        "https://blog.example|https://blog.example/pressroom-ui/sso/callback",
        "https://blog.example/|https://blog.example/pressroom-ui/sso/callback",
        "https://blog.example//|https://blog.example/pressroom-ui/sso/callback",
        "http://localhost:8080/pressroom|http://localhost:8080/pressroom/pressroom-ui/sso/callback",
        "http://localhost:8080/pressroom/|http://localhost:8080/pressroom/pressroom-ui/sso/callback"}, delimiter = '|')
    void trailingSlashIsNotDoubled(String absolute, String expectedCallback) {
        OAuth2AuthorizationRequest r = resolver(() -> absolute).resolve(authorize());
        assertNotNull(r);
        assertEquals(expectedCallback, r.getRedirectUri());
        assertNotNull(r.getAttributes().get(PkceParameterNames.CODE_VERIFIER),
                "PKCE for a confidential client");
        assertNotNull(r.getAttributes().get(OidcParameterNames.NONCE));
        assertNotNull(r.getState());
        assertEquals(Set.of("openid", "profile", "email"), r.getScopes());
    }

    @Test
    void underAContextPathTheAuthorizationEndpointStillMatches() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/pressroom/pressroom-ui/sso/authorize/oidc");
        req.setContextPath("/pressroom");
        OAuth2AuthorizationRequest r = resolver(() -> "https://blog.example/pressroom").resolve(req);
        assertNotNull(r);
        assertEquals("https://blog.example/pressroom/pressroom-ui/sso/callback", r.getRedirectUri());
    }

    @Test
    void noAbsoluteUrlResolvesNothing() {
        for (String absolute : new String[] {"", "  ", null}) {
            AtomicInteger lookups = new AtomicInteger();
            ClientRegistrationRepository repo = id -> {
                lookups.incrementAndGet();
                return SsoTestRegistrations.registration();
            };
            assertNull(resolver(() -> absolute, repo).resolve(authorize()),
                    "no redirect to a provider without a configured callback");
            assertEquals(0, lookups.get(), "and no discovery either");
        }
        verify(weblogger, never()).release();
    }

    @Test
    void ordinaryRequestsNeverReadTheAbsoluteUrl() {
        AtomicInteger reads = new AtomicInteger();
        PressroomAuthorizationRequestResolver resolver = resolver(() -> {
            reads.incrementAndGet();
            return "https://blog.example";
        });
        assertNull(resolver.resolve(new MockHttpServletRequest("GET", "/pressroom-ui/login.rol")));
        assertNull(resolver.resolve(new MockHttpServletRequest("GET", "/blog/entry/x")));
        assertEquals(0, reads.get(), "this resolver runs on every request through the UI chain");
        verify(weblogger, never()).release();
    }

    /** On null the redirect filter continues the chain, and {@code PersistenceSessionFilter} releases. */
    @Test
    void resolvingNothingLeavesTheReleaseToTheRestOfTheChain() {
        assertNull(resolver(() -> "").resolve(authorize()));
        verify(weblogger, never()).release();
    }

    @Test
    void releasesThePersistenceSessionExactlyOnceOnTheAuthorizationEndpoint() {
        resolver(() -> "https://blog.example").resolve(authorize());
        verify(weblogger, times(1)).release();
    }

    /**
     * Exactly once on every path: on a throw the redirect filter hands the request
     * to {@link SsoFailureHandler}, which releases; releasing here as well would
     * release twice (a second release opens and closes a fresh EntityManager).
     */
    @Test
    void aThrowingSupplierLeavesTheReleaseToTheFailureHandler() {
        PressroomAuthorizationRequestResolver resolver = resolver(() -> {
            throw new IllegalStateException("store down");
        });
        assertThrows(IllegalStateException.class, () -> resolver.resolve(authorize()));
        verify(weblogger, never()).release();
    }

    @Test
    void anUnknownRegistrationLeavesTheReleaseToTheFailureHandler() {
        PressroomAuthorizationRequestResolver resolver = resolver(() -> "https://blog.example", id -> null);
        assertThrows(RuntimeException.class, () -> resolver.resolve(authorize()));
        verify(weblogger, never()).release();
    }

    @Test
    void beforeBootstrapThereIsNothingToRelease() {
        when(provider.isBootstrapped()).thenReturn(false);
        assertNotNull(resolver(() -> "https://blog.example").resolve(authorize()));
        verify(provider, never()).getWeblogger();
    }

    @Test
    void resolvingByRegistrationIdAlsoUsesTheConfiguredCallback() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/anything");
        OAuth2AuthorizationRequest r = resolver(() -> "https://blog.example/").resolve(req, "oidc");
        assertNotNull(r);
        assertEquals("https://blog.example/pressroom-ui/sso/callback", r.getRedirectUri());
        verify(weblogger, times(1)).release();
        assertNull(resolver(() -> "").resolve(req, "oidc"));
        verify(weblogger, times(1)).release();
    }

    private OAuth2AuthorizationRequest sentTo(String registrationId, String publicHint, boolean staffOn) {
        return new PressroomAuthorizationRequestResolver(SsoTestRegistrations.both(), () -> "https://blog.example",
                provider, publicHint, staffOn)
                .resolve(new MockHttpServletRequest("GET", "/pressroom-ui/sso/authorize/" + registrationId));
    }

    @Test
    void theStaffRequestCarriesTheHintPkceStateAndNonce() {
        OAuth2AuthorizationRequest staff = sentTo("internal", "", true);

        String uri = staff.getAuthorizationRequestUri();
        assertTrue(uri.contains("kc_idp_hint=google"), uri);
        assertTrue(uri.contains("code_challenge_method=S256"), uri);
        assertNotNull(staff.getState());
        assertNotNull(staff.getAttributes().get(OidcParameterNames.NONCE));
        assertEquals("https://blog.example/pressroom-ui/sso/internal/callback", staff.getRedirectUri());
        assertEquals(Set.of("openid", "profile", "email"), staff.getScopes());
        verify(weblogger, times(1)).release();
    }

    @Test
    void theHintIsAbsentWhenBlank() {
        assertFalse(sentTo("oidc", "", true).getAuthorizationRequestUri().contains("kc_idp_hint"));

        String hinted = sentTo("oidc", "google", true).getAuthorizationRequestUri();
        assertTrue(hinted.contains("kc_idp_hint=google") && hinted.contains("code_challenge="), hinted);
    }

    @Test
    void withTheStaffSignInOffItsAuthorizePathResolvesNothing() {
        assertNull(sentTo("internal", "", false));
        verify(weblogger, never()).release();
    }

    /** The first request made for a ceremony is its own; no later one takes its place. */
    @Test
    void theCeremonyIsTiedToTheFirstRequestMadeForIt() {
        MockHttpSession session = new MockHttpSession();
        SsoCeremony unlock = new SsoCeremony(SsoCeremony.Kind.UNLOCK, "jake", "/a");
        session.setAttribute(SsoCeremony.SESSION_ATTRIBUTE, unlock);

        authorize(session, "oidc");
        assertEquals(unlock, session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE), "not a request to the staff realm");

        SsoCeremony tied = unlock.sentWith(authorize(session, "internal").getState());
        assertEquals(tied, session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE));

        authorize(session, "internal");
        assertEquals(tied, session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE));
    }

    /** Which of the two was decided at the start; the browser's choice of address does not change it. */
    @Test
    void connectingIsTiedToARequestToItsOwnRealmOnly() {
        for (String realm : new String[] {"oidc", "internal"}) {
            MockHttpSession session = new MockHttpSession();
            SsoCeremony connecting = SsoCeremony.connect(realm, "jake", "/a");
            session.setAttribute(SsoCeremony.SESSION_ATTRIBUTE, connecting);
            authorize(session, "oidc".equals(realm) ? "internal" : "oidc");
            assertEquals(connecting, session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE));
            String state = authorize(session, realm).getState();
            assertEquals(connecting.sentWith(state), session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE));
        }
    }

    @Test
    void onlyConnectingAsksForAFreshSignIn() {
        for (String realm : new String[] {"oidc", "internal"}) {
            MockHttpSession session = new MockHttpSession();
            Map<String, Object> ordinary = authorize(session, realm).getAdditionalParameters();
            assertFalse(ordinary.containsKey("prompt") || ordinary.containsKey("max_age"), realm);
            session.setAttribute(SsoCeremony.SESSION_ATTRIBUTE,
                    new SsoCeremony(SsoCeremony.Kind.UNLOCK, "jake", "/a"));
            assertFalse(authorize(session, realm).getAdditionalParameters().containsKey("prompt"), realm);

            session.setAttribute(SsoCeremony.SESSION_ATTRIBUTE, SsoCeremony.connect(realm, "jake", "/a"));
            OAuth2AuthorizationRequest sent = authorize(session, realm);
            assertEquals("login", sent.getAdditionalParameters().get("prompt"));
            assertEquals("0", sent.getAdditionalParameters().get("max_age"));
            assertTrue(sent.getAuthorizationRequestUri().contains("prompt=login"), sent.getAuthorizationRequestUri());
            assertTrue(sent.getAdditionalParameters().containsKey("code_challenge"), "PKCE is kept");
            assertNotNull(sent.getAttribute("code_verifier"));
            assertNotNull(sent.getAttribute("nonce"));
        }
    }

    /** Google knows no {@code prompt=login} and answers it with an error page. */
    @Test
    void googleItselfIsAskedToOfferItsAccounts() {
        ClientRegistration google = ClientRegistration.withClientRegistration(SsoTestRegistrations.registration())
                .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth").build();
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SsoCeremony.SESSION_ATTRIBUTE, SsoCeremony.connect("oidc", "jake", "/a"));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom-ui/sso/authorize/oidc");
        request.setSession(session);

        Map<String, Object> sent = new PressroomAuthorizationRequestResolver(id -> google,
                () -> "https://blog.example", provider, "", true).resolve(request).getAdditionalParameters();

        assertEquals("select_account", sent.get("prompt"));
        assertFalse(sent.containsKey("max_age"));
    }

    /** Once, and of the public provider only: the staff realm asks by its own rules. */
    @Test
    void afterARefusalTheNextPublicSignInAsksWhoIsThere() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(PressroomAuthorizationRequestResolver.ASK_WHO, true);

        assertFalse(authorize(session, "internal").getAdditionalParameters().containsKey("prompt"));
        OAuth2AuthorizationRequest sent = authorize(session, "oidc");
        assertEquals("login", sent.getAdditionalParameters().get("prompt"));
        assertTrue(sent.getAuthorizationRequestUri().contains("prompt=login"), sent.getAuthorizationRequestUri());
        assertFalse(sent.getAdditionalParameters().containsKey("max_age"), "not a ceremony that must be fresh");
        assertNull(sent.getAttribute(PressroomAuthorizationRequestResolver.CONNECTING), "it does sign in");
        assertTrue(sent.getAdditionalParameters().containsKey("code_challenge"), "PKCE is kept");
        assertFalse(authorize(session, "oidc").getAdditionalParameters().containsKey("prompt"));
    }

    @Test
    void afterARefusalGoogleItselfOffersItsAccounts() {
        ClientRegistration google = ClientRegistration.withClientRegistration(SsoTestRegistrations.registration())
                .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth").build();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom-ui/sso/authorize/oidc");
        request.getSession().setAttribute(PressroomAuthorizationRequestResolver.ASK_WHO, true);

        assertEquals("select_account", new PressroomAuthorizationRequestResolver(id -> google,
                () -> "https://blog.example", provider, "", false).resolve(request).getAdditionalParameters().get("prompt"));
    }

    private OAuth2AuthorizationRequest authorize(MockHttpSession session, String realm) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom-ui/sso/authorize/" + realm);
        request.setSession(session);
        return new PressroomAuthorizationRequestResolver(SsoTestRegistrations.both(), () -> "https://blog.example",
                provider, "", true).resolve(request);
    }
}
