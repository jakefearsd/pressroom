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
package com.wikantik.pressroom.ui.restapi;

import java.util.List;
import java.util.Map;

import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.pojos.GlobalPermission;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPermission;
import com.wikantik.pressroom.ui.controllers.PressroomHandlerInterceptor;
import com.wikantik.pressroom.ui.controllers.UISecurityEnforced;
import com.wikantik.pressroom.ui.controllers.WeblogPinnedCredential;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What an automation-API caller is told when {@link PressroomHandlerInterceptor}
 * refuses it. The API answers 404 for anything the caller may not see, so a
 * 403 must go only to someone who already knows the weblog exists: a member of
 * it, below the level the route needs, whose token (if pinned) allows it.
 * {@link PressroomHandlerInterceptorTest} covers the browser (redirect) side.
 */
class PressroomHandlerInterceptorApiDenialTest {

    private PressroomHandlerInterceptor interceptor;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;
    private MockWeblogger weblogger;
    private Weblog blog;

    @BeforeEach
    void setUp() throws Exception {
        request = new MockHttpServletRequest();
        request.setContextPath("/pressroom");
        request.setServletPath("/api");
        response = new MockHttpServletResponse();
        weblogger = MockWeblogger.attached();
        WebloggerProvider provider = mock(WebloggerProvider.class);
        when(provider.isBootstrapped()).thenReturn(true);
        interceptor = new PressroomHandlerInterceptor(provider, weblogger.weblogger());

        User alice = new User();
        alice.setUserName("alice");
        alice.setId("user-alice");
        blog = new Weblog();
        blog.setHandle("aliceblog");
        blog.setId("weblog-alice");
        when(weblogger.userManager().getUserByUserName("alice")).thenReturn(alice);
        when(weblogger.weblogManager().getWeblogByHandle("aliceblog")).thenReturn(blog);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        weblogger.detach();
    }

    private void signedIn(Object details) {
        UserDetails principal = mock(UserDetails.class);
        when(principal.getUsername()).thenReturn("alice");
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(principal, "n/a",
                AuthorityUtils.createAuthorityList("ROLE_USER"));
        auth.setDetails(details);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private void onWeblog() {
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("handle", "aliceblog"));
    }

    /** What the user holds on the weblog: the levels it implies, from edit_draft up. */
    private void holds(String level) throws Exception {
        List<String> all = WeblogPermission.ALL_ACTIONS;
        when(weblogger.userManager().checkPermission(any(WeblogPermission.class), any())).thenAnswer(inv -> {
            WeblogPermission asked = inv.getArgument(0);
            return new WeblogPermission(blog, List.of(level)).implies(asked) && all.contains(level);
        });
    }

    private void holdsNothing() throws Exception {
        when(weblogger.userManager().checkPermission(any(WeblogPermission.class), any())).thenReturn(false);
    }

    private int refusedWith(SecuredProbeApi route) throws Exception {
        ApiException refused = assertThrows(ApiException.class,
                () -> interceptor.preHandle(request, response, handlerFor(route)));
        return refused.getStatus();
    }

    private static HandlerMethod handlerFor(SecuredProbeApi route) throws Exception {
        return new HandlerMethod(route, route.getClass().getMethod("handle"));
    }

    private static SecuredProbeApi weblogRoute(String... actions) {
        return new SecuredProbeApi(true, List.of(), true, List.of(actions));
    }

    @Test
    void aCallerWhoIsNotSignedInGets401() throws Exception {
        assertEquals(401, refusedWith(weblogRoute("post")));
    }

    @Test
    void aCallerWithoutTheGlobalPermissionGets403() throws Exception {
        signedIn(null);
        when(weblogger.userManager().checkPermission(any(GlobalPermission.class), any())).thenReturn(false);

        assertEquals(403, refusedWith(new SecuredProbeApi(true, List.of("admin"), false, List.of())));
    }

    @Test
    void aWeblogRouteWithNoWeblogResolvedGets404NotForbidden() throws Exception {
        signedIn(null);

        assertEquals(404, refusedWith(weblogRoute("post")));
    }

    @Test
    void aCallerWithNoRoleOnTheWeblogGets404SoTheHandleIsNotConfirmed() throws Exception {
        signedIn(null);
        onWeblog();
        holdsNothing();

        assertEquals(404, refusedWith(weblogRoute("post")));
    }

