/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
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
package com.wikantik.pressroom.ui.controllers.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.List;

import com.wikantik.pressroom.ui.core.security.sso.SsoPaths;
import com.wikantik.pressroom.ui.core.security.sso.SsoSessions;
import com.wikantik.pressroom.ui.core.security.sso.SsoSignOut;
import com.wikantik.pressroom.ui.core.security.sso.SsoSignedOutFilter;
import com.wikantik.pressroom.ui.core.security.sso.SsoTestRegistrations;
import com.wikantik.pressroom.ui.core.security.sso.SsoUnlock;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.junit.jupiter.api.Test;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.ui.Model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link RedirectController}, which exists so that a handful of
 * bare JSPs are reachable through the {@code .rol} dispatcher.
 *
 * <p>Each handler names a JSP as a string. Nothing at compile time checks that
 * the file is there, and a wrong name is a 404 or a blank page at runtime, so
 * these tests check both the returned target and that the file it names exists.
 */
class RedirectControllerTest {

    private static final Path WEBAPP = findWebapp();

    private static final String LOGIN = "/pressroom/pressroom-ui/login.rol";

    private final RedirectController controller = signingOutWith(null);
    private final MockHttpSession session = new MockHttpSession();
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom/pressroom-ui/logout.rol");
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    /** @param signOut the sign-in providers' sign-out, or null for single sign-on off */
    private static RedirectController signingOutWith(SsoSignOut signOut) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (signOut != null) {
            beans.addBean("signOut", signOut);
        }
        return new RedirectController(beans.getBeanProvider(SsoSignOut.class));
    }

    private static SsoSignOut bothRealms() {
        return new SsoSignOut(SsoTestRegistrations.both(), () -> "https://blog.example/pressroom", Clock.systemUTC());
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    /** A request of a session that signed in as {@code signedIn}, running under {@code now}. */
    private void signedIn(Authentication signedIn, Authentication now) {
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(signedIn));
        SecurityContextHolder.setContext(new SecurityContextImpl(now));
        request.setContextPath("/pressroom");
        request.setSession(session);
    }

    private void unlocked() {
        session.setAttribute(SsoUnlock.SESSION_ATTRIBUTE, new SsoUnlock("boss", Instant.now(), "staff.token", "sid"));
    }

    /** What signing out does whoever signs out: the session and the remember-me cookie are gone. */
    private void assertEndedHere() {
        assertTrue(session.isInvalid());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        Cookie cancelled = response.getCookie("remember-me");
        assertNotNull(cancelled);
        assertEquals(0, cancelled.getMaxAge());
        assertEquals("/pressroom", cancelled.getPath());
        assertTrue(cancelled.getValue() == null || cancelled.getValue().isEmpty());
    }

    private void assertSignsOutAsToday(SsoSignOut signOut) throws Exception {
        signingOutWith(signOut).logout(request, response);

        assertEndedHere();
        assertEquals(LOGIN, response.getRedirectedUrl());
        assertNull(response.getHeader("Referrer-Policy"));
        assertNull(request.getSession(false), "nothing is left waiting");
    }

    @Test
    void loginRedirectForwardsToItsJsp() {
        assertForwardsToExistingJsp("/pressroom-ui/login-redirect.jsp", controller.loginRedirect());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aPasswordSessionSignsOutAsToday(boolean ssoOn) throws Exception {
        Authentication author = UsernamePasswordAuthenticationToken.authenticated("author", null, List.of());
        signedIn(author, author);

        assertSignsOutAsToday(ssoOn ? bothRealms() : null);
    }

    @Test
    void googleDirectlySignsOutAsToday() throws Exception {
        Authentication reader = SsoSessions.publicSignIn("reader", "reader");
        signedIn(reader, reader);

        assertSignsOutAsToday(new SsoSignOut(id -> SsoTestRegistrations.withoutSignOut(),
                () -> "https://blog.example/pressroom", Clock.systemUTC()));
    }

    @Test
    void anUnlockedSessionEndsStaffThenPublic() throws Exception {
        Authentication boss = SsoSessions.publicSignIn("boss", "admin");
        signedIn(boss, boss);
        unlocked();

        signingOutWith(bothRealms()).logout(request, response);

        assertEndedHere();
        assertTrue(response.getRedirectedUrl().startsWith(SsoTestRegistrations.STAFF_PROVIDER + "/logout?"));
        assertEquals("no-referrer", response.getHeader("Referrer-Policy"));
        HttpSession fresh = request.getSession(false);
        assertNotSame(session, fresh);
        List<String> waiting = Collections.list(fresh.getAttributeNames());
        assertEquals(1, waiting.size(), "nothing of the old session is carried over");
        MockHttpServletRequest back = new MockHttpServletRequest("GET", SsoPaths.SIGNED_OUT);
        back.setSession(fresh);
        MockHttpServletResponse next = new MockHttpServletResponse();
        new SsoSignedOutFilter(bothRealms()).doFilter(back, next, new MockFilterChain());
        assertTrue(next.getRedirectedUrl().startsWith(SsoTestRegistrations.PROVIDER + "/logout?"));
    }

    /** The request runs under the limited copy, which knows neither the provider nor the token. */
    @Test
    void aLimitedSessionEndsPublicOnly() throws Exception {
        signedIn(SsoSessions.publicSignIn("boss", "admin"), SsoSessions.limited("boss"));

        signingOutWith(bothRealms()).logout(request, response);

        assertEndedHere();
        assertTrue(response.getRedirectedUrl().startsWith(SsoTestRegistrations.PROVIDER + "/logout?id_token_hint=t&"),
                response.getRedirectedUrl());
        assertNull(request.getSession(false));
    }

    @Test
    void theSessionEndsEvenWhenTheAddressCannotBeBuilt() throws Exception {
        Authentication boss = SsoSessions.publicSignIn("boss", "admin");
        signedIn(boss, boss);
        unlocked();

        assertSignsOutAsToday(new SsoSignOut(SsoTestRegistrations.both(), () -> {
            throw new IllegalStateException("no database");
        }, Clock.systemUTC()));
    }

    @Test
    void signingOutTwiceLandsOnTheLoginPage() throws Exception {
        signedIn(SsoSessions.publicSignIn("boss", "admin"), null);
        session.invalidate();

        signingOutWith(bothRealms()).logout(request, response);
        assertEquals(LOGIN, response.getRedirectedUrl(), "a session that ended in the meantime");

        request.setSession(null);
        MockHttpServletResponse again = new MockHttpServletResponse();
        signingOutWith(bothRealms()).logout(request, again);
        assertEquals(LOGIN, again.getRedirectedUrl(), "no session at all");
        assertNull(request.getSession(false), "and none is made");
    }

    @Test
    void accessDeniedResolvesThroughTheDeniedTilesView() {
        // The interceptor sends every permission failure here. Before this
        // handler existed the target had no .rol suffix, the dispatcher never
        // saw it, and every denial showed a bare 404 instead of this page.
        // Returning the ".denied" view name (rather than forwarding straight
        // to the raw JSP) is what gives denied.jsp the .tiles-errorpage
        // layout's head/banner/footer chrome and design-system CSS -- see
        // PressroomViewResolverTest for the view registration, and denied.jsp
        // still exists on disk as the content that view forwards to.
        Model model = new ExtendedModelMap();
        assertEquals(".denied", controller.accessDenied(model));
        assertTrue(Files.exists(WEBAPP.resolve("pressroom-ui/errors/denied.jsp")),
                ".denied's tiles content target is missing");
        // Without a pageTitle the errorpage layout falls back to the generic
        // `error` key, which put "Error" in the tab for a permission answer.
        assertEquals("denied.title", model.getAttribute("pageTitle"));
    }

    @Test
    void homeRedirectsToTheSiteRoot() {
        assertEquals("redirect:/", controller.home());
    }

    @Test
    void theseTargetsAreReachableWithoutSigningInOrPickingAWeblog() {
        // The logout and access-denied pages in particular are needed by
        // visitors who have just lost, or never had, a session.
        assertFalse(controller.isUserRequired());
        assertFalse(controller.isWeblogRequired());
        assertEquals(List.of(), controller.requiredGlobalPermissionActions());
    }

    private static void assertForwardsToExistingJsp(String jspPath, String returnedView) {
        assertEquals("forward:" + jspPath, returnedView);
        assertTrue(Files.exists(WEBAPP.resolve(jspPath.substring(1))),
                "handler forwards to " + jspPath + ", but no such file exists under "
                        + WEBAPP.toAbsolutePath() + " -- the forward would 404 at runtime");
    }

    /**
     * The JSPs are not on the test classpath, only in the source tree, and the
     * working directory depends on how the tests were launched (Maven runs them
     * from {@code app/}, other runners from the project root).
     */
    private static Path findWebapp() {
        for (Path candidate : List.of(Path.of("src/main/webapp"), Path.of("app/src/main/webapp"))) {
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException(
                "Could not find src/main/webapp from working directory "
                        + Path.of("").toAbsolutePath()
                        + ". Add the right relative path here so the forward targets can be checked.");
    }
}
