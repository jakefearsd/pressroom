package com.wikantik.pressroom.ui.core.security.sso;

import java.io.Serializable;
import java.time.Instant;

/**
 * That a session signed in publicly has also passed the staff sign-in, and when. Kept in the
 * session under {@link #SESSION_ATTRIBUTE}; {@link SessionRights} decides whether it still counts.
 *
 * @param userName the Pressroom username it unlocks, and no other
 * @param at       when the staff sign-in succeeded
 * @param idToken  the staff realm's ID token, for signing out there
 * @param sid      the staff realm's session id, by which it reports a sign-out
 */
public record SsoUnlock(String userName, Instant at, String idToken, String sid) implements Serializable {

    /** The session attribute that holds the unlock. */
    public static final String SESSION_ATTRIBUTE = "pressroom.sso.unlock";

    /** Without the token or the {@code sid}: neither may reach a log line. */
    @Override
    public String toString() {
        return "SsoUnlock[userName=" + userName + ", at=" + at + "]";
    }
}
