package com.wikantik.pressroom.ui.core.security.sso;

import jakarta.servlet.http.HttpSession;
import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import org.springframework.web.util.WebUtils;

/**
 * One unlock at a time in a browser. Opening its tabs again, a browser asks for several admin pages at once. Each
 * would start a round trip of its own; the session can finish only the last, and the realm answers the rest with a
 * login form. So the first has the turn, and the others wait for it on the locked page, which looks again
 * ({@code AdminLockedController}).
 *
 * <p>The turn ends with its round trip, however that ended, or after {@link #PATIENCE}: a person may close the tab, or
 * be left on the realm's own error page. That is long enough to type a password and a second factor at the provider.
 *
 * <p>The page that has it may start again itself: a person stopped on the realm's own page, which does not lead back,
 * opens theirs again. Not within {@link #SAME_MOMENT}, which is two tabs of the same page.
 *
 * @param since when the round trip started
 * @param page  the page it comes back to
 */
record UnlockTurn(Instant since, String page) implements Serializable {

    private static final Duration PATIENCE = Duration.ofMinutes(3);
    private static final Duration SAME_MOMENT = Duration.ofSeconds(2);
    private static final String SESSION_ATTRIBUTE = "pressroom.sso.unlockTurn";

    /** @return whether the caller has the turn now; false while another page has it */
    static boolean take(HttpSession session, Instant now, String page) {
        synchronized (WebUtils.getSessionMutex(session)) {
            if (underWay(session, now) && !isAgain(session, now, page)) {
                return false;
            }
            begin(session, now, page);
            return true;
        }
    }

    /** Gives the turn to the caller, whoever has it. */
    static void begin(HttpSession session, Instant now, String page) {
        session.setAttribute(SESSION_ATTRIBUTE, new UnlockTurn(now, page));
    }

    static boolean underWay(HttpSession session, Instant now) {
        return session.getAttribute(SESSION_ATTRIBUTE) instanceof UnlockTurn turn
                && now.isBefore(turn.since().plus(PATIENCE));
    }

    private static boolean isAgain(HttpSession session, Instant now, String page) {
        return session.getAttribute(SESSION_ATTRIBUTE) instanceof UnlockTurn turn
                && turn.page().equals(page) && !now.isBefore(turn.since().plus(SAME_MOMENT));
    }

    static void end(HttpSession session) {
        session.removeAttribute(SESSION_ATTRIBUTE);
    }
}
