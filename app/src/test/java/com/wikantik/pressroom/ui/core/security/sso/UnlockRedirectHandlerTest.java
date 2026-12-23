package com.wikantik.pressroom.ui.core.security.sso;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.business.sso.SsoIdentityStore;
import com.wikantik.pressroom.business.sso.SsoIdentityStore.SsoIdentity;
import com.wikantik.pressroom.pojos.User;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which refusals go to the unlock, and which straight to the explanation. */
class UnlockRedirectHandlerTest {

    private static final String NAME = "jake";
    private static final String LOCKED = "/pressroom/pressroom-ui/admin-locked.rol?reason=";
    private static final String BACK = "&return=%2Fpressroom%2Fpressroom-ui%2Fapp%2Fx%3Fa%3D1%26b%3D%252F";

    private final MockWeblogger tier = MockWeblogger.create();
    private final WebloggerProvider provider = mock(WebloggerProvider.class);
    private final SsoIdentityStore identities = mock(SsoIdentityStore.class);
    private final MockHttpServletRequest request =
            new MockHttpServletRequest("GET", "/pressroom/pressroom-ui/app/x");

    @BeforeEach
    void aConnectedAdministratorOpensAPage() throws Exception {
        when(provider.isBootstrapped()).thenReturn(true);
        when(provider.getWeblogger()).thenReturn(tier.weblogger());
        User user = new User();
        user.setId("u1");
        user.setUserName(NAME);
        when(tier.userManager().getUserByUserName(NAME, null)).thenReturn(user);
        when(identities.of("u1")).thenReturn(List.of(new SsoIdentity(SsoTestRegistrations.STAFF_PROVIDER, "s1")));
        request.setContextPath("/pressroom");
        request.setQueryString("a=1&b=%2F");
        request.addHeader("Accept", "text/html,application/xhtml+xml");
        signedIn(SsoSessions.limited(NAME));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void signedIn(Authentication auth) {
        SecurityContextHolder.setContext(new SecurityContextImpl(auth));
    }

    private MockHttpServletResponse refused(boolean staffOn) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        handler(staffOn).handle(request, response, new AccessDeniedException("no"));
        return response;
    }

    private UnlockRedirectHandler handler(boolean staffOn) {
        return new UnlockRedirectHandler(new StaffSignIns(
                new SsoSettings(staffOn ? "id" : "", "s", SsoTestRegistrations.STAFF_PROVIDER, ""), provider,
                () -> identities), provider);
    }

    private void assertAsToday(MockHttpServletResponse response) {
        assertEquals(403, response.getStatus());
        assertNull(response.getRedirectedUrl());
        verify(tier.weblogger(), never()).release();
    }

    @Test
    void aLimitedSessionOpeningAPageStartsTheUnlock() throws Exception {
        assertEquals("/pressroom/pressroom-ui/sso/start?via=staff" + BACK, refused(true).getRedirectedUrl());
        verify(tier.weblogger(), times(1)).release();
    }

    @Test
    void withTheStaffSignInOffItSaysUnavailable() throws Exception {
        assertEquals(LOCKED + "unavailable" + BACK, refused(false).getRedirectedUrl());
    }

    @Test
    void anUnconnectedAccountIsToldSo() throws Exception {
        when(identities.of("u1")).thenReturn(List.of(new SsoIdentity(ReaderClaims.GOOGLE_ISSUER, "g1")));
        assertEquals(LOCKED + "not_connected" + BACK, refused(true).getRedirectedUrl());

        when(tier.userManager().getUserByUserName(NAME, null)).thenReturn(null);
        assertEquals(LOCKED + "not_connected" + BACK, refused(true).getRedirectedUrl());
    }

    /** The session may be limited because the store is down: starting the unlock could only come back here. */
    @Test
    void aStoreThatCannotAnswerSaysUnavailable() throws Exception {
        when(identities.of("u1")).thenThrow(new WebloggerException("down"));
        assertEquals(LOCKED + "unavailable" + BACK, refused(true).getRedirectedUrl());

        when(provider.isBootstrapped()).thenReturn(false);
        when(provider.getWeblogger()).thenThrow(new IllegalStateException("not bootstrapped"));
        assertEquals(LOCKED + "unavailable" + BACK, refused(true).getRedirectedUrl());
    }

