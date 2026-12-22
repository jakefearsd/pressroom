package com.wikantik.pressroom.ui.core.security.sso;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.comments.DisplayNames;
import com.wikantik.pressroom.business.sso.SsoIdentityStore;
import com.wikantik.pressroom.business.sso.SsoIdentityStore.SsoIdentity;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Date;
import java.util.List;
import java.util.random.RandomGenerator;

/** Finds or creates the reader account bound to a provider identity. */
@Component
public class ReaderAccounts {

    /** The refusal reason of a sign-in through a realm that leads to Google, with no Google id and no account. */
    static final String NO_GOOGLE_ID = "no Google id";

    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final String PREFIX = "reader-";
    private static final int SUFFIX_LENGTH = 10;
    private static final int MAX_DRAWS = 5;
    private static final String FALLBACK_NAME = "Reader";

    private final Weblogger weblogger;
    private final SsoIdentityStore identities;
    private final SsoSettings open;
    private final RandomGenerator random;

    /**
     * @param weblogger  the lazily-resolved business tier
     * @param identities which account holds each provider identity
     * @param open       the public sign-in's settings
     */
    @Autowired
    public ReaderAccounts(@Lazy Weblogger weblogger, SsoIdentityStore identities, SsoSettings open) {
        this(weblogger, identities, open, new SecureRandom());
    }

    ReaderAccounts(Weblogger weblogger, SsoIdentityStore identities, SsoSettings open, RandomGenerator random) {
        this.weblogger = weblogger;
        this.identities = identities;
        this.open = open;
        this.random = random;
    }

    /** The outcome of a sign-in. */
    public record SignIn(User user, List<String> roles, boolean created) { }

    /**
     * Signs the identity in, creating a reader on first sight. The account is
     * the one holding this issuer and subject, else the one holding the Google
     * id; it gains whichever of the two it lacks. Never found by username or
     * email.
     *
     * @throws ReaderSignInRefused when the claims are unusable or the account is disabled, and with
     *                             {@link #NO_GOOGLE_ID}
     * @throws WebloggerException when the account store fails
     */
    public SignIn signIn(ReaderClaims claims) throws ReaderSignInRefused, WebloggerException {
        claims.requireUsable();
        SignIn known = knownAccount(claims);
        if (known != null) {
            return known;
        }
        if (open.isGoogle() && claims.googleSubject() == null) {
            // Everybody there has one, so this may be a reader we know by it: a new account would be their second.
            throw new ReaderSignInRefused(NO_GOOGLE_ID);
        }
        UserManager users = weblogger.getUserManager();
        User created = newReader(users, claims);
        try {
            users.addReader(created);
            // The columns' pair is stored by addReader; this adds the token's own when it differs.
            identities.add(created.getId(), claims.issuer(), claims.subject());
            weblogger.flush();
            return new SignIn(created, List.of("reader"), true);
        } catch (WebloggerException race) {
            // The unique indexes decide a concurrent first sign-in: the loser's
            // writes fail, and the winner's account is the answer.
            weblogger.release();
            SignIn winner = knownAccount(claims);
            if (winner == null) {
                throw race;
            }
            return winner;
        }
    }

    /** Refuses an account that no provider may sign in or unlock. */
    static void requireMaySignIn(User account) throws ReaderSignInRefused {
        if (account.isAgent()) {
            // An agent never signs in, through a provider or otherwise
            // (spec 2026-10-13, section 2).
            throw new ReaderSignInRefused("agent account");
        }
        if (!Boolean.TRUE.equals(account.getEnabled())) {
            throw new ReaderSignInRefused("account disabled");
        }
    }

    /** The sign-in of the account these claims already name, or null when there is none. */
    private SignIn knownAccount(ReaderClaims claims) throws ReaderSignInRefused, WebloggerException {
        UserManager users = weblogger.getUserManager();
        User account = users.getUserBySsoIdentity(claims.issuer(), claims.subject());
        if (account == null && claims.googleSubject() != null) {
            account = users.getUserBySsoIdentity(ReaderClaims.GOOGLE_ISSUER, claims.googleSubject());
        }
        if (account == null) {
            return null;
        }
        requireMaySignIn(account);
        boolean recorded = recordIdentities(users, account, claims);
        // The provider owns a reader's email, so it is refreshed on every sign-in; the display name is
        // the reader's to edit and is set once at creation. A password account's address receives its
        // password reset, so a provider never moves it.
        boolean moved = account.isSsoBound() && !claims.email().equals(account.getEmailAddress());
        if (moved) {
            account.setEmailAddress(claims.email());
            users.saveUser(account);
        }
        if (moved || recorded) {
            weblogger.flush();
        }
        return new SignIn(account, users.getRoles(account), false);
    }

