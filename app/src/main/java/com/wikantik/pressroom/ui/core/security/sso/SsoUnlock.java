package com.wikantik.pressroom.ui.core.security.sso;

import java.io.Serializable;
import java.time.Instant;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.util.WebUtils;

/**
 * That a session signed in publicly has also passed the staff sign-in, and when. Kept in the
 * session under {@link #SESSION_ATTRIBUTE}; {@link SessionRights} decides whether it still counts.
 *
 * @param userName the Pressroom username it unlocks, and no other
 * @param at       when the staff sign-in succeeded
 * @param sid      the staff realm's session id, by which it reports a sign-out
 * @param subject  the staff identity that gave it
 * @param connectedAt when the account was connected to that identity, as the database dates it: it tells that
 *                 connection from a later one, so it is compared for equality and never with a clock here
 */
public record SsoUnlock(String userName, Instant at, String sid, String subject, long connectedAt)
        implements Serializable {

    /** The session attribute that holds the unlock. */
    public static final String SESSION_ATTRIBUTE = "pressroom.sso.unlock";

    /** Makes this the session's unlock. */
    void keepIn(HttpSession session) {
        synchronized (WebUtils.getSessionMutex(session)) {
            session.setAttribute(SESSION_ATTRIBUTE, this);
        }
    }

    /**
     * Takes the session's unlock away if the staff realm calls it {@code sid}, and leaves any other. Both this and
     * {@link #keepIn} hold the session, so an unlock made meanwhile is not taken in place of the one looked at.
     *
     * @param sid the realm's session, or null for whichever it is
     * @return whether there was such an unlock
     */
    static boolean takeFrom(HttpSession session, String sid) {
        synchronized (WebUtils.getSessionMutex(session)) {
            if (session.getAttribute(SESSION_ATTRIBUTE) instanceof SsoUnlock unlock
                    && (sid == null || sid.equals(unlock.sid()))) {
                session.removeAttribute(SESSION_ATTRIBUTE);
                return true;
            }
            return false;
        }
    }

    /** Takes whatever unlock the session has: for every new sign-in, which may be another person's. */
    public static void forget(HttpSession session) {
        if (session != null) {
            takeFrom(session, null);
        }
    }

    /** Without the {@code sid} and the subject, which may not reach a log line. */
    @Override
    public String toString() {
        return "SsoUnlock[userName=" + userName + ", at=" + at + "]";
    }
}
