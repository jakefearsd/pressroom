package com.wikantik.pressroom.boot;

import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.business.comments.CommentService;
import com.wikantik.pressroom.business.sso.ReaderMerge;
import com.wikantik.pressroom.business.sso.SsoIdentityStore;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.ui.core.security.sso.BackChannelLogoutFilter;
import com.wikantik.pressroom.ui.core.security.sso.LazyOidcClientRegistrationRepository;
import com.wikantik.pressroom.ui.core.security.sso.LogoutTokens;
import com.wikantik.pressroom.ui.core.security.sso.OidcDiscoverySelfCheck;
import com.wikantik.pressroom.ui.core.security.sso.ReaderAccounts;
import com.wikantik.pressroom.ui.core.security.sso.ReaderOidcUserService;
import com.wikantik.pressroom.ui.core.security.sso.PressroomAuthorizationRequestResolver;
import com.wikantik.pressroom.ui.core.security.sso.SessionRights;
import com.wikantik.pressroom.ui.core.security.sso.SsoCeremonyFilter;
import com.wikantik.pressroom.ui.core.security.sso.SsoConnections;
import com.wikantik.pressroom.ui.core.security.sso.SsoFailureHandler;
import com.wikantik.pressroom.ui.core.security.sso.SsoLogin;
import com.wikantik.pressroom.ui.core.security.sso.SsoPaths;
import com.wikantik.pressroom.ui.core.security.sso.SsoSessionIndex;
import com.wikantik.pressroom.ui.core.security.sso.SsoSettings;
import com.wikantik.pressroom.ui.core.security.sso.SsoSignOut;
import com.wikantik.pressroom.ui.core.security.sso.SsoStartFilter;
import com.wikantik.pressroom.ui.core.security.sso.SsoSuccessHandler;
import com.wikantik.pressroom.ui.core.security.sso.StaffSignIns;
import com.wikantik.pressroom.ui.core.security.sso.UnlockRedirectHandler;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

/**
 * Reader sign-in (single sign-on). Found by the application's component scan,
 * like {@link SecurityConfig}.
 *
 * <p>{@link SsoSettings} always exists: the login page reads it to decide
 * whether to show the provider button. Everything else exists only when SSO is
 * on (client id and secret both set); with it off there is no {@link SsoLogin}
 * bean, {@link SecurityConfig} adds nothing to the chain, and the sign-in paths
 * answer 404 (spec criterion 1). The staff sign-in builds on it: without the public one it is off, and
 * with its own settings blank its paths answer 404 while the rest is as it was.
 */
@Configuration(proxyBeanMethods = false)
public class SsoConfig {

    /** Spec, Configuration: the self-check's first retry waits this long, the second twice as long. */
    static final long SELF_CHECK_DELAY_MILLIS = 2000;

    @Bean
    public SsoSettings ssoSettings() {
        return SsoSettings.fromConfig();
    }

    /** Always there, as {@link #ssoSettings}: the Profile screen asks it, and with SSO off it offers nothing. */
    @Bean
    public SsoConnections ssoConnections(SsoSettings settings, WebloggerProvider webloggerProvider,
            ObjectProvider<SsoIdentityStore> identities, ObjectProvider<ReaderMerge> merge,
            ObjectProvider<CommentService> comments) {
        return new SsoConnections(settings, SsoSettings.staffFromConfig(), webloggerProvider, identities::getObject,
                merge::getObject, comments::getObject, Clock.systemUTC());
    }

    /**
     * The configured Absolute URL: the Global Config value, else
     * {@code PRESSROOM_SITE_ABSOLUTEURL}. Never {@code getAbsoluteContextURL()},
     * whose last fallback is latched from whatever host the first request used.
     */
    public static String configuredAbsoluteUrl() {
        return WebloggerRuntimeConfig.getPropertyWithConfigFallback("site.absoluteurl");
    }

