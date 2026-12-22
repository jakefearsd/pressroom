package com.wikantik.pressroom.ui.core.security.sso;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.jwk.source.RateLimitReachedException;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jose.proc.DefaultJOSEObjectTypeVerifier;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import java.net.MalformedURLException;
import java.net.URI;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;

/**
 * Checks the logout token a provider posts (OpenID Connect Back-Channel Logout 1.0, section 2.6). The caller
 * is nobody known, so the token is the whole credential, and a check that cannot run refuses it.
 *
 * <p>The keys are those of the realm the token was posted for, from its own registration; nothing the token
 * says chooses one. A token replayed while it is valid ends the same sessions again, which is harmless, so
 * none is remembered.
 */
public class LogoutTokens {

    /** Whom a provider signed out: one of its sessions, or with no {@code sid} all of the person's. */
    public record Logout(String issuer, String sub, String sid, Instant issuedAt) {

        /** Without the names: neither may reach a log line. */
        @Override
        public String toString() {
            return "Logout[issuer=" + issuer + "]";
        }
    }

    private static final Logger log = LoggerFactory.getLogger("pressroom.sso");

    private static final String EVENT = "http://schemas.openid.net/event/backchannel-logout";

    /** How long ago a token may have been issued, whatever expiry it names: a provider posts it at once. */
    private static final Duration MAX_AGE = Duration.ofMinutes(5);

    /** What the ID token's own times are allowed (JwtTimestampValidator). */
    private static final Duration SKEW = Duration.ofSeconds(60);

    /** Every signature a public key checks; never a shared secret's, never none. */
    private static final Set<JWSAlgorithm> ALGORITHMS = Stream.of(SignatureAlgorithm.values())
            .map(algorithm -> JWSAlgorithm.parse(algorithm.getName())).collect(Collectors.toUnmodifiableSet());

    // Fetching the keys. The limiter allows two fetches in each interval, whoever asks.
    private static final int FETCH_TIMEOUT_MILLIS = 2000;
    private static final int FETCH_MAX_BYTES = 100 * 1024;
    private static final long KEYS_KEPT_MILLIS = Duration.ofMinutes(5).toMillis();
    private static final long WAIT_FOR_FETCH_MILLIS = 5000;
    private static final long FETCH_INTERVAL_MILLIS = Duration.ofSeconds(30).toMillis();

    private final ClientRegistrationRepository known;
    private final Function<ClientRegistration, JWKSource<SecurityContext>> keys;
    private final Clock clock;
    private final Map<String, DefaultJWTProcessor<SecurityContext>> signatures = new ConcurrentHashMap<>();

    /**
     * @param known the providers' registrations as far as they are known already: a call from anyone must not cause
     *              discovery, and nobody has signed in through a provider that is not known
     * @param keys  a provider's keys, asked for once ({@link #fetched} in production)
     * @param clock tells a token's age
     */
    public LogoutTokens(ClientRegistrationRepository known,
            Function<ClientRegistration, JWKSource<SecurityContext>> keys, Clock clock) {
        this.known = known;
        this.keys = keys;
        this.clock = clock;
    }

    /**
     * The keys at the registration's JWK set address, kept for five minutes. A token naming a key that is
     * not among them has them fetched again, but at most twice in half a minute.
     */
    public static JWKSource<SecurityContext> fetched(ClientRegistration registration) {
        try {
            return JWKSourceBuilder.create(URI.create(registration.getProviderDetails().getJwkSetUri()).toURL(),
                            new DefaultResourceRetriever(FETCH_TIMEOUT_MILLIS, FETCH_TIMEOUT_MILLIS, FETCH_MAX_BYTES))
                    .cache(KEYS_KEPT_MILLIS, WAIT_FOR_FETCH_MILLIS)
                    // It would refresh from a thread of its own, which nothing here stops.
                    .refreshAheadCache(false)
                    .rateLimited(FETCH_INTERVAL_MILLIS)
                    .build();
        } catch (MalformedURLException ex) {
            throw new IllegalStateException("the provider names no usable JWK set address", ex);
        }
    }

