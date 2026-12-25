/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.wikantik.pressroom.boot;

import java.lang.reflect.Method;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.ui.core.security.CredentialStampFilter;
import com.wikantik.pressroom.ui.core.security.PressroomUserDetailsService;
import com.wikantik.pressroom.ui.restapi.ApiBodyLimitFilter;
import com.wikantik.pressroom.ui.restapi.auth.ApiTokenAuthFilter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.rememberme.RememberMeAuthenticationFilter;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pins the authorization matrix {@code security.xml} used to encode and
 * {@link SecurityConfig} now reproduces in Java. Written before
 * {@code SecurityConfig} existed (Stage 1B Task 4, TDD step 1): with no
 * {@code SecurityFilterChain} bean in the context, Spring Security's default
 * secures every request and serves its own generated-password login form at
 * {@code /login} rather than {@code /pressroom-ui/login.rol}, so every case
 * below failed until {@code SecurityConfig} was implemented.
 *
 * <p><b>Why this does not use {@code @SpringBootTest}/{@code @AutoConfigureMockMvc}
 * (the shape the Stage 1B Task 4 brief called "pragmatic approved shape").</b>
 * That shape turned out to be a dead end for this codebase specifically:
 * {@code spring-test:7.0.8} (pulled in by the {@code spring-boot-dependencies}
 * 4.1.0 BOM) compiles {@code SpringExtension} against
 * {@code ExtensionContext.Store.computeIfAbsent(Object, Function, Class)} --
 * verified via {@code javap -c} against the actual jar, at
 * {@code SpringExtension.getTestContextManager()} -- a method that does not
 * exist on {@code junit-jupiter-api:5.14.3} (verified via {@code javap}: 5.14.3
 * only has {@code getOrComputeIfAbsent}; {@code computeIfAbsent} is new in
 * JUnit Jupiter 6.0). Every {@code @ExtendWith(SpringExtension.class)} test --
 * which is every {@code @SpringBootTest} -- throws {@code NoSuchMethodError}
 * at class level under this combination. The Global Constraints pin
 * junit-bom at 5.14.3 specifically to defer the JUnit 6 bump (a separate,
 * deliberate decision out of scope for this task), so bumping JUnit here to
 * unblock {@code SpringExtension} was not an option; see the app pom's
 * {@code spring-security-test} dependency comment for the same note.
 *
 * <p>The fix keeps the constraint and still exercises the production
 * {@link SecurityConfig} bean-for-bean: build a plain {@link
 * AnnotationConfigWebApplicationContext} by hand in {@code @BeforeAll} (no
 * {@code SpringExtension} involved at all -- ordinary JUnit 5 lifecycle
 * methods only, which need nothing past the 5.14.3 API), importing exactly
 * {@link SecurityConfig}. {@code @EnableWebSecurity} substitutes for the Boot
 * autoconfiguration that would otherwise register the
 * {@code springSecurityFilterChain} bean from {@link SecurityConfig}'s
 * {@code SecurityFilterChain}/{@code WebSecurityCustomizer} beans -- the same
 * mechanism Boot's own {@code SecurityFilterAutoConfiguration} delegates to
 * under the hood, so this is a faithful (if manually assembled) stand-in for
 * what the running application actually does, not a simplification of it.
 *
 * <p><b>Why a stub controller instead of the real {@code ui.controllers}
 * package.</b> An earlier version of this test component-scanned the real
 * controllers (plus {@code WebMvcConfig} and {@code WebloggerBeanConfig} to
 * satisfy their {@code @Autowired} dependencies) so every route below would
 * be handled by the actual production {@code @Controller}. That failed for a
 * reason unrelated to security: every real controller's {@code @Lazy
 * Weblogger weblogger} field is a Spring-managed lazy proxy, and several
 * controllers ({@code SetupController} among them) call a method on it
 * directly in {@code execute()} -- a path {@code PressroomHandlerInterceptor}'s
 * "app not bootstrapped yet" early-return does not gate at all, since that
 * check only guards {@code TestUtils.weblogger()}, a separate
 * static accessor from the injected field. Touching the proxy forces
 * {@code WebloggerBeanConfig} to build the real bean graph, which requires
 * {@code WebloggerStartup.prepare()} to have run against a real database --
 * exactly what this class does not have and does not need, since what it is
 * actually pinning is {@link SecurityConfig}'s authorization decision, not
 * any controller's business logic. The routes below are still the real
 * literal path strings the production controllers declare (see the mapping
 * comment above the constants), so {@code SecurityConfig}'s
 * {@code requestMatchers(...)} patterns are still checked against real
 * routes -- only the handler behind each one is a stub that always returns
 * 200, isolating the one thing this class exists to verify.
 */
class SecurityConfigTest {

    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mockMvc;

