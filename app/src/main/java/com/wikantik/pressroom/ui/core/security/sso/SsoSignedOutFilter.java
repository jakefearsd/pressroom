package com.wikantik.pressroom.ui.core.security.sso;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Answers {@link SsoPaths#SIGNED_OUT}, where a provider returns the browser it has signed out: on to the
 * second provider when one waits ({@link SsoSignOut#begin}), once, and otherwise to the login page. It
 * reads no parameter, and asks the business tier nothing, so it has no persistence session to release.
 */
public class SsoSignedOutFilter extends OncePerRequestFilter {

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"GET".equals(request.getMethod())
                || !SsoPaths.SIGNED_OUT.equals(SsoPaths.pathWithinApplication(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String waiting = SsoSignOut.takeWaiting(request.getSession(false));
        if (waiting == null) {
            response.sendRedirect(request.getContextPath() + SsoPaths.LOGIN_PAGE);
        } else {
            SsoSignOut.send(response, waiting);
        }
    }
}