    /**
     * Writes the rows the account lacks: the token's pair, and Google's, so
     * that going back to Google as the provider still finds it.
     *
     * @return whether anything was written
     */
    private boolean recordIdentities(UserManager users, User account, ReaderClaims claims)
            throws WebloggerException {
        List<SsoIdentity> held = identities.of(account.getId());
        boolean recorded = false;
        if (!held.contains(new SsoIdentity(claims.issuer(), claims.subject()))) {
            identities.add(account.getId(), claims.issuer(), claims.subject());
            recorded = true;
        }
        String google = claims.googleSubject();
        if (google != null && held.stream().noneMatch(row -> ReaderClaims.GOOGLE_ISSUER.equals(row.issuer()))) {
            // Another account's Google pair stays where it is: neither account changes.
            User holder = users.getUserBySsoIdentity(ReaderClaims.GOOGLE_ISSUER, google);
            if (holder == null || holder.getId().equals(account.getId())) {
                identities.add(account.getId(), ReaderClaims.GOOGLE_ISSUER, google);
                recorded = true;
            }
        }
        return recorded;
    }

    @SuppressFBWarnings(
            value = "HARD_CODE_PASSWORD",
            justification = "SSO_PASSWORD_MARKER is a marker in the password-hash column, not a password: "
                    + "a bcrypt-prefixed value no input encodes to, so a reader account cannot sign in "
                    + "with a password at all (ReaderAccountStoreTest pins that).")
    private User newReader(UserManager users, ReaderClaims claims) throws WebloggerException {
        String userName = null;
        // 5 draws is a bound, not an expectation: with 36^10 names a second draw is already a
        // one-in-a-trillion event, so repeated misses mean the random source or the store is broken
        // and failing the sign-in is right. The existence check is a courtesy; the unique index on
        // username (ru_username_uq) decides a true race.
        for (int draw = 0; draw < MAX_DRAWS && userName == null; draw++) {
            StringBuilder candidate = new StringBuilder(PREFIX);
            for (int i = 0; i < SUFFIX_LENGTH; i++) {
                candidate.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            }
            if (users.getUserByUserName(candidate.toString(), null) == null) {
                userName = candidate.toString();
            }
        }
        if (userName == null) {
            throw new WebloggerException("no free reader username after " + MAX_DRAWS + " draws");
        }
        String name = displayName(users, claims, userName);
        User user = new User();
        user.setUserName(userName);
        user.setScreenName(name);
        user.setFullName(name);
        user.setEmailAddress(claims.email());
        user.setPassword(User.SSO_PASSWORD_MARKER);
        user.setDateCreated(new Date());
        user.setEnabled(Boolean.TRUE);
        // Google's pair where it is known, so a release without the identity table still finds the account.
        boolean google = claims.googleSubject() != null;
        user.setSsoIssuer(google ? ReaderClaims.GOOGLE_ISSUER : claims.issuer());
        user.setSsoSubject(google ? claims.googleSubject() : claims.subject());
        return user;
    }

    /**
     * The new reader's display name, by the account page's rule
     * ({@link DisplayNames}): the provider's name claim, cut to the limit; if
     * it is refused (a weblog member's name, or nothing once stored), the
     * email's local part; then {@value #FALLBACK_NAME}; and if even that is a
     * member's name, the generated username, which no one else holds.
     */
    private static String displayName(UserManager users, ReaderClaims claims, String userName)
            throws WebloggerException {
        String email = claims.email();
        List<String> candidates = List.of(claims.displayName(),
                email.substring(0, Math.max(0, email.lastIndexOf('@'))), FALLBACK_NAME);
        for (String candidate : candidates) {
            String name = DisplayNames.cut(DisplayNames.storedForm(candidate));
            if (DisplayNames.refusal(name, null, users) == null) {
                return name;
            }
        }
        return userName;
    }
}
