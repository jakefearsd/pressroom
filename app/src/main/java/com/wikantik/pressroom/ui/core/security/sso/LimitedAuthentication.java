package com.wikantik.pressroom.ui.core.security.sso;

import com.wikantik.pressroom.ui.restapi.auth.Caller;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;

/**
 * A signed-in session that may do what a reader may, whatever its account holds: the same
 * person and the same request details, with the one authority {@code reader}. Made by
 * {@link SessionRights} for one request and never stored in a session.
 */
public final class LimitedAuthentication extends AbstractAuthenticationToken {

    private static final long serialVersionUID = 1L;

    // Whatever the sign-in's principal is; never serialized, since it is never stored.
    @SuppressWarnings("serial")
    private final Object principal;

    /** @param original the sign-in whose rights are withheld */
    LimitedAuthentication(Authentication original) {
        super(AuthorityUtils.createAuthorityList("reader"));
        this.principal = original.getPrincipal();
        Caller.copyMark(original, this);
        setAuthenticated(true);
    }

    @Override
    public Object getPrincipal() {
        return principal;
    }

    /** None: nothing downstream needs them. */
    @Override
    public Object getCredentials() {
        return null;
    }
}
