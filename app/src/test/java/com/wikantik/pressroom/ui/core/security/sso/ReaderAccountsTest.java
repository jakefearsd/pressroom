package com.wikantik.pressroom.ui.core.security.sso;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.sso.SsoIdentityStore;
import com.wikantik.pressroom.business.sso.SsoIdentityStore.SsoIdentity;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.util.HTMLSanitizer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** DB-backed: the sign-in decision table of {@link ReaderAccounts}. */
class ReaderAccountsTest {

    private static final String ISSUER = "https://issuer.test";
    private static final String GOOGLE = "https://accounts.google.com";
    /** A provider that is nobody's stand-in for Google. */
    private static final SsoSettings REALM = new SsoSettings("id", "s", ISSUER, "Realm");
    /** One that leads to Google, as {@code accounts} does. */
    private static final SsoSettings VIA_GOOGLE = new SsoSettings("id", "s", ISSUER, "Google", "google");
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";

    private final List<String> created = new ArrayList<>();
    private final List<String> weblogIds = new ArrayList<>();
    private String sub;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        sub = "sub-" + UUID.randomUUID();
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        for (String id : weblogIds) {
            TestUtils.teardownWeblog(id);
        }
        for (String name : created) {
            TestUtils.teardownUser(name);
        }
        TestUtils.endSession(true);
    }

    private ReaderClaims claims(String email, String name) {
        return new ReaderClaims(ISSUER, sub, email, true, name, null);
    }

    private ReaderAccounts.SignIn signIn(ReaderAccounts accounts, ReaderClaims c) throws Exception {
        ReaderAccounts.SignIn s = accounts.signIn(c);
        if (s.created()) {
            created.add(s.user().getUserName());
        }
        return s;
    }

    @Test
    void firstSignInCreatesAReaderAndTheSecondReusesIt() throws Exception {
        ReaderAccounts accounts = accounts();
        ReaderClaims c = claims("ada@example.com", "Ada Lovelace");
        ReaderAccounts.SignIn first = signIn(accounts, c);
        TestUtils.endSession(true);
        assertTrue(first.created());
        assertTrue(first.user().getUserName().matches("reader-[a-z0-9]{10}"));
        assertEquals("Ada Lovelace", first.user().getScreenName());
        assertEquals("Ada Lovelace", first.user().getFullName());
        assertEquals(User.SSO_PASSWORD_MARKER, first.user().getPassword());
        assertEquals(List.of("reader"), first.roles());
        long before = TestUtils.weblogger().getUserManager().getUserCount();
        ReaderAccounts.SignIn second = signIn(accounts, c);
        assertFalse(second.created());
        assertEquals(first.user().getUserName(), second.user().getUserName());
        assertEquals(before, TestUtils.weblogger().getUserManager().getUserCount());
    }

    @Test
    void aLocalAccountWithTheSameEmailIsNotAdopted() throws Exception {
        String email = "shared-" + UUID.randomUUID() + "@example.com";
        UserManager mgr = TestUtils.weblogger().getUserManager();
        User local = TestUtils.setupUser("local" + System.nanoTime());
        created.add(local.getUserName());
        local.setEmailAddress(email);
        mgr.saveUser(local);
        TestUtils.endSession(true);
        String passwordBefore = mgr.getUserByUserName(local.getUserName()).getPassword();
        List<String> rolesBefore = mgr.getRoles(mgr.getUserByUserName(local.getUserName()));

        ReaderAccounts.SignIn s = signIn(accounts(), claims(email, "Local"));
        TestUtils.endSession(true);

        assertTrue(s.created());
        assertFalse(local.getUserName().equals(s.user().getUserName()));
        User after = mgr.getUserByUserName(local.getUserName());
        assertEquals(passwordBefore, after.getPassword());
        assertEquals(rolesBefore, mgr.getRoles(after));
        assertFalse(after.isSsoBound());
    }

    @Test
    void aDisabledBoundAccountIsRefusedAndNotReplaced() throws Exception {
        ReaderAccounts accounts = accounts();
        ReaderClaims c = claims("d@example.com", "D");
        ReaderAccounts.SignIn first = signIn(accounts, c);
        TestUtils.endSession(true);
        UserManager mgr = TestUtils.weblogger().getUserManager();
        User u = mgr.getUserBySsoIdentity(ISSUER, sub);
        u.setEnabled(Boolean.FALSE);
        mgr.saveUser(u);
        TestUtils.endSession(true);
        long before = mgr.getUserCount();

        assertThrows(ReaderSignInRefused.class, () -> accounts.signIn(c));
        TestUtils.endSession(false);
        assertEquals(before, mgr.getUserCount());
        assertEquals(first.user().getUserName(), mgr.getUserBySsoIdentity(ISSUER, sub).getUserName());
    }

    /** Spec 2026-10-13, section 2: SSO never signs in as an agent. */
    @Test
    void aBoundAccountThatIsAnAgentIsRefused() throws Exception {
        ReaderAccounts accounts = accounts();
        ReaderClaims c = claims("agent-sso@example.com", "A");
        signIn(accounts, c);
        TestUtils.endSession(true);
        UserManager mgr = TestUtils.weblogger().getUserManager();
        User bound = mgr.getUserBySsoIdentity(ISSUER, sub);
        bound.setKind(User.Kind.AGENT);
        mgr.saveUser(bound);
        TestUtils.endSession(true);

        assertThrows(ReaderSignInRefused.class, () -> accounts.signIn(c));
    }

    @Test
    void laterSignInRefreshesEmailButKeepsAnEditedScreenName() throws Exception {
        ReaderAccounts accounts = accounts();
        signIn(accounts, claims("old@example.com", "Orig"));
        TestUtils.endSession(true);
        UserManager mgr = TestUtils.weblogger().getUserManager();
        User u = mgr.getUserBySsoIdentity(ISSUER, sub);
        u.setScreenName("Edited");
        mgr.saveUser(u);
        TestUtils.endSession(true);

        signIn(accounts, claims("new@example.com", "Orig"));
        TestUtils.endSession(true);

        User after = mgr.getUserBySsoIdentity(ISSUER, sub);
        assertEquals("new@example.com", after.getEmailAddress());
        assertEquals("Edited", after.getScreenName());
    }

    @Test
    void aUsernameCollisionIsRedrawn() throws Exception {
        User existing = bound("reader-aaaaaaaaaa", "other-" + UUID.randomUUID());
        UserManager mgr = TestUtils.weblogger().getUserManager();
        mgr.addReader(existing);
        created.add(existing.getUserName());
        TestUtils.endSession(true);

        RandomGenerator fixed = sequence("aaaaaaaaaa", "bbbbbbbbbb");
        ReaderAccounts.SignIn s = signIn(new ReaderAccounts(TestUtils.weblogger(), store(), REALM, fixed),
                claims("x@example.com", "X"));
        assertEquals("reader-bbbbbbbbbb", s.user().getUserName());
    }

    @Test
    void aConcurrentFirstSignInEndsWithOneAccount() throws Exception {
        ReaderAccounts.SignIn winner = signIn(accounts(),
                claims("w@example.com", "W"));
        TestUtils.endSession(true);

        UserManager realUsers = TestUtils.weblogger().getUserManager();
        UserManager users = Mockito.spy(realUsers);
        Mockito.doReturn(null).doCallRealMethod().when(users).getUserBySsoIdentity(ISSUER, sub);
        Weblogger spied = Mockito.spy(TestUtils.weblogger());
        Mockito.doReturn(users).when(spied).getUserManager();

        ReaderAccounts.SignIn loser = accounts(spied).signIn(claims("w@example.com", "W"));
        assertEquals(winner.user().getUserName(), loser.user().getUserName());
        assertFalse(loser.created());
    }

    // ------------------------------------------------------------- several identities (spec 2026-12-22)

    @Test
    void aKnownIdentitySignsInItsAccount() throws Exception {
        User local = localAccount("known@example.com");
        store().add(local.getId(), ISSUER, sub);
        TestUtils.endSession(true);

        ReaderAccounts.SignIn s = signIn(accounts(), claims("known@example.com", "K"));

        assertFalse(s.created());
        assertEquals(local.getUserName(), s.user().getUserName());
    }

    @Test
    void aReaderFromBeforeTheMoveIsFoundByGoogleSub() throws Exception {
        String google = "g-" + UUID.randomUUID();
        User before = bound("reader-" + google.substring(2, 12), google);
        before.setSsoIssuer(GOOGLE);
        TestUtils.weblogger().getUserManager().addReader(before);
        created.add(before.getUserName());
        TestUtils.endSession(true);

        ReaderAccounts.SignIn s = signIn(accounts(), moved("new-address@example.com", google));
        TestUtils.endSession(true);

        assertFalse(s.created());
        assertEquals(before.getUserName(), s.user().getUserName());
        assertEquals(Set.of(new SsoIdentity(GOOGLE, google), new SsoIdentity(ISSUER, sub)),
                Set.copyOf(store().of(before.getId())));
        assertEquals("new-address@example.com",
                TestUtils.weblogger().getUserManager().getUserByUserName(before.getUserName()).getEmailAddress());
    }

    @Test
    void aNewReaderGetsBothRowsAndTheGooglePairInTheColumns() throws Exception {
        String google = "g-" + UUID.randomUUID();

        ReaderAccounts.SignIn s = signIn(accounts(), moved("both@example.com", google));
        TestUtils.endSession(true);

        assertTrue(s.created());
        assertEquals(GOOGLE, s.user().getSsoIssuer());
        assertEquals(google, s.user().getSsoSubject());
        assertEquals(Set.of(new SsoIdentity(GOOGLE, google), new SsoIdentity(ISSUER, sub)),
                Set.copyOf(store().of(s.user().getId())));
    }

    @Test
    void aNewReaderWithNoGoogleSubHasTheTokensOwnPair() throws Exception {
        ReaderAccounts.SignIn s = signIn(accounts(), claims("own@example.com", "O"));
        TestUtils.endSession(true);

        assertEquals(ISSUER, s.user().getSsoIssuer());
        assertEquals(sub, s.user().getSsoSubject());
        assertEquals(List.of(new SsoIdentity(ISSUER, sub)), store().of(s.user().getId()));
    }

    /**
     * Behind a realm that leads to Google everybody has a Google id. Without it an existing reader cannot be
     * told from a new one, and would get a second account.
     */
    @Test
    void whereEverybodyHasAGoogleIdNobodyNewIsMadeWithoutOne() throws Exception {
        long before = TestUtils.weblogger().getUserManager().getUserCount();
        ReaderAccounts accounts = new ReaderAccounts(TestUtils.weblogger(), store(), VIA_GOOGLE);

        ReaderSignInRefused refusal = assertThrows(ReaderSignInRefused.class,
                () -> accounts.signIn(claims("lost@example.com", "L")));
        TestUtils.endSession(true);

        assertEquals("no Google id", refusal.reason());
        assertEquals(before, TestUtils.weblogger().getUserManager().getUserCount());
        assertTrue(signIn(accounts, moved("lost@example.com", "g-" + UUID.randomUUID())).created(), "with one, as before");
        TestUtils.endSession(true);
        assertFalse(signIn(accounts, claims("lost@example.com", "L")).created(), "known by its own pair by now");
    }

    /** Characterisation: what SessionRights asks of a password account's session, with Google as the provider. */
    @Test
    void aPasswordAccountSignedInThroughGoogleHoldsThatIdentityFromThenOn() throws Exception {
        String google = "g-" + UUID.randomUUID();
        User local = localAccount("mine@example.com");
        local.setSsoIssuer(GOOGLE);
        local.setSsoSubject(google);
        TestUtils.weblogger().getUserManager().saveUser(local);
        TestUtils.endSession(true);

        ReaderClaims claims = ReaderClaims.from(GOOGLE, google,
                java.util.Map.of("email", "mine@example.com", "email_verified", true));
        ReaderAccounts accounts = new ReaderAccounts(TestUtils.weblogger(), store(), new SsoSettings("id", "s", "", ""));
        assertEquals(local.getUserName(), signIn(accounts, claims).user().getUserName());
        TestUtils.endSession(true);

        assertTrue(TestUtils.weblogger().getUserManager().ssoIdentityConnectedAt(local, GOOGLE, google).isPresent());
    }

    /** Google's own subject is the Google id, whatever else is configured. */
    @Test
    void googleItselfStillMakesNewReaders() throws Exception {
        for (String hint : List.of("", "google")) {
            SsoSettings google = new SsoSettings("id", "s", "", "", hint);
            ReaderClaims c = ReaderClaims.from(GOOGLE, "g-" + UUID.randomUUID(),
                    java.util.Map.of("email", "new@example.com", "email_verified", true));
            assertTrue(signIn(new ReaderAccounts(TestUtils.weblogger(), store(), google), c).created(), hint);
            TestUtils.endSession(true);
        }
    }

    @Test
    void anEmailMatchingAPasswordAccountTouchesNothing() throws Exception {
        String email = "local-" + UUID.randomUUID() + "@example.com";
        User local = localAccount(email);
        String passwordBefore = local.getPassword();

        ReaderAccounts.SignIn s = signIn(accounts(), moved(email, "g-" + UUID.randomUUID()));
        TestUtils.endSession(true);

        assertTrue(s.created());
        User after = TestUtils.weblogger().getUserManager().getUserByUserName(local.getUserName());
        assertEquals(passwordBefore, after.getPassword());
        assertEquals(email, after.getEmailAddress());
        assertFalse(after.isSsoBound());
        assertEquals(List.of(), store().of(after.getId()));
    }

    /** A password account's address receives its password reset, so a provider cannot move it. */
    @Test
    void aPasswordAccountsEmailIsNeverRefreshed() throws Exception {
        User local = localAccount("mine@example.com");
        store().add(local.getId(), ISSUER, sub);
        TestUtils.endSession(true);

        signIn(accounts(), claims("theirs@example.com", "T"));
        TestUtils.endSession(true);

        assertEquals("mine@example.com",
                TestUtils.weblogger().getUserManager().getUserByUserName(local.getUserName()).getEmailAddress());
    }

    @Test
    void aDisabledAccountFoundByGoogleSubIsRefusedAndGainsNoRow() throws Exception {
        assertRefusedByGoogleSub(account -> account.setEnabled(Boolean.FALSE));
    }

    @Test
    void anAgentAccountFoundByGoogleSubIsRefusedAndGainsNoRow() throws Exception {
        assertRefusedByGoogleSub(account -> account.setKind(User.Kind.AGENT));
    }

    private void assertRefusedByGoogleSub(Consumer<User> change) throws Exception {
        String google = "g-" + UUID.randomUUID();
        User local = localAccount("refused@example.com");
        change.accept(local);
        TestUtils.weblogger().getUserManager().saveUser(local);
        store().add(local.getId(), GOOGLE, google);
        TestUtils.endSession(true);
        long before = TestUtils.weblogger().getUserManager().getUserCount();

        assertThrows(ReaderSignInRefused.class, () -> accounts().signIn(moved("refused@example.com", google)));
        TestUtils.endSession(true);

        assertEquals(List.of(new SsoIdentity(GOOGLE, google)), store().of(local.getId()));
        assertEquals(before, TestUtils.weblogger().getUserManager().getUserCount());
    }

    /** Both pass the lookup before either writes: the database decides, and the loser reads the winner. */
    @Test
    void twoFirstSignInsAtOnceMakeOneAccount() throws Exception {
        ReaderClaims c = moved("race@example.com", "g-" + UUID.randomUUID());
        CyclicBarrier bothMissed = new CyclicBarrier(2);
        UserManager users = Mockito.spy(TestUtils.weblogger().getUserManager());
        Mockito.doAnswer(call -> {
            bothMissed.await(30, TimeUnit.SECONDS);
            return call.callRealMethod();
        }).when(users).addReader(Mockito.any());
        Weblogger spied = Mockito.spy(TestUtils.weblogger());
        Mockito.doReturn(users).when(spied).getUserManager();
        TestUtils.endSession(true);
        ReaderAccounts accounts = accounts(spied);
        Callable<ReaderAccounts.SignIn> first = () -> {
            try {
                return accounts.signIn(c);
            } finally {
                spied.release();
            }
        };

        List<ReaderAccounts.SignIn> both = new ArrayList<>();
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            for (Future<ReaderAccounts.SignIn> done : threads.invokeAll(List.of(first, first), 60, TimeUnit.SECONDS)) {
                both.add(done.get());
            }
        }

        both.stream().filter(ReaderAccounts.SignIn::created).forEach(s -> created.add(s.user().getUserName()));
        assertEquals(1, both.stream().filter(ReaderAccounts.SignIn::created).count());
        assertEquals(both.get(0).user().getId(), both.get(1).user().getId());
        assertEquals(2, store().of(both.get(0).user().getId()).size());
    }

    @Test
    void aMissingNameStillSignsIn() throws Exception {
        ReaderAccounts.SignIn s = signIn(accounts(), claims("noname.reader@example.com", null));

        assertEquals("noname.reader", s.user().getScreenName());
    }

    // ------------------------------------------------- an account the previous release made (columns, no row)

    @Test
    void anAccountWithColumnsOnlySignsInAndGainsItsRow() throws Exception {
        User old = columnsOnly(ISSUER, sub);

        ReaderAccounts.SignIn s = signIn(accounts(), claims(old.getEmailAddress(), "Old"));
        TestUtils.endSession(true);

        assertFalse(s.created());
        assertEquals(old.getUserName(), s.user().getUserName());
        assertEquals(List.of(new SsoIdentity(ISSUER, sub)), store().of(old.getId()));
    }

    @Test
    void anAccountWithColumnsOnlyIsFoundByGoogleSubAndGainsBothRows() throws Exception {
        String google = "g-" + UUID.randomUUID();
        User old = columnsOnly(GOOGLE, google);

        ReaderAccounts.SignIn s = signIn(accounts(), moved(old.getEmailAddress(), google));
        TestUtils.endSession(true);

        assertFalse(s.created());
        assertEquals(old.getUserName(), s.user().getUserName());
        assertEquals(Set.of(new SsoIdentity(GOOGLE, google), new SsoIdentity(ISSUER, sub)),
                Set.copyOf(store().of(old.getId())));
    }

    @Test
    void aDisabledAccountWithColumnsOnlyIsRefusedAndGainsNoRow() throws Exception {
        User old = columnsOnly(ISSUER, sub);
        old.setEnabled(Boolean.FALSE);
        TestUtils.weblogger().getUserManager().saveUser(old);
        TestUtils.endSession(true);

        assertThrows(ReaderSignInRefused.class, () -> accounts().signIn(claims("off@example.com", "Off")));
        TestUtils.endSession(true);

        assertEquals(List.of(), store().of(old.getId()));
    }

    // ------------------------------------------------- the Google row, for going back to Google (criterion 5)

    @Test
    void anAccountFoundByItsOwnPairGainsTheGoogleRow() throws Exception {
        String google = "g-" + UUID.randomUUID();
        ReaderAccounts.SignIn first = signIn(accounts(), claims("late@example.com", "Late"));
        TestUtils.endSession(true);

        signIn(accounts(), moved("late@example.com", google));
        TestUtils.endSession(true);

        assertEquals(Set.of(new SsoIdentity(GOOGLE, google), new SsoIdentity(ISSUER, sub)),
                Set.copyOf(store().of(first.user().getId())));
    }

    @Test
    void aGooglePairAnotherAccountHoldsByRowIsLeftAlone() throws Exception {
        String google = "g-" + UUID.randomUUID();
        User other = localAccount("holder@example.com");
        store().add(other.getId(), GOOGLE, google);
        TestUtils.endSession(true);

        assertGooglePairLeftAlone(google, other, List.of(new SsoIdentity(GOOGLE, google)));
    }

    @Test
    void aGooglePairAnotherAccountHoldsInItsColumnsIsLeftAlone() throws Exception {
        String google = "g-" + UUID.randomUUID();
        User other = columnsOnly(GOOGLE, google);

        assertGooglePairLeftAlone(google, other, List.of());
    }

    private void assertGooglePairLeftAlone(String google, User other, List<SsoIdentity> othersRows)
            throws Exception {
        ReaderAccounts.SignIn first = signIn(accounts(), claims("mine@example.com", "Mine"));
        TestUtils.endSession(true);

        ReaderAccounts.SignIn again = signIn(accounts(), moved("mine@example.com", google));
        TestUtils.endSession(true);

        assertEquals(first.user().getUserName(), again.user().getUserName());
        assertEquals(List.of(new SsoIdentity(ISSUER, sub)), store().of(first.user().getId()));
        assertEquals(othersRows, store().of(other.getId()));
    }

    /** A sign-in's account as the release before V070 wrote it: the columns, and no identity row. */
    private User columnsOnly(String issuer, String subject) throws Exception {
        User old = bound("reader-" + UUID.randomUUID().toString().substring(0, 10), subject);
        old.setSsoIssuer(issuer);
        TestUtils.weblogger().getUserManager().addReader(old);
        created.add(old.getUserName());
        store().remove(old.getId(), issuer);
        TestUtils.endSession(true);
        return TestUtils.weblogger().getUserManager().getUserByUserName(old.getUserName());
    }

    /** Claims as the accounts realm sends them: its own subject, Google's in {@code google_sub}. */
    private ReaderClaims moved(String email, String googleSubject) {
        return new ReaderClaims(ISSUER, sub, email, true, "Moved", googleSubject);
    }

    private User localAccount(String email) throws Exception {
        User local = TestUtils.setupUser("local" + System.nanoTime());
        created.add(local.getUserName());
        local.setEmailAddress(email);
        TestUtils.weblogger().getUserManager().saveUser(local);
        TestUtils.endSession(true);
        return TestUtils.weblogger().getUserManager().getUserByUserName(local.getUserName());
    }

    private static SsoIdentityStore store() throws Exception {
        return new SsoIdentityStore(TestUtils.persistenceStrategy());
    }

    private static ReaderAccounts accounts() throws Exception {
        return accounts(TestUtils.weblogger());
    }

    private static ReaderAccounts accounts(Weblogger weblogger) throws Exception {
        return new ReaderAccounts(weblogger, store(), REALM);
    }

    /** Characterisation: a failed create that no other sign-in explains is reported, not swallowed. */
    @Test
    void aStoreFailureThatIsNoRaceIsReported() throws Exception {
        WebloggerException down = new WebloggerException("down");
        UserManager users = Mockito.spy(TestUtils.weblogger().getUserManager());
        Mockito.doThrow(down).when(users).addReader(Mockito.any());
        Weblogger spied = Mockito.spy(TestUtils.weblogger());
        Mockito.doReturn(users).when(spied).getUserManager();

        assertSame(down, assertThrows(WebloggerException.class,
                () -> accounts(spied).signIn(claims("down@example.com", "D"))));
    }

    // ------------------------------------------------------------- the display name (ruling R8)

    /**
     * The account page's rule applies at first sign-in too: a provider's name
     * claim that is a weblog member's screen name would let a reader pass as
     * the author from their very first comment.
     */
    @Test
    void aClaimNameThatIsAMembersNameFallsBackToTheEmailLocalPart() throws Exception {
        String ownerName = member("Owner " + sub.substring(4, 12));

        ReaderAccounts.SignIn s = signIn(accounts(),
                claims("ann.reader@example.com", ownerName.toUpperCase(java.util.Locale.ROOT)));

        assertEquals("ann.reader", s.user().getScreenName());
        assertEquals("ann.reader", s.user().getFullName());
    }

    @Test
    void whenTheEmailLocalPartIsTakenTooTheReaderIsCalledReader() throws Exception {
        String local = "taken" + sub.substring(4, 12);
        member(local);

        ReaderAccounts.SignIn s = signIn(accounts(),
                claims(local + "@example.com", local));

        assertEquals("Reader", s.user().getScreenName());
    }

    @Test
    void whenEvenReaderIsTakenTheGeneratedUserNameIsTheName() throws Exception {
        String local = "taken" + sub.substring(4, 12);
        member(local);
        member("Reader");

        ReaderAccounts.SignIn s = signIn(accounts(),
                claims(local + "@example.com", local));

        assertEquals(s.user().getUserName(), s.user().getScreenName());
    }

    /** The review's input, at sign-up: stored, this claim is the owner's exact name. */
    @Test
    void aClaimNameIsJudgedAsItWouldBeStored() throws Exception {
        String ownerName = member("Owner " + sub.substring(4, 12));
        Boolean sanitizing = HTMLSanitizer.xssEnabled;
        ReaderAccounts.SignIn s;
        try {
            HTMLSanitizer.xssEnabled = Boolean.TRUE;
            s = signIn(accounts(),
                    claims("ann.reader@example.com", "<i>" + ownerName + "&lt;b&gt;&lt;/b&gt;</i>"));
        } finally {
            HTMLSanitizer.xssEnabled = sanitizing;
        }

        assertEquals("ann.reader", s.user().getScreenName());
    }

    @Test
    void aClaimNameThatStoresEmptyFallsBack() throws Exception {
        Boolean sanitizing = HTMLSanitizer.xssEnabled;
        ReaderAccounts.SignIn s;
        try {
            HTMLSanitizer.xssEnabled = Boolean.TRUE;
            s = signIn(accounts(),
                    claims("ann.reader@example.com", "<i>&lt;b&gt;&lt;/b&gt;</i>"));
        } finally {
            HTMLSanitizer.xssEnabled = sanitizing;
        }

        assertEquals("ann.reader", s.user().getScreenName());
    }

    @Test
    void aLongClaimNameIsCutToFiftyCodePoints() throws Exception {
        String sixty = "Ann " + "x".repeat(56);

        ReaderAccounts.SignIn s = signIn(accounts(),
                claims("ann.reader@example.com", sixty));

        assertEquals(sixty.substring(0, 50), s.user().getScreenName());
    }

    @Test
    void refusedClaimsCreateNothing() throws Exception {
        long before = TestUtils.weblogger().getUserManager().getUserCount();
        ReaderAccounts accounts = accounts();
        assertThrows(ReaderSignInRefused.class,
                () -> accounts.signIn(new ReaderClaims(ISSUER, sub, "u@example.com", false, "U", null)));
        assertEquals(before, TestUtils.weblogger().getUserManager().getUserCount());
    }

    /** A password account holding a weblog, renamed to {@code screenName}; returns the name. */
    private String member(String screenName) throws Exception {
        User owner = TestUtils.setupUser("ram" + UUID.randomUUID().toString().substring(0, 8));
        created.add(owner.getUserName());
        owner.setScreenName(screenName);
        TestUtils.weblogger().getUserManager().saveUser(owner);
        TestUtils.endSession(true);
        Weblog blog = TestUtils.setupWeblog("ram" + UUID.randomUUID().toString().substring(0, 8),
                TestUtils.getManagedUser(owner));
        weblogIds.add(blog.getId());
        TestUtils.endSession(true);
        return screenName;
    }

    private static User bound(String userName, String subject) {
        User u = new User();
        u.setUserName(userName);
        u.setScreenName("Reader");
        u.setFullName("Reader");
        u.setEmailAddress(userName + "@example.com");
        u.setPassword(User.SSO_PASSWORD_MARKER);
        u.setDateCreated(new Date());
        u.setEnabled(Boolean.TRUE);
        u.setSsoIssuer(ISSUER);
        u.setSsoSubject(subject);
        return u;
    }

    /** A generator whose nextInt(36) walks the alphabet indices of the given strings. */
    private static RandomGenerator sequence(String... draws) {
        List<Integer> indices = new ArrayList<>();
        for (String draw : draws) {
            draw.chars().forEach(ch -> indices.add(ALPHABET.indexOf(ch)));
        }
        return new RandomGenerator() {
            private int next;

            @Override
            public long nextLong() {
                throw new UnsupportedOperationException();
            }

            @Override
            public int nextInt(int bound) {
                return indices.get(next++);
            }
        };
    }
}
