package com.wikantik.pressroom.ui.core.security.sso;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.apache.commons.lang3.StringUtils;

/**
 * The sign-in URLs, each relative to the context path, and the
 * {@code ?sso=} codes the login page understands.
 */
public final class SsoPaths {

    /** Starts a sign-in; takes {@code ?return=}, {@code via=staff} for the staff realm, {@code connect=1} to connect. */
    public static final String START = "/pressroom-ui/sso/start";
    /** Spring's authorization endpoint, moved; the registration id follows. */
    public static final String AUTHORIZE_BASE = "/pressroom-ui/sso/authorize";
    /** Where the provider sends the reader back. */
    public static final String CALLBACK = "/pressroom-ui/sso/callback";
    /** Where the staff realm sends the browser back. */
    public static final String STAFF_CALLBACK = "/pressroom-ui/sso/internal/callback";
    /** Where a provider sends the browser back after signing it out ({@link SsoSignedOutFilter}). */
    public static final String SIGNED_OUT = "/pressroom-ui/sso/signed-out";
    /** Where the public realm reports a sign-out ({@link BackChannelLogoutFilter}); POST only. */
    public static final String BACKCHANNEL_PUBLIC = "/pressroom-ui/sso/backchannel/public";
    /** Where the staff realm reports a sign-out; POST only. */
    public static final String BACKCHANNEL_STAFF = "/pressroom-ui/sso/backchannel/staff";
    /** Why the admin area stayed locked ({@code AdminLockedController}). */
    public static final String LOCKED = "/pressroom-ui/admin-locked.rol";
    /** The login page, which shows the {@code ?sso=} message. */
    public static final String LOGIN_PAGE = "/pressroom-ui/login.rol";

    /** Sign-in is off, the Absolute URL is unset, or discovery is unreachable. */
    public static final String ERROR_UNAVAILABLE = "unavailable";
    /** State, code exchange, ID token or the provider's own answer failed. */
    public static final String ERROR_FAILED = "failed";
    /** Pressroom declined the sign-in: no usable email, or the account is disabled. */
    public static final String ERROR_REFUSED = "refused";

    /** The public sign-in only: the realm did not pass on the Google id, and nobody is known without it. */
    public static final String ERROR_NO_GOOGLE_ID = "no_google_id";
    /** The staff sign-in only: no account holds the staff identity. */
    public static final String ERROR_UNKNOWN_STAFF = "unknown_staff";
    /** {@link #LOCKED} only: the account has no identity at the staff realm. */
    public static final String LOCKED_NOT_CONNECTED = "not_connected";
    /** {@link #LOCKED} only: another page of this browser is unlocking ({@link UnlockTurn}); this one looks again. */
    public static final String LOCKED_WAITING = "waiting";

    /** The start parameter that chooses the staff realm, with {@link #VIA_STAFF}. */
    static final String VIA = "via";
    static final String VIA_STAFF = "staff";
    /** The start parameter, with the value 1, that connects a sign-in to the account signed in. */
    static final String CONNECT = "connect";
    /** Where connecting starts and ends: the Profile screen, with {@code ?signin=} and one of the below. */
    static final String PROFILE = "/pressroom-ui/app/profile";
    /** {@link #PROFILE}: another account holds the identity, and cannot be merged. */
    static final String CONNECT_TAKEN = "taken";
    /** {@link #PROFILE}: nothing was connected, for any other reason. */
    static final String CONNECT_FAILED = "failed";

    private SsoPaths() {
    }

    /** @return the start of the staff sign-in under {@code contextPath}, coming back to {@code returnPath} */
    public static String staffStart(String contextPath, String returnPath) {
        return contextPath + START + "?" + VIA + "=" + VIA_STAFF + "&return=" + encoded(returnPath);
    }

    /** @return the page that says why the admin area stayed locked, offering {@code returnPath} again */
    static String locked(String contextPath, String reason, String returnPath) {
        return contextPath + LOCKED + "?reason=" + reason + "&return=" + encoded(returnPath);
    }

    /** @return Profile, told what connecting came to */
    static String connectEnded(String contextPath, String result) {
        return contextPath + PROFILE + "?signin=" + result;
    }

    /** @return the start of the public sign-in under {@code contextPath}, coming back to {@code returnPath} */
    static String publicStart(String contextPath, String returnPath) {
        return contextPath + START + "?return=" + encoded(returnPath);
    }

    static String encoded(String returnPath) {
        return URLEncoder.encode(returnPath, StandardCharsets.UTF_8);
    }

    /** Whether this is a provider's sign-out call: a POST to exactly one of the two paths. */
    public static boolean isBackChannelLogout(HttpServletRequest request) {
        if (!"POST".equals(request.getMethod())) {
            return false;
        }
        String path = pathWithinApplication(request);
        return BACKCHANNEL_PUBLIC.equals(path) || BACKCHANNEL_STAFF.equals(path);
    }

    /** @return the login page under {@code contextPath}, carrying {@code ?sso=code} */
    public static String loginError(String contextPath, String code) {
        return contextPath + LOGIN_PAGE + "?sso=" + code;
    }

    /**
     * @param absoluteUrl the configured Absolute URL, which carries the context path if there is one
     * @param path        one of the paths above
     * @return {@code path} on the Absolute URL, its surrounding blanks and trailing slashes stripped
     */
    static String onAbsoluteUrl(String absoluteUrl, String path) {
        return StringUtils.stripEnd(absoluteUrl.trim(), "/") + path;
    }

    /** @return the request path without the context path */
    static String pathWithinApplication(HttpServletRequest request) {
        // Raw, undecoded URI on purpose: the filter answers exactly its own path and nothing that
        // merely normalises to it. A variant spelling falls through to the normal 404.
        return request.getRequestURI().substring(request.getContextPath().length());
    }
}
