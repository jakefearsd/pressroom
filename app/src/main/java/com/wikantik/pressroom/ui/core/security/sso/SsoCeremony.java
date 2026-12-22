package com.wikantik.pressroom.ui.core.security.sso;

import java.io.Serializable;

/**
 * What a round trip to a provider is for, when it is not an ordinary public sign-in. Stored in the
 * session by {@link SsoStartFilter} and used once, by {@link SsoCeremonyFilter}, when the browser is back.
 *
 * @param kind       what the answer decides
 * @param userName   the Pressroom username it is about; null for {@link Kind#STAFF_SIGN_IN}, which finds it
 * @param returnPath where to go afterwards, already through {@link ReturnPaths#sanitize}
 */
public record SsoCeremony(Kind kind, String userName, String returnPath) implements Serializable {

    /** The session attribute that holds the ceremony in progress. */
    public static final String SESSION_ATTRIBUTE = "pressroom.sso.ceremony";

    /** What the round trip decides. */
    public enum Kind {
        /** Who signs in: the account that holds the staff identity. */
        STAFF_SIGN_IN,
        /** Whether a signed-in administrator's session may use its rights. */
        UNLOCK,
        /** Which identity a password account gains. */
        CONNECT
    }
}
