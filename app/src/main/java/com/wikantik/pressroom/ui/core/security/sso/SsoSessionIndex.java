package com.wikantik.pressroom.ui.core.security.sso;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;

/**
 * Finds the sessions a provider means when it reports a sign-out ({@link BackChannelLogoutFilter}), by what
 * it calls them: its session id, or its subject.
 *
 * <p>In memory, because Pressroom runs as one instance and its sessions are in this memory too; a restart
 * ends both. It holds the session itself and not its id, so a changed id changes nothing.
 *
 * <p>The container says when a session ends, by sign-out or by idling, and it leaves the index then. One that ends at
 * the very moment it is registered may miss that, so each registration also drops whatever is over.
 */
public class SsoSessionIndex implements HttpSessionListener {

    /** A sign-in as its provider knows it; {@code sid} and {@code issuedAt} may be null. */
    private record Known(String issuer, String sub, String sid, Instant issuedAt) {

        /**
         * A {@code sid} names one session there, whose end is final. Without one it is all the person's sessions, but
         * not one begun since; both times are the provider's own, so its clock need not agree with this one's.
         */
        private boolean isEndedBy(LogoutTokens.Logout who) {
            if (!Objects.equals(issuer, who.issuer())) {
                return false;
            }
            return who.sid() == null
                    ? sub != null && sub.equals(who.sub()) && (issuedAt == null || !issuedAt.isAfter(who.issuedAt()))
                    : who.sid().equals(sid);
        }
    }

    /** A sign-out, and until when a sign-in it names may still turn up. */
    private record Remembered(LogoutTokens.Logout who, Instant until) {
    }

    /** How long a sign-in may take from the provider's ID token to the session here. */
    private static final Duration REMEMBERED_FOR = Duration.ofMinutes(1);

    /** How many sign-outs are remembered at most. */
    static final int MOST_REMEMBERED = 1000;

    // Container sessions compare by identity, so each is its own key. The lists are immutable.
    private final Map<HttpSession, List<Known>> sessions = new ConcurrentHashMap<>();
    private final Clock clock;

    /** The latest sign-outs, oldest first. Guarded by itself. */
    private final Deque<Remembered> signedOut = new ArrayDeque<>();

    /** @param clock tells how long a sign-out is remembered */
    public SsoSessionIndex(Clock clock) {
        this.clock = clock;
    }

    /**
     * Remembers a sign-in or an unlock, in place of the session's earlier one at that provider.
     *
     * @param issuer   the ID token's {@code iss}
     * @param sub      its {@code sub}
     * @param sid      its {@code sid}, or null when the provider gives none
     * @param issuedAt its {@code iat}, or null
     * @return whether the provider has reported its end already, before there was a session to find: the caller
     *         then ends what it has just begun
     */
    public boolean register(HttpSession session, String issuer, String sub, String sid, Instant issuedAt) {
        Known signIn = new Known(issuer, sub, sid, issuedAt);
        sessions.merge(session, List.of(signIn), (held, added) ->
                Stream.concat(held.stream().filter(known -> !Objects.equals(known.issuer(), issuer)), added.stream()).toList());
        sessions.keySet().removeIf(SsoSessionIndex::isOver);
        // After adding it, as signedOut looks after remembering: of the two at once, one sees the other.
        synchronized (signedOut) {
            forgetOld();
            return signedOut.stream().anyMatch(before -> signIn.isEndedBy(before.who()));
        }
    }

    private void forgetOld() {
        Instant now = clock.instant();
        while (!signedOut.isEmpty() && signedOut.getFirst().until().isBefore(now)) {
            signedOut.removeFirst();
        }
    }

    /** {@link #register(HttpSession, String, String, String, Instant)} by what the ID token says. */
    boolean register(HttpSession session, OidcIdToken idToken) {
        return register(session, idToken.getClaimAsString(IdTokenClaimNames.ISS), idToken.getSubject(),
                idToken.getClaimAsString("sid"), idToken.getIssuedAt());
    }

    /**
     * @return the session it names by {@code sid}, or without one all of the person's that signed in no later
     */
    public Set<HttpSession> find(LogoutTokens.Logout who) {
        return sessions.entrySet().stream()
                .filter(held -> held.getValue().stream().anyMatch(known -> known.isEndedBy(who)))
                .map(Map.Entry::getKey).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Remembers a provider's sign-out for a minute, for a sign-in on its way here ({@link #register}).
     *
     * @param who from a token that has been checked, so nobody else can fill the memory
     * @return the sessions it ends, as {@link #find}
     */
    public Set<HttpSession> signedOut(LogoutTokens.Logout who) {
        synchronized (signedOut) {
            forgetOld();
            if (signedOut.size() >= MOST_REMEMBERED) {
                signedOut.removeFirst();
            }
            signedOut.addLast(new Remembered(who, clock.instant().plus(REMEMBERED_FOR)));
        }
        return find(who);
    }

    /** How many sessions are held. */
    int size() {
        return sessions.size();
    }

    @Override
    public void sessionDestroyed(HttpSessionEvent event) {
        sessions.remove(event.getSession());
    }

    /** The servlet API tells it only by the exception. */
    private static boolean isOver(HttpSession session) {
        try {
            session.getCreationTime();
            return false;
        } catch (IllegalStateException over) {
            return true;
        }
    }
}
