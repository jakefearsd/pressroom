package com.wikantik.pressroom.ui.core.security.sso;

import java.io.Serializable;

/**
 * What a round trip to a provider is for, when it is not an ordinary public sign-in. Stored in the
 * session by {@link SsoStartFilter} and used once, by {@link SsoCeremonyFilter}, when the browser is back.
 *
 * @param kind           what the answer decides
 * @param userName       the Pressroom username it is about; null for {@link Kind#STAFF_SIGN_IN}, which finds it
 * @param returnPath     where to go afterwards, already through {@link ReturnPaths#sanitize}
 * @param registrationId the provider that must answer: chosen here, never by the browser
 * @param state          the {@code state} of the one request made for it, or null before there is one
 */
public record SsoCeremony(Kind kind, String userName, String returnPath, String registrationId, String state)
        implements Serializable {

    /** The session attribute that holds the ceremony in progress. */
    public static final String SESSION_ATTRIBUTE = "pressroom.sso.ceremony";

    /** One at the staff realm, whose request is still to be made. */
    public SsoCeremony(Kind kind, String userName, String returnPath) {
        this(kind, userName, returnPath, SsoSettings.STAFF_ID, null);
    }

    /** Connecting {@code userName}'s account at the provider with that registration. */
    static SsoCeremony connect(String registrationId, String userName, String returnPath) {
        return new SsoCeremony(Kind.CONNECT, userName, returnPath, registrationId, null);
    }

    /** This ceremony, tied to the request with that {@code state}: no other request can finish it. */
    SsoCeremony sentWith(String requestState) {
        return new SsoCeremony(kind, userName, returnPath, registrationId, requestState);
    }

    /**
     * Ties this to a request about to be sent, when it still waits for one and that provider is the one it is for.
     * Only the first counts: a request asked for by hand later must not take its place.
     */
    SsoCeremony tiedTo(String sentTo, String requestState) {
        return state == null && sentTo.equals(registrationId) ? sentWith(requestState) : this;
    }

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