    /**
     * @param registrationId the provider whose path the token came to
     * @return whom to sign out, or empty (the log says why) for a token that does not count
     */
    public Optional<Logout> check(String registrationId, String token) {
        ClientRegistration registration = known.findByRegistrationId(registrationId);
        if (registration == null) {
            // Its discovery has a warning of its own (OidcDiscoverySelfCheck).
            return refused(Level.DEBUG, registrationId, "provider not known yet");
        }
        SignedJWT jwt;
        try {
            jwt = SignedJWT.parse(token);
        } catch (ParseException | RuntimeException ex) {
            return refused(Level.DEBUG, registrationId, ex);
        }
        JWTClaimsSet claims;
        try {
            claims = signatures.computeIfAbsent(registrationId, _ -> processor(registration))
                    .process(jwt, null);
        } catch (RateLimitReachedException ex) {
            // Junk naming unknown keys brings this about too; the fetches that failed before it were warned of.
            return refused(Level.DEBUG, registrationId, "its keys were fetched too often just now");
        } catch (KeySourceException | RuntimeException ex) {
            return refused(Level.WARN, registrationId, ex);
        } catch (BadJOSEException | JOSEException ex) {
            return refused(Level.DEBUG, registrationId, ex);
        }
        try {
            String refusal = refusal(claims, registration);
            return refusal != null ? refused(Level.WARN, registrationId, refusal)
                    : Optional.of(new Logout(claims.getIssuer(), named(claims, "sub"), named(claims, "sid"),
                            claims.getIssueTime().toInstant()));
        } catch (ParseException ex) {
            return refused(Level.WARN, registrationId, ex);
        }
    }

    /** By its class name only: a message could quote the token. */
    private static Optional<Logout> refused(Level level, String registrationId, Exception why) {
        return refused(level, registrationId, why.getClass().getSimpleName());
    }

    /**
     * @param level WARN for what the provider itself signed and for its keys being out of reach; DEBUG for anything
     *              else, which anybody can post, as often as they like
     */
    private static Optional<Logout> refused(Level level, String registrationId, String why) {
        log.atLevel(level).log("Sign-out call for {} refused: {}", registrationId, why);
        return Optional.empty();
    }

    /** The signature and the token's type. The claims are checked here, not by the library's defaults. */
    private DefaultJWTProcessor<SecurityContext> processor(ClientRegistration registration) {
        DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSKeySelector(new JWSVerificationKeySelector<>(ALGORITHMS, keys.apply(registration)));
        // The type is recommended, not required; one that names another kind of token is a refusal.
        processor.setJWSTypeVerifier(new DefaultJOSEObjectTypeVerifier<>(new JOSEObjectType("logout+jwt"),
                new JOSEObjectType("application/logout+jwt"), JOSEObjectType.JWT, null));
        processor.setJWTClaimsSetVerifier(null);
        return processor;
    }

    /** @return why the claims do not count, or null when they do */
    private String refusal(JWTClaimsSet claims, ClientRegistration registration) throws ParseException {
        Instant now = clock.instant();
        if (claims.getIssuer() == null
                || !claims.getIssuer().equals(registration.getProviderDetails().getIssuerUri())) {
            return "another issuer";
        }
        if (!claims.getAudience().contains(registration.getClientId())) {
            return "another audience";
        }
        if (claims.getExpirationTime() == null
                || !claims.getExpirationTime().toInstant().plus(SKEW).isAfter(now)) {
            return "expired";
        }
        if (claims.getIssueTime() == null || claims.getIssueTime().toInstant().isAfter(now.plus(SKEW))
                || claims.getIssueTime().toInstant().isBefore(now.minus(MAX_AGE).minus(SKEW))) {
            return "not issued just now";
        }
        Map<String, Object> events = claims.getJSONObjectClaim("events");
        if (events == null || !(events.get(EVENT) instanceof Map)) {
            return "not about a sign-out";
        }
        if (claims.getClaims().containsKey("nonce")) {
            return "a nonce";
        }
        return named(claims, "sub") == null && named(claims, "sid") == null ? "nobody named" : null;
    }

    /** @return the claim, or null for none; a blank one is wrong, and must not widen a sign-out to the whole person */
    private static String named(JWTClaimsSet claims, String name) throws ParseException {
        String value = claims.getStringClaim(name);
        if (value != null && value.isBlank()) {
            throw new ParseException("blank " + name, 0);
        }
        return value;
    }
}
