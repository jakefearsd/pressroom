package com.wikantik.pressroom.ui.core.security.sso;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.wikantik.pressroom.ui.core.filters.SpringFirewallExceptionFilter;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.apache.catalina.Context;
import org.apache.catalina.Session;
import org.apache.catalina.session.StandardManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the mocks cannot show, in the embedded Tomcat that runs the packaged WAR: that a plain listener bean gets
 * the container's session events, that a sign-out call's body is still there once the filter ahead of
 * security has run, and what becomes of a request whose session is ended under it.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class SsoSessionIndexContainerTest {

    private static final CountDownLatch HOLDING = new CountDownLatch(1);
    private static final CountDownLatch ENDED = new CountDownLatch(1);

    private static AnnotationConfigServletWebServerApplicationContext context;
    private static SsoSessionIndex index;

    @Configuration
    static class Server {

        @Bean
        TomcatServletWebServerFactory factory() {
            TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory(0);
            // As application.properties has it: without it Tomcat answers 404 for an unmapped path before any filter.
            factory.getSettings().setRegisterDefaultServlet(true);
            return factory;
        }

        /** As {@code SsoConfig} has it: the bean alone, with no registration of its own. */
        @Bean
        SsoSessionIndex ssoSessionIndex() {
            return new SsoSessionIndex(Clock.systemUTC());
        }

        @Bean
        FilterRegistrationBean<SpringFirewallExceptionFilter> first() {
            FilterRegistrationBean<SpringFirewallExceptionFilter> registration =
                    new FilterRegistrationBean<>(new SpringFirewallExceptionFilter());
            registration.setOrder(30);
            return registration;
        }

        @Bean
        FilterRegistrationBean<BackChannelLogoutFilter> second(SsoSessionIndex index) {
            FilterRegistrationBean<BackChannelLogoutFilter> registration =
                    new FilterRegistrationBean<>(new BackChannelLogoutFilter(new LogoutTokens(
                            SsoTestRegistrations.both(), new SsoStubProvider()::keys, Clock.systemUTC()), index, true));
            registration.setOrder(40);
            return registration;
        }

        @Bean
        ServletRegistrationBean<Pages> pages(SsoSessionIndex index) {
            return new ServletRegistrationBean<>(new Pages(index), "/page/*");
        }
    }

    /** Signs in with the query as the {@code sid}, and says whether the request has a session. */
    private static final class Pages extends HttpServlet {
        private static final long serialVersionUID = 1L;
        private final transient SsoSessionIndex index;

        private Pages(SsoSessionIndex index) {
            this.index = index;
        }

        @Override
        protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
            switch (request.getPathInfo()) {
                case "/sign-in" -> {
                    request.getSession().setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                            new SecurityContextImpl(SsoSessions.signInAt(SsoSettings.PUBLIC_ID, "reader", request.getQueryString())));
                    index.register(request.getSession(), SsoTestRegistrations.PROVIDER, "sub", request.getQueryString(),
                            Instant.now().minusSeconds(5));
                    request.changeSessionId();
                }
                case "/sign-out" -> request.getSession().invalidate();
                case "/hold" -> hold(request);
                default -> { }
            }
            response.getWriter().print(request.getSession(false) == null ? "none" : "session");
        }

        private static void hold(HttpServletRequest request) {
            request.getSession(false);
            HOLDING.countDown();
            try {
                ENDED.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @BeforeAll
    static void start() {
        context = new AnnotationConfigServletWebServerApplicationContext(Server.class);
        index = context.getBean(SsoSessionIndex.class);
    }

    @AfterAll
    static void stop() {
        context.close();
    }

    private static HttpClient browser() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    }

    private static HttpRequest.Builder at(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + context.getWebServer().getPort() + path));
    }

    private static String open(HttpClient browser, String path) throws Exception {
        HttpResponse<String> response = browser.send(at(path).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        return response.body();
    }

    private static int signOutCall(String body) throws Exception {
        return HttpClient.newHttpClient().send(at(SsoPaths.BACKCHANNEL_PUBLIC)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static Set<HttpSession> found(String sid) {
        return index.find(new LogoutTokens.Logout(SsoTestRegistrations.PROVIDER, "sub", sid, Instant.now()));
    }

    private static StandardManager manager() {
        Context tomcat = (Context) ((TomcatWebServer) context.getWebServer()).getTomcat().getHost().findChildren()[0];
        return assertInstanceOf(StandardManager.class, tomcat.getManager());
    }

    @Test
    void theContainerTellsTheIndexOfEveryEnding() throws Exception {
        HttpClient browser = browser();
        open(browser, "/page/sign-in?out");
        assertEquals(1, found("out").size(), "found although its id has changed");
        assertEquals("none", open(browser, "/page/sign-out"));
        assertEquals(Set.of(), found("out"));

        open(browser(), "/page/sign-in?idle");
        HttpSession idle = found("idle").iterator().next();
        idle.setMaxInactiveInterval(1);
        Thread.sleep(2100);
        for (Session session : manager().findSessions()) {
            session.isValid();
        }
        assertEquals(Set.of(), found("idle"));
    }

    /** A restart ends every session, so there is none to put back into the index. */
    @Test
    void sessionsAreNotKeptAcrossARestart() {
        assertNull(manager().getPathname());
    }

    @Test
    void aSignOutCallReachesItsSessionAndARequestUnderWayEndsWell() throws Exception {
        HttpClient browser = browser();
        open(browser, "/page/sign-in?held");
        CompletableFuture<HttpResponse<String>> underWay =
                browser.sendAsync(at("/page/hold").build(), HttpResponse.BodyHandlers.ofString());
        assertTrue(HOLDING.await(20, TimeUnit.SECONDS));

        assertEquals(200, signOutCall("logout_token="
                + SsoStubProvider.logoutToken(SsoTestRegistrations.registration(), "sub", "held")));
        ENDED.countDown();

        assertEquals(200, underWay.get().statusCode());
        assertEquals("none", underWay.get().body(), "the ended session is not the request's any more");
        assertEquals("none", open(browser, "/page/other"));
        assertEquals(Set.of(), found("held"));
    }

    @Test
    void aCallOverTheLimitIsRefusedHoweverItIsSent() throws Exception {
        String large = "logout_token=" + "a".repeat(BackChannelLogoutFilter.MAX_BODY);

        assertEquals(400, signOutCall(large));
        assertEquals(400, HttpClient.newHttpClient().send(at(SsoPaths.BACKCHANNEL_PUBLIC)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofString(large))).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode(), "chunked, so with no length declared");
    }
}