    /**
     * Returns 200 for every path {@code SecurityConfig}'s authorization rules
     * let through, so a non-3xx/403 result in the tests below can only be
     * explained by the security filter chain's own decision.
     */
    @Controller
    static class StubController {

        @GetMapping({
                "/pressroom-ui/login.rol",
                "/pressroom-ui/login-redirect.rol",
                "/pressroom-ui/profile.rol",
                "/pressroom-ui/profileTokens.rol",
                "/pressroom-ui/profileTokens!reveal.rol",
                "/pressroom-ui/createWeblog.rol",
                "/pressroom-ui/menu.rol",
                "/pressroom-ui/menu!accept.rol",
                "/pressroom-ui/authoring/entries.rol",
                "/pressroom-ui/authoring/overlay/mediaFileImageChooser.rol",
                "/pressroom-ui/admin/userAdmin.rol",
                "/pressroom-ui/admin/globalConfig.rol",
                "/pressroom-ui/setup.rol",
                "/pressroom-ui/authoring/preview",
                "/stubblog/entry/hello",
                "/rewrite-status",
                "/api/v1/probe",
                "/api/mcp",
                "/api/pressroom-ui/admin/globalConfig.rol",
                "/api/pressroom-ui/menu.rol",
                "/webjars/photoswipe/5.4.3/dist/photoswipe.css",
        })
        @ResponseBody
        String ok() {
            return "ok";
        }
    }

    @Configuration
    @EnableWebSecurity
    @Import({SecurityConfig.class, StubController.class})
    static class TestConfig {

        /**
         * Spring Boot autoconfigures this in the running application;
         * this hand-assembled context has no autoconfiguration at all, so
         * apiTokenAuthFilter's ObjectMapper dependency needs a stand-in.
         */
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        /**
         * {@code apiTokenAuthFilter} takes the provider bean (component-scanned
         * in the running application); this hand-assembled context has no
         * scan, so stand one in. Never bootstrapped: nothing here reaches the
         * business tier.
         */
        @Bean
        WebloggerProvider webloggerProvider() {
            return mock(WebloggerProvider.class);
        }
    }

