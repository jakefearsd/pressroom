package com.wikantik.pressroom.ui.core.security.sso;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.business.comments.CommentService;
import com.wikantik.pressroom.business.sso.MergeRefused;
import com.wikantik.pressroom.business.sso.ReaderMerge;
import com.wikantik.pressroom.business.sso.SsoIdentityStore;
import com.wikantik.pressroom.business.sso.SsoIdentityStore.SsoIdentity;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.core.security.CredentialStampFilter;
import com.wikantik.pressroom.ui.restapi.auth.Caller;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

/**
 * Connects a provider sign-in to a password account, from Profile, and disconnects it (spec
 * 2026-12-22-two-realm-sign-in-design). An administrator may connect the staff sign-in, anyone else the
 * public one, and only a session that signed in with the password may do either: whoever holds a
 * provider's session, a remembered browser or a token must not be able to leave a way in behind.
 *
 * <p>Connecting stores the provider's identity and the Google id it vouches for. A reader account that
 * already holds one of them is the same person's, and is merged ({@link ReaderMerge}). Accounts are
 * matched by identity only, never by username or email.
 */
public class SsoConnections {

    /** The two sign-ins, by the name the API gives them. */
    public enum Kind {
        /** Readers' and authors'. */
        PUBLIC(SsoSettings.PUBLIC_ID),
        /** Administrators'. */
        STAFF(SsoSettings.STAFF_ID);

        private final String registrationId;

        Kind(String registrationId) {
            this.registrationId = registrationId;
        }

        String registrationId() {
            return registrationId;
        }

        /** The name in the API. */
        public String wireName() {
            return name().toLowerCase(Locale.ROOT);
        }

        /** The kind with this name in the API, if there is one. */
        public static Optional<Kind> named(String wireName) {
            return Stream.of(values()).filter(kind -> kind.wireName().equals(wireName)).findFirst();
        }
    }

    /** What connecting came to. */
    enum Result {
        CONNECTED("connected"),
        MERGED("merged");

        private final String code;

        Result(String code) {
            this.code = code;
        }

        /** The value of Profile's {@code ?signin=}. */
        String code() {
            return code;
        }
    }

    /** The refusal reason when another account holds the identity and cannot be merged. */
    static final String TAKEN = "taken";

    private final SsoSettings open;
    private final SsoSettings staff;
    private final WebloggerProvider webloggerProvider;
    private final Supplier<SsoIdentityStore> identities;
    private final Supplier<ReaderMerge> merge;
    private final Supplier<CommentService> comments;

    /**
     * @param open              the public sign-in's settings
     * @param staff             the staff sign-in's
     * @param webloggerProvider asked per request: the security chain can run before the tier is up
     * @param identities        which account holds each identity; this and the next two resolved on use, for
     *                          the same reason
     * @param merge             merges a reader account
     * @param comments          expires the weblogs that show a moved comment
     */
    public SsoConnections(SsoSettings open, SsoSettings staff, WebloggerProvider webloggerProvider,
            Supplier<SsoIdentityStore> identities, Supplier<ReaderMerge> merge, Supplier<CommentService> comments) {
        this.open = open;
        this.staff = staff;
        this.webloggerProvider = webloggerProvider;
        this.identities = identities;
        this.merge = merge;
        this.comments = comments;
    }

    /** Offers nothing to anybody. */
    static SsoConnections off(WebloggerProvider webloggerProvider) {
        SsoSettings none = new SsoSettings("", "", "", "");
        return new SsoConnections(none, none, webloggerProvider, () -> null, () -> null, () -> null);
    }

    // ------------------------------------------------------------------ who may, and what

    /** Whether this is a session that signed in with the password: no remembered one, no provider's, no token. */
    public static boolean isPasswordSession(Authentication auth) {
        return auth instanceof UsernamePasswordAuthenticationToken && Caller.of(auth).isSession();
    }

    /** Whether the account has a password of its own to sign in with. */
    public static boolean hasPassword(User account) {
        String stored = account.getPassword();
        return !account.isAgent() && stored != null && !stored.isBlank()
                && !User.SSO_PASSWORD_MARKER.equals(stored);
    }

    /** Whether this site has that sign-in at all. */
    public boolean isConfigured(Kind kind) {
        return settings(kind).enabled();
    }

    /**
     * The sign-in this account may connect. An administrator's is the staff one or none: the public one
     * would not open the admin area. The public one is offered once either new setting (the staff
     * sign-in, or the hint that leads to Google) is there; before that, Profile is as it always was.
     */
    public Optional<Kind> offer(User account) throws WebloggerException {
        if (!open.enabled() || !hasPassword(account) || !Boolean.TRUE.equals(account.getEnabled())) {
            return Optional.empty();
        }
        if (SessionRights.holdsAdmin(users().getRoles(account))) {
            return staff.enabled() ? Optional.of(Kind.STAFF) : Optional.empty();
        }
        return staff.enabled() || !open.idpHint().isEmpty() ? Optional.of(Kind.PUBLIC) : Optional.empty();
    }

    /**
     * What the person whose session this is may connect; empty unless it signed in with the password the
     * account still has. For the filters, which run before {@link CredentialStampFilter}.
     */
    Optional<Kind> offerIn(Authentication signedIn, HttpSession session) throws WebloggerException {
        User account = isPasswordSession(signedIn) ? users().getUserByUserName(signedIn.getName(), null) : null;
        return account != null && CredentialStampFilter.isCurrent(session, account)
                ? offer(account) : Optional.empty();
    }

