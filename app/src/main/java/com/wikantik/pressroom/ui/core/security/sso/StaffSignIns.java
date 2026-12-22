package com.wikantik.pressroom.ui.core.security.sso;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.business.sso.SsoIdentityStore;
import com.wikantik.pressroom.business.sso.SsoIdentityStore.SsoIdentity;
import com.wikantik.pressroom.pojos.User;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Whom the staff realm vouches for: the account that holds its identity, and nobody else. It reads
 * identities and never adds one, makes no account, and never looks at a username or email the realm sent.
 *
 * <p>The {@link ReaderClaims} it is given come only from an ID token Spring validated for the staff
 * registration ({@link SsoCeremonyFilter}); that is why their {@code google_sub} may be believed.
 */
public class StaffSignIns {

    /** The refusal reason of an account with no identity at the staff realm. */
    static final String NOT_CONNECTED = "account not connected";

    /** The refusal reason of a staff identity no account holds. */
    static final String UNKNOWN = "unknown staff person";

    private final SsoSettings settings;
    private final WebloggerProvider webloggerProvider;
    private final Supplier<SsoIdentityStore> identities;

    /**
     * @param settings          the staff sign-in's settings
     * @param webloggerProvider asked per request: the security chain can run before the tier is up
     * @param identities        which account holds each provider identity, resolved on use for the same reason
     */
    public StaffSignIns(SsoSettings settings, WebloggerProvider webloggerProvider,
            Supplier<SsoIdentityStore> identities) {
        this.settings = settings;
        this.webloggerProvider = webloggerProvider;
        this.identities = identities;
    }

    /** Whether the staff sign-in is configured at all. */
    public boolean enabled() {
        return settings.enabled();
    }

    /** Whether the account holds an identity at the staff realm, so that an unlock can succeed. */
    boolean isConnected(String userName) throws WebloggerException {
        User account = users().getUserByUserName(userName, null);
        return account != null && holdsOneAt(settings.issuer(), identities.get().of(account.getId()));
    }

    /**
     * Refuses unless these claims are the account's own: both the staff identity and the Google id must
     * be among its rows, so neither realm can unlock an account on its word alone.
     *
     * @return the account
     * @throws ReaderSignInRefused with {@link #NOT_CONNECTED} when the account has no staff identity
     */
    User requireMayUnlock(String userName, ReaderClaims claims) throws ReaderSignInRefused, WebloggerException {
        User account = users().getUserByUserName(userName, null);
        if (account == null) {
            throw new ReaderSignInRefused("no such account");
        }
        ReaderAccounts.requireMaySignIn(account);
        List<SsoIdentity> held = identities.get().of(account.getId());
        if (!holdsOneAt(claims.issuer(), held)) {
            throw new ReaderSignInRefused(NOT_CONNECTED);
        }
        if (!held.contains(new SsoIdentity(claims.issuer(), claims.subject()))) {
            throw new ReaderSignInRefused("another staff person");
        }
        if (claims.googleSubject() == null) {
            throw new ReaderSignInRefused("no Google id");
        }
        if (!held.contains(new SsoIdentity(ReaderClaims.GOOGLE_ISSUER, claims.googleSubject()))) {
            throw new ReaderSignInRefused("another Google account");
        }
        return account;
    }

    /** When the account was connected to this staff identity, for {@link SsoUnlock}; refuses if it is not by now. */
    long connectedAt(User account, ReaderClaims claims) throws ReaderSignInRefused, WebloggerException {
        return identities.get().connectedAt(account.getId(), claims.issuer(), claims.subject())
                .orElseThrow(() -> new ReaderSignInRefused(NOT_CONNECTED));
    }

    /** The account holding this staff identity, with its roles as stored now. */
    ReaderAccounts.SignIn signIn(ReaderClaims claims) throws ReaderSignInRefused, WebloggerException {
        Optional<String> id = identities.get().findUserId(claims.issuer(), claims.subject());
        User account = id.isPresent() ? users().getUser(id.get()) : null;
        if (account == null) {
            throw new ReaderSignInRefused(UNKNOWN);
        }
        ReaderAccounts.requireMaySignIn(account);
        return new ReaderAccounts.SignIn(account, users().getRoles(account), false);
    }

    private static boolean holdsOneAt(String issuer, List<SsoIdentity> held) {
        return held.stream().anyMatch(row -> row.issuer().equals(issuer));
    }

    private UserManager users() {
        return webloggerProvider.getWeblogger().getUserManager();
    }
}
