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
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger("pressroom.sso");

    private final SsoSettings open;
    private final SsoSettings staff;
    private final WebloggerProvider webloggerProvider;
    private final Supplier<SsoIdentityStore> identities;
    private final Supplier<ReaderMerge> merge;
    private final Supplier<CommentService> comments;
    private final Clock clock;

    /**
     * @param open              the public sign-in's settings
     * @param staff             the staff sign-in's
     * @param webloggerProvider asked per request: the security chain can run before the tier is up
     * @param identities        which account holds each identity; this and the next two resolved on use, for
     *                          the same reason
     * @param merge             merges a reader account
     * @param comments          expires the weblogs that show a moved comment
     * @param clock             tells a permit's age
     */
    public SsoConnections(SsoSettings open, SsoSettings staff, WebloggerProvider webloggerProvider,
            Supplier<SsoIdentityStore> identities, Supplier<ReaderMerge> merge, Supplier<CommentService> comments,
            Clock clock) {
        this.open = open;
        this.staff = staff;
        this.webloggerProvider = webloggerProvider;
        this.identities = identities;
        this.merge = merge;
        this.comments = comments;
        this.clock = clock;
    }

    /** Offers nothing to anybody. */
    static SsoConnections off(WebloggerProvider webloggerProvider) {
        return new SsoConnections(SsoSettings.NONE, SsoSettings.NONE, webloggerProvider, () -> null, () -> null, () -> null,
                Clock.systemUTC());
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

    /**
     * Lets this session start connecting what the account is offered: once, and within
     * {@link SsoConnectPermit#LIFETIME}. The caller has checked that it is a password session, and that
     * Profile asked.
     *
     * @return false, and no permit, when nothing is offered
     */
    public boolean permit(User account, HttpSession session) throws WebloggerException {
        Optional<Kind> offered = offer(account);
        if (session == null || offered.isEmpty()) {
            return false;
        }
        session.setAttribute(SsoConnectPermit.SESSION_ATTRIBUTE,
                new SsoConnectPermit(account.getUserName(), offered.get(), clock.instant()));
        return true;
    }

    /**
     * Uses up the session's permit, if it has one. What it allowed is what is offered now, or nothing: empty
     * for another person, another offer or a late one, and for a session that may connect nothing.
     */
    Optional<Kind> usePermit(Authentication signedIn, HttpSession session) throws WebloggerException {
        if (session == null) {
            return Optional.empty();
        }
        Object held = session.getAttribute(SsoConnectPermit.SESSION_ATTRIBUTE);
        session.removeAttribute(SsoConnectPermit.SESSION_ATTRIBUTE);
        if (!(held instanceof SsoConnectPermit permit)) {
            return Optional.empty();
        }
        return offerIn(signedIn, session)
                .filter(kind -> permit.allows(signedIn.getName(), kind, clock.instant()));
    }

    /** Whether the account holds an identity at that sign-in's provider. */
    public boolean isConnected(User account, Kind kind) throws WebloggerException {
        String issuer = settings(kind).issuer();
        return issuer.equals(account.getSsoIssuer())
                || identities.get().of(account.getId()).stream().anyMatch(row -> row.issuer().equals(issuer));
    }

    /**
     * The sign-ins each of these accounts holds, by account id, in one read. An identity from Google counts as the
     * public one whichever provider that is today: a realm that took over from Google finds the account by it.
     */
    public Map<String, Set<Kind>> connectedKinds(Collection<User> accounts) throws WebloggerException {
        Map<String, Set<String>> rows = identities.get().issuersByAccount();
        Map<String, Set<Kind>> kinds = new HashMap<>();
        for (User account : accounts) {
            Set<String> issuers = new HashSet<>(rows.getOrDefault(account.getId(), Set.of()));
            if (account.getSsoIssuer() != null) {
                issuers.add(account.getSsoIssuer());
            }
            Set<Kind> held = EnumSet.noneOf(Kind.class);
            if (issuers.contains(open.issuer()) || issuers.contains(ReaderClaims.GOOGLE_ISSUER)) {
                held.add(Kind.PUBLIC);
            }
            if (staff.enabled() && issuers.contains(staff.issuer())) {
                held.add(Kind.STAFF);
            }
            kinds.put(account.getId(), held);
        }
        return kinds;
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
        identities.get().lockAccounts(holder == null ? new User[] {account} : new User[] {account, holder});
        List<SsoIdentity> before = held(account);
        String from = holder == null ? null : holder.getUserName();
        List<Weblog> shown = holder == null ? List.of() : merged(holder, account);
        // Again, of the account as it is now that nobody else can change it.
        requireOffered(signedIn, session, kind);
        if (claims.googleSubject() != null) {
            identities.get().add(account.getId(), ReaderClaims.GOOGLE_ISSUER, claims.googleSubject());
        }
        identities.get().add(account.getId(), claims.issuer(), claims.subject());
        requireOneEach(before, held(account));
        webloggerProvider.getWeblogger().flush();
        if (from == null) {
            log.info("Connect: {} connected a sign-in ({})", signedIn.getName(), Result.CONNECTED.code());
            return Result.CONNECTED;
        }
        log.info("Connect: {} connected a sign-in ({} from {})", signedIn.getName(), Result.MERGED.code(), from);
        expire(shown);
        return Result.MERGED;
    }

    /** After the merge is committed, so no failure here may be taken for the merge's. */
    private void expire(List<Weblog> shown) {
        try {
            comments.get().expireAll(shown);
        } catch (RuntimeException ex) {
            log.error("Connect: the weblogs with merged comments could not be expired; their pages show the old"
                    + " name until their next change", ex);
        }
    }

    /**
     * Refuses a second identity at a provider where the account had one, the token's own or one a merge
     * brings: the person disconnects the first, or somebody else's could be slipped in beside it.
     */
    private static void requireOneEach(List<SsoIdentity> before, List<SsoIdentity> after) throws ReaderSignInRefused {
        Set<String> had = issuers(before);
        if (after.stream().anyMatch(row -> !before.contains(row) && had.contains(row.issuer()))) {
            throw new ReaderSignInRefused("another identity at a provider already connected");
        }
    }

    /** The account's identities: its rows, and the pair in its columns, which signs in as well. */
    private List<SsoIdentity> held(User account) throws WebloggerException {
        List<SsoIdentity> held = new ArrayList<>(identities.get().of(account.getId()));
        if (account.getSsoIssuer() != null) {
            held.add(new SsoIdentity(account.getSsoIssuer(), account.getSsoSubject()));
        }
        return held;
    }

    private static Set<String> issuers(List<SsoIdentity> held) {
        return held.stream().map(SsoIdentity::issuer).collect(Collectors.toSet());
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
     * Takes the sign-in away from the account, and whatever goes with it ({@link #goingWith}). Quiet when
     * there is none. Commits.
     *
     * @throws ReaderSignInRefused for an account without a password, which would be left with no way in
     */
    public void disconnect(User account, Kind kind) throws ReaderSignInRefused, WebloggerException {
        SsoIdentityStore store = identities.get();
        store.lockAccounts(account);
        if (!hasPassword(account)) {
            throw new ReaderSignInRefused("no password to sign in with instead");
        }
        Set<String> going = goingWith(kind, issuers(held(account)));
        for (String issuer : going) {
            store.remove(account.getId(), issuer);
        }
        // The columns are looked in too (getUserBySsoIdentity): a pair left there would still sign in.
        if (account.getSsoIssuer() != null && going.contains(account.getSsoIssuer())) {
            account.setSsoIssuer(null);
            account.setSsoSubject(null);
            users().saveUser(account);
        }
        webloggerProvider.getWeblogger().flush();
        if (!going.isEmpty()) {
            log.info("Connect: {} disconnected the {} sign-in{}", account.getUserName(), kind.wireName(),
                    alongWith(kind, going));
        }
    }

    /** For the log: what went besides {@code kind}'s own sign-in. */
    private String alongWith(Kind kind, Set<String> going) {
        if (takesStaff(kind, going)) {
            return " and the staff one";
        }
        return takesPublic(kind, going) ? " and the public one" : "";
    }

    /** Whether disconnecting {@code kind} disconnects the staff sign-in as well, for Profile to say so first. */
    public boolean disconnectsStaff(User account, Kind kind) throws WebloggerException {
        return takesStaff(kind, goingWith(kind, issuers(held(account))));
    }

    /** Whether disconnecting {@code kind} disconnects the public sign-in as well, for Profile to say so first. */
    public boolean disconnectsPublic(User account, Kind kind) throws WebloggerException {
        return takesPublic(kind, goingWith(kind, issuers(held(account))));
    }

    /**
     * Google's row, when it goes with the staff one, is the public sign-in: with Google itself as the provider, and
     * with a realm in between, where the account has no row yet and is found by its Google id.
     */
    private boolean takesPublic(Kind kind, Set<String> going) {
        return kind == Kind.STAFF && open.enabled() && going.contains(ReaderClaims.GOOGLE_ISSUER);
    }

    private boolean takesStaff(Kind kind, Set<String> going) {
        return kind == Kind.PUBLIC && staff.enabled() && going.contains(staff.issuer());
    }

    /**
     * The issuers, of those held, whose identities go when {@code kind} is disconnected; none when it is not
     * connected. Google's goes with the last sign-in that needs it.
     *
     * <p>A public sign-in finds its account through Google's as well ({@link ReaderAccounts}), so while that
     * stayed, disconnecting it would end nothing. An unlock needs Google's too. So the staff sign-in goes with
     * the public one when they share it.
     */
    private Set<String> goingWith(Kind kind, Set<String> held) {
        String issuer = settings(kind).issuer();
        if (!held.contains(issuer)) {
            return Set.of();
        }
        Set<String> going = new TreeSet<>(Set.of(issuer));
        if (kind == Kind.PUBLIC && held.contains(ReaderClaims.GOOGLE_ISSUER)) {
            going.add(ReaderClaims.GOOGLE_ISSUER);
            if (staff.enabled()) {
                going.add(staff.issuer());
            }
        } else if (Set.of(issuer, ReaderClaims.GOOGLE_ISSUER).containsAll(held)) {
            going.add(ReaderClaims.GOOGLE_ISSUER);
        }
        going.retainAll(held);
        return going;
    }

    private SsoSettings settings(Kind kind) {
        return kind == Kind.STAFF ? staff : open;
    }

    private UserManager users() {
        return webloggerProvider.getWeblogger().getUserManager();
    }
}
