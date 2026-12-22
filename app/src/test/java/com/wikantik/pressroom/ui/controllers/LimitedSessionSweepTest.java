package com.wikantik.pressroom.ui.controllers;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.pojos.GlobalPermission;
import com.wikantik.pressroom.pojos.PressroomPermission;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.controllers.core.AccountController;
import com.wikantik.pressroom.ui.core.security.sso.SsoSessions;
import com.wikantik.pressroom.ui.restapi.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import static java.util.stream.Collectors.toSet;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * An administrator signed in through the public provider reaches only what
 * asks for nothing beyond the global {@code comment} action (criterion 6 of
 * spec 2026-12-22-two-realm-sign-in-design). Reflective over every secured
 * controller, as {@link ReaderRefusalSweepTest} is, so one added tomorrow is
 * covered.
 *
 * <p>The mocked user manager grants the account every permission there is.
 * Whatever is refused is therefore refused for the session, and each refused
 * controller is shown to let the same account in once it is not limited.
 */
class LimitedSessionSweepTest {

    private static final String BLOG = "someblog";
    private static final String ADMIN = "jake";

    private final MockWeblogger weblogger = MockWeblogger.create();
    private final Weblog blog = new Weblog();
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static boolean asksForCommentAtMost(UISecurityEnforced c) {
        return !c.isUserRequired()
                || (!c.isWeblogRequired() && Set.of(GlobalPermission.COMMENT)
                        .containsAll(c.requiredGlobalPermissionActions()));
    }

    @TestFactory
    Stream<DynamicTest> aLimitedSessionReachesOnlyCommentHandlers() {
        return ReaderRefusalSweepTest.securedControllers().stream()
                .map(c -> DynamicTest.dynamicTest(c.getClass().getSimpleName(), () -> {
                    assertEquals(asksForCommentAtMost(c), allowed(c, SsoSessions.limited(ADMIN)),
                            c.getClass().getName() + " under a limited session");
                    assertTrue(allowed(c, SsoSessions.publicSignIn(ADMIN, "admin")),
                            c.getClass().getName() + " refuses the account itself, so the sweep proves nothing");
                }));
    }

    /** The rule above derives what is allowed; this pins it, so a controller cannot join quietly. */
    @Test
    void theAccountPageIsTheOnlySecuredPageALimitedSessionReaches() {
        assertEquals(Set.of(AccountController.class.getSimpleName()),
                ReaderRefusalSweepTest.securedControllers().stream()
                        .filter(UISecurityEnforced::isUserRequired)
                        .filter(LimitedSessionSweepTest::asksForCommentAtMost)
                        .map(c -> c.getClass().getSimpleName()).collect(toSet()));
    }

    @Test
    void aRefusedPageSendsTheBrowserWhereAReaderGoes() throws Exception {
        assertFalse(allowed(new Screen(SecurityRequirements.SIGNED_IN), SsoSessions.limited(ADMIN)));
        assertEquals("/pressroom/pressroom-ui/access-denied.rol", response.getRedirectedUrl());
    }

    /** A public handler offered the site space would otherwise see it: the account is an administrator's. */
    @Test
    void aLimitedSessionIsNeverOfferedTheSiteSpace() throws Exception {
        blog.setSiteSpace(true);
        Screen offersIt = new Screen(new SecurityRequirements(false, false, List.of(), List.of(), true));

        assertTrue(allowed(offersIt, SsoSessions.limited(ADMIN)));
        assertNull(request.getAttribute(ActionRequest.WEBLOG));

        assertTrue(allowed(offersIt, SsoSessions.publicSignIn(ADMIN, "admin")));
        assertSame(blog, request.getAttribute(ActionRequest.WEBLOG));
    }

    private boolean allowed(UISecurityEnforced controller, Authentication auth) throws Exception {
        WebloggerProvider provider = mock(WebloggerProvider.class);
        when(provider.isBootstrapped()).thenReturn(true);
        User admin = new User();
        admin.setUserName(ADMIN);
        blog.setHandle(BLOG);
        blog.setId("weblog-1");
        when(weblogger.userManager().getUserByUserName(ADMIN)).thenReturn(admin);
        when(weblogger.weblogManager().getWeblogByHandle(BLOG)).thenReturn(blog);
        when(weblogger.userManager().checkPermission(any(PressroomPermission.class), any(User.class)))
                .thenReturn(true);
        SecurityContextHolder.getContext().setAuthentication(auth);

        request.setContextPath("/pressroom");
        request.setParameter("weblog", BLOG);
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("handle", BLOG));
        try {
            return new PressroomHandlerInterceptor(provider, weblogger.weblogger()).preHandle(request, response,
                    new HandlerMethod(controller, controller.getClass().getMethod("isUserRequired")));
        } catch (ApiException refused) {
            return false;
        }
    }

    /** A JSP controller with a requirement of its own. */
    static class Screen implements UISecurityEnforced {

        private final SecurityRequirements asks;

        Screen(SecurityRequirements asks) {
            this.asks = asks;
        }

        @Override
        public SecurityRequirements securityRequirements() {
            return asks;
        }
    }
}
