package com.wikantik.pressroom.ui.core.security.sso;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.core.GrantedAuthority;
import java.util.Optional;
import java.util.Set;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.ui.restapi.auth.Caller;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.RememberMeAuthenticationToken;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What a session may do, row by row (spec 2026-12-22-two-realm-sign-in-design,
 * "What a session may do"): a public sign-in never carries an administrator's
 * rights until the session is unlocked, and a check that cannot run limits it.
 */
class SessionRightsTest {

    private static final String STAFF_SUBJECT = "staff-1";
    /** When the database says the account was connected; only equality counts. */
    private static final long CONNECTED = 7;


    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");
    private static final String NAME = "jake";

    private final MockWeblogger tier = MockWeblogger.create();
    private final WebloggerProvider provider = mock(WebloggerProvider.class);
    private final MockHttpSession session = new MockHttpSession();
    private final SessionRights rights = new SessionRights(provider, SsoSessions.STAFF_REALM, Clock.fixed(NOW, ZoneOffset.UTC));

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

    private void accountHolds(String... roles) throws WebloggerException {
        when(tier.userManager().getRoles(any(User.class))).thenReturn(List.of(roles));
    }

    private void unlocked(String userName, Instant at) throws WebloggerException {
        staffIdentity(true);
        session.setAttribute(SsoUnlock.SESSION_ATTRIBUTE, new SsoUnlock(userName, at, "sid-1", STAFF_SUBJECT, CONNECTED));
    }

    private void staffIdentity(boolean held) throws WebloggerException {
        staffConnectedAt(held ? Optional.of(CONNECTED) : Optional.empty());
    }

    private void staffConnectedAt(Optional<Long> at) throws WebloggerException {
        when(tier.userManager().ssoIdentityConnectedAt(any(User.class), eq(SsoTestRegistrations.STAFF_PROVIDER),
                eq(STAFF_SUBJECT))).thenReturn(at);
    }

    private static Set<String> authorities(Authentication auth) {
        return AuthorityUtils.authorityListToSet(auth.getAuthorities());
    }

    private void assertLimited(Authentication original) {
        Authentication effective = rights.effective(original, session);
        assertTrue(SessionRights.isLimited(effective), effective.getClass().getName());
        assertEquals(Set.of("reader"), authorities(effective));
    }

    // ------------------------------------------------------------ the table

    @Test
    void aPasswordSignInKeepsWhatItHasAndAsksNothing() throws Exception {
        accountHolds("admin");
        Authentication form = UsernamePasswordAuthenticationToken.authenticated(
                NAME, null, AuthorityUtils.createAuthorityList("admin"));

        assertSame(form, rights.effective(form, session));
        verify(tier.userManager(), never()).getRoles(any(User.class));
    }

    @Test
    void aRememberedPasswordSignInKeepsWhatItHas() throws Exception {
        accountHolds("admin");
        Authentication remembered = new RememberMeAuthenticationToken(
                "key", NAME, AuthorityUtils.createAuthorityList("admin"));

        assertSame(remembered, rights.effective(remembered, session));
    }

    @Test
    void aPublicSignInOfAnAccountWithoutAdminIsUnchanged() throws Exception {
        for (String[] roles : new String[][] {{"reader"}, {"reader", "editor"}, {}}) {
            accountHolds(roles);
            Authentication auth = SsoSessions.publicSignIn(NAME, roles);
            assertSame(auth, rights.effective(auth, session), String.join(",", roles));
        }
    }

    @Test
    void aPublicSignInOfAnAdministratorIsLimited() throws Exception {
        accountHolds("editor", "admin");
        assertLimited(SsoSessions.publicSignIn(NAME, "editor", "admin"));
        assertTrue(SessionRights.isLimited(rights.effective(SsoSessions.publicSignIn(NAME, "admin"), null)),
                "no session, no unlock");
    }

    /** Current roles, not the ones read at sign-in: an unlock also brings what was granted since. */
    @Test
    void anUnlockedSessionCarriesTheAccountsCurrentRoles() throws Exception {
        accountHolds("admin", "editor");
        unlocked(NAME, NOW.minus(SessionRights.LIFETIME).plusMillis(1));
        OAuth2AuthenticationToken original = SsoSessions.publicSignIn(NAME, "reader");

        Authentication effective = rights.effective(original, session);

        assertFalse(SessionRights.isLimited(effective));
        assertEquals(Set.of("admin", "editor"), authorities(effective));
        assertSame(original.getPrincipal(), effective.getPrincipal());
        assertSame(original.getDetails(), effective.getDetails());
        assertTrue(effective.isAuthenticated());
        assertEquals(NAME, effective.getName());
        assertEquals(Set.of("reader"), authorities(original), "the stored sign-in is left alone");
    }