    @Test
    void anyOtherRefusalIsAsToday() throws Exception {
        signedIn(SsoSessions.publicSignIn(NAME, "reader"));
        assertAsToday(refused(true));
    }

    @Test
    void onlyAGetForAPageGoesToTheUnlock() throws Exception {
        request.setMethod("POST");
        assertAsToday(refused(true));

        request.setMethod("GET");
        request.removeHeader("Accept");
        assertAsToday(refused(true));

        request.addHeader("Accept", "*/*");
        assertAsToday(refused(true));
    }

    /** From MVC the request still passes PersistenceSessionFilter, which releases. */
    @Test
    void askedByTheInterceptorItAnswersTheSameAndReleasesNothing() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertTrue(handler(true).redirect(request, response));
        assertEquals("/pressroom/pressroom-ui/sso/start?via=staff" + BACK, response.getRedirectedUrl());

        signedIn(SsoSessions.publicSignIn(NAME, "reader"));
        assertFalse(handler(true).redirect(request, new MockHttpServletResponse()));
        verify(tier.weblogger(), never()).release();
    }

    // ------------------------------------------------------------------ several pages at once

    private MockHttpServletResponse refusedAt(SsoTestClock clock) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new UnlockRedirectHandler(new StaffSignIns(new SsoSettings("id", "s", SsoTestRegistrations.STAFF_PROVIDER, ""),
                provider, () -> identities), provider, clock).handle(request, response, new AccessDeniedException("no"));
        return response;
    }

    /** A browser that opens its tabs again sends them all here; the realm finishes one round trip and spoils the rest. */
    @Test
    void whileOnePageUnlocksTheOthersWait() throws Exception {
        SsoTestClock clock = new SsoTestClock();
        request.setSession(new MockHttpSession());

        assertEquals("/pressroom/pressroom-ui/sso/start?via=staff" + BACK, refusedAt(clock).getRedirectedUrl());
        assertEquals(LOCKED + "waiting" + BACK, refusedAt(clock).getRedirectedUrl());

        UnlockTurn.end(request.getSession());
        assertEquals("/pressroom/pressroom-ui/sso/start?via=staff" + BACK, refusedAt(clock).getRedirectedUrl());
    }

    /** One that was given up (a closed tab, a person stuck at the realm) holds the others for three minutes, no longer. */
    @Test
    void anUnlockGivenUpHoldsTheOthersForThreeMinutes() throws Exception {
        SsoTestClock clock = new SsoTestClock();
        request.setSession(new MockHttpSession());
        refusedAt(clock);

        clock.pass(Duration.ofSeconds(179));
        assertFalse(UnlockTurn.take(request.getSession(), clock.instant(), "/other"));
        clock.pass(Duration.ofSeconds(1));
        assertTrue(UnlockTurn.take(request.getSession(), clock.instant(), "/other"));
        assertFalse(UnlockTurn.take(request.getSession(), clock.instant(), "/third"));
    }

    /**
     * Stopped on the realm's own page, which does not lead back, a person opens the same page again: they are not told
     * to wait for themselves. The same page in two tabs at one moment still takes turns.
     */
    @Test
    void thePageThatHasTheTurnMayStartAgain() throws Exception {
        SsoTestClock clock = new SsoTestClock();
        request.setSession(new MockHttpSession());
        refusedAt(clock);
        assertEquals(LOCKED + "waiting" + BACK, refusedAt(clock).getRedirectedUrl());

        clock.pass(Duration.ofSeconds(2));
        assertFalse(UnlockTurn.take(request.getSession(), clock.instant(), "/other"));
        assertEquals("/pressroom/pressroom-ui/sso/start?via=staff" + BACK, refusedAt(clock).getRedirectedUrl());
    }

    @Test
    void ofManyPagesAtTheSameMomentOneUnlocks() throws Exception {
        MockHttpSession session = new MockHttpSession();
        Instant now = Instant.parse("2026-12-22T12:00:00Z");
        try (ExecutorService tabs = Executors.newFixedThreadPool(16)) {
            List<Callable<Boolean>> all = new ArrayList<>();
            for (int i = 0; i < 64; i++) {
                all.add(() -> UnlockTurn.take(session, now, "/other"));
            }
            int taken = 0;
            for (Future<Boolean> one : tabs.invokeAll(all)) {
                taken += one.get() ? 1 : 0;
            }
            assertEquals(1, taken);
        }
    }
}
