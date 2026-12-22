package com.wikantik.pressroom.ui.core.security.sso;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import com.wikantik.pressroom.business.WebloggerProvider;
import jakarta.servlet.http.HttpSession;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;

import static org.mockito.Mockito.mock;

/** Sessions as a sign-in through the provider leaves them, for tests in any package. */
public final class SsoSessions {

    private SsoSessions() {
    }

    /** A session's sign-in through the public provider, with the roles the account held then. */
    public static OAuth2AuthenticationToken publicSignIn(String userName, String... roles) {
        List<SimpleGrantedAuthority> authorities = Stream.of(roles).map(SimpleGrantedAuthority::new).toList();
        OidcIdToken idToken = OidcIdToken.withTokenValue("t").subject("sub-" + userName)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        PressroomOidcUser principal = new PressroomOidcUser(new DefaultOidcUser(authorities, idToken),
                userName, authorities, false);
        OAuth2AuthenticationToken token =
                new OAuth2AuthenticationToken(principal, authorities, SsoSettings.PUBLIC_ID);
        token.setDetails(new WebAuthenticationDetailsSource().buildDetails(new MockHttpServletRequest()));
        return token;
    }

    /** What any visit to the staff realm leaves in a session, for signing out there. */
    public static void beenAtTheStaffRealm(HttpSession session) {
        session.setAttribute(SsoSignOut.STAFF_ID_TOKEN, "staff.token");
    }

    /** A sign-in at either provider, in the session that provider calls {@code sid}. */
    static OAuth2AuthenticationToken signInAt(String registrationId, String userName, String sid) {
        OidcIdToken idToken = OidcIdToken.withTokenValue("t").subject("sub-" + userName).claim("sid", sid).build();
        PressroomOidcUser person = new PressroomOidcUser(new DefaultOidcUser(List.of(), idToken), userName, List.of(), false);
        return new OAuth2AuthenticationToken(person, List.of(), registrationId);
    }

    /** The staff sign-in, on. */
    public static final SsoSettings STAFF_REALM =
            new SsoSettings("id", "s", SsoTestRegistrations.STAFF_PROVIDER, "");

    /**
     * What the rule makes of a public sign-in of {@code userName}'s when it may not carry the account's
     * rights: here because the tier is not up, so the roles cannot be read.
     */
    public static Authentication limited(String userName) {
        return new SessionRights(mock(WebloggerProvider.class), STAFF_REALM, Clock.systemUTC())
                .effective(publicSignIn(userName, "admin", "editor"), null);
    }
}
