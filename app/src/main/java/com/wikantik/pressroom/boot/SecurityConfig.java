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

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import com.wikantik.pressroom.business.Colophon;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.ui.core.PressroomContext;
import com.wikantik.pressroom.ui.core.security.CredentialStampFilter;
import com.wikantik.pressroom.ui.core.security.LastLoginRecorder;
import com.wikantik.pressroom.ui.core.security.LoginThrottle;
import com.wikantik.pressroom.ui.core.security.LoginThrottleFilter;
import com.wikantik.pressroom.ui.core.security.PressroomRememberMeAuthenticationProvider;
import com.wikantik.pressroom.ui.core.security.PressroomRememberMeServices;
import com.wikantik.pressroom.ui.core.security.PressroomUserDetailsService;
import com.wikantik.pressroom.ui.core.security.ReturnPathLoginSuccessHandler;
import com.wikantik.pressroom.ui.core.security.sso.BackChannelLogoutFilter;
import com.wikantik.pressroom.ui.core.security.sso.SessionRights;
import com.wikantik.pressroom.ui.core.security.sso.SessionRightsFilter;
import com.wikantik.pressroom.ui.core.security.sso.SsoCeremonyFilter;
import com.wikantik.pressroom.ui.core.security.sso.SsoLogin;
import com.wikantik.pressroom.ui.core.security.sso.SsoPaths;
import com.wikantik.pressroom.ui.core.security.sso.SsoSettings;
import com.wikantik.pressroom.ui.core.security.sso.SsoSignOut;
import com.wikantik.pressroom.ui.core.security.sso.SsoUnlock;
import com.wikantik.pressroom.ui.core.security.sso.SsoSignedOutFilter;
import com.wikantik.pressroom.ui.core.security.sso.UnlockRedirectHandler;
import com.wikantik.pressroom.ui.restapi.ApiBodyLimitFilter;
import com.wikantik.pressroom.ui.restapi.ApiProblemWriter;
import com.wikantik.pressroom.ui.restapi.auth.ApiAccessDeniedHandler;
import com.wikantik.pressroom.ui.restapi.auth.ApiAuthenticationEntryPoint;
import com.wikantik.pressroom.ui.restapi.auth.ApiSessionAuthFilter;
import com.wikantik.pressroom.ui.restapi.auth.ApiTokenAuthFilter;
import com.wikantik.pressroom.ui.restapi.auth.Caller;
import com.wikantik.pressroom.ui.restapi.auth.PasswordCallerDetails;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.annotation.web.configurers.SessionManagementConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.web.OAuth2LoginAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.rememberme.RememberMeAuthenticationFilter;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import jakarta.servlet.http.HttpServletResponse;
import java.util.function.Supplier;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import tools.jackson.databind.ObjectMapper;

/**
 * Spring Security configuration, entirely in Java: the authentication
 * manager and its providers, the form-login chain for the admin UI and public
 * site, and the two automation API chains.
 *
 * <p>Authorization uses {@code hasAuthority}/{@code hasAnyAuthority} against
 * Pressroom's {@code "admin"}/{@code "editor"} authority strings, which never
 * get Spring Security's default {@code ROLE_} prefix (only {@code hasRole}/
 * {@code hasAnyRole} do), so no {@code GrantedAuthorityDefaults} bean exists.
 *
 * <p>Two surfaces serve the UI: a {@link WebSecurityCustomizer} that skips the
 * whole filter chain for the static-asset pattern ({@code /images/**}; {@code ignoring()},
 * not a {@code permitAll()} rule), and the UI {@link SecurityFilterChain}
 * below for everything else.
 *
 * <p>The automation API has two chains of its own ahead of that one: the token resource
 * ({@code /api/v1/tokens}, the only place HTTP Basic authenticates) at
 * order 0, and the rest of {@code /api/**} (Bearer only) at order 1. The UI
 * chain, which matches every request, is order 2 and so must stay last.
 */
@Configuration
public class SecurityConfig {

    /**
     * The header a session write to {@code /api} carries its CSRF token in.
     * The admin shell is told this name in its bootstrap block.
     */
    public static final String CSRF_HEADER_NAME = "X-CSRF-TOKEN";

    /** Where the password form posts. */
    static final String LOGIN_PROCESSING_URL = "/pressroom_j_security_check";

    /** The per-address block on repeated failed sign-ins (login.throttle.* in pressroom.properties). */
    @Bean
    public LoginThrottle loginThrottle() {
        return new LoginThrottle();
    }