    @Test
    void anyOtherAuthenticatedTypeIsLimited() throws Exception {
        accountHolds("editor");
        assertLimited(new TestingAuthenticationToken(NAME, "x", "editor"));
    }

    /** A bare provider user's name is the provider's subject, never a Pressroom username. */
    @Test
    void aProviderTokenWithoutPressroomsPrincipalIsLimited() throws Exception {
        accountHolds("editor");
        OAuth2AuthenticationToken ours = SsoSessions.publicSignIn(NAME, "editor");
        PressroomOidcUser principal = (PressroomOidcUser) ours.getPrincipal();
        assertLimited(new OAuth2AuthenticationToken(
                new DefaultOidcUser(
                        principal.getAuthorities(), principal.getIdToken()), ours.getAuthorities(), "oidc"));
    }

    @Test
    void nobodyAnonymousAndUnauthenticatedAreLeftAlone() {
        assertNull(rights.effective(null, session));
        Authentication anonymous = new AnonymousAuthenticationToken(
                "k", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));
        assertSame(anonymous, rights.effective(anonymous, session));
        Authentication unproven = new TestingAuthenticationToken(NAME, "x");
        unproven.setAuthenticated(false);
        assertSame(unproven, rights.effective(unproven, session));
    }

    // ------------------------------------------------------------ fail closed

    @Test
    void aRoleLookupThatCannotAnswerLimitsTheSession() throws Exception {
        unlocked(NAME, NOW);
        Authentication editor = SsoSessions.publicSignIn(NAME, "editor");

        when(tier.userManager().getRoles(any(User.class))).thenThrow(new WebloggerException("down"));
        assertLimited(editor);

        when(tier.userManager().getUserByUserName(NAME, null)).thenThrow(new IllegalStateException("down"));
        assertLimited(editor);

        org.mockito.Mockito.doReturn(null).when(tier.userManager()).getUserByUserName(NAME, null);
        assertLimited(editor);

        when(provider.isBootstrapped()).thenReturn(false);
        assertLimited(editor);
    }

    /** A sign-out in another tab can end the session under this request. */
    @Test
    void aSessionThatEndedMeanwhileIsLimited() throws Exception {
        accountHolds("admin");
        session.invalidate();
        assertLimited(SsoSessions.publicSignIn(NAME, "admin"));
    }

    // ------------------------------------------------------------ the unlock

    @Test
    void anUnlockForAnotherUsernameDoesNotCount() throws Exception {
        accountHolds("admin");
        unlocked("someone-else", NOW);
        assertLimited(SsoSessions.publicSignIn(NAME, "admin"));
    }

    @Test
    void anUnlockOfTenHoursIsOver() throws Exception {
        accountHolds("admin");
        assertEquals(java.time.Duration.ofHours(10), SessionRights.LIFETIME);
        unlocked(NAME, NOW.minus(SessionRights.LIFETIME));
        assertLimited(SsoSessions.publicSignIn(NAME, "admin"));
    }

    @Test
    void anUnlockDatedInTheFutureDoesNotCountAndOneMadeNowDoes() throws Exception {
        accountHolds("admin");
        unlocked(NAME, NOW.plusMillis(1));
        assertLimited(SsoSessions.publicSignIn(NAME, "admin"));

        unlocked(NAME, NOW);
        assertFalse(SessionRights.isLimited(rights.effective(SsoSessions.publicSignIn(NAME, "admin"), session)));
    }

    /** For a session that signed in at the staff realm as for one it unlocked: both carry an {@link SsoUnlock}. */
    @Test
    void anUnlockEndsWithTheStaffIdentityItCameFrom() throws Exception {
        accountHolds("admin");
        unlocked(NAME, NOW);
        for (Authentication signedIn : List.of(SsoSessions.publicSignIn(NAME, "admin"), staffSignIn())) {
            staffIdentity(true);
            assertFalse(SessionRights.isLimited(rights.effective(signedIn, session)));
            staffIdentity(false);
            assertLimited(signedIn);
        }
    }

    /** Equality, not order: the value is the database's clock's, and says nothing beside this one's. */
    @Test
    void anUnlockDoesNotCountForALaterOrOtherConnection() throws Exception {
        accountHolds("admin");
        unlocked(NAME, NOW);
        for (long other : new long[] {CONNECTED - 1, CONNECTED + 1}) {
            staffConnectedAt(Optional.of(other));
            assertLimited(SsoSessions.publicSignIn(NAME, "admin"));
        }
        staffIdentity(true);
        session.setAttribute(SsoUnlock.SESSION_ATTRIBUTE, new SsoUnlock(NAME, NOW, "sid-1", "another", CONNECTED));
        assertLimited(SsoSessions.publicSignIn(NAME, "admin"));
        session.setAttribute(SsoUnlock.SESSION_ATTRIBUTE, new SsoUnlock(NAME, NOW, "sid-1", null, CONNECTED));
        assertLimited(SsoSessions.publicSignIn(NAME, "admin"));
    }

    // ------------------------------------------------------------ the sign-in's own identity

    private static OAuth2AuthenticationToken signedInAs(String issuer, String subject) {
        List<GrantedAuthority> roles = AuthorityUtils.createAuthorityList("editor");
        OidcIdToken.Builder idToken = OidcIdToken.withTokenValue("t").subject(subject);
        if (issuer != null) {
            idToken.issuer(issuer);
        }
        return new OAuth2AuthenticationToken(new PressroomOidcUser(new DefaultOidcUser(roles, idToken.build()),
                NAME, roles, false), roles, SsoSettings.PUBLIC_ID);
    }

    private User withPassword(String stored) throws WebloggerException {
        User user = new User();
        user.setUserName(NAME);
        user.setPassword(stored);
        when(tier.userManager().getUserByUserName(NAME, null)).thenReturn(user);
        return user;
    }

    @Test
    void aProvidersSessionOfAPasswordAccountCountsWhileTheAccountHoldsItsIdentity() throws Exception {
        accountHolds("editor");
        User author = withPassword("{bcrypt}x");
        when(tier.userManager().ssoIdentityConnectedAt(author, "https://a.test", "s1")).thenReturn(Optional.of(1L));

        Authentication own = signedInAs("https://a.test", "s1");
        assertSame(own, rights.effective(own, session));
        for (Authentication other : List.of(signedInAs("https://a.test", "s2"), signedInAs("https://b.test", "s1"),
                signedInAs(null, "s1"))) {
            assertLimited(other);
        }

        when(tier.userManager().ssoIdentityConnectedAt(any(), any(), any())).thenThrow(new WebloggerException("down"));
        assertLimited(own);
    }

    @Test
    void anAccountWithoutAPasswordAndAPasswordSessionAreNotAskedForAnIdentity() throws Exception {
        accountHolds("editor");
        withPassword(User.SSO_PASSWORD_MARKER);
        Authentication bound = signedInAs("https://a.test", "s1");
        assertSame(bound, rights.effective(bound, session));

        withPassword("{bcrypt}x");
        Authentication form = UsernamePasswordAuthenticationToken.authenticated(
                NAME, null, AuthorityUtils.createAuthorityList("editor"));
        assertSame(form, rights.effective(form, session));
        verify(tier.userManager(), never()).ssoIdentityConnectedAt(any(), any(), any());
    }

    private static Authentication staffSignIn() {
        OAuth2AuthenticationToken open = SsoSessions.publicSignIn(NAME, "admin");
        return new OAuth2AuthenticationToken(open.getPrincipal(), open.getAuthorities(), SsoSettings.STAFF_ID);
    }

    @Test
    void anIdentityThatCannotBeReadOrAStaffSignInThatIsOffLimitsTheSession() throws Exception {
        accountHolds("admin");
        unlocked(NAME, NOW);
        Authentication signedIn = SsoSessions.publicSignIn(NAME, "admin");
        assertTrue(SessionRights.isLimited(new SessionRights(provider, SsoSettings.NONE,
                Clock.fixed(NOW, ZoneOffset.UTC)).effective(signedIn, session)));

        when(tier.userManager().ssoIdentityConnectedAt(any(), any(), any())).thenThrow(new WebloggerException("down"));
        clearInvocations(tier.weblogger());
        assertLimited(signedIn);
        verify(tier.weblogger(), times(1)).release();
    }

    /** Nothing more is read for a session whose answer does not turn on it. */
    @Test
    void theStaffIdentityIsReadOnlyForAnAdministratorWithAnUnlock() throws Exception {
        accountHolds("editor");
        unlocked(NAME, NOW);
        rights.effective(SsoSessions.publicSignIn(NAME, "editor"), session);
        accountHolds("admin");
        rights.effective(UsernamePasswordAuthenticationToken.authenticated(
                NAME, null, AuthorityUtils.createAuthorityList("admin")), session);
        rights.effective(SsoSessions.publicSignIn(NAME, "admin"), null);
        verify(tier.userManager(), never()).ssoIdentityConnectedAt(any(), any(), any());

        clearInvocations(tier.weblogger());
        rights.effective(SsoSessions.publicSignIn(NAME, "admin"), session);
        verify(tier.userManager(), times(1)).ssoIdentityConnectedAt(any(), any(), any());
        verify(tier.weblogger(), times(1)).release();
    }

    @Test
    void anAttributeThatIsNoUnlockOrLacksItsTimeDoesNotCount() throws Exception {
        accountHolds("admin");
        session.setAttribute(SsoUnlock.SESSION_ATTRIBUTE, "yes");
        assertLimited(SsoSessions.publicSignIn(NAME, "admin"));
        unlocked(NAME, null);
        assertLimited(SsoSessions.publicSignIn(NAME, "admin"));
    }

    @Test
    void anUnlockSurvivesSerializationAndPrintsNoSid() throws Exception {
        SsoUnlock unlock = new SsoUnlock(NAME, NOW, "secret-sid", "secret-subject", CONNECTED);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(unlock);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertEquals(unlock, in.readObject());
        }
        assertTrue(unlock.toString().contains(NAME));
        assertFalse(unlock.toString().contains("secret"), unlock.toString());
    }

    // ------------------------------------------------------------ over time

    /** Criterion 10: the rule asks the account on every request. */
    @Test
    void grantingAdminLimitsAnOpenPublicSessionAtOnce() throws Exception {
        accountHolds("editor");
        Authentication auth = SsoSessions.publicSignIn(NAME, "editor");
        assertSame(auth, rights.effective(auth, session));

        accountHolds("editor", "admin");
        assertLimited(auth);
    }

    /** The sign-in's authorities are the roles read then; one revoked since must not pass a path rule. */
    @Test
    void aRevokedRoleIsDroppedFromAnOpenPublicSession() throws Exception {
        OAuth2AuthenticationToken wasAdmin = SsoSessions.publicSignIn(NAME, "reader", "editor", "admin");
        accountHolds("reader", "editor");
        Authentication effective = rights.effective(wasAdmin, session);
        assertFalse(SessionRights.isLimited(effective));
        assertEquals(Set.of("reader", "editor"), authorities(effective));
        assertSame(wasAdmin.getPrincipal(), effective.getPrincipal());
        assertSame(wasAdmin.getDetails(), effective.getDetails());
        assertEquals(Set.of("reader", "editor", "admin"), authorities(wasAdmin), "the stored sign-in is left alone");

        accountHolds("reader");
        assertEquals(Set.of("reader"),
                authorities(rights.effective(SsoSessions.publicSignIn(NAME, "reader", "editor"), session)));
    }

    /** The rule only takes away: a reader made author signs out and in again to write. */
    @Test
    void aPromotionAddsNothingToAnOpenPublicSession() throws Exception {
        accountHolds("reader", "editor");
        Authentication reader = SsoSessions.publicSignIn(NAME, "reader");
        assertSame(reader, rights.effective(reader, session));
    }

    // ------------------------------------------------------------ what a limited session is

    @Test
    void aLimitedSessionIsStillTheSamePersonsSession() {
        Authentication original = SsoSessions.publicSignIn(NAME, "admin");

        Authentication limited = SsoSessions.limited(NAME);

        assertEquals(NAME, limited.getName());
        assertTrue(limited.isAuthenticated());
        assertEquals(Caller.Kind.SESSION, Caller.of(limited).kind());
        assertFalse(SessionRights.isLimited(original));
        assertFalse(SessionRights.isLimited(null));
        LimitedAuthentication ofOriginal = new LimitedAuthentication(original);
        assertSame(original.getPrincipal(), ofOriginal.getPrincipal());
        assertSame(original.getDetails(), ofOriginal.getDetails());
        assertNull(ofOriginal.getCredentials());
    }

    @Test
    void theCurrentRequestIsLimitedOnlyUnderALimitedAuthentication() {
        assertFalse(SessionRights.currentIsLimited(), "nobody");
        SecurityContextHolder.getContext().setAuthentication(SsoSessions.publicSignIn(NAME, "editor"));
        assertFalse(SessionRights.currentIsLimited());
        SecurityContextHolder.getContext().setAuthentication(SsoSessions.limited(NAME));
        assertTrue(SessionRights.currentIsLimited());
    }

    // ------------------------------------------------------------ the persistence session

    /** The rule runs inside the security chain, ahead of the filter that releases: once per lookup, no more. */
    @Test
    void eachLookupReleasesThePersistenceSessionOnce() throws Exception {
        accountHolds("admin");
        rights.effective(SsoSessions.publicSignIn(NAME, "admin"), session);
        verify(tier.weblogger(), times(1)).release();

        when(tier.userManager().getRoles(any(User.class))).thenThrow(new WebloggerException("down"));
        rights.effective(SsoSessions.publicSignIn(NAME, "admin"), session);
        verify(tier.weblogger(), times(2)).release();

        rights.effective(UsernamePasswordAuthenticationToken.authenticated(NAME, null, List.of()), session);
        verify(tier.weblogger(), times(2)).release();
    }
}
