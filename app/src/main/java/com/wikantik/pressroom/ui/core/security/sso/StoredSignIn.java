package com.wikantik.pressroom.ui.core.security.sso;

import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

/**
 * The sign-in a session holds, which is not always the one its requests run under: {@link SessionRights}
 * may give those a {@link LimitedAuthentication}.
 */
public final class StoredSignIn {

    private StoredSignIn() {
    }

    /** @return the session's own sign-in; null for no session, one without, or one that has just ended */
    public static Authentication of(HttpSession session) {
        if (session == null) {
            return null;
        }
        try {
            return session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)
                    instanceof SecurityContext held ? held.getAuthentication() : null;
        } catch (IllegalStateException ended) {
            return null;
        }
    }
}
