package com.wikantik.pressroom.ui.core.security.sso;

import java.time.Clock;
import java.util.List;

import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.pojos.User;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The rule applied to a request of the UI chain, and to that request only. */
class SessionRightsFilterTest {

    private static final String NAME = "jake";

    private final MockWeblogger tier = MockWeblogger.create();
    private final WebloggerProvider provider = mock(WebloggerProvider.class);
    private final MockHttpSession session = new MockHttpSession();
    private final SessionRightsFilter filter =
            new SessionRightsFilter(new SessionRights(provider, SsoSessions.STAFF_REALM, Clock.systemUTC()));

    @BeforeEach
    void tierIsUp() throws Exception {
        when(provider.isBootstrapped()).thenReturn(true);
        when(provider.getWeblogger()).thenReturn(tier.weblogger());
        User user = new User();
        user.setUserName(NAME);
        when(tier.userManager().getUserByUserName(NAME, null)).thenReturn(user);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    /** What the rest of the chain sees when the session holds {@code stored}, whose own context is current. */
    private Authentication seenWith(Authentication stored) throws Exception {
        SecurityContext context = new SecurityContextImpl(stored);
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        SecurityContextHolder.setContext(context);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom-ui/app.rol");
        request.setSession(session);
        Authentication[] seen = new Authentication[1];
        FilterChain chain = (req, res) -> seen[0] = SecurityContextHolder.getContext().getAuthentication();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        return seen[0];
    }

    private Authentication saved() {
        return ((SecurityContext) session.getAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)).getAuthentication();
    }

    /** The session's context object is the one the request holds, so changing it in place would save the change. */
    @Test
    void theStoredSignInIsNotReplaced() throws Exception {
        when(tier.userManager().getRoles(any(User.class))).thenReturn(List.of("admin"));
        Authentication stored = SsoSessions.publicSignIn(NAME, "admin");

        assertTrue(SessionRights.isLimited(seenWith(stored)), "the request is limited");

        assertSame(stored, saved(), "the session still holds the sign-in");
    }

    @Test
    void anUnlockedRequestCarriesTheCurrentRolesAndTheSessionKeepsTheSignIn() throws Exception {
        when(tier.userManager().getRoles(any(User.class))).thenReturn(List.of("admin"));
        when(tier.userManager().ssoIdentityConnectedAt(any(), any(), any())).thenReturn(java.util.Optional.of(7L));
        session.setAttribute(SsoUnlock.SESSION_ATTRIBUTE,
                new SsoUnlock(NAME, java.time.Instant.now(), "s", "staff-1", 7L));
        Authentication stored = SsoSessions.publicSignIn(NAME, "reader");

        assertEquals("admin", seenWith(stored).getAuthorities().iterator().next().getAuthority());

        assertSame(stored, saved());
    }

    /** Signed in as a reader, made administrator since: the limited token equals the stored one and still replaces it. */
    @Test
    void aReaderMadeAdministratorIsLimitedThoughTheTwoTokensCompareEqual() throws Exception {
        when(tier.userManager().getRoles(any(User.class))).thenReturn(List.of("reader", "admin"));

        assertTrue(SessionRights.isLimited(seenWith(SsoSessions.publicSignIn(NAME, "reader"))));
    }

    @Test
    void aSignInTheRuleLeavesAloneIsPassedOnAsItIs() throws Exception {
        when(tier.userManager().getRoles(any(User.class))).thenReturn(List.of("editor"));
        Authentication stored = SsoSessions.publicSignIn(NAME, "editor");

        assertSame(stored, seenWith(stored));
    }

    @Test
    void aRequestWithNoSessionStaysAnonymousAndGetsNone() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
        FilterChain chain = (req, res) -> assertNull(SecurityContextHolder.getContext().getAuthentication());
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertNull(request.getSession(false));
    }
}
