package com.wikantik.pressroom.ui.core.security.sso;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives each request of the UI chain the rights {@link SessionRights} says its session has.
 *
 * <p>For the request only. The context it finds is the very object the session holds, so it
 * never changes that one: it puts a new context in its place, and nothing saves it.
 */
public class SessionRightsFilter extends OncePerRequestFilter {

    private final SessionRights rights;

    /** @param rights the rule */
    public SessionRightsFilter(SessionRights rights) {
        this.rights = rights;
    }

    // Identity on purpose: tokens compare equal by principal, details and authorities, so a limited
    // one equals the sign-in of a reader made administrator since, and must still replace it.
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication signedIn = SecurityContextHolder.getContext().getAuthentication();
        Authentication effective = rights.effective(signedIn, request.getSession(false));
        if (effective != signedIn) {
            SecurityContext forThisRequest = SecurityContextHolder.createEmptyContext();
            forThisRequest.setAuthentication(effective);
            SecurityContextHolder.setContext(forThisRequest);
        }
        chain.doFilter(request, response);
    }
}