    @Test
    void aMemberBelowTheRequiredLevelGets403() throws Exception {
        signedIn(null);
        onWeblog();
        holds("edit_draft");

        assertEquals(403, refusedWith(weblogRoute("admin")));
    }

    @Test
    void aMemberWhoHoldsTheLevelProceeds() throws Exception {
        signedIn(null);
        onWeblog();
        holds("admin");

        assertTrue(interceptor.preHandle(request, response, handlerFor(weblogRoute("post"))));
    }

    @Test
    void aMemberWhoseTokenIsPinnedToAnotherWeblogGets404() throws Exception {
        signedIn((WeblogPinnedCredential) () -> "otherblog");
        onWeblog();
        holds("edit_draft");

        assertEquals(404, refusedWith(weblogRoute("admin")),
                "the token may not see this weblog, so a 403 would confirm that it exists");
    }

    @Test
    void aMemberWhoseTokenIsPinnedToThisWeblogGets403() throws Exception {
        signedIn((WeblogPinnedCredential) () -> "aliceblog");
        onWeblog();
        holds("edit_draft");

        assertEquals(403, refusedWith(weblogRoute("admin")));
    }

    @Test
    void aMemberWhoseTokenHasNoPinGets403() throws Exception {
        signedIn((WeblogPinnedCredential) () -> null);
        onWeblog();
        holds("edit_draft");

        assertEquals(403, refusedWith(weblogRoute("admin")));
    }

    @Test
    void aWeblogRouteWithNoPermissionListNeedsOnlyAResolvedWeblog() throws Exception {
        signedIn(null);
        onWeblog();
        holdsNothing();

        assertTrue(interceptor.preHandle(request, response, handlerFor(new SecuredProbeApi(true, List.of(), true, null))));
        assertTrue(interceptor.preHandle(request, response, handlerFor(new SecuredProbeApi(true, List.of(), true, List.of()))));
    }

    private void siteSpaceOnRequest() throws Exception {
        Weblog site = new Weblog();
        site.setHandle(Weblog.SITE_SPACE_HANDLE);
        site.setId("weblog-site");
        site.setSiteSpace(true);
        when(weblogger.weblogManager().getWeblogByHandle(Weblog.SITE_SPACE_HANDLE)).thenReturn(site);
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE,
                Map.of("handle", Weblog.SITE_SPACE_HANDLE));
        when(weblogger.userManager().checkPermission(any(GlobalPermission.class), any())).thenReturn(true);
        when(weblogger.userManager().checkPermission(any(WeblogPermission.class), any())).thenReturn(true);
    }

    /** The site's own pages: an interactive admin session may act on them through the API, automation never. */
    @Test
    void anAdminSessionReachesTheSiteSpaceThroughTheApi() throws Exception {
        signedIn(new org.springframework.security.web.authentication.WebAuthenticationDetails(request));
        siteSpaceOnRequest();

        assertTrue(interceptor.preHandle(request, response,
                handlerFor(new SecuredProbeApi.SiteSpace())));
    }

    @Test
    void anAdminTokenNeverReachesTheSiteSpaceThroughTheApi() throws Exception {
        signedIn((WeblogPinnedCredential) () -> null);
        siteSpaceOnRequest();

        assertEquals(404, refusedWith(new SecuredProbeApi.SiteSpace()));
    }

    public static class SecuredProbeApi implements UISecurityEnforced {

        private final boolean userRequired;
        private final List<String> globalActions;
        private final boolean weblogRequired;
        private final List<String> weblogActions;

        public SecuredProbeApi(boolean userRequired, List<String> globalActions, boolean weblogRequired,
                               List<String> weblogActions) {
            this.userRequired = userRequired;
            this.globalActions = globalActions;
            this.weblogRequired = weblogRequired;
            this.weblogActions = weblogActions;
        }

        public String handle() {
            return "ok";
        }

        @Override
        public boolean isUserRequired() {
            return userRequired;
        }

        @Override
        public boolean isWeblogRequired() {
            return weblogRequired;
        }

        @Override
        public List<String> requiredGlobalPermissionActions() {
            return globalActions;
        }

        @Override
        public List<String> requiredWeblogPermissionActions() {
            return weblogActions;
        }

        /** As the Pages and Media routes: needs a signed-in user and a weblog, and offers the site space. */
        public static class SiteSpace extends SecuredProbeApi {
            public SiteSpace() {
                super(true, List.of(), true, List.of("admin"));
            }

            @Override
            public boolean allowsSiteSpace() {
                return true;
            }
        }
    }
}
