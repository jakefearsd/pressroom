package com.wikantik.pressroom.boot;

import com.wikantik.pressroom.ui.core.security.sso.SsoLogCapture;
import org.apache.logging.log4j.Level;
import java.util.Locale;
import org.springframework.mock.web.MockHttpServletResponse;
import com.wikantik.pressroom.ui.core.security.sso.SsoCeremonyFilter;
import java.util.List;
import java.util.ArrayList;
import java.net.URI;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.ui.core.security.sso.ReaderAccounts;
import com.wikantik.pressroom.ui.core.security.sso.ReaderOidcUserService;
import com.wikantik.pressroom.ui.core.security.sso.BackChannelLogoutFilter;
import com.wikantik.pressroom.ui.core.security.sso.SsoLogin;
import com.wikantik.pressroom.ui.core.security.sso.SsoSettings;
import com.wikantik.pressroom.ui.core.security.sso.SsoStartFilter;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import tools.jackson.databind.ObjectMapper;

/**
 * {@link SsoConfig}: the settings bean always exists (the login page reads it),
 * and the sign-in wiring exists only when SSO is on (spec criterion 1).
 */
class SsoConfigTest {

    @Configuration
    @Import(SsoConfig.class)
    static class Harness {

        @Bean
        WebloggerProvider webloggerProvider() {
            return mock(WebloggerProvider.class);
        }

        /** Component-scanned in the running application; this context has no scan. */
        @Bean
        ReaderAccounts readerAccounts() {
            return mock(ReaderAccounts.class);
        }
    }

    private static AnnotationConfigApplicationContext context() {
        return new AnnotationConfigApplicationContext(Harness.class);
    }

    /**
     * Turns SSO on for the calling thread. Discovery is not an absolute URL, so
     * the probe's attempts fail at once without any network I/O.
     */
    private static MockedStatic<WebloggerConfig> ssoOn() {
        MockedStatic<WebloggerConfig> config = mockStatic(WebloggerConfig.class, CALLS_REAL_METHODS);
        config.when(() -> WebloggerConfig.getProperty("sso.oidc.client.id")).thenReturn("client-id");
        config.when(() -> WebloggerConfig.getProperty("sso.oidc.client.secret")).thenReturn("client-secret");
        config.when(() -> WebloggerConfig.getProperty("sso.oidc.discovery.uri")).thenReturn("not-a-url");
        return config;
    }

    @Test
    void withSsoOffTheSettingsExistButNothingElseDoes() {
        try (AnnotationConfigApplicationContext ctx = context()) {
            assertFalse(ctx.getBean(SsoSettings.class).enabled());
            assertEquals(0, ctx.getBeansOfType(SsoLogin.class).size());
            assertEquals(0, ctx.getBeansOfType(SsoStartFilter.class).size());
            assertEquals(0, ctx.getBeansOfType(ReaderOidcUserService.class).size());
            assertEquals(0, ctx.getBeansOfType(FilterRegistrationBean.class).size());
        }
    }

    @Test
    void withSsoOnTheSignInIsWired() {
        try (MockedStatic<WebloggerConfig> _ = ssoOn(); AnnotationConfigApplicationContext ctx = context()) {
            assertTrue(ctx.getBean(SsoSettings.class).enabled());
            assertNotNull(ctx.getBean(SsoLogin.class));
            assertNotNull(ctx.getBean(ReaderOidcUserService.class));
            assertEquals(1, ctx.getBeansOfType(ReaderAccounts.class).size(),
                    "the component-scanned ReaderAccounts, never a second one");
        }
    }

    /** The same hazard {@code SecurityConfigTest#apiTokenAuthFilterIsNotAutoRegisteredAsAContainerWideFilter} pins. */
    @Test
    void ssoStartFilterIsNotAutoRegisteredAsAContainerWideFilter() {
        try (MockedStatic<WebloggerConfig> _ = ssoOn(); AnnotationConfigApplicationContext ctx = context()) {
            FilterRegistrationBean<?> registration =
                    ctx.getBean("ssoStartFilterRegistration", FilterRegistrationBean.class);
            assertFalse(registration.isEnabled(),
                    "ssoStartFilter runs inside the UI security chain only, never as a second filter on /*");
            assertSame(ctx.getBean(SsoStartFilter.class), registration.getFilter());
        }
    }

