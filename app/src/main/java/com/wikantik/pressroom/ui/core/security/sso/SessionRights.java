package com.wikantik.pressroom.ui.core.security.sso;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.pojos.GlobalPermission;
import com.wikantik.pressroom.pojos.User;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.RememberMeAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;

/**
 * What a session may do: the one place that holds the rule (spec
 * 2026-12-22-two-realm-sign-in-design, "What a session may do"). An administrator who signed in
 * through the public provider has a reader's rights until the session is unlocked through the
 * staff sign-in ({@link SsoUnlock}).
 *
 * <p>It is asked on every request, of the account's roles as they are now, by the two filters a
 * session passes: {@link SessionRightsFilter} on the UI chain and {@code ApiSessionAuthFilter} on
 * the API's. A sign-in it does not recognise, or a check that cannot run, limits the session.
 *
 * <p>{@code UserManager.checkPermission} answers for the <em>account</em> and knows nothing of
 * this. Code that allows something therefore asks {@link #currentIsLimited()} as well; code that
 * only decides what to draw does not, because pages are cached per username and must not differ
 * between a limited and an unlocked session.
 */
public final class SessionRights {

    /** How long an unlock counts: the staff realm's own limit. At exactly this age it is over. */
    public static final Duration LIFETIME = Duration.ofHours(10);

    private static final Logger log = LoggerFactory.getLogger(SessionRights.class);

    private final WebloggerProvider webloggerProvider;
    private final Clock clock;

    /**
     * @param webloggerProvider asked per request: a request can arrive before the tier is up
     * @param clock             tells an unlock's age
     */
    public SessionRights(WebloggerProvider webloggerProvider, Clock clock) {
        this.webloggerProvider = webloggerProvider;
        this.clock = clock;
    }

    /**
     * The authentication this request runs under: {@code auth} itself, less any role revoked
     * since a public sign-in; the account's current roles when it is an unlocked administrator's;
     * or a {@link LimitedAuthentication}. The caller uses it for the request and never stores it.
     *
     * @param auth    the session's sign-in, or null
     * @param session the session it came from, or null
     */
    public Authentication effective(Authentication auth, HttpSession session) {
        return effective(auth, session, true);
    }

    /**
     * {@link #effective(Authentication, HttpSession)} for a filter that answers the request itself and
     * releases the persistence session on the way out ({@link PersistenceSession}); this leaves it bound.
     */
    Authentication effectiveUnreleased(Authentication auth, HttpSession session) {
        return effective(auth, session, false);
    }

    private Authentication effective(Authentication auth, HttpSession session, boolean release) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken
                || auth instanceof UsernamePasswordAuthenticationToken
                || auth instanceof RememberMeAuthenticationToken) {
            return auth;
        }
        // A provider's own principal is named by the provider's subject, never a Pressroom username.
        if (!(auth instanceof OAuth2AuthenticationToken token)
                || !(token.getPrincipal() instanceof PressroomOidcUser)) {
            return new LimitedAuthentication(auth);
        }
        try {
            Optional<List<String>> roles = currentRoles(token.getName(), release);
            if (roles.isPresent() && !holdsAdmin(roles.get())) {
                return withoutRevoked(token, roles.get());
            }
            return roles.isPresent() && isUnlocked(token.getName(), session)
                    ? withRoles(token, roles.get()) : new LimitedAuthentication(token);
        } catch (WebloggerException | RuntimeException e) {
            log.warn("Could not check what the session of {} may do; limiting it", token.getName(), e);
            return new LimitedAuthentication(token);
        }
    }

    /** Whether {@code auth} is a session held to a reader's rights. */
    public static boolean isLimited(Authentication auth) {
        return auth instanceof LimitedAuthentication;
    }

    /** {@link #isLimited} for the current request: what every gate asks besides the account's permission. */
    public static boolean currentIsLimited() {
        return isLimited(SecurityContextHolder.getContext().getAuthentication());
    }

    /** The account's roles as stored now, disabled or not; empty when there is no account or no tier to ask. */
    private Optional<List<String>> currentRoles(String userName, boolean release) throws WebloggerException {
        if (!webloggerProvider.isBootstrapped()) {
            return Optional.empty();
        }
        Weblogger weblogger = webloggerProvider.getWeblogger();
        try {
            // Any enabled state: whatever answers for a disabled account downstream still does.
            User user = weblogger.getUserManager().getUserByUserName(userName, null);
            return user == null ? Optional.empty() : Optional.of(weblogger.getUserManager().getRoles(user));
        } finally {
            // Inside the security chain: a request answered here never reaches
            // PersistenceSessionFilter (see CredentialStampFilter).
            if (release) {
                weblogger.release();
            }
        }
    }

    /** By the action the roles imply, as checkPermission judges it, so a role of another name counts too. */
    private static boolean holdsAdmin(List<String> roles) throws WebloggerException {
        return GlobalPermission.impliedByRoles(new User(), roles)
                .implies(new GlobalPermission(List.of(GlobalPermission.ADMIN)));
    }

    /** Whether the session holds a staff sign-in of {@code userName}'s that still counts. */
    boolean isUnlocked(String userName, HttpSession session) {
        return session != null
                && session.getAttribute(SsoUnlock.SESSION_ATTRIBUTE) instanceof SsoUnlock unlock
                && userName.equals(unlock.userName())
                && isCurrent(unlock.at());
    }

    /** From the moment of the unlock until {@link #LIFETIME} later; one dated in the future is no unlock. */
    private boolean isCurrent(Instant unlockedAt) {
        Instant now = clock.instant();
        return !unlockedAt.isAfter(now) && now.isBefore(unlockedAt.plus(LIFETIME));
    }

    /**
     * The sign-in without the authorities the account's roles no longer include, or itself when it has none.
     * It adds nothing: a role granted since takes a new sign-in.
     */
    private static Authentication withoutRevoked(OAuth2AuthenticationToken token, List<String> roles) {
        List<String> held = token.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList();
        return roles.containsAll(held) ? token : withRoles(token, held.stream().filter(roles::contains).toList());
    }

    private static Authentication withRoles(OAuth2AuthenticationToken token, List<String> roles) {
        return token.toBuilder().authorities(held -> {
            held.clear();
            held.addAll(AuthorityUtils.createAuthorityList(roles));
        }).build();
    }
}
