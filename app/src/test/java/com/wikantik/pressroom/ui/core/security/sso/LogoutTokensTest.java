package com.wikantik.pressroom.ui.core.security.sso;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.client.registration.ClientRegistration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/** Which logout tokens count (spec criterion 17), and what checking them may cost the provider. */
class LogoutTokensTest {

    private static final ClientRegistration OPEN = SsoTestRegistrations.registration();
    private static final ClientRegistration STAFF = SsoTestRegistrations.staff();
    private static final String EVENT = "http://schemas.openid.net/event/backchannel-logout";

    private final LogoutTokens tokens = new LogoutTokens(SsoTestRegistrations.both(), new SsoStubProvider()::keys,
            Clock.systemUTC());

    private Optional<LogoutTokens.Logout> check(Map<String, Object> claims) {
        return tokens.check(SsoSettings.PUBLIC_ID, SsoStubProvider.signed(claims, "logout+jwt", true));
    }

    private static Map<String, Object> right() {
        return SsoStubProvider.logoutClaims(OPEN, "sub-1", "sid-1");
    }

    private static Map<String, Object> with(Consumer<Map<String, Object>> change) {
        Map<String, Object> claims = new HashMap<>(right());
        change.accept(claims);
        return claims;
    }

    private static long inSeconds(long seconds) {
        return Instant.now().plusSeconds(seconds).getEpochSecond();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"logout+jwt", "LOGOUT+JWT", "application/logout+jwt", "JWT"})
    void aRightTokenCounts(String type) {
        Map<String, Object> claims = right();
        assertEquals(Optional.of(new LogoutTokens.Logout(SsoTestRegistrations.PROVIDER, "sub-1", "sid-1",
                        Instant.ofEpochSecond((long) claims.get("iat")))),
                tokens.check(SsoSettings.PUBLIC_ID, SsoStubProvider.signed(claims, type, true)));
    }

    @Test
    void eitherNameIsEnough() {
        assertEquals("sid-1", check(with(c -> c.remove("sub"))).orElseThrow().sid());
        assertEquals("sub-1", check(with(c -> c.remove("sid"))).orElseThrow().sub());
        assertTrue(check(with(c -> c.put("aud", List.of("other", OPEN.getClientId())))).isPresent());
    }

    static Stream<Arguments> wrongClaims() {
        return Stream.of(
                arguments("another issuer", with(c -> c.put("iss", OPEN.getProviderDetails().getIssuerUri() + "/"))),
                arguments("no issuer", with(c -> c.remove("iss"))),
                arguments("another audience", with(c -> c.put("aud", "another-client"))),
                arguments("no audience", with(c -> c.remove("aud"))),
                arguments("expired", with(c -> c.put("exp", inSeconds(-90)))),
                arguments("no expiry", with(c -> c.remove("exp"))),
                arguments("old, though not expired", with(c -> c.put("iat", inSeconds(-3600)))),
                arguments("issued in the future", with(c -> c.put("iat", inSeconds(3600)))),
                arguments("no issue time", with(c -> c.remove("iat"))),
                arguments("no events", with(c -> c.remove("events"))),
                arguments("events is a list", with(c -> c.put("events", List.of(EVENT)))),
                arguments("another event", with(c -> c.put("events", Map.of("http://other", Map.of())))),
                arguments("the event is no object", with(c -> c.put("events", Map.of(EVENT, "yes")))),
                arguments("a nonce", with(c -> c.put("nonce", "n"))),
                arguments("nobody named", with(c -> c.keySet().removeAll(List.of("sub", "sid")))),
                arguments("a blank sid", with(c -> c.put("sid", " "))),
                arguments("a sid that is no string", with(c -> c.put("sid", List.of("sid-1")))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("wrongClaims")
    void anythingElseDoesNot(String what, Map<String, Object> claims) {
        assertEquals(Optional.empty(), check(claims), what);
    }

    @ParameterizedTest
    @ValueSource(strings = {"at+jwt", "dpop+jwt", "secevent+jwt"})
    void aTokenTypedAsSomethingElseDoesNot(String type) {
        assertEquals(Optional.empty(),
                tokens.check(SsoSettings.PUBLIC_ID, SsoStubProvider.signed(right(), type, true)));
    }

    @Test
    void theWrongKeyNoSignatureAndASharedSecretDoNot() throws Exception {
        String unsigned = new PlainJWT(JWTClaimsSet.parse(right())).serialize();
        // The confusion attack: a MAC made with something the attacker may know.
        SignedJWT mac = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), JWTClaimsSet.parse(right()));
        mac.sign(new MACSigner(OPEN.getClientSecret().repeat(2)));

        for (String forged : List.of(SsoStubProvider.signed(right(), "logout+jwt", false), unsigned,
                mac.serialize(), "", "a.b.c", "not a token")) {
            assertEquals(Optional.empty(), tokens.check(SsoSettings.PUBLIC_ID, forged), forged);
        }
    }

    @Test
    void eachRealmsTokenCountsThereOnly() {
        String staff = SsoStubProvider.logoutToken(STAFF, "s", "sid");

        assertTrue(tokens.check(SsoSettings.STAFF_ID, staff).isPresent());
        assertEquals(Optional.empty(), tokens.check(SsoSettings.PUBLIC_ID, staff));
    }

    @Test
    void anEllipticCurveRealmWorksToo() throws Exception {
        ECKey key = new ECKeyGenerator(Curve.P_256).generate();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.ES256), JWTClaimsSet.parse(right()));
        jwt.sign(new ECDSASigner(key));

        assertTrue(new LogoutTokens(SsoTestRegistrations.both(),
                _ -> new ImmutableJWKSet<>(new JWKSet(key.toPublicJWK())), Clock.systemUTC())
                .check(SsoSettings.PUBLIC_ID, jwt.serialize()).isPresent());
    }

    /** Nobody has signed in through a realm not discovered since the start, so there is nothing to end. */
    @Test
    void aRealmNotYetKnownIsNotAsked() {
        LogoutTokens unknown = new LogoutTokens(_ -> null, _ -> {
            throw new AssertionError("asked for keys");
        }, Clock.systemUTC());

        assertEquals(Optional.empty(), unknown.check(SsoSettings.PUBLIC_ID,
                SsoStubProvider.logoutToken(OPEN, "sub-1", "sid-1")));
    }

    @Test
    void aRefusalSaysWhyAndNothingOfTheToken() {
        try (SsoLogCapture log = SsoLogCapture.everyLogger()) {
            String token = SsoStubProvider.signed(with(c -> c.put("nonce", "n-secret")), "JWT", true);
            tokens.check(SsoSettings.PUBLIC_ID, token);
            tokens.check(SsoSettings.PUBLIC_ID, SsoStubProvider.signed(right(), "JWT", false));

            assertEquals(List.of("Sign-out call for oidc refused: a nonce"), log.lines(Level.WARN));
            assertEquals(List.of("Sign-out call for oidc refused: BadJWSException"), refusals(log));
            for (String line : log.everything()) {
                for (String secret : List.of("sub-1", "sid-1", "n-secret", token, token.split("\\.")[1])) {
                    assertFalse(line.contains(secret), line);
                }
            }
        }
    }

    /** The ones not worth a warning. */
    private static List<String> refusals(SsoLogCapture log) {
        return log.lines(Level.DEBUG).stream().filter(line -> line.startsWith("Sign-out call")).toList();
    }

    /** Anybody can post junk, so it must not be able to fill the log. */
    @Test
    void whatNobodySignedIsNoWarning() throws Exception {
        String unsigned = new PlainJWT(JWTClaimsSet.parse(right())).serialize();
        List<String> junk = List.of("", "junk", "a.b.c", "e30.e30.e30", unsigned,
                SsoStubProvider.signed(right(), "logout+jwt", false), SsoStubProvider.signed(right(), "at+jwt", true));
        try (SsoLogCapture log = SsoLogCapture.everyLogger()) {
            junk.forEach(token -> tokens.check(SsoSettings.PUBLIC_ID, token));
            new LogoutTokens(_ -> null, _ -> null, Clock.systemUTC()).check(SsoSettings.PUBLIC_ID, "junk");

            assertEquals(List.of(), log.lines(Level.WARN));
            assertEquals(junk.size() + 1, refusals(log).size());
        }
    }

    /** The realm itself sent it: something is set up wrongly, or somebody else has its key. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("wrongClaims")
    void wrongClaimsUnderARightSignatureAreAWarning(String what, Map<String, Object> claims) {
        try (SsoLogCapture log = SsoLogCapture.start()) {
            check(claims);

            assertEquals(1, log.lines(Level.WARN).size());
        }
    }

    // ------------------------------------------------------------- the provider's keys

    /**
     * Production's key source, over HTTP: kept, and fetched again for an unknown key at most twice in half a minute,
     * whatever anyone posts. A token without a usable algorithm never causes a fetch.
     */
    @Test
    void whatAnyonePostsCannotMakePressroomHammerTheProvider() throws Exception {
        AtomicInteger fetches = new AtomicInteger();
        ECKey key = new ECKeyGenerator(Curve.P_256).keyID("right").generate();
        HttpServer provider = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        provider.createContext("/jwks", exchange -> {
            fetches.incrementAndGet();
            byte[] jwks = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, jwks.length);
            exchange.getResponseBody().write(jwks);
            exchange.close();
        });
        provider.start();
        try {
            ClientRegistration registration = ClientRegistration.withClientRegistration(OPEN)
                    .jwkSetUri("http://127.0.0.1:" + provider.getAddress().getPort() + "/jwks").build();
            LogoutTokens fetching = new LogoutTokens(_ -> registration, LogoutTokens::fetched, Clock.systemUTC());

            fetching.check(SsoSettings.PUBLIC_ID, new PlainJWT(JWTClaimsSet.parse(right())).serialize());
            fetching.check(SsoSettings.PUBLIC_ID, "junk");
            assertEquals(0, fetches.get());

            assertTrue(fetching.check(SsoSettings.PUBLIC_ID, signedBy(key, "right")).isPresent());
            try (SsoLogCapture log = SsoLogCapture.start()) {
                for (int i = 0; i < 50; i++) {
                    assertTrue(fetching.check(SsoSettings.PUBLIC_ID, signedBy(key, UUID.randomUUID().toString())).isEmpty());
                }
                assertEquals(List.of(), log.lines(Level.WARN), "nor fill the log");
            }
            assertTrue(fetches.get() <= 2, "fetched " + fetches.get() + " times");
            assertTrue(fetching.check(SsoSettings.PUBLIC_ID, signedBy(key, "right")).isPresent(),
                    "a flood does not keep a real sign-out out");
        } finally {
            provider.stop(0);
        }
    }

    @Test
    void aProviderThatDoesNotAnswerIsNoYes() {
        ClientRegistration unreachable = ClientRegistration.withClientRegistration(OPEN)
                .jwkSetUri("http://127.0.0.1:1/jwks").build();

        LogoutTokens fetching = new LogoutTokens(_ -> unreachable, LogoutTokens::fetched, Clock.systemUTC());
        try (SsoLogCapture log = SsoLogCapture.start()) {
            for (int i = 0; i < 20; i++) {
                assertEquals(Optional.empty(), fetching.check(SsoSettings.PUBLIC_ID,
                        SsoStubProvider.logoutToken(OPEN, "sub-1", "sid-1")));
            }
            int warnings = log.lines(Level.WARN).size();
            assertTrue(warnings >= 1 && warnings <= 2, "one for each fetch that failed, not for each call: " + warnings);
        }
    }

    private static String signedBy(ECKey key, String keyId) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(keyId).build(),
                JWTClaimsSet.parse(right()));
        jwt.sign(new ECDSASigner(key));
        return jwt.serialize();
    }
}
