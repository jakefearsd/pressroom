package com.wikantik.pressroom.ui.core.security.sso;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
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

    /** A sign-in as its provider knows it; {@code sid} may be null. */
    private record Known(String issuer, String sub, String sid) {

        private boolean answersTo(String wantedIssuer, String wantedSub, String wantedSid) {
            return Objects.equals(issuer, wantedIssuer)
                    && (wantedSid == null ? sub != null && sub.equals(wantedSub) : wantedSid.equals(sid));
        }
    }

    // Container sessions compare by identity, so each is its own key. The lists are immutable.
    private final Map<HttpSession, List<Known>> sessions = new ConcurrentHashMap<>();

    /**
     * Remembers a sign-in or an unlock, in place of the session's earlier one at that provider.
     *
     * @param issuer the ID token's {@code iss}
     * @param sub    its {@code sub}
     * @param sid    its {@code sid}, or null when the provider gives none
     */
    public void register(HttpSession session, String issuer, String sub, String sid) {
        sessions.merge(session, List.of(new Known(issuer, sub, sid)), (held, added) ->
                Stream.concat(held.stream().filter(known -> !Objects.equals(known.issuer(), issuer)), added.stream()).toList());
        sessions.keySet().removeIf(SsoSessionIndex::isOver);
    }

    /** {@link #register(HttpSession, String, String, String)} by what the ID token says. */
    void register(HttpSession session, OidcIdToken idToken) {
        register(session, idToken.getClaimAsString(IdTokenClaimNames.ISS), idToken.getSubject(),
                idToken.getClaimAsString("sid"));
    }

    /** @return the session named {@code sid} at that provider, or without a {@code sid} all of the person's */
    public Set<HttpSession> find(String issuer, String sub, String sid) {
        return sessions.entrySet().stream()
                .filter(held -> held.getValue().stream().anyMatch(known -> known.answersTo(issuer, sub, sid)))
                .map(Map.Entry::getKey).collect(Collectors.toUnmodifiableSet());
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
