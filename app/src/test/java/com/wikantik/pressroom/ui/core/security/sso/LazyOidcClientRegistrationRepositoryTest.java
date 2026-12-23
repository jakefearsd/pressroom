package com.wikantik.pressroom.ui.core.security.sso;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;

class LazyOidcClientRegistrationRepositoryTest {

    private static final String SECRET = "super-s3cret-value";
    private static final SsoSettings SETTINGS =
            new SsoSettings("id", SECRET, SsoSettings.GOOGLE_DISCOVERY, "Google");

    static ClientRegistration.Builder stubBuilder(String issuer) {
        return ClientRegistration.withRegistrationId("ignored")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationUri(issuer + "/auth").tokenUri(issuer + "/token")
                .jwkSetUri(issuer + "/jwks").issuerUri(issuer).userInfoUri(issuer + "/userinfo");
    }

    @Test
    void successIsCachedAndFetchedOnce() {
        AtomicInteger calls = new AtomicInteger();
        var repo = new LazyOidcClientRegistrationRepository(SETTINGS,
                iss -> { calls.incrementAndGet(); return stubBuilder(iss); });
        ClientRegistration r = repo.findByRegistrationId("oidc");
        assertSame(r, repo.findByRegistrationId("oidc"));
        assertTrue(repo.tryResolveOnce());
        assertEquals(1, calls.get());
        assertEquals("oidc", r.getRegistrationId());
        assertEquals("id", r.getClientId());
        assertEquals(ClientAuthenticationMethod.CLIENT_SECRET_BASIC, r.getClientAuthenticationMethod());
        assertEquals(Set.of("openid", "profile", "email"), r.getScopes());
        assertEquals("sub", r.getProviderDetails().getUserInfoEndpoint().getUserNameAttributeName());
        assertEquals("Google", r.getClientName());
    }

    /**
     * Characterisation tripwire, passing from the day it was written: Spring Security
     * 7.2's {@code ClientRegistration.toString()} leaves the client secret out (older
     * versions printed {@code clientSecret='...'}). If a library change puts it back,
     * anything that logs or echoes a registration leaks the secret (spec criterion 4).
     */
    @Test
    void theBuiltRegistrationsToStringCarriesNoSecret() {
        var repo = new LazyOidcClientRegistrationRepository(SETTINGS,
                LazyOidcClientRegistrationRepositoryTest::stubBuilder);
        String printed = repo.findByRegistrationId("oidc").toString();
        assertTrue(printed.contains("clientId='id'"), "the probe must reach the real toString: " + printed);
        assertFalse(printed.contains(SECRET), "ClientRegistration.toString() prints the client secret again");
    }

    @Test
    void failureTriesThreeTimesThenAnswersNullAndRecoversLater() {
        AtomicInteger calls = new AtomicInteger();
        AtomicBoolean up = new AtomicBoolean(false);
        AtomicLong seconds = new AtomicLong();
        var repo = new LazyOidcClientRegistrationRepository(SETTINGS, SsoSettings.PUBLIC_ID, SsoPaths.CALLBACK, iss -> {
            calls.incrementAndGet();
            if (!up.get()) {
                throw new IllegalArgumentException("connect timed out");
            }
            return stubBuilder(iss);
        }, () -> TimeUnit.SECONDS.toNanos(seconds.get()));
        assertNull(repo.findByRegistrationId("oidc"));
        assertEquals(3, calls.get());
        assertFalse(repo.tryResolveOnce());
        up.set(true);
        assertNull(repo.findByRegistrationId("oidc"), "a provider just found absent is left alone for a moment");
        assertEquals(4, calls.get());
        seconds.set(10);
        assertNotNull(repo.findByRegistrationId("oidc"));
    }

    @Test
    void unknownRegistrationIdAndDisabledSettingsAnswerNull() {
        AtomicInteger calls = new AtomicInteger();
        var enabled = new LazyOidcClientRegistrationRepository(SETTINGS,
                iss -> { calls.incrementAndGet(); return stubBuilder(iss); });
        assertNull(enabled.findByRegistrationId("google"));
        var disabled = new LazyOidcClientRegistrationRepository(
                new SsoSettings("", SECRET, SsoSettings.GOOGLE_DISCOVERY, "Google"),
                iss -> { calls.incrementAndGet(); return stubBuilder(iss); });
        assertNull(disabled.findByRegistrationId("oidc"));
        assertEquals(0, calls.get());
    }

