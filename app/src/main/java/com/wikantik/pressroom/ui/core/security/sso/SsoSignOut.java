package com.wikantik.pressroom.ui.core.security.sso;

import com.nimbusds.jwt.JWTParser;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.io.Serializable;
import java.net.URI;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.util.WebUtils;

/**
 * Takes a browser that signs out here through the sign-out address of each provider its session used
 * (OpenID Connect RP-initiated logout), or the next sign-in there would let the same person straight in.
 *
 * <p>Which providers is decided by what the session has recorded, not by whether it still counts: the
 * browser is signed in at the staff realm also after an unlock that has expired or was refused. Nothing
 * here asks a provider anything, so signing out does not depend on one: a provider whose sign-out address
 * is not known already, or cannot be built, is left out.
 *
 * <p>An address carries an ID token. It is never logged and never put on a page; the redirect to it is not to be stored,
 * and the provider's page is not told in a {@code Referer} where the browser came from.
 */
public class SsoSignOut {

    /**
     * The ID token of the browser's latest visit to the public provider: a sign-in, one that only connected an
     * account, or one Pressroom refused. Of the session's own sign-in only while nothing came after it.
     */
    static final String PUBLIC_ID_TOKEN = "pressroom.sso.public.token";

    /**
     * The latest ID token of the staff realm's, whatever it was asked for and whatever came of it here: the realm has
     * one session with a browser. It grants nothing.
     */
    static final String STAFF_ID_TOKEN = "pressroom.sso.staff.token";

    /** The address still to be visited, in the anonymous session that signing out leaves for it. */
    private static final String WAITING = "pressroom.sso.signout.next";

    /** How long the second address may wait: the visit to the first provider, no more. */
    private static final Duration WAITS = Duration.ofMinutes(5);

    /** The second address and since when it waits. */
    private record Waiting(String address, Instant since) implements Serializable {

        /** Without the address: it carries an ID token. */
        @Override
        public String toString() {
            return "Waiting[since=" + since + "]";
        }
    }

    private static final Logger log = LoggerFactory.getLogger("pressroom.sso");

    private final ClientRegistrationRepository known;
    private final Supplier<String> absoluteUrl;
    private final Clock clock;

    /**
     * @param known       the providers' registrations as far as they are known already: it must not fetch one
     * @param absoluteUrl the configured Absolute URL, which carries the context path if there is one
     * @param clock       tells how long an address has waited
     */
    public SsoSignOut(ClientRegistrationRepository known, Supplier<String> absoluteUrl, Clock clock) {
        this.known = known;
        this.absoluteUrl = absoluteUrl;
        this.clock = clock;
    }

    /**
     * Where the browser is to sign out besides here, the staff realm first. Empty for a password
     * session that never went to a provider, and for a provider with no sign-out address, as Google. Never throws.
     *
     * @param auth    the session's own sign-in ({@link StoredSignIn}), not a limited copy; or null
     * @param session the session that is about to end, or null
     */
    public List<String> addresses(Authentication auth, HttpSession session) {
        return Stream.of(address(SsoSettings.STAFF_ID, () -> staffToken(auth, session)),
                address(SsoSettings.PUBLIC_ID, () -> publicToken(auth, session)))
                .flatMap(Optional::stream).toList();
    }

    /**
     * Sends the browser to the first address, and leaves the second for {@link SsoSignedOutFilter} in a session
     * of its own. The caller has ended the signed-in session.
     *
     * @param addresses what {@link #addresses} gave; at least one
     */
    public void begin(HttpServletRequest request, HttpServletResponse response, List<String> addresses)
            throws IOException {
        if (addresses.size() > 1) {
            request.getSession().setAttribute(WAITING, new Waiting(addresses.get(1), clock.instant()));
        }
        send(response, addresses.get(0));
    }

    /** @return the address that waits in {@code session}, which holds it no longer; null for none, or for an old one */
    String takeWaiting(HttpSession session) {
        if (session == null || !(session.getAttribute(WAITING) instanceof Waiting waiting)) {
            return null;
        }
        session.removeAttribute(WAITING);
        return waiting.since().plus(WAITS).isBefore(clock.instant()) ? null : waiting.address();
    }

