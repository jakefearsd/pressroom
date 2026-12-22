package com.wikantik.pressroom.ui.core.security;

import com.wikantik.pressroom.ui.core.PressroomSession;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.rememberme.TokenBasedRememberMeServices;

/**
 * Signs the browser out of Pressroom: the session goes, the security context is cleared, and any
 * remember-me cookie is cancelled so that it cannot sign the person back in. It says nothing to a
 * sign-in provider ({@code SsoSignOut}).
 */
public final class LocalSignOut {

    private static final Logger log = LoggerFactory.getLogger(LocalSignOut.class);

    private LocalSignOut() {
    }

    /** Ends the request's session, if it has one that has not ended meanwhile. The caller answers the request. */
    @SuppressFBWarnings(
            value = {"HTTPONLY_COOKIE", "INSECURE_COOKIE"},
            justification = "This cookie only cancels the remember-me cookie: no value and Max-Age 0, so "
                    + "the browser deletes it and holds nothing a script or a plain-http hop could read.")
    public static void end(HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            try {
                session.removeAttribute(PressroomSession.PRESSROOM_SESSION);
                session.invalidate();
            } catch (IllegalStateException e) {
                log.debug("The session ended by itself while it was being signed out", e);
            }
        }
        SecurityContextHolder.clearContext();
        // As TokenBasedRememberMeServices cancels it: the same name and path, or the browser keeps it.
        Cookie cancel = new Cookie(TokenBasedRememberMeServices.SPRING_SECURITY_REMEMBER_ME_COOKIE_KEY, null);
        String contextPath = request.getContextPath();
        cancel.setPath(contextPath == null || contextPath.isEmpty() ? "/" : contextPath);
        cancel.setMaxAge(0);
        response.addCookie(cancel);
    }
}
