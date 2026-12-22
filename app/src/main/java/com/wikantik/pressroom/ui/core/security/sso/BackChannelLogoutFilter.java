package com.wikantik.pressroom.ui.core.security.sso;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.apache.commons.lang3.Strings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Ends sessions here when a provider reports that the person signed out there (OpenID Connect Back-Channel
 * Logout). The public realm's call ends the sessions it names that are still its own sign-in. The staff
 * realm's takes their unlock, which leaves the reader signed in, and ends only a session that began at the
 * staff sign-in.
 *
 * <p>The caller is a server with no session and no CSRF token: the signed token is the credential
 * ({@link LogoutTokens}). It is read from the form body alone, and no further than {@link #MAX_BODY}. That
 * needs the body unread so far, and {@code SpringFirewallExceptionFilter} leaves these paths' alone.
 *
 * <p>It answers 200 for a token that counts, whether or not a session matched, and 400 for anything else,
 * with nothing said about why. It asks the business tier nothing, so there is no persistence session to release.
 */
public class BackChannelLogoutFilter extends OncePerRequestFilter {

    /** The most a body may hold, in bytes; a logout token is about 1 KB. */
    static final int MAX_BODY = 16 * 1024;

    private static final Logger log = LoggerFactory.getLogger("pressroom.sso");
    private static final String FIELD = "logout_token=";

    private final LogoutTokens tokens;
    private final SsoSessionIndex sessions;
    private final boolean staffOn;

    /**
     * @param tokens   says which tokens count
     * @param sessions finds the sessions a token names
     * @param staffOn  whether the staff sign-in is configured; off, its path is passed on (a 404)
     */
    public BackChannelLogoutFilter(LogoutTokens tokens, SsoSessionIndex sessions, boolean staffOn) {
        this.tokens = tokens;
        this.sessions = sessions;
        this.staffOn = staffOn;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !SsoPaths.isBackChannelLogout(request) || isStaff(request) && !staffOn;
    }

    private static boolean isStaff(HttpServletRequest request) {
        return SsoPaths.BACKCHANNEL_STAFF.equals(SsoPaths.pathWithinApplication(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean staff = isStaff(request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        Optional<LogoutTokens.Logout> logout = token(request)
                .flatMap(token -> tokens.check(staff ? SsoSettings.STAFF_ID : SsoSettings.PUBLIC_ID, token));
        logout.ifPresent(who -> sessions.signedOut(who)
                .forEach(session -> end(session, staff, who.sid())));
        response.setStatus(logout.isPresent() ? HttpServletResponse.SC_OK : HttpServletResponse.SC_BAD_REQUEST);
    }

    /**
     * The index names the session, but what is in it may have changed since: only the sign-in or unlock that the
     * provider called {@code sid} is ended, and a newer one, or one of another kind, stays.
     */
    private static void end(HttpSession session, boolean staff, String sid) {
        Authentication signedIn = StoredSignIn.of(session);
        String userName = signedIn == null ? "nobody" : signedIn.getName();
        try {
            if (staff) {
                SsoSignOut.staffSessionOver(session, sid);
            }
            boolean unlockOver = staff && SsoUnlock.takeFrom(session, sid);
            String realm = staff ? SsoSettings.STAFF_ID : SsoSettings.PUBLIC_ID;
            if (signedIn instanceof OAuth2AuthenticationToken own
                    && realm.equals(own.getAuthorizedClientRegistrationId())
                    && (unlockOver || sid == null
                            || own.getPrincipal() instanceof OidcUser person
                                    && sid.equals(person.getClaimAsString("sid")))) {
                session.invalidate();
                log.info("Signed out at the provider: a session of {} is over", userName);
            } else if (unlockOver) {
                log.info("Signed out at the staff realm: the unlock of {} is over", userName);
            }
        } catch (IllegalStateException e) {
            log.debug("A session was over before its provider's sign-out reached it", e);
        }
    }

    /** @return the form's one {@code logout_token}; empty when it has none or several, or this is no such form */
    @SuppressFBWarnings(
            value = "SERVLET_CONTENT_TYPE",
            justification = "The type only decides whether the body is read as a form. The token in it is "
                    + "checked whatever the type says.")
    private static Optional<String> token(HttpServletRequest request) throws IOException {
        if (!Strings.CI.startsWith(request.getContentType(), MediaType.APPLICATION_FORM_URLENCODED_VALUE)
                || request.getContentLengthLong() > MAX_BODY) {
            return Optional.empty();
        }
        byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY) {
            return Optional.empty();
        }
        List<String> found = Stream.of(new String(body, StandardCharsets.UTF_8).split("&"))
                .filter(field -> field.startsWith(FIELD)).toList();
        if (found.size() != 1) {
            return Optional.empty();
        }
        try {
            return Optional.of(URLDecoder.decode(found.get(0).substring(FIELD.length()), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }
}