    /**
     * The WARN names every class along the cause chain: discovery failures arrive
     * wrapped (an {@code IllegalArgumentException} around the connect error), and the
     * top class alone says nothing about why. Never a message: it could carry
     * provider text.
     */
    @Test
    void theWarnNamesTheCauseChainButNoMessage() {
        try (SsoLogCapture log = SsoLogCapture.start()) {
            var repo = new LazyOidcClientRegistrationRepository(SETTINGS, iss -> {
                throw new IllegalArgumentException("Unable to resolve the Configuration with the provided Issuer",
                        new IllegalStateException("I/O error on GET request",
                                new java.net.UnknownHostException("accounts.google.com: Name or service not known")));
            });
            assertNull(repo.findByRegistrationId("oidc"));

            List<String> warns = log.lines(Level.WARN);
            assertEquals(3, warns.size(), "one WARN per attempt: " + warns);
            for (String warn : warns) {
                assertTrue(warn.contains("IllegalArgumentException<-IllegalStateException<-UnknownHostException"),
                        warn);
                assertFalse(warn.contains("Unable to resolve") || warn.contains("I/O error")
                        || warn.contains("Name or service"), "never a message: " + warn);
            }
            assertFalse(log.anyThrowable(), "never the exception itself");
        }
    }

    /** A cause chain that loops, or runs long, still ends: the same guard as the failure handler's. */
    @Test
    void aLoopingOrLongCauseChainStillEnds() {
        IllegalStateException first = new IllegalStateException("a");
        IllegalArgumentException second = new IllegalArgumentException("b");
        first.initCause(second);
        second.initCause(first);
        RuntimeException longChain = new RuntimeException("top");
        Throwable link = longChain;
        for (int i = 0; i < 20; i++) {
            Throwable next = new UnsupportedOperationException("link " + i);
            link.initCause(next);
            link = next;
        }
        for (RuntimeException thrown : List.of(new RuntimeException("top", first), longChain)) {
            try (SsoLogCapture log = SsoLogCapture.start()) {
                new LazyOidcClientRegistrationRepository(SETTINGS, iss -> {
                    throw thrown;
                }).tryResolveOnce();
                List<String> warns = log.lines(Level.WARN);
                assertEquals(1, warns.size(), warns.toString());
                String names = warns.get(0).substring(warns.get(0).indexOf("RuntimeException"));
                assertTrue(names.split("<-").length <= 9, "at most eight causes: " + names);
            }
        }
        try (SsoLogCapture log = SsoLogCapture.start()) {
            new LazyOidcClientRegistrationRepository(SETTINGS, iss -> {
                throw new RuntimeException("top", first);
            }).tryResolveOnce();
            assertTrue(log.lines(Level.WARN).get(0)
                    .endsWith("RuntimeException<-IllegalStateException<-IllegalArgumentException"),
                    "the loop ends at the first repeat: " + log.lines(Level.WARN));
        }
    }