    /** Whether the account holds an identity at that sign-in's provider. */
    public boolean isConnected(User account, Kind kind) throws WebloggerException {
        String issuer = settings(kind).issuer();
        return issuer.equals(account.getSsoIssuer())
                || identities.get().of(account.getId()).stream().anyMatch(row -> row.issuer().equals(issuer));
    }

    /** What people call that sign-in's provider; null for the staff one, which the screen names itself. */
    public String label(Kind kind) {
        return kind == Kind.PUBLIC ? open.providerLabel() : null;
    }

    // ------------------------------------------------------------------ connecting

    /**
     * Connects the identity to the account signed in, merging the reader account that holds it. One
     * transaction, committed here; after an exception the caller releases, and nothing has changed.
     *
     * @param claims from an ID token validated for {@code kind}'s registration, and from nowhere else
     * @throws ReaderSignInRefused with {@link #TAKEN} when an account that cannot be merged holds the identity
     */
    Result connect(Authentication signedIn, HttpSession session, Kind kind, ReaderClaims claims)
            throws ReaderSignInRefused, WebloggerException {
        requireOffered(signedIn, session, kind);
        if (kind == Kind.STAFF && claims.googleSubject() == null) {
            // It could never unlock anything (StaffSignIns.requireMayUnlock).
            throw new ReaderSignInRefused("no Google id");
        }
        User account = users().getUserByUserName(signedIn.getName(), null);
        User holder = otherHolder(account, claims);
        List<Weblog> shown = List.of();
        if (holder == null) {
            identities.get().lockAccounts(account);
        } else {
            shown = merged(holder, account);
        }
        // Again, of the account as it is now that nobody else can change it.
        requireOffered(signedIn, session, kind);
        if (claims.googleSubject() != null) {
            identities.get().add(account.getId(), ReaderClaims.GOOGLE_ISSUER, claims.googleSubject());
        }
        identities.get().add(account.getId(), claims.issuer(), claims.subject());
        webloggerProvider.getWeblogger().flush();
        comments.get().expireAll(shown);
        return holder == null ? Result.CONNECTED : Result.MERGED;
    }

    private void requireOffered(Authentication signedIn, HttpSession session, Kind kind)
            throws ReaderSignInRefused, WebloggerException {
        if (!offerIn(signedIn, session).equals(Optional.of(kind))) {
            throw new ReaderSignInRefused("not offered to this session");
        }
    }

    /** The other account that holds the identity or its Google id; null when none does. */
    private User otherHolder(User account, ReaderClaims claims) throws ReaderSignInRefused, WebloggerException {
        User byIdentity = holder(account, claims.issuer(), claims.subject());
        User byGoogle = claims.googleSubject() == null ? null
                : holder(account, ReaderClaims.GOOGLE_ISSUER, claims.googleSubject());
        if (byIdentity != null && byGoogle != null && !byIdentity.getId().equals(byGoogle.getId())) {
            throw new ReaderSignInRefused(TAKEN);
        }
        return byIdentity != null ? byIdentity : byGoogle;
    }

    private User holder(User account, String issuer, String subject) throws WebloggerException {
        User holder = users().getUserBySsoIdentity(issuer, subject);
        return holder == null || holder.getId().equals(account.getId()) ? null : holder;
    }

    private List<Weblog> merged(User holder, User account) throws ReaderSignInRefused, WebloggerException {
        try {
            return merge.get().merge(holder, account);
        } catch (MergeRefused e) {
            throw new ReaderSignInRefused(TAKEN, e);
        }
    }

    // ------------------------------------------------------------------ disconnecting

    /**
     * Takes the sign-in away from the account, and Google's id with it when no other sign-in is left to
     * need it. Quiet when there is none. Commits.
     *
     * @throws ReaderSignInRefused for an account without a password, which would be left with no way in
     */
    public void disconnect(User account, Kind kind) throws ReaderSignInRefused, WebloggerException {
        SsoIdentityStore store = identities.get();
        store.lockAccounts(account);
        if (!hasPassword(account)) {
            throw new ReaderSignInRefused("no password to sign in with instead");
        }
        String issuer = settings(kind).issuer();
        store.remove(account.getId(), issuer);
        boolean googleAlone = Stream.concat(store.of(account.getId()).stream().map(SsoIdentity::issuer),
                        Stream.ofNullable(account.getSsoIssuer()))
                .allMatch(left -> issuer.equals(left) || ReaderClaims.GOOGLE_ISSUER.equals(left));
        if (googleAlone) {
            store.remove(account.getId(), ReaderClaims.GOOGLE_ISSUER);
        }
        // The columns are looked in too (getUserBySsoIdentity): a pair left there would still sign in.
        if (account.getSsoIssuer() != null && (googleAlone || issuer.equals(account.getSsoIssuer()))) {
            account.setSsoIssuer(null);
            account.setSsoSubject(null);
            users().saveUser(account);
        }
        webloggerProvider.getWeblogger().flush();
    }

    private SsoSettings settings(Kind kind) {
        return kind == Kind.STAFF ? staff : open;
    }

    private UserManager users() {
        return webloggerProvider.getWeblogger().getUserManager();
    }
}