    /**
     * Drops the address that may wait in {@code session}. For every way of signing in: that keeps the anonymous
     * session's attributes, and the sign-out before it is over.
     *
     * @param session the session signed in to, or null
     */
    public static void forget(HttpSession session) {
        if (session != null) {
            session.removeAttribute(WAITING);
        }
    }

    /** Keeps the ID token of the session's latest visit to that provider, in place of the one before. */
    static void keep(HttpSession session, String registrationId, String idToken) {
        synchronized (WebUtils.getSessionMutex(session)) {
            session.setAttribute(SsoSettings.STAFF_ID.equals(registrationId) ? STAFF_ID_TOKEN : PUBLIC_ID_TOKEN, idToken);
        }
    }

    /**
     * Drops the staff realm's ID token if it is of the realm session that is over, so that signing out here does not
     * go there for nothing. Any other stays, also one kept meanwhile: this and {@link #keep} hold the session.
     *
     * @param sid the realm's session that is over, or null when the realm did not say which
     */
    static void staffSessionOver(HttpSession session, String sid) {
        synchronized (WebUtils.getSessionMutex(session)) {
            if (sid != null && kept(session, STAFF_ID_TOKEN).filter(token -> sid.equals(sidOf(token))).isPresent()) {
                session.removeAttribute(STAFF_ID_TOKEN);
            }
        }
    }

    /** @return the token's {@code sid}; null for none, or for a token that cannot be read, which is then kept */
    private static String sidOf(String idToken) {
        try {
            return JWTParser.parse(idToken).getJWTClaimsSet().getStringClaim("sid");
        } catch (ParseException e) {
            return null;
        }
    }

    /** Redirects to a provider's sign-out address. */
    @SuppressFBWarnings(
            value = "UNVALIDATED_REDIRECT",
            justification = "The target is an address built by addresses() from the provider's own metadata, "
                    + "handed over directly or through a session attribute only begin() writes. Nothing in "
                    + "it comes from the request.")
    static void send(HttpServletResponse response, String address) throws IOException {
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.sendRedirect(address);
    }

    // ------------------------------------------------------------- the ID tokens

    private static Optional<String> staffToken(Authentication auth, HttpSession session) {
        return kept(session, STAFF_ID_TOKEN).or(() -> ownToken(auth, SsoSettings.STAFF_ID));
    }

    private static Optional<String> publicToken(Authentication auth, HttpSession session) {
        return kept(session, PUBLIC_ID_TOKEN).or(() -> ownToken(auth, SsoSettings.PUBLIC_ID));
    }

    private static Optional<String> kept(HttpSession session, String attribute) {
        return session == null ? Optional.empty() : Optional.ofNullable((String) session.getAttribute(attribute));
    }

    /** The sign-in's own token, if it was made at that provider. */
    private static Optional<String> ownToken(Authentication auth, String registrationId) {
        return auth instanceof OAuth2AuthenticationToken token
                && registrationId.equals(token.getAuthorizedClientRegistrationId())
                && token.getPrincipal() instanceof OidcUser person
                ? Optional.of(person.getIdToken().getTokenValue()) : Optional.empty();
    }

    // ------------------------------------------------------------- the address

    private Optional<String> address(String registrationId, Supplier<Optional<String>> idToken) {
        try {
            return idToken.get().flatMap(token -> address(known.findByRegistrationId(registrationId), token));
        } catch (RuntimeException ex) {
            // The class name only: a message could carry the token.
            log.warn("Signed out here but not at the provider {}: {}", registrationId, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private Optional<String> address(ClientRegistration registration, String idToken) {
        if (registration == null
                || !(registration.getProviderDetails().getConfigurationMetadata().get("end_session_endpoint")
                        instanceof String endpoint)) {
            return Optional.empty();
        }
        String base = absoluteUrl.get();
        if (base == null || base.isBlank()) {
            throw new IllegalStateException("no Absolute URL to come back to");
        }
        URI uri = URI.create(endpoint);
        if (uri.getHost() == null || !("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))) {
            throw new IllegalStateException("not a web address");
        }
        return Optional.of(endpoint + (uri.getRawQuery() == null ? "?" : "&")
                + "id_token_hint=" + SsoPaths.encoded(idToken)
                + "&client_id=" + SsoPaths.encoded(registration.getClientId())
                + "&post_logout_redirect_uri=" + SsoPaths.encoded(SsoPaths.onAbsoluteUrl(base, SsoPaths.SIGNED_OUT)));
    }
}
