package com.wikantik.pressroom.ui.core.security.sso;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.pojos.User;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.net.URL;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.event.InteractiveAuthenticationSuccessEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.authentication.OAuth2LoginAuthenticationToken;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Finishes the round trips that are not an ordinary public sign-in ({@link SsoCeremony}): the staff
 * realm's callback always, and the public one only for a request made to connect an identity
 * ({@link SsoConnections}): Spring's sign-in would replace the password session with the provider's.
 *
 * <p>Not a second {@code oauth2Login()}: Spring's sign-in filter replaces the session's sign-in on
 * success and drops the request's on failure. An unlock and a connection must do neither. Here only a staff sign-in ever
 * writes the stored sign-in, and only once everything has been checked; any failure, of any kind, leaves
 * the session as it was, less the ceremony it used up. Two things differ: the provider's ID token is kept
 * for the sign-out ({@link #person}), and a staff sign-in the realm has already ended ends the session it was written to.
 *
 * <p>The ceremony is used once, by the callback whose {@code state} matches the request in flight, which
 * must also be the request made for that ceremony. A callback that matches none (the Back button, a second
 * tab's overtaken unlock, a request asked for by hand, a forgery) uses up nothing, so it cannot spoil the
 * one that is still under way.
 *
 * <p>Runs before {@link SessionRightsFilter}, so the context here holds the stored sign-in. It ends every
 * request it answers inside the security chain, and releases the persistence session itself.
 */
public class SsoCeremonyFilter extends OncePerRequestFilter {

    /**
     * What a valid ID token becomes here: itself. The staff realm puts all that is needed into it, so
     * there is no user-info call that could fail or say something else.
     */
    public static final OAuth2UserService<OidcUserRequest, OidcUser> ID_TOKEN_ONLY =
            request -> new DefaultOidcUser(List.of(), request.getIdToken());

    private static final Logger log = LoggerFactory.getLogger("pressroom.sso");

    /** The realm's own error answers that mean "not now" rather than "no". */
    private static final Set<String> NOT_NOW =
            Set.of(OAuth2ErrorCodes.TEMPORARILY_UNAVAILABLE, OAuth2ErrorCodes.SERVER_ERROR);

    private static final String ENDED_THERE = "signed out at the staff realm meanwhile";

    /** How long ago the person may have signed in at the provider to connect: the round trip, no more. */
    private static final Duration FRESH = Duration.ofMinutes(5);

    /** How far ahead the provider's clock may be: what the ID token's own times are allowed (JwtTimestampValidator). */
    private static final Duration SKEW = Duration.ofSeconds(60);

    private final HttpSessionOAuth2AuthorizationRequestRepository requests =
            new HttpSessionOAuth2AuthorizationRequestRepository();
    private final CsrfAuthenticationStrategy newCsrfToken =
            new CsrfAuthenticationStrategy(new HttpSessionCsrfTokenRepository());
    private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

    private final ClientRegistrationRepository registrations;
    private final AuthenticationManager tokens;
    private final StaffSignIns staff;
    private final SsoConnections connections;
    private final SessionRights rights;
    private final SsoSessionIndex sessions;
    private final WebloggerProvider webloggerProvider;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /**
     * @param registrations     both providers' registrations
     * @param tokens            exchanges the code and checks the ID token ({@link SsoLogin#oidcManager})
     * @param staff             whom the staff realm vouches for
     * @param connections       connects an identity to a password account
     * @param rights            whether the session is limited
     * @param sessions          told of an unlock and a staff sign-in, for the realm's sign-out calls
     * @param webloggerProvider answers "is the tier up?" for the release on the way out
     * @param events            told of a staff sign-in, as of every other sign-in
     * @param clock             dates an unlock, and tells how long ago a person signed in
     */
    public SsoCeremonyFilter(ClientRegistrationRepository registrations, AuthenticationManager tokens,
            StaffSignIns staff, SsoConnections connections, SessionRights rights, SsoSessionIndex sessions,
            WebloggerProvider webloggerProvider, ApplicationEventPublisher events, Clock clock) {
        this.registrations = registrations;
        this.tokens = tokens;
        this.staff = staff;
        this.connections = connections;
        this.rights = rights;
        this.sessions = sessions;
        this.webloggerProvider = webloggerProvider;
        this.events = events;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!"GET".equals(request.getMethod())) {
            return true;
        }
        return switch (SsoPaths.pathWithinApplication(request)) {
            case SsoPaths.STAFF_CALLBACK -> !staff.enabled();
            case SsoPaths.CALLBACK -> !isConnecting(ceremony(request.getSession(false)),
                    requests.loadAuthorizationRequest(request));
            default -> true;
        };
    }

    @Override
    @SuppressFBWarnings(
            value = "UNVALIDATED_REDIRECT",
            justification = "The target is the login page or the locked page with a fixed code, the context "
                    + "root, Profile with a fixed result, or a return path ReturnPaths.sanitize has confined to a path "
                    + "under the context.")
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            response.sendRedirect(answer(request, response));
        } finally {
            PersistenceSession.release(webloggerProvider);
        }
    }

    /** @return where the browser goes next */
    private String answer(HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        SsoCeremony ceremony = ceremony(session);
        OAuth2AuthorizationRequest sent = requests.loadAuthorizationRequest(request);
        String registrationId = SsoPaths.CALLBACK.equals(SsoPaths.pathWithinApplication(request))
                ? SsoSettings.PUBLIC_ID : SsoSettings.STAFF_ID;
        if (ceremony == null || sent == null
                || ceremony.state() == null || !ceremony.state().equals(sent.getState())
                || !registrationId.equals(ceremony.registrationId())
                || !registrationId.equals(sent.getAttribute(OAuth2ParameterNames.REGISTRATION_ID))) {
            return isConnecting(ceremony, sent) ? connectFailed(request, "no matching request") : stray(request, ceremony);
        }
        requests.removeAuthorizationRequest(request, response);
        session.removeAttribute(SsoCeremony.SESSION_ATTRIBUTE);
        UnlockTurn.end(session);
        try {
            return finish(ceremony, sent, request, response);
        } catch (ReaderSignInRefused | WebloggerException | RuntimeException ex) {
            return refused(request, ceremony, ex);
        }
    }

    // ------------------------------------------------------------------ the ceremonies

    /** @return where the browser goes next */
    private String finish(SsoCeremony ceremony, OAuth2AuthorizationRequest sent, HttpServletRequest request,
            HttpServletResponse response) throws ReaderSignInRefused, WebloggerException {
        switch (ceremony.kind()) {
            case UNLOCK -> unlock(request, ceremony, person(request, sent));
            case STAFF_SIGN_IN -> signIn(request, response, person(request, sent));
            case CONNECT -> {
                return SsoPaths.connectEnded(request.getContextPath(), connect(request, ceremony, sent));
            }
        }
        return ReturnPaths.sanitize(ceremony.returnPath(), request.getContextPath());
    }

    /**
     * Connects whoever came back to the account signed in, who stays signed in as before.
     * {@link SsoSessionIndex} is not told, as the provider may not end a password session.
     */
    private String connect(HttpServletRequest request, SsoCeremony ceremony, OAuth2AuthorizationRequest sent)
            throws ReaderSignInRefused, WebloggerException {
        Authentication signedIn = SecurityContextHolder.getContext().getAuthentication();
        requireSamePerson(signedIn, ceremony);
        if (!SsoConnections.isPasswordSession(signedIn)) {
            throw new ReaderSignInRefused("not a password session");
        }
        OidcUser person = person(request, sent);
        if (sent.getAdditionalParameters().containsKey(PressroomAuthorizationRequestResolver.MAX_AGE)) {
            requireFresh(person.getIdToken().getAuthenticatedAt());
        }
        SsoConnections.Kind kind = SsoSettings.STAFF_ID.equals(ceremony.registrationId())
                ? SsoConnections.Kind.STAFF : SsoConnections.Kind.PUBLIC;
        return connections.connect(signedIn, request.getSession(false), kind, claims(person)).code();
    }

    /** A provider asked for a fresh sign-in must say when it was: one that does not may have ignored the request. */
    private void requireFresh(Instant signedInThere) throws ReaderSignInRefused {
        Instant now = clock.instant();
        if (signedInThere == null || signedInThere.isBefore(now.minus(FRESH)) || signedInThere.isAfter(now.plus(SKEW))) {
            throw new ReaderSignInRefused("not a fresh sign-in");
        }
    }

    private static void requireSamePerson(Authentication signedIn, SsoCeremony ceremony) throws ReaderSignInRefused {
        if (signedIn == null || !signedIn.getName().equals(ceremony.userName())) {
            throw new ReaderSignInRefused("the session changed hands");
        }
    }

    /** Lifts the limit of the session already signed in, whose sign-in stays the stored one. */
    private void unlock(HttpServletRequest request, SsoCeremony ceremony, OidcUser person)
            throws ReaderSignInRefused, WebloggerException {
        Authentication signedIn = SecurityContextHolder.getContext().getAuthentication();
        String userName = ceremony.userName();
        requireSamePerson(signedIn, ceremony);
        SsoUnlock unlock = unlockOf(staff.requireMayUnlock(userName, claims(person)), person);
        HttpSession session = request.getSession();
        unlock.keepIn(session);
        if (SessionRights.isLimited(rights.effectiveUnreleased(signedIn, session))) {
            // Sent back to its page, such a session would be sent here again, for ever.
            session.removeAttribute(SsoUnlock.SESSION_ATTRIBUTE);
            throw new ReaderSignInRefused("the session stays limited");
        }
        newSessionId(request);
        if (sessions.register(session, person.getIdToken())) {
            SsoUnlock.takeFrom(session, unlock.sid());
            throw new ReaderSignInRefused(ENDED_THERE);
        }
        log.info("Staff sign-in: {} unlocked the admin area", userName);
    }

    /** Signs in the account that holds the staff identity. The session changes last, when nothing can refuse. */
    private void signIn(HttpServletRequest request, HttpServletResponse response, OidcUser person)
            throws ReaderSignInRefused, WebloggerException {
        ReaderAccounts.SignIn account = staff.signIn(claims(person));
        String userName = account.user().getUserName();
        SsoUnlock unlock = unlockOf(account.user(), person);
        List<GrantedAuthority> authorities = AuthorityUtils.createAuthorityList(account.roles());
        OAuth2AuthenticationToken signedIn = new OAuth2AuthenticationToken(
                new PressroomOidcUser(person, userName, authorities, false), authorities, SsoSettings.STAFF_ID);
        signedIn.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        events.publishEvent(new InteractiveAuthenticationSuccessEvent(signedIn, getClass()));

        HttpSession session = request.getSession();
        newSessionId(request);
        newCsrfToken.onAuthentication(signedIn, request, response);
        SsoSignOut.forget(session);
        unlock.keepIn(session);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(signedIn);
        contexts.saveContext(context, request, response);
        if (sessions.register(session, person.getIdToken())) {
            StoredSignIn.end(session);
            throw new ReaderSignInRefused(ENDED_THERE);
        }
        log.info("Staff sign-in: {} signed in", userName);
    }

    @SuppressFBWarnings(
            value = "RV_RETURN_VALUE_IGNORED_NO_SIDE_EFFECT",
            justification = "Changing the id is the side effect; nothing here needs the new one.")
    private static void newSessionId(HttpServletRequest request) {
        request.changeSessionId();
    }

    private SsoUnlock unlockOf(User account, OidcUser person) throws ReaderSignInRefused, WebloggerException {
        return new SsoUnlock(account.getUserName(), clock.instant(), person.getIdToken().getClaimAsString("sid"),
                person.getSubject(), staff.connectedAt(account, claims(person)));
    }

    // ------------------------------------------------------------------ the provider's answer

    /**
     * Whoever the provider says came back, once Spring has checked the ID token against the request sent. The session
     * keeps that token whatever comes of it here: the browser is signed in at the provider now, and signing out must
     * end that too, or the next person there could walk in ({@link SsoSignOut}).
     */
    private OidcUser person(HttpServletRequest request, OAuth2AuthorizationRequest sent) {
        String code = request.getParameter(OAuth2ParameterNames.CODE);
        if (code == null || code.isBlank()) {
            String error = request.getParameter(OAuth2ParameterNames.ERROR);
            throw new OAuth2AuthenticationException(new OAuth2Error(
                    error == null || error.isBlank() ? OAuth2ErrorCodes.INVALID_REQUEST : error));
        }
        String registrationId = sent.getAttribute(OAuth2ParameterNames.REGISTRATION_ID);
        ClientRegistration registration = registrations.findByRegistrationId(registrationId);
        if (registration == null) {
            throw new IllegalStateException("registration unresolved");
        }
        OAuth2AuthorizationResponse answered = OAuth2AuthorizationResponse.success(code)
                .redirectUri(sent.getRedirectUri()).state(sent.getState()).build();
        OidcUser person = (OidcUser) Objects.requireNonNull(tokens.authenticate(new OAuth2LoginAuthenticationToken(
                registration, new OAuth2AuthorizationExchange(sent, answered))).getPrincipal());
        SsoSignOut.keep(request.getSession(false), registrationId, person.getIdToken().getTokenValue());
        return person;
    }

    private static ReaderClaims claims(OidcUser person) throws ReaderSignInRefused {
        URL issuer = person.getIssuer();
        if (issuer == null) {
            throw new ReaderSignInRefused("no issuer");
        }
        return ReaderClaims.from(issuer.toString(), person.getSubject(), person.getClaims());
    }

    // ------------------------------------------------------------------ when it comes to nothing

    /** A callback that belongs to no round trip in flight. It changes nothing. */
    private String stray(HttpServletRequest request, SsoCeremony ceremony) {
        String contextPath = request.getContextPath();
        String root = contextPath + "/";
        log.warn("Staff sign-in refused or failed: {} (no matching request)", SsoPaths.ERROR_FAILED);
        Authentication signedIn = SecurityContextHolder.getContext().getAuthentication();
        if (signedIn == null) {
            return SsoPaths.loginError(contextPath, SsoPaths.ERROR_FAILED);
        }
        HttpSession session = request.getSession(false);
        String back = ceremony == null ? root : ceremony.returnPath();
        if (!SessionRights.isLimited(rights.effectiveUnreleased(signedIn, session))) {
            return root;
        }
        boolean overtaken = session != null && UnlockTurn.underWay(session, clock.instant());
        return SsoPaths.locked(contextPath, overtaken ? SsoPaths.LOCKED_WAITING : SsoPaths.ERROR_REFUSED, back);
    }

    /** Whether this is about connecting: by the ceremony, or by a request that outlived its own. */
    private static boolean isConnecting(SsoCeremony ceremony, OAuth2AuthorizationRequest sent) {
        return ceremony != null && ceremony.kind() == SsoCeremony.Kind.CONNECT
                || sent != null && sent.getAttribute(PressroomAuthorizationRequestResolver.CONNECTING) != null;
    }

    private static String connectFailed(HttpServletRequest request, String reason) {
        log.warn("Connect refused or failed: {} ({})", SsoPaths.CONNECT_FAILED, reason);
        return SsoPaths.connectEnded(request.getContextPath(), SsoPaths.CONNECT_FAILED);
    }

    private static String refused(HttpServletRequest request, SsoCeremony ceremony, Exception ex) {
        if (ceremony.kind() == SsoCeremony.Kind.CONNECT) {
            if (ex instanceof ReaderSignInRefused refused && SsoConnections.TAKEN.equals(refused.reason())) {
                log.warn("Connect refused or failed: {}", SsoPaths.CONNECT_TAKEN);
                return SsoPaths.connectEnded(request.getContextPath(), SsoPaths.CONNECT_TAKEN);
            }
            return connectFailed(request, SsoFailureHandler.reason(ex));
        }
        String code = code(ex);
        log.warn("Staff sign-in refused or failed: {} ({})", code, SsoFailureHandler.reason(ex));
        if (ceremony.kind() != SsoCeremony.Kind.UNLOCK) {
            return SsoPaths.loginError(request.getContextPath(), code);
        }
        return SsoPaths.locked(request.getContextPath(),
                SsoPaths.ERROR_FAILED.equals(code) ? SsoPaths.ERROR_REFUSED : code,
                ReturnPaths.sanitize(ceremony.returnPath(), request.getContextPath()));
    }

    /** "No" is refused, "cannot say" is unavailable, and an answer that does not check out has failed. */
    private static String code(Exception ex) {
        if (ex instanceof ReaderSignInRefused refused) {
            return switch (refused.reason()) {
                case StaffSignIns.NOT_CONNECTED -> SsoPaths.LOCKED_NOT_CONNECTED;
                case StaffSignIns.UNKNOWN -> SsoPaths.ERROR_UNKNOWN_STAFF;
                default -> SsoPaths.ERROR_REFUSED;
            };
        }
        String oauthErrorCode = SsoFailureHandler.oauthErrorCode(ex);
        if (OAuth2ErrorCodes.ACCESS_DENIED.equals(oauthErrorCode)) {
            return SsoPaths.ERROR_REFUSED;
        }
        boolean unanswered = !(ex instanceof AuthenticationException)
                || oauthErrorCode != null && NOT_NOW.contains(oauthErrorCode)
                || CauseChain.below(ex).stream()
                        .anyMatch(c -> c instanceof IOException || c instanceof HttpServerErrorException);
        return unanswered ? SsoPaths.ERROR_UNAVAILABLE : SsoPaths.ERROR_FAILED;
    }

    private static SsoCeremony ceremony(HttpSession session) {
        return session != null && session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE) instanceof SsoCeremony held
                ? held : null;
    }
}
