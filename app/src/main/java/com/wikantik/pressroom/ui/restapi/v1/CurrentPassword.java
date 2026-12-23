package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.ui.controllers.PasswordRules;
import com.wikantik.pressroom.ui.core.security.LoginThrottle;
import com.wikantik.pressroom.ui.restapi.ApiException;
import com.wikantik.pressroom.ui.restapi.ProblemCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/**
 * The password asked for again in a signed-in session, before something that outlasts it. A session somebody left open
 * must not be a way to find the password out, so wrong ones count as at the login form ({@code login.throttle.*}), but
 * for each session: whoever guesses has only this one, and the owner's others go on.
 */
final class CurrentPassword {

    private static final LoginThrottle GUESSES = new LoginThrottle();

    private CurrentPassword() {
    }

    /**
     * @return whether {@code typed} is the account's password
     * @throws ApiException {@code request.throttled} while this session has guessed too often, the right one included
     */
    static boolean matches(HttpServletRequest request, User user, String typed) {
        HttpSession held = request.getSession(false);
        String session = held == null ? null : held.getId();
        if (GUESSES.isBlocked(session)) {
            throw ApiException.problem(ProblemCode.REQUEST_THROTTLED);
        }
        boolean right = PasswordRules.matchesCurrent(user, typed);
        if (right) {
            GUESSES.clear(session);
        } else if (typed != null && !typed.isEmpty()) {
            GUESSES.recordFailure(session);
        }
        return right;
    }
}
