package com.wikantik.pressroom.ui.core.security.sso;

import java.util.Collection;
import java.util.Map;

/**
 * The identity claims Pressroom reads from a provider's ID token.
 *
 * @param issuer        the token issuer
 * @param subject       the provider's stable user id
 * @param email         the email claim, possibly null
 * @param emailVerified true only when the provider sent boolean {@code true}
 * @param name          the name claim, possibly null
 * @param googleSubject the person's Google id: the subject when Google itself
 *                      is the provider, else the {@code google_sub} claim; null
 *                      when neither gives one
 */
public record ReaderClaims(String issuer, String subject, String email, boolean emailVerified, String name,
                           String googleSubject) {

    /** The issuer whose subjects are Google ids. */
    public static final String GOOGLE_ISSUER = "https://accounts.google.com";

    private static final int MAX_EMAIL = 255;
    private static final int MAX_SUBJECT = 255;
    private static final int MAX_NAME_CODE_POINTS = 100;
    private static final String FALLBACK_NAME = "Reader";

    /** Builds the claims, taking the first value of any multi-valued claim. */
    public static ReaderClaims from(String issuer, String subject, Map<String, Object> claims) {
        Object email = firstScalar(claims.get("email"));
        Object name = firstScalar(claims.get("name"));
        return new ReaderClaims(issuer, subject,
                email == null ? null : email.toString(),
                Boolean.TRUE.equals(firstScalar(claims.get("email_verified"))),
                name == null ? null : name.toString(),
                GOOGLE_ISSUER.equals(issuer) ? subject : googleSubjectClaim(claims));
    }

    /** Anything but a non-blank string that fits the column counts as not sent. */
    private static String googleSubjectClaim(Map<String, Object> claims) {
        return firstScalar(claims.get("google_sub")) instanceof String id
                && !id.isBlank() && id.length() <= MAX_SUBJECT ? id : null;
    }

    static Object firstScalar(Object value) {
        if (value instanceof Collection<?> values) {
            return values.isEmpty() ? null : values.iterator().next();
        }
        return value;
    }

    /** The name shown for the reader; never blank. */
    public String displayName() {
        String fromName = clean(name);
        if (!fromName.isEmpty()) {
            return fromName;
        }
        // The accessor, not the component, in a null check: PMD 7.28's
        // NonThreadSafeSingleton throws on a record component there, and is
        // then silently not applied to this file (docs/dev/quality-gates.md).
        if (email() != null) {
            String fromEmail = clean(email.substring(0, Math.max(0, email.lastIndexOf('@'))));
            if (!fromEmail.isEmpty()) {
                return fromEmail;
            }
        }
        return FALLBACK_NAME;
    }

    private static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder kept = new StringBuilder();
        raw.codePoints()
                .filter(cp -> !Character.isISOControl(cp) && Character.getType(cp) != Character.FORMAT)
                .forEach(kept::appendCodePoint);
        String stripped = kept.toString().replaceAll("\\s+", " ").strip();
        if (stripped.codePointCount(0, stripped.length()) > MAX_NAME_CODE_POINTS) {
            stripped = stripped.substring(0, stripped.offsetByCodePoints(0, MAX_NAME_CODE_POINTS)).strip();
        }
        return stripped;
    }

    /** Refuses sign-in unless there is a usable, provider-verified email. */
    public void requireUsable() throws ReaderSignInRefused {
        // accessors for the reason given in displayName()
        if (email() == null || email().isBlank()) {
            throw new ReaderSignInRefused("no email");
        }
        if (email.length() > MAX_EMAIL) {
            throw new ReaderSignInRefused("email too long");
        }
        // Refuse rather than trust: without a provider-verified address an account could carry
        // someone else's email. A provider that never sends email_verified is refused for everyone;
        // that is the cost of not guessing.
        if (!emailVerified) {
            throw new ReaderSignInRefused("email not verified");
        }
    }
}
