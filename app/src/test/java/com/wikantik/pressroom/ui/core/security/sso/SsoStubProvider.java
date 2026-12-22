package com.wikantik.pressroom.ui.core.security.sso;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * A provider that is never contacted: its token endpoint answers here, with an ID token for whoever
 * last "signed in" at each issuer, signed by a key made for the test. State, nonce, signature, issuer,
 * audience and expiry are still checked by the production code.
 */
public final class SsoStubProvider {

    /** One thing wrong with an ID token that is right in every other way. */
    public enum Forgery { NONCE, AUDIENCE, ISSUER, EXPIRED, KEY }

    private static final KeyPair KEYS = rsaKeys();
    private static final KeyPair OTHER_KEYS = rsaKeys();

    private final Map<String, Map<String, Object>> people = new HashMap<>();
    private final AtomicReference<RuntimeException> failure = new AtomicReference<>();
    private String lastIdToken;
    private Forgery forgery;

    /**
     * Who is signed in at this issuer from now on: the token's {@code sub} and its other claims. The token
     * says they signed in just now, unless the claims give another {@code auth_time}, or null for none.
     */
    public void signedInAt(String issuer, String subject, Map<String, Object> claims) {
        Map<String, Object> person = new HashMap<>(claims);
        person.put("sub", subject);
        people.put(issuer, person);
    }

    /** Every code exchange fails like this, or works again with null. */
    public void failWith(RuntimeException ex) {
        failure.set(ex);
    }

    /** Every ID token is wrong in this one way, or right again with null. */
    public void forge(Forgery wrong) {
        forgery = wrong;
    }

    /** The ID token most recently issued. */
    public String lastIdToken() {
        return lastIdToken;
    }

    /** The token endpoint. */
    public OAuth2AccessTokenResponse exchange(OAuth2AuthorizationCodeGrantRequest grant) {
        if (failure.get() != null) {
            throw failure.get();
        }
        ClientRegistration client = grant.getClientRegistration();
        String issuer = client.getProviderDetails().getIssuerUri();
        String nonce = grant.getAuthorizationExchange().getAuthorizationRequest()
                .getAttribute(OidcParameterNames.NONCE);
        // An hour past its end, so no allowance for clock skew saves it.
        Instant now = forgery == Forgery.EXPIRED ? Instant.now().minusSeconds(3900) : Instant.now();
        KeyPair keys = forgery == Forgery.KEY ? OTHER_KEYS : KEYS;
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(forgery == Forgery.ISSUER ? "http://elsewhere.test" : issuer)
                .audience(List.of(forgery == Forgery.AUDIENCE ? "another-client" : client.getClientId()))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .claim(OidcParameterNames.NONCE, sha256(forgery == Forgery.NONCE ? "another" : nonce))
                .claim(IdTokenClaimNames.AUTH_TIME, now.getEpochSecond())
                .claims(all -> {
                    all.putAll(people.get(issuer));
                    all.values().removeIf(Objects::isNull);
                })
                .build();
        lastIdToken = NimbusJwtEncoder
                .withKeyPair((RSAPublicKey) keys.getPublic(), (RSAPrivateKey) keys.getPrivate()).build()
                .encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims))
                .getTokenValue();
        return OAuth2AccessTokenResponse.withToken("access-token")
                .tokenType(OAuth2AccessToken.TokenType.BEARER)
                .expiresIn(3600)
                .additionalParameters(Map.of(OidcParameterNames.ID_TOKEN, lastIdToken))
                .build();
    }

    /** Production's decoder fetches the provider's JWK set; this one knows the test key. */
    public JwtDecoder decoder(ClientRegistration registration) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(), new OidcIdTokenValidator(registration)));
        return decoder;
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static KeyPair rsaKeys() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