    /**
     * Builds the {@link PasswordEncoder} here, during context refresh, because
     * {@link #authenticationManager} needs it before
     * {@code PressroomLifecycle.start()} (a {@code SmartLifecycle} bean, which
     * only starts once refresh has completed) runs.
     * {@link PressroomContext#setPasswordEncoder} publishes it to the static
     * accessor {@code User} reads.
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        PasswordEncoder encoder = PressroomContext.createPasswordEncoder();
        PressroomContext.setPasswordEncoder(encoder);
        return encoder;
    }

    @Bean
    public PressroomUserDetailsService pressroomUserDetailsService(WebloggerProvider webloggerProvider) {
        return new PressroomUserDetailsService(webloggerProvider);
    }

    @Bean
    public PressroomRememberMeServices pressroomRememberMeServices(PressroomUserDetailsService userDetailsService) {
        return new PressroomRememberMeServices(userDetailsService);
    }

    /**
     * Stamps last_login on every form, remember-me and SSO sign-in (spec
     * 2026-10-13, section 2). A bean so the context's event multicaster
     * delivers the filters' InteractiveAuthenticationSuccessEvent to it.
     */
    @Bean
    public LastLoginRecorder lastLoginRecorder(WebloggerProvider webloggerProvider) {
        return new LastLoginRecorder(webloggerProvider);
    }

    /**
     * The {@link ProviderManager}: [conditional remember-me provider, DAO
     * provider], in that order. The remember-me provider is registered only
     * when {@code rememberme.enabled=true}.
     * ({@link PressroomRememberMeAuthenticationProvider}'s own constructor
     * refuses to build at all if {@code rememberme.enabled=true} but the key
     * is still the {@code springRocks} default, so guarding construction on
     * the same property means it is never constructed with a bad key.)
     *
     * <p>{@link DaoAuthenticationProvider} has one constructor taking the
     * {@code UserDetailsService}; the encoder is applied through
     * {@code setPasswordEncoder} immediately after construction, before the
     * provider is published.
     */
    @Bean
    public AuthenticationManager authenticationManager(
            PressroomUserDetailsService userDetailsService, PasswordEncoder passwordEncoder) {

        List<AuthenticationProvider> providers = new ArrayList<>();
        if (WebloggerConfig.getBooleanProperty("rememberme.enabled")) {
            providers.add(new PressroomRememberMeAuthenticationProvider());
        }

        DaoAuthenticationProvider daoProvider = new DaoAuthenticationProvider(userDetailsService);
        daoProvider.setPasswordEncoder(passwordEncoder);
        providers.add(daoProvider);

        return new ProviderManager(providers);
    }

    /**
     * Static assets under {@code /images/**} skip the security filter chain
     * entirely rather than merely being granted {@code permitAll()} inside it.
     * Nothing is served at the root {@code /scripts} or {@code /styles} (the
     * front-end assets live under {@code /pressroom-ui/}), so those names are
     * ordinary, reserved against weblog handles in {@code pressroomProtectedUrls}.
     */
    @Bean
    public WebSecurityCustomizer webSecurityCustomizer() {
        return web -> web.ignoring().requestMatchers("/images/**");
    }

    /**
     * Overrides Boot's auto-configured {@code pathPatternRequestMatcherBuilder}
     * bean (Boot's own is {@code @ConditionalOnMissingBean}), which derives its
     * {@code basePath} from {@code DispatcherServletPath.getPath()} for every
     * value except the literal {@code "/"}.
     * {@link ServletRegistrationConfig#dispatcherServletRegistration} maps
     * {@code DispatcherServlet} to {@code *.rol}, so that path is
     * {@code "*.rol"}; Boot's builder would then call
     * {@code PathPatternRequestMatcher.Builder.basePath("*.rol")}, which
     * throws {@code IllegalArgumentException: basePath must start with '/'}
     * at context refresh. Every {@code requestMatchers(String...)} call here
     * and in {@link #webSecurityCustomizer} routes through this builder, so
     * without this bean the application does not start. The
     * patterns declared throughout this class are already the full request
     * path (e.g. {@code /pressroom-ui/menu*}), matching what
     * {@code *.rol}-mapped {@code DispatcherServlet} itself sees (a suffix
     * servlet mapping consumes no path prefix, unlike a {@code /prefix/*}
     * mapping), so the fix is simply to keep the builder's own default
     * (no {@code basePath} at all), not to reproduce Boot's broken
     * derivation.
     */
    @Bean
    public PathPatternRequestMatcher.Builder pathPatternRequestMatcherBuilder() {
        return PathPatternRequestMatcher.withDefaults();
    }

