package com.wikantik.pressroom.ui.core.security.sso;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jakarta.servlet.http.HttpSession;
import org.apache.logging.log4j.Level;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

/** Spec flow step 6, "Errors", "Logging" and criterion 32. */
class SsoHandlersTest {

    private final WebloggerProvider provider = mock(WebloggerProvider.class);
    private final Weblogger weblogger = mock(Weblogger.class);
    private final SsoSessionIndex sessions = new SsoSessionIndex(Clock.systemUTC());

    @BeforeEach
    void bootstrapped() {
        when(provider.isBootstrapped()).thenReturn(true);
        when(provider.getWeblogger()).thenReturn(weblogger);
    }

    private static MockHttpServletRequest callback(String ctx, String storedReturn) {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", ctx + "/pressroom-ui/sso/callback");
        req.setContextPath(ctx);
        MockHttpSession session = new MockHttpSession();
        if (storedReturn != null) {
            session.setAttribute(ReturnPaths.SESSION_ATTRIBUTE, storedReturn);
        }
        req.setSession(session);
        return req;
    }

    static Authentication reader(String userName, boolean newAccount) {
        OidcIdToken idToken = new OidcIdToken("id-token-value", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("iss", "https://accounts.google.com", "sub", "subject-1", "email", "jo@example.com"));
        PressroomOidcUser user = new PressroomOidcUser(new DefaultOidcUser(List.of(), idToken), userName,
                List.of(new SimpleGrantedAuthority("reader")), newAccount);
        return new OAuth2AuthenticationToken(user, user.getAuthorities(), SsoSettings.PUBLIC_ID);
    }

    // ------------------------------------------------------------- success

    @Test
    void successRedirectsToTheStoredReturnPathAndClearsIt() throws Exception {
        try (SsoLogCapture log = SsoLogCapture.start()) {
            MockHttpServletRequest req = callback("/pressroom", "/pressroom/blog/");
            MockHttpServletResponse res = new MockHttpServletResponse();
            new SsoSuccessHandler(provider, sessions).onAuthenticationSuccess(req, res, reader("reader-abcdefghij", true));

            assertEquals("/pressroom/blog/", res.getRedirectedUrl());
            assertNull(req.getSession().getAttribute(ReturnPaths.SESSION_ATTRIBUTE));
            List<String> infos = log.lines(Level.INFO);
            assertEquals(1, infos.size(), infos.toString());
            assertTrue(infos.get(0).contains("reader-abcdefghij"), infos.get(0));
            assertTrue(infos.get(0).contains("new"), infos.get(0));
            assertFalse(infos.get(0).contains("jo@example.com"), "never the email");
            assertFalse(infos.get(0).contains("id-token-value"), "never the ID token");
        }
    }

    @Test
    void anExistingAccountIsLoggedAsExisting() throws Exception {
        try (SsoLogCapture log = SsoLogCapture.start()) {
            new SsoSuccessHandler(provider, sessions).onAuthenticationSuccess(callback("", "/blog/"),
                    new MockHttpServletResponse(), reader("reader-0123456789", false));
            assertTrue(log.lines(Level.INFO).get(0).contains("existing"), log.lines(Level.INFO).toString());
        }
    }