    @BeforeAll
    static void setUpContext() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class);
        context.refresh();

        mockMvc = webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterAll
    static void tearDownContext() {
        if (context != null) {
            context.close();
        }
    }

    /**
     * Framing is governed by the HTTP header, not by the theme's meta policy
     * (a meta policy cannot carry frame-ancestors, and a browser logs an error
     * for it): a rendered reader page and the editor's preview, which the
     * editor frames on the same origin, both leave the chain with
     * {@code X-Frame-Options: SAMEORIGIN}.
     */
    @Test
    void readerPagesAndPreviewsCarryXFrameOptionsSameOrigin() throws Exception {
        mockMvc.perform(get("/stubblog/entry/hello"))
                .andExpect(status().isOk())
                .andExpect(result -> assertEquals("SAMEORIGIN",
                        result.getResponse().getHeader("X-Frame-Options")));
        mockMvc.perform(get("/pressroom-ui/authoring/preview")
                        .with(user("editorUser").authorities(new SimpleGrantedAuthority("editor"))))
                .andExpect(status().isOk())
                .andExpect(result -> assertEquals("SAMEORIGIN",
                        result.getResponse().getHeader("X-Frame-Options")));
    }

    /**
     * The chain's no-store default covers pages, not versioned static assets
     * (StaticAssetCacheHeaderWriter): with it, every page view fetched the
     * fonts and stylesheets again. A missing asset keeps the default.
     */
    @Test
    void aVersionedAssetMayBeKeptAndAPageMayNot() throws Exception {
        mockMvc.perform(get("/webjars/photoswipe/5.4.3/dist/photoswipe.css"))
                .andExpect(status().isOk())
                .andExpect(result -> assertEquals(List.of("public, max-age=31536000, immutable"),
                        result.getResponse().getHeaders("Cache-Control")));
        String noStore = "no-cache, no-store, max-age=0, must-revalidate";
        mockMvc.perform(get("/stubblog/entry/hello"))
                .andExpect(result -> assertEquals(List.of(noStore),
                        result.getResponse().getHeaders("Cache-Control")));
        mockMvc.perform(get("/webjars/photoswipe/5.4.3/dist/missing.css"))
                .andExpect(status().isNotFound())
                .andExpect(result -> assertEquals(List.of(noStore),
                        result.getResponse().getHeaders("Cache-Control")));
    }

    /**
     * The admin UI's chain ends a session whose password changed. It runs
     * after remember-me, so a session that cookie restores is checked too,
     * and before the anonymous filter, so a session it ends carries on as
     * anonymous. The API chain is stateless and does not need it.
     */
    @Test
    void theAdminUiChainChecksEachSessionsPasswordStampAfterRememberMe() {
        List<SecurityFilterChain> chains = context.getBean(FilterChainProxy.class).getFilterChains();
        List<jakarta.servlet.Filter> ui = chains.stream()
                .filter(c -> c.getFilters().stream().anyMatch(UsernamePasswordAuthenticationFilter.class::isInstance))
                .findFirst().orElseThrow().getFilters();

        int stamp = indexOf(ui, CredentialStampFilter.class);
        assertTrue(stamp > indexOf(ui, RememberMeAuthenticationFilter.class), "after remember-me: " + ui);
        assertTrue(stamp < indexOf(ui, AnonymousAuthenticationFilter.class), "before anonymous: " + ui);
    }

    /**
     * Both API chains (the token resource's and the general one) cap the body
     * before token sign-in: an oversized body is refused before any
     * credential work, whichever chain answers.
     */
    @Test
    void eachApiChainCapsTheRequestBodyBeforeTokenSignIn() {
        List<SecurityFilterChain> api = apiChains();
        assertEquals(2, api.size(), "the token resource's chain and the general API chain: " + api);
        for (SecurityFilterChain chain : api) {
            List<jakarta.servlet.Filter> filters = chain.getFilters();
            int cap = indexOf(filters, ApiBodyLimitFilter.class);
            assertTrue(cap >= 0 && cap < indexOf(filters, ApiTokenAuthFilter.class),
                    "before token sign-in: " + filters);
        }
    }

    /**
     * One {@code ApiTokenAuthFilter} bean serves both API chains, so there is
     * one throttle (it is the filter's own field) and its keys are what they
     * were. Wiring a second instance would give each chain half the budget.
     */
    @Test
    void bothApiChainsShareTheOneTokenFilterAndSoTheOneThrottle() {
        ApiTokenAuthFilter bean = context.getBean(ApiTokenAuthFilter.class);
        for (SecurityFilterChain chain : apiChains()) {
            assertTrue(chain.getFilters().stream().anyMatch(f -> f == bean), "not the bean: " + chain);
        }
    }

    /**
     * HTTP Basic is on exactly one chain, and that chain matches only the
     * token resource (spec 2026-11-20, Task 2).
     */
    @Test
    void onlyTheTokenResourcesChainCarriesHttpBasic() {
        List<SecurityFilterChain> basic = context.getBean(FilterChainProxy.class).getFilterChains().stream()
                .filter(c -> indexOf(c.getFilters(), BasicAuthenticationFilter.class) >= 0)
                .toList();
        assertEquals(1, basic.size(), "chains with HTTP Basic: " + basic);
        SecurityFilterChain tokens = basic.get(0);

        assertTrue(tokens.matches(apiRequest("POST", "/api/v1/tokens")));
        assertTrue(tokens.matches(apiRequest("GET", "/api/v1/tokens")));
        assertTrue(tokens.matches(apiRequest("DELETE", "/api/v1/tokens/abc123")));
        for (String path : new String[] {"/api/v1/me", "/api/v1/tokensX", "/api/v1/tokens/abc/more",
                "/api/mcp", "/api/v1/ping", "/api/v1/openapi.json"}) {
            assertFalse(tokens.matches(apiRequest("GET", path)), path);
        }
    }

    /**
     * HTTP Basic marks the details it attaches so the caller is recognised as
     * a password caller positively, not inferred from "not a token".
     */
    @Test
    void theTokenResourcesBasicFilterMarksItsCallersAsPasswordCallers() {
        List<jakarta.servlet.Filter> api = apiChains().stream()
                .map(SecurityFilterChain::getFilters)
                .filter(filters -> indexOf(filters, BasicAuthenticationFilter.class) >= 0)
                .findFirst().orElseThrow();

        jakarta.servlet.Filter basic = api.get(indexOf(api, BasicAuthenticationFilter.class));
        assertEquals(com.wikantik.pressroom.ui.restapi.auth.PasswordCallerDetails.SOURCE,
                org.springframework.test.util.ReflectionTestUtils.getField(
                        org.springframework.test.util.ReflectionTestUtils.getField(basic, "authenticationConverter"),
                        "authenticationDetailsSource"));
    }

    private static List<SecurityFilterChain> apiChains() {
        return context.getBean(FilterChainProxy.class).getFilterChains().stream()
                .filter(c -> c.getFilters().stream().anyMatch(ApiTokenAuthFilter.class::isInstance))
                .toList();
    }

    private static MockHttpServletRequest apiRequest(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        return request;
    }

    private static int indexOf(List<jakarta.servlet.Filter> filters, Class<?> type) {
        for (int i = 0; i < filters.size(); i++) {
            if (type.isInstance(filters.get(i))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * {@code ApiTokenAuthFilter} implements {@code jakarta.servlet.Filter}
     * (via {@code OncePerRequestFilter}) and is exposed as a plain
     * {@code @Bean} -- Boot auto-registers any such bean as a container-wide
     * filter on {@code /*} unless something disables that. Without the
     * {@code apiTokenAuthFilterRegistration} bean, the SAME filter instance
     * ran twice per request: once (correctly) inside
     * {@code apiSecurityFilterChain}'s own scoped chain, and once (wrongly)
     * on every single request to the whole application -- JSP admin pages,
     * static assets, everything -- applying the API's throttle keyed by
     * client IP to ordinary page loads. A busy admin page's sub-resources
     * alone are enough to cross the 120-request/60-second threshold and 429
     * the whole site for that client, nothing to do with {@code /api/**}
     * abuse. Only a real embedded servlet container running Boot's own
     * {@code ServletContextInitializerBeans} logic can see this at all --
     * {@code ApiIT} is what actually caught it, via a heavy admin-page
     * browser flow tripping 429s on {@code pressroom.js} and webfont requests.
     */
    @Test
    void apiTokenAuthFilterIsNotAutoRegisteredAsAContainerWideFilter() {
        FilterRegistrationBean<?> registration =
                context.getBean("apiTokenAuthFilterRegistration", FilterRegistrationBean.class);
        assertFalse(registration.isEnabled(),
                "apiTokenAuthFilter must not be auto-registered on /* -- it is already wired into "
                        + "apiSecurityFilterChain, scoped to /api/**, via addFilterBefore");
    }

    // Route -> SecurityConfig#securityFilterChain pattern it pins:
    //   /pressroom-ui/login-redirect.rol            -> "/pressroom-ui/login-redirect*"          (admin, editor)
    //   /pressroom-ui/profile.rol                   -> "/pressroom-ui/profile*"                 (admin, editor)
    //   /pressroom-ui/createWeblog.rol               -> "/pressroom-ui/createWeblog*"            (admin, editor)
    //   /pressroom-ui/menu.rol, /menu!accept.rol     -> "/pressroom-ui/menu*"                    (admin, editor)
    //   /pressroom-ui/authoring/entries.rol          -> "/pressroom-ui/authoring/**"              (admin, editor)
    //   /pressroom-ui/authoring/overlay/...          -> "/pressroom-ui/authoring/**"              (admin, editor)
    //   /pressroom-ui/admin/userAdmin.rol, .../globalConfig.rol -> "/pressroom-ui/admin/**"       (admin only)
    //   /pressroom-ui/setup.rol                      -> "/pressroom-ui/setup*"                    (admin only)
    //   /rewrite-status                           -> "/rewrite-status*"                     (admin only,
    //                                                  no controller behind it in production -- security.xml
    //                                                  protected it too even though nothing serves it)
    //   /pressroom-ui/login.rol                      -> permitAll() (must stay reachable to log in at all)
    //   /pressroom-ui/rendering/page/*               -> permitAll() (the public blog)

    // ----------------------------------------------------- anonymous access

    @ParameterizedTest
    @ValueSource(strings = {
            "/pressroom-ui/login-redirect.rol",
            "/pressroom-ui/profile.rol",
            "/pressroom-ui/profileTokens.rol",
            "/pressroom-ui/profileTokens!reveal.rol",
            "/pressroom-ui/createWeblog.rol",
            "/pressroom-ui/menu.rol",
            "/pressroom-ui/menu!accept.rol",
            "/pressroom-ui/authoring/entries.rol",
            "/pressroom-ui/authoring/overlay/mediaFileImageChooser.rol",
            // the full preview of a saved page, draft or published (PreviewServlet, ?previewPage)
            "/pressroom-ui/authoring/preview/someblog/?previewPage=p1",
            "/pressroom-ui/admin/userAdmin.rol",
            "/pressroom-ui/admin/globalConfig.rol",
            "/pressroom-ui/setup.rol",
            "/rewrite-status",
    })
    void anonymousIsRedirectedToLoginOnEveryProtectedPattern(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/pressroom-ui/login.rol"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/pressroom-ui/login.rol",
            "/pressroom-ui/rendering/page/nonexistent-weblog",
    })
    void anonymousIsNotRedirectedOnPublicSurfaces(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(result -> {
                    int status = result.getResponse().getStatus();
                    org.junit.jupiter.api.Assertions.assertTrue(status < 300 || status >= 400,
                            "Expected " + path + " to be reachable by an anonymous request (not a 3xx "
                                    + "redirect to login), but got " + status);
                });
    }

    @Test
    void anonymousIsNotRedirectedOnStaticResourcePatterns() throws Exception {
        // security="none" territory (WebSecurityCustomizer.ignoring()): the
        // security filter chain must not even run, so these must not be
        // redirected to login even though nothing serves them as an MVC
        // handler in this test (DispatcherServlet 404s -- that is fine, the
        // point is "not 3xx-to-login").
        for (String path : new String[] {"/images/foo.png"}) {
            mockMvc.perform(get(path))
                    .andExpect(result -> {
                        int status = result.getResponse().getStatus();
                        org.junit.jupiter.api.Assertions.assertTrue(status < 300 || status >= 400,
                                "Expected " + path + " to bypass the security filter chain entirely "
                                        + "(WebSecurityCustomizer.ignoring()), but got a redirect: " + status);
                    });
        }
    }

    @Test
    void rootScriptsAndStylesAreNoLongerIgnoredByTheSecurityChain() {
        // Nothing is served at /scripts or /styles any more (front-end assets live under
        // /pressroom-ui/), so the paths are ordinary: they meet a chain with filters, where an
        // ignored path (/images) meets an empty one.
        assertTrue(chainFor("/images/foo.png").getFilters().isEmpty(), "/images stays ignored");
        for (String path : new String[] {"/scripts/foo.js", "/styles/foo.css"}) {
            assertFalse(chainFor(path).getFilters().isEmpty(), path + " must reach the security chain");
        }
    }

    private static SecurityFilterChain chainFor(String path) {
        org.springframework.mock.web.MockHttpServletRequest request =
                new org.springframework.mock.web.MockHttpServletRequest("GET", path);
        return context.getBean(FilterChainProxy.class).getFilterChains().stream()
                .filter(c -> c.matches(request)).findFirst().orElseThrow();
    }

    // ------------------------------------------------------- editor access

    @ParameterizedTest
    @ValueSource(strings = {
            "/pressroom-ui/login-redirect.rol",
            "/pressroom-ui/profile.rol",
            "/pressroom-ui/profileTokens.rol",
            "/pressroom-ui/profileTokens!reveal.rol",
            "/pressroom-ui/createWeblog.rol",
            "/pressroom-ui/menu.rol",
            "/pressroom-ui/menu!accept.rol",
            "/pressroom-ui/authoring/entries.rol",
            "/pressroom-ui/authoring/overlay/mediaFileImageChooser.rol",
    })
    void editorAuthorityIsAllowedOnEditorSurfaces(String path) throws Exception {
        mockMvc.perform(get(path).with(user("editorUser").authorities(new SimpleGrantedAuthority("editor"))))
                .andExpect(status().isOk());
    }

    /** A reader (SSO) holds neither editor nor admin, so the token pages -- the reveal included -- refuse them. */
    @Test
    void aReaderCannotReachTheTokenPages() throws Exception {
        for (String path : new String[] {"/pressroom-ui/profileTokens.rol", "/pressroom-ui/profileTokens!reveal.rol"}) {
            mockMvc.perform(get(path).with(user("readerUser").authorities(new SimpleGrantedAuthority("reader"))))
                    .andExpect(status().isForbidden());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/pressroom-ui/admin/userAdmin.rol",
            "/pressroom-ui/admin/globalConfig.rol",
            "/pressroom-ui/setup.rol",
            "/rewrite-status",
    })
    void editorAuthorityIsForbiddenOnAdminOnlySurfaces(String path) throws Exception {
        mockMvc.perform(get(path).with(user("editorUser").authorities(new SimpleGrantedAuthority("editor"))))
                .andExpect(status().isForbidden());
    }

    // ------------------------------------------------------- the API mount

    /**
     * The API chains (Bearer; Basic on the token resource; CSRF off) cover /api/**, but only
     * /api/v1/** and /api/mcp are the API: the container strips /api before
     * lookup, so anything else under it is a UI route reached with an API
     * credential and no CSRF check. Refused before any controller runs, even
     * for a site admin (code review, 2026-11-03).
     */
    @ParameterizedTest
    @ValueSource(strings = {"/api/pressroom-ui/admin/globalConfig.rol", "/api/pressroom-ui/menu.rol"})
    void theApiMountServesOnlyTheApi(String path) throws Exception {
        mockMvc.perform(get(path).with(user("adminUser").authorities(new SimpleGrantedAuthority("admin"))))
                .andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/probe", "/api/mcp"})
    void theApiItselfStillAdmitsAnAuthenticatedCaller(String path) throws Exception {
        mockMvc.perform(get(path).with(user("adminUser").authorities(new SimpleGrantedAuthority("admin"))))
                .andExpect(status().isOk());
    }

    // -------------------------------------------------------- admin access

    @ParameterizedTest
    @ValueSource(strings = {
            "/pressroom-ui/admin/userAdmin.rol",
            "/pressroom-ui/admin/globalConfig.rol",
            "/pressroom-ui/setup.rol",
            "/rewrite-status",
    })
    void adminAuthorityIsAllowedOnAdminOnlySurfaces(String path) throws Exception {
        mockMvc.perform(get(path).with(user("adminUser").authorities(new SimpleGrantedAuthority("admin"))))
                .andExpect(status().isOk());
    }

    // ------------------------------------------- rememberme.enabled=true

    /**
     * {@code authenticationManager}'s remember-me provider is only added
     * when {@code rememberme.enabled=true} -- every test above runs under
     * the real (default {@code false}) config, so that branch needs its own
     * direct-call test. Bypasses the {@code AnnotationConfigWebApplicationContext}
     * entirely: unlike {@code securityFilterChain} below, {@code
     * authenticationManager} needs no {@code HttpSecurity} collaborator, so a
     * plain call against a fresh {@link SecurityConfig} is enough.
     */
    @Test
    void authenticationManagerAddsTheRememberMeProviderWhenEnabled() {
        try (MockedStatic<WebloggerConfig> mocked = mockStatic(WebloggerConfig.class)) {
            mocked.when(() -> WebloggerConfig.getBooleanProperty("rememberme.enabled")).thenReturn(true);
            // Password encoding is not what these tests are about, but
            // passwordEncoder() reads the algorithm and a mockStatic returns
            // null for anything unstubbed. This used to pass only because the
            // mock's default `false` for the (now removed)
            // passwds.encryption.enabled sent it down the noop branch.
            mocked.when(() -> WebloggerConfig.getProperty("passwds.encryption.algorithm"))
                    .thenReturn("bcrypt");

            // PressroomRememberMeAuthenticationProvider's own constructor refuses to
            // build with rememberme.enabled=true and the "springRocks" default
            // key (see its class-level guard) -- give it a real-looking one.
            mocked.when(() -> WebloggerConfig.getProperty("rememberme.key", "springRocks"))
                    .thenReturn("test-only-secret");

            SecurityConfig config = new SecurityConfig();
            PasswordEncoder encoder = config.passwordEncoder();
            PressroomUserDetailsService userDetailsService = config.pressroomUserDetailsService(mock(WebloggerProvider.class));

            AuthenticationManager manager = config.authenticationManager(userDetailsService, encoder);

            ProviderManager providerManager = assertInstanceOf(ProviderManager.class, manager);
            assertEquals(2, providerManager.getProviders().size(),
                    "rememberme.enabled=true must add the remember-me provider ahead of the DAO "
                            + "provider, not replace it");
        }
    }

    @Test
    void authenticationManagerOmitsTheRememberMeProviderWhenDisabled() {
        try (MockedStatic<WebloggerConfig> mocked = mockStatic(WebloggerConfig.class)) {
            mocked.when(() -> WebloggerConfig.getBooleanProperty("rememberme.enabled")).thenReturn(false);
            // Password encoding is not what these tests are about, but
            // passwordEncoder() reads the algorithm and a mockStatic returns
            // null for anything unstubbed. This used to pass only because the
            // mock's default `false` for the (now removed)
            // passwds.encryption.enabled sent it down the noop branch.
            mocked.when(() -> WebloggerConfig.getProperty("passwds.encryption.algorithm"))
                    .thenReturn("bcrypt");

            SecurityConfig config = new SecurityConfig();
            PasswordEncoder encoder = config.passwordEncoder();
            PressroomUserDetailsService userDetailsService = config.pressroomUserDetailsService(mock(WebloggerProvider.class));

            AuthenticationManager manager = config.authenticationManager(userDetailsService, encoder);

            ProviderManager providerManager = assertInstanceOf(ProviderManager.class, manager);
            assertEquals(1, providerManager.getProviders().size());
        }
    }

    // -------------------------------------------------- CSRF exemption predicate

    /**
     * {@code isPublicAudiencePost} is a request predicate, not a mapped
     * route, so it is pinned directly by reflection rather than through
     * {@code mockMvc} -- the same shape {@code ControllerMetadataTest}'s
     * private-method style tests use elsewhere. This is what
     * {@code SecurityConfig}'s {@code .csrf(...).ignoringRequestMatchers(...)}
     * consults; a {@code true} here is what lets an anonymous contact-form or
     * subscribe POST through without a CSRF token.
     */
    @Test
    void audiencePostsAreRecognisedOnlyOnTheirExactPaths() throws Exception {
        assertTrue(isPublicAudiencePost(postRequest("/pressroom-ui/rendering/contact.rol")));
        assertTrue(isPublicAudiencePost(postRequest("/newsletter/subscribe")));

        assertFalse(isPublicAudiencePost(postRequest("/pressroom-ui/rendering/comment.rol")),
                "only the two named audience endpoints are exempt");
        assertFalse(isPublicAudiencePost(postRequest("/newsletter/subscribe/extra")),
                "the match must be exact, not a prefix");
    }

    @Test
    void nonPostRequestsAreNeverAudiencePostsEvenOnTheExactPath() throws Exception {
        assertFalse(isPublicAudiencePost(getRequest("/pressroom-ui/rendering/contact.rol")),
                "the predicate only ever exempts POST");
        assertFalse(isPublicAudiencePost(request("PUT", "/pressroom-ui/rendering/contact.rol")));
    }

    /**
     * HTTP methods are case-sensitive (RFC 9110), and so is Spring's dispatch:
     * a request spelled "post" reaches no POST handler, so it has no business
     * being exempted from CSRF either. The exemption is exactly POST.
     */
    @Test
    void theExemptionIsForExactlyPostNotAnotherSpellingOfIt() throws Exception {
        assertFalse(isPublicAudiencePost(request("post", "/pressroom-ui/rendering/contact.rol")));
        assertFalse(isPublicAudiencePost(request("Post", "/newsletter/subscribe")));
    }

    /**
     * Part F: the one-click unsubscribe POST carries no CSRF token (a mail
     * client sends it, RFC 8058); its signed token authorises it. Exactly that
     * path, exactly POST, and not under a longer or shorter path.
     */
    @Test
    void theOneClickUnsubscribeIsExemptOnlyOnItsExactPath() throws Exception {
        assertTrue(isOneClickUnsubscribe(postRequest("/pressroom-ui/unsubscribe.rol")));

        assertFalse(isOneClickUnsubscribe(getRequest("/pressroom-ui/unsubscribe.rol")), "a GET needs no exemption");
        assertFalse(isOneClickUnsubscribe(request("post", "/pressroom-ui/unsubscribe.rol")));
        assertFalse(isOneClickUnsubscribe(postRequest("/pressroom-ui/unsubscribe.rol/x")));
        assertFalse(isOneClickUnsubscribe(postRequest("/pressroom-ui/unsubscribe!all.rol")));
        assertFalse(isOneClickUnsubscribe(postRequest("/pressroom-ui/account!saveEmailSetting.rol")),
                "the account page's own switch keeps its CSRF token");
        assertFalse(isPublicAudiencePost(postRequest("/pressroom-ui/unsubscribe.rol")),
                "a separate, separately documented exemption");
    }

    @Test
    void theOneClickUnsubscribeExemptionHoldsUnderAContextPath() throws Exception {
        HttpServletRequest request = request("POST", "/pressroom/pressroom-ui/unsubscribe.rol");
        when(request.getContextPath()).thenReturn("/pressroom");
        assertTrue(isOneClickUnsubscribe(request));
    }

    private static boolean isOneClickUnsubscribe(HttpServletRequest request) throws Exception {
        Method method = SecurityConfig.class.getDeclaredMethod("isOneClickUnsubscribe", HttpServletRequest.class);
        method.setAccessible(true);
        return (boolean) method.invoke(null, request);
    }

    private static boolean isPublicAudiencePost(HttpServletRequest request) throws Exception {
        Method method = SecurityConfig.class.getDeclaredMethod("isPublicAudiencePost", HttpServletRequest.class);
        method.setAccessible(true);
        return (boolean) method.invoke(null, request);
    }

    private static HttpServletRequest postRequest(String path) {
        return request("POST", path);
    }

    private static HttpServletRequest getRequest(String path) {
        return request("GET", path);
    }

    private static HttpServletRequest request(String method, String path) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(method);
        when(request.getRequestURI()).thenReturn(path);
        when(request.getContextPath()).thenReturn("");
        return request;
    }

    /**
     * Criterion 20 through the real filter chain: the form-login filter
     * publishes InteractiveAuthenticationSuccessEvent only because the
     * configurer post-processes it with the context's event publisher, and
     * LastLoginRecorder hears it only because SecurityConfig declares it.
     * Either wire coming loose leaves last_login null forever, silently.
     */
    @Test
    void aSuccessfulFormSignInRecordsTheLastLogin() throws Exception {
        WebloggerProvider provider = context.getBean(WebloggerProvider.class);
        MockWeblogger tier = MockWeblogger.create();
        User alice = new User();
        alice.setUserName("alice");
        alice.setPassword(TestUtils.TEST_PASSWORD_HASH);
        when(tier.userManager().getUserByUserName("alice")).thenReturn(alice);
        when(tier.userManager().getRoles(alice)).thenReturn(List.of("editor"));
        when(provider.isBootstrapped()).thenReturn(true);
        when(provider.getWeblogger()).thenReturn(tier.weblogger());
        try {
            mockMvc.perform(formLogin("/pressroom_j_security_check")
                            .user("j_username", "alice")
                            .password("j_password", TestUtils.TEST_PASSWORD))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/pressroom-ui/app/"));

            verify(tier.userManager()).recordLogin("alice");
            assertEquals(1, tier.flushCount());
        } finally {
            reset(provider);
        }
    }

    private static final String BAD = "wrong-" + TestUtils.TEST_PASSWORD;

    private static org.springframework.test.web.servlet.request.RequestPostProcessor from(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private static void signInAlice(WebloggerProvider provider, MockWeblogger tier) throws Exception {
        User alice = new User();
        alice.setUserName("alice");
        alice.setPassword(TestUtils.TEST_PASSWORD_HASH);
        when(tier.userManager().getUserByUserName("alice")).thenReturn(alice);
        when(tier.userManager().getRoles(alice)).thenReturn(List.of("editor"));
        when(provider.isBootstrapped()).thenReturn(true);
        when(provider.getWeblogger()).thenReturn(tier.weblogger());
    }

    private void attempt(String address, String password, String expectedRedirect) throws Exception {
        mockMvc.perform(post("/pressroom_j_security_check")
                        .param("j_username", "alice").param("j_password", password)
                        .with(org.springframework.security.test.web.servlet.request
                                .SecurityMockMvcRequestPostProcessors.csrf())
                        .with(from(address)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(expectedRedirect));
    }

    /**
     * Brute-force defence, at the production defaults: after the third wrong
     * password from one address the form refuses that address, the right
     * password included, and says so without checking the password.
     */
    @Test
    void theThirdWrongPasswordFromAnAddressBlocksItEvenForTheRightPassword() throws Exception {
        WebloggerProvider provider = context.getBean(WebloggerProvider.class);
        signInAlice(provider, MockWeblogger.create());
        try {
            for (int i = 0; i < 3; i++) {
                attempt("203.0.113.7", BAD, "/pressroom-ui/login.rol?error=true");
            }
            attempt("203.0.113.7", TestUtils.TEST_PASSWORD, "/pressroom-ui/login.rol?error=blocked");
            // Another address is untouched.
            attempt("203.0.113.8", TestUtils.TEST_PASSWORD, "/pressroom-ui/app/");
        } finally {
            reset(provider);
        }
    }

    /**
     * A percent-encoded login URL ({@code %5F} for the underscore) is decoded
     * by the container and still reaches the form-login filter, so the
     * throttle must decide on the decoded path as well.
     */
    @Test
    void aPercentEncodedLoginUrlIsThrottledLikeThePlainOne() throws Exception {
        WebloggerProvider provider = context.getBean(WebloggerProvider.class);
        signInAlice(provider, MockWeblogger.create());
        try {
            for (int i = 0; i < 3; i++) {
                attempt("203.0.113.40", BAD, "/pressroom-ui/login.rol?error=true");
            }
            mockMvc.perform(post(java.net.URI.create("/pressroom%5Fj_security_check"))
                            .param("j_username", "alice").param("j_password", TestUtils.TEST_PASSWORD)
                            .with(org.springframework.security.test.web.servlet.request
                                    .SecurityMockMvcRequestPostProcessors.csrf())
                            .with(from("203.0.113.40")))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/pressroom-ui/login.rol?error=blocked"));
        } finally {
            reset(provider);
        }
    }

    @Test
    void twoWrongPasswordsThenTheRightOneSignsInAndClearsTheCount() throws Exception {
        WebloggerProvider provider = context.getBean(WebloggerProvider.class);
        signInAlice(provider, MockWeblogger.create());
        try {
            attempt("203.0.113.20", BAD, "/pressroom-ui/login.rol?error=true");
            attempt("203.0.113.20", BAD, "/pressroom-ui/login.rol?error=true");
            attempt("203.0.113.20", TestUtils.TEST_PASSWORD, "/pressroom-ui/app/");
            attempt("203.0.113.20", BAD, "/pressroom-ui/login.rol?error=true");
            attempt("203.0.113.20", BAD, "/pressroom-ui/login.rol?error=true");
            attempt("203.0.113.20", TestUtils.TEST_PASSWORD, "/pressroom-ui/app/");
        } finally {
            reset(provider);
        }
    }

    /** A block on one address never stops a page view, only the sign-in POST. */
    @Test
    void aBlockedAddressCanStillReadTheLoginPage() throws Exception {
        WebloggerProvider provider = context.getBean(WebloggerProvider.class);
        signInAlice(provider, MockWeblogger.create());
        try {
            for (int i = 0; i < 3; i++) {
                attempt("203.0.113.30", BAD, "/pressroom-ui/login.rol?error=true");
            }
            mockMvc.perform(get("/pressroom-ui/login.rol").with(from("203.0.113.30")))
                    .andExpect(status().isOk());
        } finally {
            reset(provider);
        }
    }
}