    /** True when SSO is on. */
    static final class SsoEnabledCondition implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return SsoSettings.fromConfig().enabled();
        }
    }

    /** The sign-in itself, present only when SSO is on. */
    @Configuration(proxyBeanMethods = false)
    @Conditional(SsoEnabledCondition.class)
    static class SsoEnabledConfig {

        private static final Logger log = LoggerFactory.getLogger("pressroom.sso");
        private static final String STAFF_REGISTRATIONS = "staffClientRegistrations";

        @Bean
        LazyOidcClientRegistrationRepository ssoClientRegistrations(SsoSettings settings) {
            return new LazyOidcClientRegistrationRepository(settings, SsoSettings.PUBLIC_ID, SsoPaths.CALLBACK);
        }

        /**
         * The staff realm's, which finds nothing while its settings are not all there. Injected by name
         * only: whatever asks for the type gets the public sign-in's.
         */
        @Bean(defaultCandidate = false)
        LazyOidcClientRegistrationRepository staffClientRegistrations() {
            return new LazyOidcClientRegistrationRepository(SsoSettings.staffFromConfig(), SsoSettings.STAFF_ID,
                    SsoPaths.STAFF_CALLBACK);
        }

        /** Each provider under its own id, for what serves both. */
        private static ClientRegistrationRepository both(ClientRegistrationRepository open,
                ClientRegistrationRepository staff) {
            return id -> SsoSettings.STAFF_ID.equals(id) ? staff.findByRegistrationId(id)
                    : open.findByRegistrationId(id);
        }

        @Bean
        SessionRights ssoSessionRights(WebloggerProvider webloggerProvider) {
            return new SessionRights(webloggerProvider, SsoSettings.staffFromConfig(), Clock.systemUTC());
        }

        @Bean
        StaffSignIns staffSignIns(WebloggerProvider webloggerProvider, ObjectProvider<SsoIdentityStore> identities) {
            if (SsoSettings.staffIssuerIsPublic()) {
                log.error("The staff sign-in is off: sso.internal.oidc.discovery.uri names the provider that "
                        + "sso.oidc.discovery.uri does, or Google, and neither may vouch for an administrator");
            }
            return new StaffSignIns(SsoSettings.staffFromConfig(), webloggerProvider, identities::getObject);
        }

        @Bean
        UnlockRedirectHandler unlockRedirectHandler(StaffSignIns staffSignIns, WebloggerProvider webloggerProvider) {
            return new UnlockRedirectHandler(staffSignIns, webloggerProvider);
        }

        @Bean
        SsoCeremonyFilter ssoCeremonyFilter(LazyOidcClientRegistrationRepository registrations,
                @Qualifier(STAFF_REGISTRATIONS) LazyOidcClientRegistrationRepository staffRegistrations,
                StaffSignIns staffSignIns, SsoConnections ssoConnections, SessionRights ssoSessionRights,
                SsoSessionIndex ssoSessionIndex, WebloggerProvider webloggerProvider,
                ApplicationEventPublisher events) {
            return new SsoCeremonyFilter(both(registrations, staffRegistrations),
                    SsoLogin.oidcManager(null, null, SsoCeremonyFilter.ID_TOKEN_ONLY), staffSignIns,
                    ssoConnections, ssoSessionRights, ssoSessionIndex, webloggerProvider, events, Clock.systemUTC());
        }

        /** As {@link #ssoStartFilterRegistration}: this one too runs inside the UI security chain only. */
        @Bean
        FilterRegistrationBean<SsoCeremonyFilter> ssoCeremonyFilterRegistration(SsoCeremonyFilter ssoCeremonyFilter) {
            FilterRegistrationBean<SsoCeremonyFilter> registration = new FilterRegistrationBean<>(ssoCeremonyFilter);
            registration.setEnabled(false);
            return registration;
        }

        @Bean
        PressroomAuthorizationRequestResolver ssoAuthorizationRequestResolver(
                LazyOidcClientRegistrationRepository registrations,
                @Qualifier(STAFF_REGISTRATIONS) LazyOidcClientRegistrationRepository staffRegistrations,
                SsoSettings settings, StaffSignIns staffSignIns, WebloggerProvider webloggerProvider) {
            return new PressroomAuthorizationRequestResolver(both(registrations, staffRegistrations),
                    SsoConfig::configuredAbsoluteUrl, webloggerProvider, settings.idpHint(), staffSignIns.enabled());
        }

        /** @param readerAccounts the component-scanned binding, not a second instance */
        @Bean
        ReaderOidcUserService readerOidcUserService(ReaderAccounts readerAccounts) {
            return new ReaderOidcUserService(readerAccounts);
        }

        @Bean
        SsoSuccessHandler ssoSuccessHandler(WebloggerProvider webloggerProvider, SsoSessionIndex ssoSessionIndex) {
            return new SsoSuccessHandler(webloggerProvider, ssoSessionIndex);
        }

        /** A session listener too: Boot registers any such bean with the container. */
        @Bean
        SsoSessionIndex ssoSessionIndex() {
            return new SsoSessionIndex(Clock.systemUTC());
        }

        /** Asks only what is known: signing out never waits for a provider's discovery document. */
        @Bean
        SsoSignOut ssoSignOut(LazyOidcClientRegistrationRepository registrations,
                @Qualifier(STAFF_REGISTRATIONS) LazyOidcClientRegistrationRepository staffRegistrations) {
            return new SsoSignOut(known(registrations, staffRegistrations), SsoConfig::configuredAbsoluteUrl,
                    Clock.systemUTC());
        }

        /** Both providers, as far as discovery has already succeeded; it never starts one. */
        private static ClientRegistrationRepository known(LazyOidcClientRegistrationRepository open,
                LazyOidcClientRegistrationRepository staff) {
            return both(_ -> open.known(), _ -> staff.known());
        }

        @Bean
        BackChannelLogoutFilter backChannelLogoutFilter(LazyOidcClientRegistrationRepository registrations,
                @Qualifier(STAFF_REGISTRATIONS) LazyOidcClientRegistrationRepository staffRegistrations,
                StaffSignIns staffSignIns, SsoSessionIndex ssoSessionIndex) {
            return new BackChannelLogoutFilter(new LogoutTokens(known(registrations, staffRegistrations),
                    LogoutTokens::fetched, Clock.systemUTC()), ssoSessionIndex, staffSignIns.enabled());
        }

        /** As {@link #ssoStartFilterRegistration}. */
        @Bean
        FilterRegistrationBean<BackChannelLogoutFilter> backChannelLogoutFilterRegistration(
                BackChannelLogoutFilter backChannelLogoutFilter) {
            FilterRegistrationBean<BackChannelLogoutFilter> registration =
                    new FilterRegistrationBean<>(backChannelLogoutFilter);
            registration.setEnabled(false);
            return registration;
        }

        @Bean
        SsoFailureHandler ssoFailureHandler(WebloggerProvider webloggerProvider) {
            return new SsoFailureHandler(webloggerProvider);
        }

        /**
         * Takes the {@link WebloggerProvider} rather than a {@code @Lazy Weblogger}
         * for the reason {@code SecurityConfig#apiTokenAuthFilter} gives: the
         * security chain runs ahead of {@code BootstrapFilter} and can see a
         * request before the tier is up.
         */
        @Bean
        SsoStartFilter ssoStartFilter(LazyOidcClientRegistrationRepository registrations,
                @Qualifier(STAFF_REGISTRATIONS) LazyOidcClientRegistrationRepository staffRegistrations,
                StaffSignIns staffSignIns, SsoConnections ssoConnections, SessionRights ssoSessionRights,
                WebloggerProvider webloggerProvider) {
            return new SsoStartFilter(SsoConfig::configuredAbsoluteUrl, both(registrations, staffRegistrations),
                    webloggerProvider, ssoSessionRights, staffSignIns.enabled(), ssoConnections);
        }

        /**
         * Stops Boot registering {@code ssoStartFilter} a second time as a
         * container-wide filter on {@code /*}; it runs inside the UI security
         * chain only. Same hazard, same fix, as
         * {@code SecurityConfig#apiTokenAuthFilterRegistration}.
         */
        @Bean
        FilterRegistrationBean<SsoStartFilter> ssoStartFilterRegistration(SsoStartFilter ssoStartFilter) {
            FilterRegistrationBean<SsoStartFilter> registration = new FilterRegistrationBean<>(ssoStartFilter);
            registration.setEnabled(false);
            return registration;
        }

        @Bean
        SsoLogin ssoLogin(LazyOidcClientRegistrationRepository registrations,
                PressroomAuthorizationRequestResolver ssoAuthorizationRequestResolver,
                ReaderOidcUserService readerOidcUserService, SsoSuccessHandler ssoSuccessHandler,
                SsoFailureHandler ssoFailureHandler, SsoStartFilter ssoStartFilter) {
            return new SsoLogin(registrations, ssoAuthorizationRequestResolver, readerOidcUserService,
                    ssoSuccessHandler, ssoFailureHandler, ssoStartFilter);
        }

        /**
         * Probes each configured provider's discovery once the application is up, off the boot
         * thread; it only logs (spec criterion 3). A provider it reaches is known, so that its
         * sign-out calls can be checked before anyone has signed in since the start. An anonymous
         * class rather than a lambda so the event type is visible to Spring's listener matching.
         */
        @Bean
        ApplicationListener<ApplicationReadyEvent> ssoDiscoverySelfCheck(
                LazyOidcClientRegistrationRepository registrations,
                @Qualifier(STAFF_REGISTRATIONS) LazyOidcClientRegistrationRepository staffRegistrations,
                StaffSignIns staffSignIns) {
            return new ApplicationListener<>() {
                @Override
                public void onApplicationEvent(ApplicationReadyEvent event) {
                    new OidcDiscoverySelfCheck(registrations, SELF_CHECK_DELAY_MILLIS).start();
                    if (staffSignIns.enabled()) {
                        new OidcDiscoverySelfCheck(staffRegistrations, SELF_CHECK_DELAY_MILLIS).start();
                    }
                }
            };
        }
    }
}