    /**
     * The UI chain (order 2): form login, remember-me, CSRF and the
     * path-based authorization rules for the admin UI. It matches every
     * request, so it must stay last.
     *
     * <p>Plain strings given to {@code requestMatchers(String...)} become
     * {@code PathPatternRequestMatcher}s, so each pattern must cover the
     * routes the controllers actually declare:
     * <ul>
     *   <li>{@code /pressroom-ui/login-redirect*}, {@code profile*},
     *       {@code createWeblog*}, {@code menu*}, {@code setup*} match one
     *       path segment ({@code X.rol} and {@code X!action.rol}), so they
     *       take a bare {@code *} suffix, not {@code **}, which would also
     *       match extra path segments.</li>
     *   <li>{@code /pressroom-ui/authoring/**} and {@code /pressroom-ui/admin/**}
     *       are true multi-segment subtrees (authoring covers e.g.
     *       {@code authoring/overlay/*} and {@code authoring/preview/*}), so
     *       they take {@code **}.</li>
     *   <li>{@code /rewrite-status*} is a single segment.</li>
     * </ul>
     */
    @Bean
    @Order(2)
    // HttpSecurity's configurers and build() declare throws Exception: the
    // signature is Spring Security's, and a @Bean method can only pass it on.
    @SuppressWarnings("PMD.SignatureDeclareThrowsException")
    @SuppressFBWarnings(
            value = "THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION",
            justification = "HttpSecurity's configurers and build() declare throws Exception.")
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http, AuthenticationManager authenticationManager,
            PressroomRememberMeServices rememberMeServices, ObjectProvider<SsoLogin> ssoLogin,
            ObjectProvider<SsoCeremonyFilter> ssoCeremonies, ObjectProvider<SsoSignOut> ssoSignOut,
            ObjectProvider<BackChannelLogoutFilter> backChannelLogout,
            ObjectProvider<UnlockRedirectHandler> unlockRedirect,
            ObjectProvider<SessionRights> sessionRights, WebloggerProvider webloggerProvider,
            LoginThrottle loginThrottle) throws Exception {

        AuthenticationSuccessHandler signInSuccess = new ReturnPathLoginSuccessHandler();
        AuthenticationFailureHandler signInFailure =
                new SimpleUrlAuthenticationFailureHandler("/pressroom-ui/login.rol?error=true");

        http
            .authenticationManager(authenticationManager)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(
                        "/pressroom-ui/login-redirect*",
                        "/pressroom-ui/profile*",
                        "/pressroom-ui/createWeblog*",
                        "/pressroom-ui/menu*",
                        "/pressroom-ui/authoring/**",
                        // The React admin app: its shell, its client routes and
                        // assets, and its message bundle. An unauthenticated
                        // request goes to login and comes back here
                        // (ReturnPathLoginSuccessHandler); an SSO reader is 403.
                        "/pressroom-ui/app.rol",
                        "/pressroom-ui/app/**",
                        "/pressroom-ui/app-messages.rol")
                    .hasAnyAuthority("admin", "editor")
                .requestMatchers(
                        "/pressroom-ui/admin/**",
                        "/pressroom-ui/setup*",
                        "/rewrite-status*")
                    .hasAuthority("admin")
                // Catch-all, must be last (first-match-wins): the public
                // blog and every other admin-UI page are anonymous by
                // default; an implicit deny-by-default here would lock out
                // the public site.
                .anyRequest().permitAll())
            // The CSRF exemptions in this application, each one exact path:
            // submitting the contact/subscribe forms (isPublicAudiencePost),
            // the one-click unsubscribe POST from a reply email
            // (isOneClickUnsubscribe), and a sign-in provider's sign-out calls
            // (isBackChannelLogout: the caller is a server, and its signed token is
            // the credential, BackChannelLogoutFilter). All are deliberately narrow -- see
            // their own comments below for what they match and why the
            // exemption is safe. Another used to sit here for anonymous
            // comment posting; it was removed with the comment subsystem.
            .csrf(csrf -> csrf.ignoringRequestMatchers(
                    SecurityConfig::isPublicAudiencePost,
                    SecurityConfig::isOneClickUnsubscribe,
                    SsoPaths::isBackChannelLogout))
            .formLogin(form -> form
                .loginPage("/pressroom-ui/login.rol")
                .loginProcessingUrl(LOGIN_PROCESSING_URL)
                .usernameParameter("j_username")
                .passwordParameter("j_password")
                // Where a successful login lands when there is no saved
                // request to return to. Without this Spring Security falls
                // back to "/", which forwards to the admin-only setup page
                // when no frontpage weblog is configured -- so every non-admin
                // user was sent to a 403 the moment they signed in
                // successfully. The React admin's home is the landing for
                // everyone (ReturnPathLoginSuccessHandler.DEFAULT_TARGET). A sign-in started from a page's
                // Sign in link goes back to that page instead (the form posts
                // it as "return"); ReturnPathLoginSuccessHandler holds both rules.
                // A success forgets the address's failures; a failure counts
                // toward its block (LoginThrottle), which the filter below enforces.
                .successHandler((request, response, authentication) -> {
                    loginThrottle.clear(request.getRemoteAddr());
                    SsoSignOut.forget(request.getSession(false));
                    SsoUnlock.forget(request.getSession(false));
                    signInSuccess.onAuthenticationSuccess(request, response, authentication);
                })
                .failureHandler((request, response, exception) -> {
                    loginThrottle.recordFailure(request.getRemoteAddr());
                    signInFailure.onAuthenticationFailure(request, response, exception);
                }))
            // Before the form filter, so a blocked address is refused without
            // its password being checked.
            .addFilterBefore(new LoginThrottleFilter(loginThrottle, LOGIN_PROCESSING_URL),
                    UsernamePasswordAuthenticationFilter.class)
            // Logout is handled entirely at the application level
            // (RedirectController's logout.rol).
            // Boot's default LogoutFilter must stay off, or a bare /logout
            // would appear and behave differently from the app's own.
            .logout(AbstractHttpConfigurer::disable)
            .rememberMe(remember -> remember.rememberMeServices(rememberMeServices))
            // Ends a session whose password changed (CredentialStampFilter).
            // After remember-me, so a session that cookie restores is checked
            // too; before the anonymous filter, so an ended session carries on
            // as anonymous. Built here, not as a @Bean, so Boot does not also
            // register it on every request (see apiTokenAuthFilterRegistration).
            .addFilterAfter(new CredentialStampFilter(webloggerProvider), RememberMeAuthenticationFilter.class)
            // Then what the session may do: an administrator's public sign-in is a
            // reader's until it is unlocked (SessionRights). Before every authorization
            // decision; not a @Bean, for the reason above.
            .addFilterAfter(new SessionRightsFilter(rights(sessionRights, webloggerProvider)),
                    CredentialStampFilter.class)
            .headers(headers -> headers
                    // Pressroom's media-file editor uses iframes.
                    .frameOptions(HeadersConfigurer.FrameOptionsConfig::sameOrigin)
                    // Spring's no-store for everything but versioned static assets.
                    .cacheControl(HeadersConfigurer.CacheControlConfig::disable)
                    .addHeaderWriter(new StaticAssetCacheHeaderWriter(assetVersion())))
            // Lets that writer see an error's status; its class comment says why.
            .addFilterAfter(new StaticAssetCacheHeaderWriter.StatusFirstFilter(), HeaderWriterFilter.class);

        // Reader sign-in (single sign-on): the bean exists only when SSO is on --
        // see SsoConfig. With it off, nothing is added and the sign-in paths 404.
        ssoLogin.ifAvailable(sso -> sso.applyTo(http));
        // Ahead of Spring's sign-in filter, which would replace the session's sign-in or answer for it.
        ssoCeremonies.ifAvailable(ceremonies ->
                http.addFilterBefore(ceremonies, OAuth2LoginAuthenticationFilter.class));
        // A provider's own sign-out calls, ahead of everything that asks who is signed in.
        backChannelLogout.ifAvailable(calls -> http.addFilterAfter(calls, CsrfFilter.class));
        // Where the provider returns a browser it has signed out; built here, so Boot does not register it too.
        ssoSignOut.ifAvailable(signOut ->
                http.addFilterBefore(new SsoSignedOutFilter(signOut), OAuth2LoginAuthenticationFilter.class));
        // An administrator's public session opening an admin page is sent to unlock it; any other refusal
        // stays the 403 it is without this.
        unlockRedirect.ifAvailable(unlock ->
                http.exceptionHandling(refusals -> refusals.accessDeniedHandler(unlock)));

        return http.build();
    }

    /**
     * The token resource, {@code /api/v1/tokens} and {@code /api/v1/tokens/{id}}:
     * the one place HTTP Basic authenticates (spec 2026-11-20-caller-kind-and-auth-matrix).
     * Matched as path patterns, so they meet the request path as Spring MVC
     * routes it (decoded, path parameters dropped); the firewall refuses
     * {@code ..}, {@code ;} and an encoded slash before any chain is chosen
     * ({@code ApiPasswordScopeTest} tries each spelling).
     */
    static final String[] TOKEN_RESOURCE = {"/api/v1/tokens", "/api/v1/tokens/*"};

    /**
     * The {@code ?v=} the templates put on this application's scripts and
     * stylesheets ({@code Colophon.version}), or empty in development
     * ({@code themes.reload.mode}), where those files change and the version
     * does not.
     */
    private static String assetVersion() {
        return WebloggerConfig.getBooleanProperty("themes.reload.mode")
                ? "" : Colophon.of(null, null, Clock.systemUTC()).version();
    }

    /**
     * The token resource's chain: everything {@link #apiSecurityFilterChain}
     * does, plus HTTP Basic. Ahead of it, so these two paths never reach the
     * general chain.
     *
     * <p>Basic is here because minting the first token cannot require a token
     * to prove identity. Its details carry {@link PasswordCallerDetails}, so
     * {@code Caller} names the caller {@code PASSWORD} positively. A Bearer
     * caller still authenticates on this chain and is refused by
     * {@code TokensApi} itself (403), where the mechanism can be read: a
     * leaked token must never mint, list or revoke tokens
     * ({@code TokensApiTest#aBearerAuthenticatedCallerCannotMintAToken}).
     *
     * <p>Every 401 here is problem+json and challenges for Basic
     * ({@code WWW-Authenticate: Basic realm="Pressroom"}): the Basic filter's
     * entry point ({@link ApiAuthenticationEntryPoint#rejectingPassword})
     * answers a password it turned away, and the chain's
     * ({@link ApiAuthenticationEntryPoint#challengingForPassword}) a request
     * with no usable credential at all. Spring's own
     * {@code BasicAuthenticationEntryPoint} answered the first with a bare
     * {@code sendError(401)}, Boot's {@code /error} JSON, until 0.16.0.
     */
    @Bean
    @Order(0)
    // HttpSecurity's configurers and build() declare throws Exception: the
    // signature is Spring Security's, and a @Bean method can only pass it on.
    @SuppressWarnings("PMD.SignatureDeclareThrowsException")
    public SecurityFilterChain apiTokenResourceSecurityFilterChain(
            HttpSecurity http, ApiTokenAuthFilter apiTokenAuthFilter,
            ApiAuthenticationEntryPoint apiAuthenticationEntryPoint,
            ApiAccessDeniedHandler apiAccessDeniedHandler,
            AuthenticationManager authenticationManager,
            ApiProblemWriter apiProblemWriter, ObjectProvider<SessionRights> sessionRights,
            WebloggerProvider webloggerProvider) throws Exception {

        apiChain(http.securityMatcher(TOKEN_RESOURCE), apiTokenAuthFilter, apiAuthenticationEntryPoint,
                apiAccessDeniedHandler, authenticationManager, apiProblemWriter,
                rights(sessionRights, webloggerProvider), webloggerProvider)
            .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
            .httpBasic(basic -> basic
                .authenticationDetailsSource(PasswordCallerDetails.SOURCE)
                .authenticationEntryPoint(ApiAuthenticationEntryPoint.rejectingPassword(apiProblemWriter)));

        return http.build();
    }

    /**
     * The automation API's own chain, for every {@code /api/**} path but the
     * token resource ({@link #apiTokenResourceSecurityFilterChain}).
     *
     * <p>Separate from the UI chain rather than folded into it. The UI chain's
     * csrf.ignoringRequestMatchers list holds three narrow entries (a public audience
     * post, a one-click unsubscribe and a provider's sign-out call) and their narrowness is the point; a matcher-scoped chain disables CSRF only where
     * no cookie-authenticated request can reach.
     *
     * <p>Bearer only: no {@code httpBasic()}. Basic is accepted only on the
     * token resource (a client-visible change in 0.16.0). Here a Basic header authenticates nobody, so the request is
     * anonymous and
     * every route but {@code /api/v1/ping} answers 401, right password or
     * wrong; {@link ApiAuthenticationEntryPoint#refusingPasswords} says in the
     * detail that a password is accepted only on {@code /api/v1/tokens}. A
     * password is never checked off the token resource, so it carries no
     * scope ceiling anywhere and is never a second credential for every route.
     *
     * <p>Both API chains are stateless ({@link #apiChain}): neither stores a
     * context or writes a session. A request with no {@code Authorization}
     * header may still be authenticated by reading an existing admin-UI
     * session ({@link ApiSessionAuthFilter}; never on {@code /api/mcp}), and
     * such a write then needs the session's CSRF token.
     */
    @Bean
    @Order(1)
    // HttpSecurity's configurers and build() declare throws Exception: the
    // signature is Spring Security's, and a @Bean method can only pass it on.
    @SuppressWarnings("PMD.SignatureDeclareThrowsException")
    public SecurityFilterChain apiSecurityFilterChain(
            HttpSecurity http, ApiTokenAuthFilter apiTokenAuthFilter,
            ApiAccessDeniedHandler apiAccessDeniedHandler,
            AuthenticationManager authenticationManager,
            ApiProblemWriter apiProblemWriter, ObjectProvider<SessionRights> sessionRights,
            WebloggerProvider webloggerProvider) throws Exception {

        apiChain(http.securityMatcher("/api/**"), apiTokenAuthFilter,
                ApiAuthenticationEntryPoint.refusingPasswords(apiProblemWriter),
                apiAccessDeniedHandler, authenticationManager, apiProblemWriter,
                rights(sessionRights, webloggerProvider), webloggerProvider)
            // Only the API itself: /api/* is a prefix mapping on the same
            // DispatcherServlet as *.rol, so /api/pressroom-ui/... would reach
            // the JSP controllers with an API credential, no CSRF check and no
            // token-scope check (a READ token minted an ADMIN token that way). PressroomHandlerInterceptor refuses a
            // handler outside its own mount too.
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/v1/ping").permitAll()
                .requestMatchers("/api/v1/**", McpServerConfig.ENDPOINT).authenticated()
                .anyRequest().denyAll());

        return http.build();
    }

    /** Single sign-on's, which knows the staff realm; with that off there is no unlock to recognise. */
    private static SessionRights rights(ObjectProvider<SessionRights> configured, WebloggerProvider webloggerProvider) {
        return configured.getIfAvailable(
                () -> new SessionRights(webloggerProvider, SsoSettings.NONE, Clock.systemUTC()));
    }

    /**
     * What both API chains share.
     *
     * <p>Stateless: an API call must never mint a session cookie. It reads
     * an existing session only through {@link ApiSessionAuthFilter}, for a
     * request with no {@code Authorization} header, and checks CSRF on a
     * session write (see {@link #isSessionWrite}).
     *
     * <p>The same {@link ApiTokenAuthFilter} instance runs in both chains, so
     * there is one throttle and its keys are unchanged (the token's digest,
     * or the client address without one); only one chain matches a request,
     * and the filter is a {@code OncePerRequestFilter} besides. The instance
     * is still not registered with the container ({@link
     * #apiTokenAuthFilterRegistration}). Each chain builds its own
     * {@link ApiBodyLimitFilter}, which keeps no state.
     *
     * <p>{@code exceptionHandling(...)} is not optional here. Without an
     * explicit {@code AuthenticationEntryPoint}/{@code AccessDeniedHandler},
     * Spring Security's defaults commit the response themselves -- a Basic
     * challenge, or Boot's own {@code /error} page -- entirely outside
     * {@code DispatcherServlet}, so every ordinary 401 (a missing, malformed,
     * unknown, expired or revoked Bearer token: {@code ApiTokenAuthFilter}
     * never rejects, it just leaves the context empty for the chain's
     * {@code authorizeHttpRequests} to answer) and every 403 would bypass
     * {@code ApiExceptionHandler} and not be problem+json. This is the same
     * structural bug the throttle's own write exists to avoid, one layer
     * further out -- see {@link ApiAuthenticationEntryPoint}/
     * {@link ApiAccessDeniedHandler}.
     */
    // HttpSecurity's configurers declare throws Exception.
    @SuppressWarnings("PMD.SignatureDeclareThrowsException")
    @SuppressFBWarnings(
            value = "THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION",
            justification = "HttpSecurity's configurers declare throws Exception.")
    private static HttpSecurity apiChain(
            HttpSecurity http, ApiTokenAuthFilter apiTokenAuthFilter,
            AuthenticationEntryPoint entryPoint, ApiAccessDeniedHandler apiAccessDeniedHandler,
            AuthenticationManager authenticationManager, ApiProblemWriter apiProblemWriter,
            SessionRights rights, WebloggerProvider webloggerProvider) throws Exception {
        HttpSessionCsrfTokenRepository csrfTokens = new HttpSessionCsrfTokenRepository();
        csrfTokens.setHeaderName(CSRF_HEADER_NAME);
        return http
            .authenticationManager(authenticationManager)
            // CSRF applies to a session-authenticated write only (see
            // isSessionWrite); Bearer and Basic callers carry no ambient
            // authority and stay exempt. The same repository the UI chain
            // uses by default (the HTTP session), so one token serves both.
            //
            // No CSRF session strategy: SessionManagementFilter sees a
            // session-authenticated request as a fresh sign-in (this chain stores
            // no context) and would run CsrfAuthenticationStrategy, which discards
            // the session's CSRF token after every call. An API call signs nobody in.
            .csrf(csrf -> csrf
                .csrfTokenRepository(csrfTokens)
                .csrfTokenRequestHandler(new HeaderOnlyCsrfTokenRequestHandler())
                .requireCsrfProtectionMatcher(SecurityConfig::isSessionWrite)
                .sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy()))
            // No session fixation protection either: it also runs on a session-authenticated request (seen as
            // a fresh sign-in, this chain stores no context) and changes the session id, so the first of the
            // React admin's parallel API reads replaced the cookie the others carried and they answered 401.
            // An API call signs nobody in; the UI chain's sign-in still changes the id.
            .sessionManagement(session -> session
                    .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                    .sessionFixation(SessionManagementConfigurer.SessionFixationConfigurer::none))
            // Before CSRF, which asks who authenticated. Reads an existing
            // session only; never /api/mcp (bearer only).
            .addFilterAfter(new ApiSessionAuthFilter(
                    PathPatternRequestMatcher.withDefaults().matcher(McpServerConfig.ENDPOINT + "/**"),
                    new CredentialStampFilter(webloggerProvider), webloggerProvider, rights),
                    SecurityContextHolderFilter.class)
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(entryPoint)
                .accessDeniedHandler(apiAccessDeniedHandler))
            .addFilterBefore(apiTokenAuthFilter, UsernamePasswordAuthenticationFilter.class)
            // An oversized body is refused before any credential work.
            .addFilterBefore(new ApiBodyLimitFilter(apiProblemWriter), ApiTokenAuthFilter.class)
            .logout(AbstractHttpConfigurer::disable)
            .rememberMe(AbstractHttpConfigurer::disable);
    }

    /**
     * The default CSRF handler (Xor masking included), except that the token
     * is read from the header only: a {@code _csrf} query or body parameter
     * does not satisfy CSRF on the API chains. The UI chain is unchanged.
     */
    static final class HeaderOnlyCsrfTokenRequestHandler implements CsrfTokenRequestHandler {
        private final XorCsrfTokenRequestAttributeHandler xor = new XorCsrfTokenRequestAttributeHandler();

        @Override
        public void handle(HttpServletRequest request, HttpServletResponse response,
                           Supplier<CsrfToken> deferredCsrfToken) {
            xor.handle(request, response, deferredCsrfToken);
        }

        @Override
        public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
            return xor.resolveCsrfTokenValue(new HttpServletRequestWrapper(request) {
                @Override
                public String getParameter(String name) {
                    return null;
                }
            }, csrfToken);
        }
    }

    /** Methods that change nothing and so need no CSRF token. */
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    /**
     * Whether the API chains' CSRF check applies: a write whose caller
     * authenticated from the admin UI's session. A Bearer or Basic request is
     * authenticated after this check runs, so it reads as nobody here and is
     * exempt; a request with no credential is not asked for a token either
     * (it is a 401, not a 403).
     */
    static boolean isSessionWrite(HttpServletRequest request) {
        return !SAFE_METHODS.contains(request.getMethod()) && Caller.current().kind() == Caller.Kind.SESSION;
    }

    /**
     * Shared by every writer outside {@code ApiExceptionHandler}'s reach --
     * see {@link ApiProblemWriter}'s own javadoc for the full why. It renders
     * through the application's {@code messageSource}, as the advice does.
     */
    @Bean
    public ApiProblemWriter apiProblemWriter(ObjectMapper objectMapper, MessageSource messageSource) {
        return new ApiProblemWriter(objectMapper, messageSource);
    }

    /**
     * The token manager is supplied through the {@link WebloggerProvider}
     * rather than a {@code @Lazy Weblogger} proxy on purpose: this filter sits
     * in the Security chain (order 40), AHEAD of {@code BootstrapFilter}
     * (order 50), so it is one of the few places that can see a request before
     * the tier is up. {@code provider.getWeblogger()} throws there -- which the
     * filter already catches and treats as "not authenticated" -- whereas a
     * {@code @Lazy} proxy would try to build the graph.
     */
    @Bean
    public ApiTokenAuthFilter apiTokenAuthFilter(ApiProblemWriter apiProblemWriter,
                                                 WebloggerProvider webloggerProvider) {
        return new ApiTokenAuthFilter(
                () -> webloggerProvider.getWeblogger().getApiTokenManager(),
                webloggerProvider, apiProblemWriter);
    }

    /**
     * Stops Boot from auto-registering {@code apiTokenAuthFilter} as a
     * SECOND, container-wide servlet filter on {@code /*}.
     *
     * <p>Any bean whose type implements {@code jakarta.servlet.Filter} --
     * {@code ApiTokenAuthFilter} does, via {@code OncePerRequestFilter} --
     * gets auto-registered by Boot's own
     * {@code ServletContextInitializerBeans} unless something else already
     * claims that bean instance. {@code apiSecurityFilterChain}'s {@code
     * .addFilterBefore(apiTokenAuthFilter, ...)} wires the SAME instance
     * into Spring Security's OWN internal chain, scoped correctly by that
     * chain's {@code securityMatcher("/api/**")} -- but it does not stop
     * Boot's separate auto-registration, which knows nothing about Security
     * matchers and maps to every URL. Both existed simultaneously: every
     * request to the whole application -- JSP admin pages, static assets,
     * webjars, everything -- ran this filter's throttle check a SECOND time,
     * keyed by client IP for anything without a {@code Bearer} header. A
     * single admin page load easily costs 120+ sub-resource requests, so
     * this had the API's 60-second/120-request throttle answering 429 to
     * ordinary page loads across the entire site, not just {@code /api/**}
     * abuse -- caught by {@code ApiIT}, the only layer that boots a real
     * embedded servlet container and therefore the only layer that can see
     * Boot's own auto-registration behaviour at all.
     *
     * <p>{@code setEnabled(false)} on a {@link FilterRegistrationBean}
     * wrapping the SAME filter instance is the standard fix: Boot sees the
     * filter is already claimed by an explicit registration and skips its
     * own auto-registration, and the explicit registration itself never
     * maps the filter onto the servlet container either -- leaving
     * {@code apiSecurityFilterChain}'s internal wiring as the only place
     * this filter ever actually runs.
     */
    @Bean
    public FilterRegistrationBean<ApiTokenAuthFilter> apiTokenAuthFilterRegistration(
            ApiTokenAuthFilter apiTokenAuthFilter) {
        FilterRegistrationBean<ApiTokenAuthFilter> registration =
                new FilterRegistrationBean<>(apiTokenAuthFilter);
        registration.setEnabled(false);
        return registration;
    }

    /** The token resource chain's entry point: see {@link #apiTokenResourceSecurityFilterChain}. */
    @Bean
    public ApiAuthenticationEntryPoint apiAuthenticationEntryPoint(ApiProblemWriter apiProblemWriter) {
        return ApiAuthenticationEntryPoint.challengingForPassword(apiProblemWriter);
    }

    @Bean
    public ApiAccessDeniedHandler apiAccessDeniedHandler(ApiProblemWriter apiProblemWriter) {
        return new ApiAccessDeniedHandler(apiProblemWriter);
    }

    /**
     * The audience endpoints: an anonymous reader submitting the contact
     * form or the subscribe form. The forms are injected onto cached pages
     * that cannot carry a per-session token, the requests carry no ambient
     * authority, and the real defences are the honeypot, the timing check
     * and the throttle.
     */
    private static boolean isPublicAudiencePost(HttpServletRequest request) {
        // Exactly POST: methods are case-sensitive (RFC 9110), as Spring's dispatch is.
        if (!"POST".equals(request.getMethod())) {
            return false;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return "/pressroom-ui/rendering/contact.rol".equals(path)
                || "/newsletter/subscribe".equals(path);
    }

    /**
     * The unsubscribe link in a reply email, POSTed by the page's button or
     * by the reader's mail client (RFC 8058 one-click, which carries no CSRF
     * token and no cookie of ours). The signed token in the URL is the whole
     * authority, and all it can do is turn that account's reply emails off,
     * which the account page turns back on, so a forged cross-site POST gains
     * nothing a leaked link would not. Exactly POST, exactly this path.
     */
    private static boolean isOneClickUnsubscribe(HttpServletRequest request) {
        if (!"POST".equals(request.getMethod())) {
            return false;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return "/pressroom-ui/unsubscribe.rol".equals(path);
    }
}
