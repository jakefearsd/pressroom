/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.  For additional information regarding
 * copyright in this work, please see the NOTICE file in the top level
 * directory of this distribution.
 */
package com.wikantik.pressroom.ui.core.security;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * Refuses a password sign-in from a blocked address ({@link LoginThrottle})
 * before the password is looked at, by sending it back to the sign-in page
 * with {@code error=blocked}. It answers the same for every username, so it
 * says nothing about which accounts exist. Only the sign-in POST is touched.
 */
public final class LoginThrottleFilter extends OncePerRequestFilter {

    /** Where a blocked attempt lands, relative to the context path. */
    static final String BLOCKED_TARGET = "/pressroom-ui/login.rol?error=blocked";

    private final LoginThrottle throttle;
    private final String processingUrl;

    public LoginThrottleFilter(LoginThrottle throttle, String processingUrl) {
        this.throttle = throttle;
        this.processingUrl = processingUrl;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // The DECODED path, as the form-login matcher sees it: the raw request
        // URI would let "/pressroom%5Fj_security_check" past the throttle and
        // still be signed in.
        return !"POST".equals(request.getMethod())
                || !processingUrl.equals(UrlPathHelper.defaultInstance.getPathWithinApplication(request));
    }

    @Override
    @SuppressFBWarnings(
            value = "UNVALIDATED_REDIRECT",
            justification = "The target is a constant path under the context.")
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (throttle.isBlocked(request.getRemoteAddr())) {
            response.sendRedirect(request.getContextPath() + BLOCKED_TARGET);
            return;
        }
        chain.doFilter(request, response);
    }
}
