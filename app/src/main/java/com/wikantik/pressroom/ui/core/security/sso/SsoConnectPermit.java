package com.wikantik.pressroom.ui.core.security.sso;

import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;

/**
 * That Profile asked to connect a sign-in, by a request that proved itself with the CSRF token. The start
 * is a plain link target, which any page can send a signed-in browser to, so it begins nothing without
 * this. Kept in the session under {@link #SESSION_ATTRIBUTE}, used once ({@link SsoConnections#usePermit}),
 * and never sent to the browser.
 *
 * @param userName whose account it is about, and no other
 * @param kind     the sign-in Profile offered
 * @param at       when it was asked for
 */
public record SsoConnectPermit(String userName, SsoConnections.Kind kind, Instant at) implements Serializable {

    /** The session attribute that holds the permit. */
    public static final String SESSION_ATTRIBUTE = "pressroom.sso.connect";

    /** From the button to the start is one step of the browser's. */
    public static final Duration LIFETIME = Duration.ofMinutes(3);

    /** Whether it still counts for this person and this sign-in. */
    boolean allows(String person, SsoConnections.Kind offered, Instant now) {
        return userName.equals(person) && kind == offered && !at.isAfter(now) && now.isBefore(at.plus(LIFETIME));
    }
}
