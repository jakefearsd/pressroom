package com.wikantik.pressroom.ui.core.security.sso;

/** A provider sign-in that Pressroom declines: unusable claims or a disabled account. */
public class ReaderSignInRefused extends Exception {

    private static final long serialVersionUID = 1L;

    private final String reason;

    /** @param reason a short code or phrase; never carries an email address */
    public ReaderSignInRefused(String reason) {
        this(reason, null);
    }

    /** @param cause what made it refuse, or null */
    ReaderSignInRefused(String reason, Throwable cause) {
        super(reason, cause);
        this.reason = reason;
    }

    /** @return why the sign-in was refused */
    public String reason() {
        return reason;
    }
}
