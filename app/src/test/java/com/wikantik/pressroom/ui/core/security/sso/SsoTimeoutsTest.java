package com.wikantik.pressroom.ui.core.security.sso;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.client.authentication.OAuth2LoginAuthenticationToken;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * A provider that takes the call and never answers may not hold a sign-in, or the thread that serves it, for
 * longer than a few seconds. As production wires it: nothing here is handed a client of its own.
 */
class SsoTimeoutsTest {

    /** Well over the longest a call may take, and well under any default. */
    private static final Duration PATIENCE = Duration.ofSeconds(12);

    private final CountDownLatch over = new CountDownLatch(1);
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private HttpServer server;
    private String provider;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(threads);
        server.createContext("/", _ -> silence());
        server.createContext("/issues/token", this::issue);
        server.start();
        provider = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        over.countDown();
        server.stop(0);
        threads.close();
    }

    private void silence() {
        try {
            over.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    /** A token endpoint that does answer, so that the keys are asked for next. */
    private void issue(HttpExchange exchange) throws IOException {
        String idToken = SsoStubProvider.signed(Map.of("iss", provider + "/issues", "sub", "s"), "JWT", true);
        json(exchange, "{\"access_token\":\"a\",\"token_type\":\"Bearer\",\"id_token\":\"" + idToken + "\"}");
    }

    private static void json(HttpExchange exchange, String text) throws IOException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private ClientRegistration registration(String at) {
        return ClientRegistration.withClientRegistration(SsoTestRegistrations.registration())
                .tokenUri(at + "/token").jwkSetUri(at + "/jwks").issuerUri(at).userInfoUri(at + "/userinfo").build();
    }

    private void exchange(String at) {
        ClientRegistration client = registration(at);
        OAuth2AuthorizationRequest sent = OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri(at + "/authorize").clientId(client.getClientId()).scope("openid")
                .redirectUri("https://blog.example/cb").state("st").build();
        OAuth2AuthorizationResponse answered = OAuth2AuthorizationResponse.success("c")
                .redirectUri("https://blog.example/cb").state("st").build();
        SsoLogin.oidcManager(null, null, SsoCeremonyFilter.ID_TOKEN_ONLY).authenticate(
                new OAuth2LoginAuthenticationToken(client, new OAuth2AuthorizationExchange(sent, answered)));
    }

    private static void assertGivesUp(Executable call) {
        AuthenticationException ex = assertTimeoutPreemptively(PATIENCE,
                () -> assertThrows(AuthenticationException.class, call));
        assertTrue(CauseChain.below(ex).stream().anyMatch(InterruptedIOException.class::isInstance),
                "timed out, and not refused for another reason: " + ex);
    }

    @Test
    void theTokenCallGivesUp() {
        assertGivesUp(() -> exchange(provider));
    }

    @Test
    void theCallForTheKeysGivesUp() {
        assertGivesUp(() -> exchange(provider + "/issues"));
    }

    private OidcUserRequest person(String at) {
        OAuth2AccessToken access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "a", Instant.now(),
                Instant.now().plusSeconds(60), Set.of("openid", "profile", "email"));
        OidcIdToken idToken = OidcIdToken.withTokenValue("t").issuer(at).subject("s").build();
        return new OidcUserRequest(registration(at), access, idToken);
    }

    @Test
    void theUserInfoCallGivesUp() {
        assertGivesUp(() -> new ReaderOidcUserService(mock(ReaderAccounts.class)).loadUser(person(provider)));
    }

    @Test
    void userInfoIsAskedForWithTheAccessTokenAndIsOfThePersonInTheIdToken() {
        AtomicReference<String> sent = new AtomicReference<>();
        server.createContext("/good/userinfo", exchange -> {
            sent.set(exchange.getRequestHeaders().getFirst("Authorization"));
            json(exchange, "{\"sub\":\"s\",\"email\":\"a@b.c\"}");
        });
        assertEquals("a@b.c", SsoHttp.userInfo().loadUser(person(provider + "/good")).getEmail());
        assertEquals("Bearer a", sent.get());

        server.createContext("/someone/userinfo", exchange -> json(exchange, "{\"sub\":\"other\"}"));
        server.createContext("/nobody/userinfo", exchange -> json(exchange, "{\"email\":\"a@b.c\"}"));
        server.createContext("/broken/userinfo", exchange -> {
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        for (String path : List.of("/someone", "/nobody", "/broken")) {
            assertThrows(OAuth2AuthenticationException.class,
                    () -> SsoHttp.userInfo().loadUser(person(provider + path)), path);
        }
    }

    /** The provider's own error code reaches the log line and decides what the visitor is told. */
    @Test
    void aRefusedCodeKeepsTheProvidersErrorCode() {
        server.createContext("/refuses/token", exchange -> {
            byte[] body = "{\"error\":\"invalid_grant\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(400, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        OAuth2AuthenticationException ex = assertThrows(OAuth2AuthenticationException.class,
                () -> exchange(provider + "/refuses"));
        assertEquals("invalid_grant", ex.getError().getErrorCode());
    }

    /** What the ID token's own checks were before: signature, issuer, audience, times and nonce. */
    @Test
    void anIdTokenIsCheckedByTheProvidersKeysAndItsClaims() {
        String at = provider + "/keys";
        server.createContext("/keys/jwks", exchange -> json(exchange, SsoStubProvider.publicKeys()));
        ClientRegistration client = registration(at);
        Map<String, Object> good = new HashMap<>(Map.of("iss", at, "sub", "s", "aud", client.getClientId(),
                "iat", Instant.now().getEpochSecond(), "exp", Instant.now().plusSeconds(60).getEpochSecond()));
        assertEquals("s", SsoHttp.idTokens(client).decode(SsoStubProvider.signed(good, "JWT", true)).getSubject());
        assertThrows(JwtException.class, () -> SsoHttp.idTokens(client).decode(SsoStubProvider.signed(good, "JWT", false)));
        for (Map.Entry<String, Object> wrong : Map.<String, Object>of("iss", provider, "aud", "someone-else",
                "exp", Instant.now().minusSeconds(120).getEpochSecond()).entrySet()) {
            Map<String, Object> bad = new HashMap<>(good);
            bad.put(wrong.getKey(), wrong.getValue());
            assertThrows(JwtException.class,
                    () -> SsoHttp.idTokens(client).decode(SsoStubProvider.signed(bad, "JWT", true)), wrong.getKey());
        }
    }

    /** An issuer that names another in its metadata would have that one's tokens believed. */
    @Test
    void discoveryTakesTheMetadataOfTheIssuerItAskedAndNoOther() {
        String at = provider + "/realm";
        server.createContext("/realm/.well-known/openid-configuration", exchange -> json(exchange, metadata(at)));
        ClientRegistration found = SsoHttp.discover(at).registrationId("oidc").clientId("c").build();
        assertEquals(at, found.getProviderDetails().getIssuerUri());
        assertEquals(at + "/jwks", found.getProviderDetails().getJwkSetUri());
        assertEquals(at + "/logout", found.getProviderDetails().getConfigurationMetadata().get("end_session_endpoint"));

        server.createContext("/other/.well-known/openid-configuration", exchange -> json(exchange, metadata(at)));
        assertThrows(IllegalStateException.class, () -> SsoHttp.discover(provider + "/other"));
    }

    private static String metadata(String issuer) {
        return """
                {"issuer":"%1$s","authorization_endpoint":"%1$s/authorize","token_endpoint":"%1$s/token",
                "jwks_uri":"%1$s/jwks","userinfo_endpoint":"%1$s/userinfo","end_session_endpoint":"%1$s/logout",
                "response_types_supported":["code"],"subject_types_supported":["public"],
                "id_token_signing_alg_values_supported":["RS256"]}""".formatted(issuer);
    }

    @Test
    void aProviderWithoutKeysCannotVouchForAnybody() {
        ClientRegistration keyless = ClientRegistration.withClientRegistration(SsoTestRegistrations.registration())
                .jwkSetUri(null).build();
        assertThrows(OAuth2AuthenticationException.class, () -> SsoHttp.idTokens(keyless));
    }

    /** Asked by both providers' repositories, and three times over by a sign-in: so each time must be short. */
    @Test
    void discoveryGivesUp() {
        LazyOidcClientRegistrationRepository repository = new LazyOidcClientRegistrationRepository(
                new SsoSettings("id", "s", provider, ""), SsoSettings.STAFF_ID, SsoPaths.STAFF_CALLBACK);
        try (SsoLogCapture log = SsoLogCapture.start()) {
            assertFalse(assertTimeoutPreemptively(PATIENCE, repository::tryResolveOnce));
            assertTrue(log.lines(org.apache.logging.log4j.Level.WARN).get(0).contains("SocketTimeoutException"),
                    log.lines(org.apache.logging.log4j.Level.WARN).toString());
        }
    }
}