    /** {@link SsoConfig} and {@link SecurityConfig} together, as the component scan assembles them. */
    @Configuration
    @EnableWebSecurity
    @Import({Harness.class, SecurityConfig.class})
    static class ChainHarness {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }
    }

    /**
     * The production beans, not hand-built ones, reach the UI chain: with SSO on
     * the start path is live, and with no Absolute URL configured it fails closed
     * (spec criterion 7) through the real {@code site.absoluteurl} lookup.
     */
    @Test
    void withSsoOnTheProductionBeansAnswerOnTheUiChain() throws Exception {
        try (MockedStatic<WebloggerConfig> config = ssoOn()) {
            config.when(() -> WebloggerConfig.getProperty("site.absoluteurl")).thenReturn("");
            AnnotationConfigWebApplicationContext ctx = new AnnotationConfigWebApplicationContext();
            ctx.setServletContext(new MockServletContext());
            ctx.register(ChainHarness.class);
            ctx.refresh();
            try {
                MockMvc mvc = webAppContextSetup(ctx).apply(springSecurity()).build();
                mvc.perform(get("/pressroom-ui/sso/start").param("return", "/blog/"))
                        .andExpect(redirectedUrl("/pressroom-ui/login.rol?sso=unavailable"));
                mvc.perform(get("/pressroom-ui/sso/callback"))
                        .andExpect(redirectedUrl("/pressroom-ui/login.rol?sso=failed"));
                mvc.perform(get("/pressroom-ui/sso/signed-out"))
                        .andExpect(redirectedUrl("/pressroom-ui/login.rol"));
            } finally {
                ctx.close();
            }
        }
    }

    /**
     * The probe is stopped before the test ends: left running, its retries log
     * WARNs on {@code pressroom.sso} for several seconds, into whichever test class
     * runs next and counts that logger's lines.
     */
    @Test
    void theDiscoverySelfCheckStartsOnceTheApplicationIsReady() throws InterruptedException {
        Set<Thread> before = selfChecks();
        Set<Thread> started = Set.of();
        try (MockedStatic<WebloggerConfig> _ = ssoOn(); AnnotationConfigApplicationContext ctx = context()) {
            assertTrue(startedSince(before).isEmpty(), "nothing probes the provider during context refresh");
            ctx.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0], ctx, Duration.ZERO));
            started = startedSince(before);
            assertEquals(1, started.size(), "one probe, on its own thread");
            assertTrue(started.iterator().next().isDaemon(), "a probe never holds the JVM up");
        } finally {
            for (Thread probe : started) {
                probe.interrupt();
                probe.join(10_000);
            }
        }
        for (Thread probe : started) {
            assertFalse(probe.isAlive(), "the probe stops when interrupted");
        }
    }

    private static Set<Thread> selfChecks() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> "pressroom-sso-selfcheck".equals(t.getName()))
                .collect(Collectors.toCollection(HashSet::new));
    }

    private static Set<Thread> startedSince(Set<Thread> before) {
        Set<Thread> now = selfChecks();
        now.removeAll(before);
        return now;
    }

    private static void staffOn(MockedStatic<WebloggerConfig> config) {
        config.when(() -> WebloggerConfig.getProperty("sso.internal.oidc.client.id")).thenReturn("staff-id");
        config.when(() -> WebloggerConfig.getProperty("sso.internal.oidc.client.secret")).thenReturn("staff-secret");
        config.when(() -> WebloggerConfig.getProperty("sso.internal.oidc.discovery.uri")).thenReturn("not-a-staff-url");
    }

    private static final List<String> STAFF_PATHS = List.of("/pressroom-ui/sso/start?via=staff",
            "/pressroom-ui/sso/authorize/internal", "/pressroom-ui/sso/internal/callback");

    private static List<String> answersOf(List<String> paths) throws Exception {
        AnnotationConfigWebApplicationContext ctx = new AnnotationConfigWebApplicationContext();
        ctx.setServletContext(new MockServletContext());
        ctx.register(ChainHarness.class);
        ctx.refresh();
        try {
            MockMvc mvc = webAppContextSetup(ctx).apply(springSecurity()).build();
            List<String> answers = new ArrayList<>();
            for (String path : paths) {
                MockHttpServletResponse response = mvc.perform(get(URI.create("http://blog.example:80" + path)))
                        .andReturn().getResponse();
                answers.add(response.getStatus() + " " + response.getRedirectedUrl());
            }
            return answers;
        } finally {
            ctx.close();
        }
    }

    /** Criterion 20, through the production beans: the public sign-in on, the staff settings blank. */
    @Test
    void withThemBlankTheStaffPathsAnswer404() throws Exception {
        try (MockedStatic<WebloggerConfig> config = ssoOn()) {
            config.when(() -> WebloggerConfig.getProperty("site.absoluteurl")).thenReturn("http://blog.example");
            assertEquals(List.of("404 null", "404 null", "404 null"), answersOf(STAFF_PATHS));
        }
    }

    @Test
    void withThemSetTheProductionBeansAnswerTheStaffPaths() throws Exception {
        try (MockedStatic<WebloggerConfig> config = ssoOn()) {
            config.when(() -> WebloggerConfig.getProperty("site.absoluteurl")).thenReturn("http://blog.example");
            staffOn(config);
            assertEquals(List.of("302 /pressroom-ui/login.rol?sso=unavailable",
                    "302 /pressroom-ui/login.rol?sso=failed", "302 /pressroom-ui/login.rol?sso=failed"),
                    answersOf(STAFF_PATHS));
        }
    }

    @Test
    void theOtherFiltersAreNotContainerWideEither() {
        try (MockedStatic<WebloggerConfig> _ = ssoOn(); AnnotationConfigApplicationContext ctx = context()) {
            for (Class<? extends Filter> type : List.of(SsoCeremonyFilter.class, BackChannelLogoutFilter.class)) {
                Filter filter = ctx.getBean(type);
                assertEquals(1, ctx.getBeansOfType(FilterRegistrationBean.class).values().stream()
                        .filter(registration -> registration.getFilter() == filter && !registration.isEnabled()).count());
            }
        }
    }

    /** The production beans: a realm that is configured refuses an empty call, and one that is not answers 404. */
    @Test
    void theSignOutCallsAreAnsweredForTheConfiguredRealmsOnly() throws Exception {
        try (MockedStatic<WebloggerConfig> config = ssoOn()) {
            assertEquals(List.of(400, 404), signOutCalls());
            staffOn(config);
            assertEquals(List.of(400, 400), signOutCalls());
        }
    }

    private static List<Integer> signOutCalls() throws Exception {
        AnnotationConfigWebApplicationContext ctx = new AnnotationConfigWebApplicationContext();
        ctx.setServletContext(new MockServletContext());
        ctx.register(ChainHarness.class);
        ctx.refresh();
        try {
            MockMvc mvc = webAppContextSetup(ctx).apply(springSecurity()).build();
            List<Integer> answers = new ArrayList<>();
            for (String realm : List.of("public", "staff")) {
                answers.add(mvc.perform(post("/pressroom-ui/sso/backchannel/" + realm)).andReturn()
                        .getResponse().getStatus());
            }
            return answers;
        } finally {
            ctx.close();
        }
    }

    /** Known from the start, so that a sign-out call after a restart is answered, not refused. */
    @Test
    void theStaffRealmIsProbedTooWhenItIsOn() throws InterruptedException {
        Set<Thread> before = selfChecks();
        Set<Thread> started = Set.of();
        try (MockedStatic<WebloggerConfig> config = ssoOn()) {
            staffOn(config);
            try (AnnotationConfigApplicationContext ctx = context()) {
                ctx.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0], ctx, Duration.ZERO));
                started = startedSince(before);
                assertEquals(2, started.size());
            }
        } finally {
            for (Thread probe : started) {
                probe.interrupt();
                probe.join(10_000);
            }
        }
    }

    @Test
    void aStaffRealmThatIsThePublicOneIsOffAndSaidOnce() throws Exception {
        try (MockedStatic<WebloggerConfig> config = ssoOn(); SsoLogCapture log = SsoLogCapture.everyLogger()) {
            config.when(() -> WebloggerConfig.getProperty("site.absoluteurl")).thenReturn("http://blog.example");
            staffOn(config);
            config.when(() -> WebloggerConfig.getProperty("sso.internal.oidc.discovery.uri")).thenReturn("NOT-a-url/");

            assertEquals(List.of("404 null", "404 null", "404 null"), answersOf(STAFF_PATHS));

            List<String> errors = log.lines(Level.ERROR).stream().filter(l -> l.contains("sso.internal")).toList();
            assertEquals(1, errors.size(), errors.toString());
            assertTrue(errors.get(0).contains("sso.internal.oidc.discovery.uri")
                    && errors.get(0).contains("sso.oidc.discovery.uri"), errors.get(0));
            assertFalse(errors.get(0).toLowerCase(Locale.ROOT).contains("not-a-url"), "names, never a value");
        }
    }
}
