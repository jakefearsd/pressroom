package com.wikantik.pressroom.ui.core.security.sso;

import java.util.Map;

import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;

/**
 * A client registration shaped like the one {@link LazyOidcClientRegistrationRepository}
 * builds from discovery, but pointing at {@code http://provider.test}, which nothing
 * ever contacts: tests stub the token endpoint and the ID token decoder.
 */
public final class SsoTestRegistrations {

    /** The stub provider's issuer. */
    public static final String PROVIDER = "http://provider.test";
    /** The stub registration's client id: the ID token's audience. */
    public static final String CLIENT_ID = "pressroom-test";
    /** The stub registration's client secret, distinctive so a test can look for it anywhere. */
    public static final String CLIENT_SECRET = "stub-client-secret-7c41e9";

    /** The stub staff realm's issuer. */
    public static final String STAFF_PROVIDER = "http://staff.test/realms/internal";
    /** The staff registration's client id. */
    public static final String STAFF_CLIENT_ID = "pressroom-staff-test";
    /** The staff registration's client secret, distinctive for the same reason. */
    public static final String STAFF_CLIENT_SECRET = "stub-staff-secret-e08b52";

    private SsoTestRegistrations() {
    }

    /** @return the {@code oidc} registration */
    public static ClientRegistration registration() {
        return registration(SsoSettings.PUBLIC_ID, CLIENT_ID, CLIENT_SECRET, PROVIDER, SsoPaths.CALLBACK);
    }

    /** @return the {@code internal} registration */
    public static ClientRegistration staff() {
        return registration(SsoSettings.STAFF_ID, STAFF_CLIENT_ID, STAFF_CLIENT_SECRET, STAFF_PROVIDER,
                SsoPaths.STAFF_CALLBACK);
    }

    /** @return the {@code oidc} registration of a provider that offers no sign-out address, as Google does not */
    public static ClientRegistration withoutSignOut() {
        return ClientRegistration.withClientRegistration(registration()).providerConfigurationMetadata(Map.of()).build();
    }

    /** @return the {@code oidc} registration when Google itself is the public sign-in's provider */
    public static ClientRegistration google() {
        return ClientRegistration.withClientRegistration(withoutSignOut())
                .authorizationUri(ReaderClaims.GOOGLE_ISSUER + "/o/oauth2/v2/auth")
                .issuerUri(ReaderClaims.GOOGLE_ISSUER).build();
    }

    private static ClientRegistration registration(String id, String clientId, String clientSecret, String provider,
            String callback) {
        return ClientRegistration.withRegistrationId(id)
                .clientId(clientId)
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}" + callback)
                .scope("openid", "profile", "email")
                .authorizationUri(provider + "/authorize")
                .tokenUri(provider + "/token")
                .jwkSetUri(provider + "/jwks")
                .issuerUri(provider)
                .providerConfigurationMetadata(Map.of("end_session_endpoint", provider + "/logout"))
                .userNameAttributeName("sub")
                .clientName("Google")
                .build();
    }

    /** @return a repository that knows only the {@code oidc} registration */
    public static ClientRegistrationRepository present() {
        ClientRegistration registration = registration();
        return id -> SsoSettings.PUBLIC_ID.equals(id) ? registration : null;
    }

    /** @return a repository that knows both registrations */
    public static ClientRegistrationRepository both() {
        ClientRegistration open = registration();
        ClientRegistration staff = staff();
        return id -> SsoSettings.STAFF_ID.equals(id) ? staff : SsoSettings.PUBLIC_ID.equals(id) ? open : null;
    }
}