    @Test
    void aPrincipalThatIsNotAPressroomReaderIsLoggedAsExisting() throws Exception {
        try (SsoLogCapture log = SsoLogCapture.start()) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            new SsoSuccessHandler(provider, sessions).onAuthenticationSuccess(callback("", null), res,
                    new TestingAuthenticationToken("someone", null));
            assertEquals("/", res.getRedirectedUrl());
            assertTrue(log.lines(Level.INFO).get(0).contains("existing"));
        }
    }

    @Test
    void successWithoutAStoredPathGoesToTheSiteRoot() throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        new SsoSuccessHandler(provider, sessions).onAuthenticationSuccess(callback("/pressroom", null), res,
                reader("reader-abcdefghij", false));
        assertEquals("/pressroom/", res.getRedirectedUrl());
    }

    @Test
    void successWithoutASessionGoesToTheSiteRoot() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/pressroom/pressroom-ui/sso/callback");
        req.setContextPath("/pressroom");
        MockHttpServletResponse res = new MockHttpServletResponse();
        new SsoSuccessHandler(provider, sessions).onAuthenticationSuccess(req, res, reader("reader-abcdefghij", false));
        assertEquals("/pressroom/", res.getRedirectedUrl());
    }

    @Test
    void aStoredPathIsCheckedAgainBeforeItIsFollowed() throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        new SsoSuccessHandler(provider, sessions).onAuthenticationSuccess(callback("/pressroom", "https://evil.example/"), res,
                reader("reader-abcdefghij", false));
        assertEquals("/pressroom/", res.getRedirectedUrl());
    }

    @Test
    void aSignInIsFoundByWhatItsProviderCallsIt() throws Exception {
        MockHttpServletRequest req = callback("", null);
        new SsoSuccessHandler(provider, sessions).onAuthenticationSuccess(req, new MockHttpServletResponse(),
                reader("reader-abcdefghij", false));

        assertEquals(Set.of(req.getSession()), sessions.find(signedOutThere(5)));
    }

    /** The provider's word that this person signed out there, so many seconds from now. */
    private static LogoutTokens.Logout signedOutThere(int seconds) {
        return new LogoutTokens.Logout("https://accounts.google.com", "subject-1", null, Instant.now().plusSeconds(seconds));
    }

    /** Its call came while the code was being exchanged, so there was no session to end yet. */
    @Test
    void aReaderSignedOutThereMeanwhileIsNotSignedInHere() throws Exception {
        sessions.signedOut(signedOutThere(5));
        MockHttpServletRequest req = callback("/pressroom", "/pressroom/blog/");
        MockHttpSession session = (MockHttpSession) req.getSession();
        MockHttpServletResponse res = new MockHttpServletResponse();
        Authentication reader = reader("reader-abcdefghij", false);
        SecurityContextHolder.getContext().setAuthentication(reader);

        new SsoSuccessHandler(provider, sessions).onAuthenticationSuccess(req, res, reader);

        assertTrue(session.isInvalid());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals(SsoPaths.loginError("/pressroom", SsoPaths.ERROR_FAILED), res.getRedirectedUrl());
        verify(weblogger).release();
    }

    /** The call itself ended the session, between being noticed here and being acted on. */
    @Test
    void aSessionThatCallHasJustEndedStillLeadsToTheLoginPage() throws Exception {
        SsoSessionIndex overtaken = new SsoSessionIndex(Clock.systemUTC()) {
            @Override
            boolean register(HttpSession session, OidcIdToken idToken) {
                session.invalidate();
                return true;
            }
        };
        MockHttpServletResponse res = new MockHttpServletResponse();

        new SsoSuccessHandler(provider, overtaken).onAuthenticationSuccess(callback("/pressroom", null), res,
                reader("reader-abcdefghij", false));

        assertEquals(SsoPaths.loginError("/pressroom", SsoPaths.ERROR_FAILED), res.getRedirectedUrl());
    }

    @Test
    void aReaderWhoSignedInAgainAfterThatIsSignedIn() throws Exception {
        sessions.signedOut(signedOutThere(-5));
        MockHttpServletRequest req = callback("", null);
        MockHttpServletResponse res = new MockHttpServletResponse();

        new SsoSuccessHandler(provider, sessions).onAuthenticationSuccess(req, res, reader("reader-abcdefghij", false));

        assertFalse(((MockHttpSession) req.getSession()).isInvalid());
        assertEquals("/", res.getRedirectedUrl());
    }

    // ------------------------------------------------------------- failure

    @ParameterizedTest
    @CsvSource({"sso_refused,refused", "sso_failed,failed", "authorization_request_not_found,failed",
                "invalid_request,failed", "invalid_token_response,failed", "access_denied,failed"})
    void failureMapsTheOAuth2ErrorToALoginCode(String oauthError, String code) throws Exception {
        try (SsoLogCapture log = SsoLogCapture.start()) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            OAuth2AuthenticationException ex = new OAuth2AuthenticationException(
                    new OAuth2Error(oauthError, "provider description jo@example.com", null),
                    "message carrying a token abc.def.ghi");
            new SsoFailureHandler(provider).onAuthenticationFailure(callback("/pressroom", null), res, ex);

            assertEquals("/pressroom/pressroom-ui/login.rol?sso=" + code, res.getRedirectedUrl());
            List<String> warns = log.lines(Level.WARN);
            assertEquals(1, warns.size(), warns.toString());
            assertTrue(warns.get(0).contains(code), warns.get(0));
            assertTrue(warns.get(0).contains(oauthError), warns.get(0));
            assertFalse(warns.get(0).contains("jo@example.com"), "never the provider's description");
            assertFalse(warns.get(0).contains("abc.def.ghi"), "never the exception's message");
            assertFalse(log.anyThrowable(), "never the exception itself");
        }
    }

    @Test
    void aNonOAuth2FailureMapsToFailed() throws Exception {
        try (SsoLogCapture log = SsoLogCapture.start()) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            new SsoFailureHandler(provider).onAuthenticationFailure(callback("", null), res,
                    new BadCredentialsException("secret detail"));
            assertEquals("/pressroom-ui/login.rol?sso=failed", res.getRedirectedUrl());
            assertFalse(log.lines(Level.WARN).get(0).contains("secret detail"));
        }
    }

    /**
     * Spec, Logging: the code and the reason. Pressroom's own refusal reason travels
     * as the cause and is logged; the OAuth2 description is not, because whoever
     * holds a valid state can set it through {@code error_description}.
     */
    @Test
    void aRefusalLogsPressroomsReasonButNeverTheDescription() throws Exception {
        try (SsoLogCapture log = SsoLogCapture.start()) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            OAuth2AuthenticationException ex = new OAuth2AuthenticationException(
                    new OAuth2Error(ReaderOidcUserService.REFUSED, "provider-set description jo@example.com", null),
                    "message jo@example.com", new ReaderSignInRefused("account disabled"));
            new SsoFailureHandler(provider).onAuthenticationFailure(callback("", null), res, ex);

            assertEquals("/pressroom-ui/login.rol?sso=refused", res.getRedirectedUrl());
            String warn = log.lines(Level.WARN).get(0);
            assertTrue(warn.contains("refused"), warn);
            assertTrue(warn.contains("account disabled"), warn);
            assertFalse(warn.contains("provider-set"), "never the OAuth2 description: " + warn);
            assertFalse(warn.contains("jo@example.com"), warn);
            assertFalse(log.anyThrowable(), "never the exception itself");
        }
    }

    /**
     * An unexpected failure in the account store must still be visible, but an
     * exception's message can carry an email (an SQL error echoing a row), so
     * only the cause chain's class names are logged.
     */
    @Test
    void aStoreFailureNamesItsCauseClassesButNoMessages() throws Exception {
        try (SsoLogCapture log = SsoLogCapture.start()) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            AuthenticationServiceException ex = new AuthenticationServiceException("reader sign-in failed",
                    new IllegalStateException("duplicate key (email)=(jo@example.com)"));
            new SsoFailureHandler(provider).onAuthenticationFailure(callback("", null), res, ex);

            assertEquals("/pressroom-ui/login.rol?sso=failed", res.getRedirectedUrl());
            String warn = log.lines(Level.WARN).get(0);
            assertTrue(warn.contains("AuthenticationServiceException<-IllegalStateException"), warn);
            assertFalse(warn.contains("jo@example.com"), warn);
            assertFalse(warn.contains("reader sign-in failed"), warn);
            assertFalse(log.anyThrowable(), "never the exception itself");
        }
    }

    @Test
    void anOAuth2FailureWithACauseNamesTheCauseClassesAfterTheErrorCode() throws Exception {
        try (SsoLogCapture log = SsoLogCapture.start()) {
            OAuth2AuthenticationException ex = new OAuth2AuthenticationException(
                    new OAuth2Error(ReaderOidcUserService.FAILED), "reader account store failed",
                    new WebloggerException("lookup failed for jo@example.com", new IllegalStateException("x")));
            new SsoFailureHandler(provider).onAuthenticationFailure(callback("", null),
                    new MockHttpServletResponse(), ex);

            String warn = log.lines(Level.WARN).get(0);
            assertTrue(warn.contains("sso_failed<-WebloggerException<-IllegalStateException"), warn);
            assertFalse(warn.contains("jo@example.com"), warn);
        }
    }

    /** A separate thread, so a regressed guard fails here rather than hanging the build. */
    @Test
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void aCyclicCauseChainStillEnds() throws Exception {
        IllegalStateException first = new IllegalStateException("a");
        IllegalArgumentException second = new IllegalArgumentException("b");
        first.initCause(second);
        second.initCause(first);
        try (SsoLogCapture log = SsoLogCapture.start()) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            new SsoFailureHandler(provider).onAuthenticationFailure(callback("", null), res,
                    new AuthenticationServiceException("x", first));
            assertEquals("/pressroom-ui/login.rol?sso=failed", res.getRedirectedUrl());
            assertTrue(log.lines(Level.WARN).get(0).length() < 400, log.lines(Level.WARN).get(0));
        }
    }

    @Test
    void aHostileErrorCodeCannotForgeALogLine() throws Exception {
        try (SsoLogCapture log = SsoLogCapture.start()) {
            OAuth2AuthenticationException ex = new OAuth2AuthenticationException(
                    new OAuth2Error("x\r\nINFO Reader admin signed in" + "y".repeat(200)));
            new SsoFailureHandler(provider).onAuthenticationFailure(callback("", null),
                    new MockHttpServletResponse(), ex);
            String warn = log.lines(Level.WARN).get(0);
            assertFalse(warn.contains("\n") || warn.contains("\r"), warn);
            assertFalse(warn.contains(" admin "), warn);
            assertTrue(warn.length() < 200, "the error code is cut short: " + warn);
        }
    }

    // ------------------------------------------------- persistence session

    @Test
    void bothHandlersReleaseThePersistenceSessionExactlyOnce() throws Exception {
        new SsoSuccessHandler(provider, sessions).onAuthenticationSuccess(callback("", "/blog/"),
                new MockHttpServletResponse(), reader("reader-abcdefghij", false));
        verify(weblogger, times(1)).release();

        new SsoFailureHandler(provider).onAuthenticationFailure(callback("", null),
                new MockHttpServletResponse(), new BadCredentialsException("x"));
        verify(weblogger, times(2)).release();
    }

    @Test
    void bothHandlersReleaseExactlyOnceEvenWhenTheRedirectThrows() {
        MockHttpServletResponse broken = new MockHttpServletResponse() {
            @Override
            public void sendRedirect(String url) throws IOException {
                throw new IOException("client went away");
            }
        };
        assertThrows(IOException.class, () -> new SsoSuccessHandler(provider, sessions)
                .onAuthenticationSuccess(callback("", "/blog/"), broken, reader("reader-abcdefghij", false)));
        verify(weblogger, times(1)).release();

        assertThrows(IOException.class, () -> new SsoFailureHandler(provider)
                .onAuthenticationFailure(callback("", null), broken, new BadCredentialsException("x")));
        verify(weblogger, times(2)).release();
    }

    @Test
    void beforeBootstrapThereIsNothingToRelease() throws Exception {
        when(provider.isBootstrapped()).thenReturn(false);
        new SsoSuccessHandler(provider, sessions).onAuthenticationSuccess(callback("", "/blog/"),
                new MockHttpServletResponse(), reader("reader-abcdefghij", false));
        new SsoFailureHandler(provider).onAuthenticationFailure(callback("", null),
                new MockHttpServletResponse(), new BadCredentialsException("x"));
        verify(provider, never()).getWeblogger();
    }

    // ------------------------------------------------------------- a sign-in overtaken by another tab's

    private static final OAuth2AuthenticationException NO_REQUEST =
            new OAuth2AuthenticationException(new OAuth2Error("authorization_request_not_found"));

    private String failed(MockHttpServletRequest req, OAuth2AuthenticationException why) throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        new SsoFailureHandler(provider).onAuthenticationFailure(req, res, why);
        return res.getRedirectedUrl();
    }

    /** Two tabs, or the Back button: the provider knows who it is by now, so asking again needs nobody. Once. */
    @Test
    void anAnswerToARequestNoLongerHeldStartsOnceMore() throws Exception {
        MockHttpServletRequest req = callback("/pressroom", "/pressroom/blog/?a=1&b=2");
        req.setParameter("code", "c");

        assertEquals("/pressroom/pressroom-ui/sso/start?return=%2Fpressroom%2Fblog%2F%3Fa%3D1%26b%3D2",
                failed(req, NO_REQUEST));
        assertEquals("/pressroom/pressroom-ui/login.rol?sso=failed", failed(req, NO_REQUEST));

        // The login page has stopped it, so what the person starts from there is a first time again.
        assertEquals("/pressroom/pressroom-ui/sso/start?return=%2Fpressroom%2Fblog%2F%3Fa%3D1%26b%3D2",
                failed(req, NO_REQUEST));

        // A sign-in that works makes the next mishap a first one again.
        new SsoSuccessHandler(provider, sessions).onAuthenticationSuccess(req, new MockHttpServletResponse(),
                reader("reader-abcdefghij", false));
        assertEquals("/pressroom/pressroom-ui/sso/start?return=%2Fpressroom%2F", failed(req, NO_REQUEST));
    }

    /** Whoever is signed in stays so: another sign-in could be a lesser one than theirs. */
    @Test
    void somebodySignedInIsSentOnInstead() throws Exception {
        MockHttpServletRequest req = callback("/pressroom", null);
        req.setParameter("code", "c");
        req.getSession().setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(new TestingAuthenticationToken("jake", null, "admin")));

        assertEquals("/pressroom/", failed(req, NO_REQUEST));
    }

    /** Without a session there is nothing to remember the first try by, so a browser that keeps no cookie would go round. */
    @Test
    void withoutASessionACodeOrThatReasonItFails() throws Exception {
        MockHttpServletRequest noSession = new MockHttpServletRequest("GET", "/pressroom-ui/sso/callback");
        noSession.setParameter("code", "c");
        assertEquals("/pressroom-ui/login.rol?sso=failed", failed(noSession, NO_REQUEST));

        assertEquals("/pressroom-ui/login.rol?sso=failed", failed(callback("", null), NO_REQUEST));

        MockHttpServletRequest other = callback("", null);
        other.setParameter("code", "c");
        assertEquals("/pressroom-ui/login.rol?sso=failed", failed(other,
                new OAuth2AuthenticationException(new OAuth2Error("invalid_token_response"))));
    }
}