    @Test
    void theSecretAppearsInNoLogLineOrException() {
        List<String> captured = new ArrayList<>();
        AbstractAppender appender = new AbstractAppender("sso-capture", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                captured.add(event.getMessage().getFormattedMessage());
                if (event.getThrown() != null) {
                    captured.add(event.getThrown().toString());
                }
            }
        };
        appender.start();
        LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
        LoggerConfig lc = new LoggerConfig("pressroom.sso", Level.INFO, false);
        lc.addAppender(appender, Level.INFO, null);
        ctx.getConfiguration().addLogger("pressroom.sso", lc);
        ctx.updateLoggers();
        try {
            var repo = new LazyOidcClientRegistrationRepository(SETTINGS,
                    iss -> { throw new IllegalStateException("boom"); });
            repo.findByRegistrationId("oidc");
        } finally {
            ctx.getConfiguration().removeLogger("pressroom.sso");
            ctx.updateLoggers();
            appender.stop();
        }
        assertFalse(captured.isEmpty());
        for (String line : captured) {
            assertFalse(line.contains(SECRET), line);
        }
    }

    @Test
    void theStaffRegistrationAnswersToItsOwnIdAndCallback() {
        var repo = new LazyOidcClientRegistrationRepository(SETTINGS, SsoSettings.STAFF_ID, SsoPaths.STAFF_CALLBACK,
                LazyOidcClientRegistrationRepositoryTest::stubBuilder);

        assertNull(repo.findByRegistrationId("oidc"));
        assertEquals("internal", repo.findByRegistrationId("internal").getRegistrationId());
        assertEquals("{baseUrl}/pressroom-ui/sso/internal/callback",
                repo.findByRegistrationId("internal").getRedirectUri());
    }

    /** For signing out, where nobody may wait on a provider. */
    @Test
    void whatIsKnownIsToldWithoutAsking() {
        AtomicInteger asked = new AtomicInteger();
        var repo = new LazyOidcClientRegistrationRepository(SETTINGS, iss -> {
            asked.incrementAndGet();
            return ClientRegistration.withClientRegistration(SsoTestRegistrations.registration());
        });

        assertNull(repo.known());
        assertEquals(0, asked.get());

        var found = repo.findByRegistrationId(SsoSettings.PUBLIC_ID);
        assertSame(found, repo.known());
        assertEquals(1, asked.get());
    }

    /** A provider that takes a connection and says nothing costs one wait of several seconds, not three. */
    @Test
    void aSlowFailureIsNotRepeated() {
        AtomicInteger calls = new AtomicInteger();
        AtomicLong seconds = new AtomicLong();
        var repo = new LazyOidcClientRegistrationRepository(SETTINGS, SsoSettings.PUBLIC_ID, SsoPaths.CALLBACK, iss -> {
            calls.incrementAndGet();
            seconds.addAndGet(5);
            throw new IllegalStateException("read timed out");
        }, () -> TimeUnit.SECONDS.toNanos(seconds.get()));

        assertNull(repo.findByRegistrationId("oidc"));
        assertEquals(1, calls.get());
    }

    /**
     * Anybody can start a sign-in, and the blogs are served by the same threads: a provider that hangs may hold one of
     * them, not all.
     */
    @Test
    @Timeout(20)
    void whileOneAsksASilentProviderTheOthersAreToldNoAtOnce() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        var repo = new LazyOidcClientRegistrationRepository(SETTINGS, iss -> {
            calls.incrementAndGet();
            asked.countDown();
            try {
                answer.await();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return stubBuilder(iss);
        });
        try (ExecutorService threads = Executors.newCachedThreadPool()) {
            Future<ClientRegistration> first = threads.submit(() -> repo.findByRegistrationId("oidc"));
            asked.await();
            List<Future<ClientRegistration>> others = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                others.add(threads.submit(() -> repo.findByRegistrationId("oidc")));
            }
            try {
                for (Future<ClientRegistration> other : others) {
                    assertNull(other.get(5, TimeUnit.SECONDS));
                }
            } finally {
                answer.countDown();
            }
            assertNotNull(first.get(5, TimeUnit.SECONDS));
            assertEquals(1, calls.get());
            assertNotNull(repo.findByRegistrationId("oidc"));
        }
    }

    /** Right after a start the first sign-ins come together: a provider that answers serves them all. */
    @Test
    @Timeout(20)
    void theOthersWaitForAProviderThatAnswers() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        var repo = new LazyOidcClientRegistrationRepository(SETTINGS, iss -> {
            calls.incrementAndGet();
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(200));
            return stubBuilder(iss);
        });
        try (ExecutorService threads = Executors.newCachedThreadPool()) {
            List<Callable<ClientRegistration>> all = Collections.nCopies(20, () -> repo.findByRegistrationId("oidc"));
            for (Future<ClientRegistration> one : threads.invokeAll(all)) {
                assertNotNull(one.get());
            }
        }
        assertEquals(1, calls.get());
    }
}
