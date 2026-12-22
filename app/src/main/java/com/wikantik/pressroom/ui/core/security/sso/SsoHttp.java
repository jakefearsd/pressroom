package com.wikantik.pressroom.ui.core.security.sso;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.converter.ClaimTypeConverter;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The calls Pressroom makes to a sign-in provider: what Spring Security would send, but each given up after a few
 * seconds. Spring's own wait for ever, or for half a minute, and a visitor and a thread wait with them.
 */
final class SsoHttp {

    private static final Duration CONNECT = Duration.ofSeconds(3);
    private static final Duration READ = Duration.ofSeconds(5);

    private static final ParameterizedTypeReference<Map<String, Object>> CLAIMS = new ParameterizedTypeReference<>() { };

    private static final String NO_USER_INFO = "invalid_user_info_response";

    private SsoHttp() {
    }

    private static RestClient.Builder impatient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT);
        factory.setReadTimeout(READ);
        return RestClient.builder().requestFactory(factory);
    }

    /** Exchanges the code. The converters and the error handler are the client's own defaults. */
    static OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokens() {
        OAuth2ErrorResponseErrorHandler errors = new OAuth2ErrorResponseErrorHandler();
        RestClientAuthorizationCodeTokenResponseClient client = new RestClientAuthorizationCodeTokenResponseClient();
        client.setRestClient(impatient()
                .configureMessageConverters(converters -> {
                    converters.addCustomConverter(new FormHttpMessageConverter());
                    converters.addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter());
                })
                .defaultStatusHandler(HttpStatusCode::isError,
                        (request, response) -> errors.handleError(request.getURI(), request.getMethod(), response))
                .build());
        return client;
    }

    /** Asks for the person's claims; {@link OidcUserService} checks that they are of the person in the ID token. */
    static OidcUserService userInfo() {
        RestClient client = impatient().build();
        OidcUserService service = new OidcUserService();
        service.setOauth2UserService(request -> claims(client, request));
        return service;
    }

    private static OAuth2User claims(RestClient client, OAuth2UserRequest request) {
        ClientRegistration.ProviderDetails.UserInfoEndpoint endpoint =
                request.getClientRegistration().getProviderDetails().getUserInfoEndpoint();
        Map<String, Object> claims;
        try {
            claims = client.get().uri(URI.create(endpoint.getUri())).accept(MediaType.APPLICATION_JSON)
                    .headers(headers -> headers.setBearerAuth(request.getAccessToken().getTokenValue()))
                    .retrieve().body(CLAIMS);
        } catch (RestClientException ex) {
            throw new OAuth2AuthenticationException(new OAuth2Error(NO_USER_INFO), ex);
        }
        if (claims == null || claims.get(endpoint.getUserNameAttributeName()) == null) {
            throw new OAuth2AuthenticationException(NO_USER_INFO);
        }
        return new DefaultOAuth2User(List.of(), claims, endpoint.getUserNameAttributeName());
    }

    /**
     * Checks an ID token as {@link OidcIdTokenDecoderFactory} does, which cannot be given a client: RS256 by the
     * provider's published keys, the times, and what {@link OidcIdTokenValidator} asks of the claims.
     */
    static JwtDecoder idTokens(ClientRegistration registration) {
        String keys = registration.getProviderDetails().getJwkSetUri();
        if (keys == null || keys.isBlank()) {
            throw new OAuth2AuthenticationException(new OAuth2Error("missing_signature_verifier"));
        }
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSource(LogoutTokens.fetched(registration))
                .jwsAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(), new OidcIdTokenValidator(registration)));
        decoder.setClaimSetConverter(new ClaimTypeConverter(OidcIdTokenDecoderFactory.createDefaultClaimTypeConverters()));
        return decoder;
    }

    /**
     * Reads the provider's metadata.
     *
     * @throws IllegalStateException when it is another issuer's than the one asked, whose tokens would then be believed
     */
    static ClientRegistration.Builder discover(String issuer) {
        Map<String, Object> metadata = impatient().build().get()
                .uri(URI.create(issuer + "/.well-known/openid-configuration")).retrieve().body(CLAIMS);
        if (metadata == null || !issuer.equals(metadata.get("issuer"))) {
            throw new IllegalStateException("the metadata is not this issuer's");
        }
        return ClientRegistrations.fromOidcConfiguration(metadata);
    }
}
