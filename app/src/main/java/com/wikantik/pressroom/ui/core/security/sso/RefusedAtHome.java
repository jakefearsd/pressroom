package com.wikantik.pressroom.ui.core.security.sso;

import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;

/**
 * A public sign-in the provider confirmed and Pressroom declined. The browser is signed in at the provider all the
 * same, so {@link SsoFailureHandler} needs the ID token, to end that when the browser signs out here.
 */
class RefusedAtHome extends OAuth2AuthenticationException {

    private static final long serialVersionUID = 1L;

    private final String idToken;

    /**
     * @param idToken what the provider signed, checked already; not in the message, which may be logged
     * @param cause   why, or null when the sign-in names nobody
     */
    RefusedAtHome(String reason, String idToken, ReaderSignInRefused cause) {
        super(new OAuth2Error(ReaderOidcUserService.REFUSED, reason, null), reason, cause);
        this.idToken = idToken;
    }

    String idToken() {
        return idToken;
    }
}
