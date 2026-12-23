package com.wikantik.pressroom.ui.core.security.sso;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;

/**
 * Resolves the OIDC client registration on demand. Discovery is fetched lazily so
 * an unreachable provider at startup neither blocks boot nor stays broken: the
 * next sign-in retries. Success is cached for the life of the process.
 */
public class LazyOidcClientRegistrationRepository implements ClientRegistrationRepository {

    private static final Logger log = LoggerFactory.getLogger("pressroom.sso");
    private static final int ATTEMPTS = 3;
    /** A failure that took this long is a timeout, and is not tried again at once. */
    private static final Duration SLOW = Duration.ofSeconds(2);
    /** How long a failure stands for every sign-in. */
    private static final Duration PAUSE = Duration.ofSeconds(10);
    /** How long the others wait for the one that asks. */
    private static final Duration OTHERS_WAIT = Duration.ofSeconds(1);

    private final SsoSettings settings;
    private final String registrationId;
    private final String callbackPath;
    private final Function<String, ClientRegistration.Builder> fetcher;
    private final LongSupplier nanos;
    private final ReentrantLock asking = new ReentrantLock();
    /** When discovery last failed, by {@link #nanos}; null when it has not, or has succeeded since. */
    private volatile Long failedAt;
    private final AtomicReference<ClientRegistration> cached = new AtomicReference<>();

    /**
     * Discovery over HTTP.
     *
     * @param settings       the provider; while it is not {@link SsoSettings#enabled()}, nothing is found
     * @param registrationId the one id this answers to
     * @param callbackPath   where that provider returns the browser, one of {@link SsoPaths}
     */
    public LazyOidcClientRegistrationRepository(SsoSettings settings, String registrationId, String callbackPath) {
        this(settings, registrationId, callbackPath, SsoHttp::discover);
    }

    LazyOidcClientRegistrationRepository(SsoSettings settings,
            Function<String, ClientRegistration.Builder> fetcher) {
        this(settings, SsoSettings.PUBLIC_ID, SsoPaths.CALLBACK, fetcher);
    }

    LazyOidcClientRegistrationRepository(SsoSettings settings, String registrationId, String callbackPath,
            Function<String, ClientRegistration.Builder> fetcher) {
        this(settings, registrationId, callbackPath, fetcher, System::nanoTime);
    }

    /** @param nanos {@link System#nanoTime}, or a test's own */
    LazyOidcClientRegistrationRepository(SsoSettings settings, String registrationId, String callbackPath,
            Function<String, ClientRegistration.Builder> fetcher, LongSupplier nanos) {
        this.settings = settings;
        this.nanos = nanos;
        this.registrationId = registrationId;
        this.callbackPath = callbackPath;
        this.fetcher = fetcher;
    }

    @Override
    public ClientRegistration findByRegistrationId(String wanted) {
        if (!registrationId.equals(wanted) || !settings.enabled()) {
            return null;
        }
        if (cached.get() == null && !justFailed()) {
            resolve();
        }
        return cached.get();
    }

    /**
     * Synchronous on purpose: the sign-in needs the registration now. But anybody can start one, on the threads that
     * also serve the blogs, so a provider that is down or silent may not hold many of them: one asks, for a few seconds
     * at most, the others wait for it a moment only, and after a failure nobody asks again for {@link #PAUSE}.
     */
    private void resolve() {
        boolean mine = false;
        try {
            mine = asking.tryLock(OTHERS_WAIT.toNanos(), TimeUnit.NANOSECONDS);
            if (mine && !justFailed()) {
                long started = nanos.getAsLong();
                boolean found = tryResolveOnce();
                for (int tries = 1; !found && tries < ATTEMPTS && nanos.getAsLong() - started < SLOW.toNanos(); tries++) {
                    found = tryResolveOnce();
                }
                failedAt = found ? null : nanos.getAsLong();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            if (mine) {
                asking.unlock();
            }
        }
    }

    private boolean justFailed() {
        Long failed = failedAt;
        return failed != null && nanos.getAsLong() - failed < PAUSE.toNanos();
    }

    /** The registration if discovery has succeeded since the start, or null. Asks nobody. */
    public ClientRegistration known() {
        return cached.get();
    }

    /** One discovery attempt; caches success. */
    public boolean tryResolveOnce() {
        if (cached.get() != null) {
            return true;
        }
        try {
            ClientRegistration built = fetcher.apply(settings.issuer())
                    .registrationId(registrationId)
                    .clientId(settings.clientId())
                    .clientSecret(settings.clientSecret())
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                    .scope("openid", "profile", "email")
                    // Replaced per request by PressroomAuthorizationRequestResolver with the
                    // configured Absolute URL; the template only satisfies the builder.
                    .redirectUri("{baseUrl}" + callbackPath)
                    .userNameAttributeName("sub")
                    .clientName(settings.providerLabel())
                    .build();
            cached.compareAndSet(null, built);
            return true;
        } catch (RuntimeException ex) {
            // Class names only, never a message or the exception object: a provider error body
            // could echo request details, and the secret must never reach a log (spec
            // criterion 4). The whole chain, because discovery wraps the cause that matters.
            log.warn("OIDC discovery for {} failed: {}", settings.issuer(),
                    ex.getClass().getSimpleName() + CauseChain.causeNames(ex));
            return false;
        }
    }
}
