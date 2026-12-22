package com.wikantik.pressroom.business.sso;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.jpa.JPAPersistenceStrategy;
import com.wikantik.pressroom.business.reader.ReaderStateService;
import com.wikantik.pressroom.business.reader.ReaderStateServiceAccess;
import com.wikantik.pressroom.business.sso.SsoIdentityStore.SsoIdentity;
import com.wikantik.pressroom.pojos.ReaderComment;
import com.wikantik.pressroom.pojos.ReaderComment.Status;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPermission;
import com.wikantik.pressroom.util.GenericThrottle;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** DB-backed: a reader account merged into a password account, all of it or none. */
class ReaderMergeTest {

    private static final String GOOGLE = "https://accounts.google.com";
    private static final String ACCOUNTS = "https://accounts.test";

    private static final String EARLY = "2026-01-01 00:00:00+00";
    private static final String LATE = "2026-02-02 00:00:00+00";

    private final List<String> userNames = new ArrayList<>();
    private final List<String> weblogIds = new ArrayList<>();
    private String id;
    private User main;
    private User reader;
    private Weblog blog;
    private WeblogEntry both;
    private WeblogEntry readersOnly;
    private SsoIdentityStore identities;
    private ReaderStateService state;
    private ReaderMerge merge;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        id = UUID.randomUUID().toString().substring(0, 8);
        main = TestUtils.setupUser("main" + id);
        userNames.add(main.getUserName());
        reader = newReader("reader-" + id, "g-" + id);
        blog = TestUtils.setupWeblog("merge" + id, main);
        weblogIds.add(blog.getId());
        both = TestUtils.setupWeblogEntry("both" + id, blog, main);
        readersOnly = TestUtils.setupWeblogEntry("readers" + id, blog, main);
        identities = new SsoIdentityStore(strategy());
        state = ReaderStateServiceAccess.service(TestUtils.weblogger(), ReaderMergeTest::strategy,
                new GenericThrottle(1000, 60_000, 100), () -> null);
        merge = merge(identities);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        for (String weblogId : weblogIds) {
            TestUtils.teardownWeblog(weblogId);
        }
        for (String name : userNames) {
            if (users().getUserByUserName(name, null) != null) {
                TestUtils.teardownUser(name);
            }
        }
        TestUtils.endSession(true);
    }

    // ------------------------------------------------------------------ what moves

    @Test
    void mergeMovesEverythingOnce() throws Exception {
        String published = comment(reader, both, Status.PUBLISHED);
        String hidden = comment(reader, readersOnly, Status.HIDDEN);
        for (User who : List.of(main, reader)) {
            row("save", who, "entry_id", both.getId(), who == main ? LATE : EARLY);
            row("follow", who, "weblog_id", blog.getId(), EARLY);
            row("read", who, "entry_id", both.getId(), who == main ? EARLY : LATE);
        }
        row("save", reader, "entry_id", readersOnly.getId(), EARLY);
        row("read", reader, "entry_id", readersOnly.getId(), EARLY);
        identities.add(reader.getId(), ACCOUNTS, "a-" + id);
        TestUtils.endSession(true);
        // In the shared cache with the reader as its author, as a page that showed it leaves it.
        assertEquals(reader.getId(), commentNow(published).getAuthor().getId());
        TestUtils.endSession(false);

        List<Weblog> shown = merged();

        assertEquals(List.of(blog.getId()), shown.stream().map(Weblog::getId).toList(), "whose pages name the author");
        assertNull(users().getUserByUserName(reader.getUserName(), null), "the reader account is gone");
        assertEquals(0L, count("userrole", "username", reader.getUserName()), "and its role, kept by name");
        assertEquals("Test User Screen Name", commentNow(published).getAuthor().getScreenName());
        assertEquals(main.getId(), commentNow(hidden).getAuthor().getId(), "whatever its status");
        assertEquals(Status.HIDDEN, commentNow(hidden).getStatus());
        assertEquals(Set.of(both.getId(), readersOnly.getId()), held("save", "entry_id", main));
        assertEquals(Set.of(blog.getId()), held("follow", "weblog_id", main));
        assertEquals(Set.of(both.getId(), readersOnly.getId()), held("read", "entry_id", main));
        assertEquals(1L, number("SELECT count(*) FROM pressroom_reader_read WHERE user_id = ?1 AND entry_id = '"
                + both.getId() + "' AND read_at = '" + LATE + "'", main.getId()), "the later of the two reads");
        assertEquals(List.of(new SsoIdentity(GOOGLE, "g-" + id), new SsoIdentity(ACCOUNTS, "a-" + id)),
                identities.of(main.getId()));
        assertEquals(main.getId(), users().getUserBySsoIdentity(GOOGLE, "g-" + id).getId());
        User now = users().getUser(main.getId());
        assertNull(now.getSsoSubject(), "still a password account");
        assertEquals(TestUtils.TEST_PASSWORD_HASH, now.getPassword());
    }

    /** One a release before the identity table made: its only record is the pair of columns, gone with the row. */
    @Test
    void anIdentityKeptInTheColumnsAloneMovesToo() throws Exception {
        identities.remove(reader.getId(), GOOGLE);
        TestUtils.endSession(true);

        merged();

        assertEquals(List.of(new SsoIdentity(GOOGLE, "g-" + id)), identities.of(main.getId()));
    }

    @Test
    void theHistoryKeepsItsNewestFiveHundred() throws Exception {
        execute("INSERT INTO weblogentry SELECT (jsonb_populate_record(e, jsonb_build_object("
                + "'id', 'bulk' || n || '-' || ?1, 'anchor', 'bulk' || n || '-' || ?2))).*"
                + " FROM weblogentry e, generate_series(1, 510) n WHERE e.id = ?3", id, id, both.getId());
        execute("INSERT INTO pressroom_reader_read (user_id, entry_id, read_at)"
                + " SELECT CASE WHEN n % 2 = 0 THEN ?1 ELSE ?2 END, 'bulk' || n || '-' || ?3,"
                + " timestamptz '2026-01-01' + n * interval '1 minute' FROM generate_series(1, 510) n",
                main.getId(), reader.getId(), id);
        TestUtils.endSession(true);

        merged();

        Set<String> kept = held("read", "entry_id", main);
        assertEquals(500, kept.size());
        assertTrue(kept.contains("bulk11-" + id) && !kept.contains("bulk10-" + id), "the oldest ten went");
    }

    /** The main account has said it keeps none; the reader's goes with the reader account. */
    @Test
    void anAccountThatKeepsNoHistoryIsGivenNone() throws Exception {
        row("read", reader, "entry_id", both.getId(), EARLY);
        row("save", reader, "entry_id", both.getId(), EARLY);
        settings(main, true, false);
        settings(reader, true, true);

        merged();

        assertEquals(Set.of(), held("read", "entry_id", main));
        assertEquals(0L, count("pressroom_reader_read", "user_id", reader.getId()));
        assertEquals(Set.of(both.getId()), held("save", "entry_id", main), "the rest moves all the same");
        assertFalse(managed(main).isKeepHistory());
    }

    /** Having asked for no reply mail counts for the one account there is now, whichever of the two asked. */
    @ParameterizedTest
    @CsvSource({"true, false, false", "false, true, false", "true, true, true", "false, false, false"})
    void anOptOutOfReplyMailSurvives(boolean mainWants, boolean readerWants, boolean after) throws Exception {
        settings(main, mainWants, true);
        settings(reader, readerWants, true);

        merged();

        assertEquals(after, managed(main).isNotifyReplies());
    }

    // ------------------------------------------------------------------ what is refused

    @ParameterizedTest
    @ValueSource(strings = {"role", "membership", "entry", "password", "password-and-columns", "disabled",
            "agent", "weblog", "revision", "page-revision", "tag", "media", "token", "issued-token"})
    void aReaderWhoWritesIsNotMerged(String trace) throws Exception {
        comment(reader, both, Status.PUBLISHED);
        row("save", reader, "entry_id", both.getId(), EARLY);
        leave(trace);
        TestUtils.endSession(true);
        List<String> before = everything();

        assertThrows(MergeRefused.class, this::merged);
        TestUtils.endSession(true);

        assertEquals(before, everything(), "committed all the same, it has changed nothing");
        clean(trace);
    }

    private void leave(String trace) throws Exception {
        String name = reader.getUserName();
        switch (trace) {
            case "role" -> users().grantRole("editor", managed(reader));
            case "membership" -> users().grantWeblogPermission(TestUtils.getManagedWebsite(blog), managed(reader),
                    List.of(WeblogPermission.EDIT_DRAFT));
            case "entry" -> execute("UPDATE weblogentry SET creator = ?1 WHERE id = ?2", name, both.getId());
            case "password" -> execute("UPDATE pressroom_user SET sso_issuer = NULL, sso_subject = NULL,"
                    + " passphrase = ?1 WHERE id = ?2", TestUtils.TEST_PASSWORD_HASH, reader.getId());
            case "password-and-columns" -> execute("UPDATE pressroom_user SET passphrase = ?1 WHERE id = ?2",
                    TestUtils.TEST_PASSWORD_HASH, reader.getId());
            case "disabled" -> execute("UPDATE pressroom_user SET isenabled = false WHERE id = ?1", reader.getId());
            case "agent" -> execute("UPDATE pressroom_user SET kind = 'AGENT' WHERE id = ?1", reader.getId());
            case "weblog" -> execute("UPDATE weblog SET creator = ?1 WHERE id = ?2", name, blog.getId());
            case "revision" -> execute("INSERT INTO weblogentry_revision (id, entryid, created, creator)"
                    + " VALUES (?1, ?2, now(), ?3)", "rev-" + id, both.getId(), name);
            case "page-revision" -> {
                execute("INSERT INTO pressroom_weblogpage (id, weblogid, slug, title, created, updated)"
                        + " VALUES (?1, ?2, 'about', 'About', now(), now())", "page-" + id, blog.getId());
                execute("INSERT INTO pressroom_weblogpage_revision (id, pageid, created, creator)"
                        + " VALUES (?1, ?2, now(), ?3)", "prev-" + id, "page-" + id, name);
            }
            case "tag" -> execute("INSERT INTO pressroom_weblogentrytag (id, entryid, websiteid, creator, name, time)"
                    + " VALUES (?1, ?2, ?3, ?4, 'merge', now())", "tag-" + id, both.getId(), blog.getId(), name);
            case "media" -> {
                String file = TestUtils.setupImageMediaFile(TestUtils.getManagedWebsite(blog), "m.jpg").getId();
                execute("UPDATE pressroom_mediafile SET creator = ?1 WHERE id = ?2", name, file);
            }
            case "token" -> token(reader, "");
            case "issued-token" -> token(main, reader.getId());
            default -> throw new IllegalArgumentException(trace);
        }
    }

    private void token(User holder, String issuer) throws Exception {
        execute("INSERT INTO pressroom_api_token (id, userid, label, token_sha256, scope_role, created, issued_by)"
                + " VALUES (?1, ?2, 'merge', ?3, 'READ', now(), NULLIF(?4, ''))", "tok-" + id, holder.getId(),
                "sha-" + id, issuer);
    }

    private void clean(String trace) throws Exception {
        if (trace.endsWith("token")) {
            execute("DELETE FROM pressroom_api_token WHERE id = ?1", "tok-" + id);
        }
        execute("UPDATE pressroom_user SET kind = 'PERSON' WHERE id = ?1", reader.getId());
        TestUtils.endSession(true);
    }

    // ------------------------------------------------------------------ all or nothing

    @Test
    void aFailureHalfWayChangesNothing() throws Exception {
        comment(reader, both, Status.PUBLISHED);
        row("save", reader, "entry_id", both.getId(), EARLY);
        row("follow", reader, "weblog_id", blog.getId(), EARLY);
        row("read", reader, "entry_id", both.getId(), EARLY);
        TestUtils.endSession(true);
        List<String> before = everything();
        SsoIdentityStore broken = new SsoIdentityStore(strategy()) {
            @Override
            public void moveAll(String fromUserId, String toUserId) throws WebloggerException {
                super.moveAll(fromUserId, toUserId);
                throw new WebloggerException("half way");
            }
        };

        assertThrows(WebloggerException.class, () -> merge(broken).merge(managed(reader), managed(main)));
        TestUtils.endSession(false);

        assertEquals(before, everything());
        assertNotNull(users().getUserByUserName(reader.getUserName()));
    }

    @Test
    void anAccountGoneMeanwhileIsAFailure() throws Exception {
        User read = managed(reader);
        elsewhere(() -> {
            TestUtils.teardownUser(reader.getUserName());
            return null;
        }).get(20, TimeUnit.SECONDS);

        assertThrows(WebloggerException.class, () -> merge.merge(read, managed(main)));
        TestUtils.endSession(false);

        assertEquals(List.of(), identities.of(main.getId()));
    }

    /** What cannot be checked has not been found harmless. */
    @Test
    void aStoreThatCannotAnswerIsAFailure() throws Exception {
        JPAPersistenceStrategy down = mock(JPAPersistenceStrategy.class);
        when(down.getNativeQuery(anyString())).thenThrow(new PersistenceException("down"));
        ReaderMerge unchecked = new ReaderMerge(TestUtils.weblogger(), () -> down, identities, state);

        assertThrows(WebloggerException.class, () -> unchecked.merge(managed(reader), managed(main)));
    }

    /** Rather than go on with what was read before the lock. */
    @Test
    void anAccountThatCannotBeReadAgainUnderTheLockIsAFailure() throws Exception {
        JPAPersistenceStrategy failing = mock(JPAPersistenceStrategy.class);
        EntityManager entities = mock(EntityManager.class);
        Query found = mock(Query.class);
        when(failing.getNativeQuery(anyString())).thenReturn(found);
        when(found.setParameter(anyInt(), any())).thenReturn(found);
        when(found.getResultList()).thenReturn(List.of("id"));
        when(failing.getEntityManager(true)).thenReturn(entities);
        doThrow(new PersistenceException("down")).when(entities).refresh(any());

        assertThrows(WebloggerException.class, () -> new SsoIdentityStore(failing).lockAccounts(managed(main)));
    }

    // ------------------------------------------------------------------ while the reader is still at it

    @Test
    void whatTheReaderWasJustSavingIsWaitedForAndMoves() throws Exception {
        row("save", reader, "entry_id", both.getId(), EARLY);
        String comment = comment(reader, both, Status.PUBLISHED, false);
        // Writes the comment, which is only pending until now, and commits nothing.
        assertEquals(1L, count("pressroom_reader_comment", "author_id", reader.getId()));

        Future<List<Weblog>> merging = elsewhere(() -> {
            List<Weblog> shown = merged();
            TestUtils.endSession(false);
            return shown;
        });
        assertThrows(TimeoutException.class, () -> merging.get(700, TimeUnit.MILLISECONDS), "it waits");
        TestUtils.endSession(true);

        assertEquals(1, merging.get(20, TimeUnit.SECONDS).size());
        assertEquals(Set.of(both.getId()), held("save", "entry_id", main));
        assertEquals(main.getId(), commentNow(comment).getAuthor().getId());
    }

    @Test
    void whatTheReaderDoesDuringTheMergeLeavesNothingBehind() throws Exception {
        merge.merge(managed(reader), managed(main));

        Future<?> saving = elsewhere(() -> {
            try {
                state.save(managed(reader), TestUtils.getManagedWeblogEntry(both));
                return null;
            } finally {
                TestUtils.endSession(false);
            }
        });
        Future<?> commenting = elsewhere(() -> {
            try {
                return comment(reader, both, Status.PENDING);
            } finally {
                TestUtils.endSession(false);
            }
        });
        assertThrows(TimeoutException.class, () -> saving.get(700, TimeUnit.MILLISECONDS), "it waits");
        TestUtils.endSession(true);

        for (Future<?> late : List.of(saving, commenting)) {
            assertInstanceOf(WebloggerException.class,
                    assertThrows(ExecutionException.class, () -> late.get(20, TimeUnit.SECONDS)).getCause());
        }
        assertNull(users().getUserByUserName(reader.getUserName(), null), "nor is the account made again");
        assertEquals(0L, count("pressroom_reader_save", "user_id", reader.getId()));
        assertEquals(0L, count("pressroom_reader_comment", "author_id", reader.getId()));
    }

    /** Kept by name, with no foreign key to stop it: it would be the next account's of that name. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void nothingIsGrantedToAnAccountBeingRemoved(boolean role) throws Exception {
        merge.merge(managed(reader), managed(main));

        Future<?> granting = elsewhere(() -> {
            try {
                grant(role);
                TestUtils.weblogger().flush();
                return null;
            } finally {
                TestUtils.endSession(false);
            }
        });
        assertThrows(TimeoutException.class, () -> granting.get(700, TimeUnit.MILLISECONDS), "it waits");
        TestUtils.endSession(true);

        assertInstanceOf(WebloggerException.class,
                assertThrows(ExecutionException.class, () -> granting.get(20, TimeUnit.SECONDS)).getCause());
        assertNothingIsHeldByName();
    }

    /** The other order, for any removal: one that a grant is ahead of waits, and takes it along. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aRemovalTakesAlongWhatWasBeingGranted(boolean role) throws Exception {
        grant(role);

        Future<?> removing = elsewhere(() -> {
            try {
                users().removeUser(managed(reader));
                TestUtils.weblogger().flush();
                return null;
            } finally {
                TestUtils.endSession(false);
            }
        });
        assertThrows(TimeoutException.class, () -> removing.get(700, TimeUnit.MILLISECONDS), "it waits");
        TestUtils.endSession(true);
        removing.get(20, TimeUnit.SECONDS);

        assertNull(users().getUserByUserName(reader.getUserName(), null));
        assertNothingIsHeldByName();
    }

    private void grant(boolean role) throws Exception {
        if (role) {
            users().grantRole("editor", managed(reader));
        } else {
            users().grantWeblogPermission(TestUtils.getManagedWebsite(blog), managed(reader),
                    List.of(WeblogPermission.EDIT_DRAFT));
        }
    }

    private void assertNothingIsHeldByName() {
        assertEquals(0L, count("userrole", "username", reader.getUserName()));
        assertEquals(0L, count("pressroom_permission", "username", reader.getUserName()));
    }

    // ------------------------------------------------------------------ every reference to an account

    /**
     * Every column that says whose something is, and what a merge does about it. A new one fails here until
     * it is decided: a foreign key would delete its rows with the reader account, and a name would dangle.
     */
    @Test
    void everyColumnThatNamesAnAccountHasBeenDecided() throws Exception {
        Set<String> decided = new TreeSet<>(Set.of(
                // moved
                "pressroom_reader_comment.author_id", "pressroom_reader_save.user_id",
                "pressroom_reader_follow.user_id", "pressroom_reader_read.user_id", "pressroom_sso_identity.user_id",
                // refused on
                "pressroom_permission.username", "weblog.creator", "weblogentry.creator",
                "weblogentry_revision.creator", "pressroom_weblogpage_revision.creator",
                "pressroom_weblogentrytag.creator", "pressroom_mediafile.creator", "pressroom_api_token.userid",
                "pressroom_api_token.issued_by",
                // refused on for any role but reader, whose row goes with the account
                "userrole.username",
                // gone with the account: its own name, and links to set a password it cannot have
                "pressroom_user.username", "pressroom_user_token.userid",
                // no code writes or reads the table
                "pressroom_audit_log.user_id"));

        Set<String> found = new TreeSet<>();
        for (Object row : strategy().getNativeQuery("SELECT table_name || '.' || column_name"
                + " FROM information_schema.columns c JOIN information_schema.tables t USING (table_schema, table_name)"
                + " WHERE table_schema = 'public' AND table_type = 'BASE TABLE'"
                + " AND column_name ~ '(user|author_id|creator|issued_by|owner_id|member|actor|_by$)'").getResultList()) {
            found.add((String) row);
        }
        for (Object row : strategy().getNativeQuery("SELECT CAST(k.conrelid AS regclass) || '.' || a.attname"
                + " FROM pg_constraint k JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = ANY (k.conkey)"
                + " WHERE k.contype = 'f' AND k.confrelid = CAST('pressroom_user' AS regclass)").getResultList()) {
            assertTrue(found.contains((String) row), row + " is a foreign key the names above miss");
        }
        assertEquals(decided, found);
    }

    // ------------------------------------------------------------------ fixtures

    private static JPAPersistenceStrategy strategy() {
        return TestUtils.persistenceStrategy();
    }

    private ReaderMerge merge(SsoIdentityStore store) {
        return new ReaderMerge(TestUtils.weblogger(), ReaderMergeTest::strategy, store, state);
    }

    private static UserManager users() {
        return TestUtils.weblogger().getUserManager();
    }

    private static User managed(User user) throws Exception {
        return users().getUser(user.getId());
    }

    /** Merges and commits. */
    private List<Weblog> merged() throws Exception {
        List<Weblog> shown = merge.merge(managed(reader), managed(main));
        TestUtils.endSession(true);
        return shown;
    }

    private static <T> Future<T> elsewhere(Callable<T> work) {
        FutureTask<T> task = new FutureTask<>(work);
        Thread.ofPlatform().daemon().start(task);
        return task;
    }

    private User newReader(String name, String googleId) throws Exception {
        User user = new User();
        user.setUserName(name);
        user.setScreenName("Ann Reader");
        user.setFullName("Ann Reader");
        user.setEmailAddress(name + "@mail.example");
        user.setPassword(User.SSO_PASSWORD_MARKER);
        user.setDateCreated(new Date());
        user.setEnabled(Boolean.TRUE);
        user.setSsoIssuer(GOOGLE);
        user.setSsoSubject(googleId);
        users().addReader(user);
        TestUtils.endSession(true);
        userNames.add(name);
        return user;
    }

    private static String comment(User author, WeblogEntry entry, Status status) throws Exception {
        return comment(author, entry, status, true);
    }

    private static String comment(User author, WeblogEntry entry, Status status, boolean commit) throws Exception {
        ReaderComment c = new ReaderComment();
        c.setEntry(TestUtils.getManagedWeblogEntry(entry));
        c.setAuthor(managed(author));
        c.setBody("Lovely.");
        c.setStatus(status);
        c.setCreated(new Date());
        c.setStatusChanged(new Date());
        TestUtils.weblogger().getCommentManager().saveComment(c);
        if (commit) {
            TestUtils.weblogger().flush();
        }
        return c.getId();
    }

    private static ReaderComment commentNow(String commentId) throws Exception {
        return TestUtils.weblogger().getCommentManager().getComment(commentId);
    }

    private static void row(String kind, User who, String column, String what, String at) throws Exception {
        execute("INSERT INTO pressroom_reader_" + kind + " (user_id, " + column + ", "
                + ("read".equals(kind) ? "read_at" : "created") + ") VALUES (?1, ?2, CAST(?3 AS timestamptz))",
                who.getId(), what, at);
    }

    private static void settings(User who, boolean notifyReplies, boolean keepHistory) throws Exception {
        User user = managed(who);
        user.setNotifyReplies(notifyReplies);
        user.setKeepHistory(keepHistory);
        users().saveUser(user);
        TestUtils.endSession(true);
    }

    private static void execute(String sql, Object... values) throws Exception {
        with(sql, values).executeUpdate();
    }

    private static Query with(String sql, Object... values) {
        Query q = strategy().getNativeQuery(sql);
        for (int i = 0; i < values.length; i++) {
            q.setParameter(i + 1, values[i]);
        }
        return q;
    }

    private static long number(String sql, Object... values) {
        return ((Number) with(sql, values).getSingleResult()).longValue();
    }

    private static long count(String table, String column, String value) {
        return number("SELECT count(*) FROM " + table + " WHERE " + column + " = ?1", value);
    }

    private static Set<String> held(String kind, String column, User who) {
        Set<String> held = new TreeSet<>();
        for (Object row : with("SELECT " + column + " FROM pressroom_reader_" + kind + " WHERE user_id = ?1",
                who.getId()).getResultList()) {
            held.add((String) row);
        }
        return held;
    }

    /** Every row a merge could touch, as text. */
    private static List<String> everything() {
        List<String> rows = new ArrayList<>();
        for (String table : List.of("pressroom_user", "userrole", "pressroom_permission", "pressroom_reader_comment",
                "pressroom_reader_save", "pressroom_reader_follow", "pressroom_reader_read", "pressroom_sso_identity",
                "pressroom_api_token", "weblog", "weblogentry")) {
            for (Object row : strategy().getNativeQuery("SELECT CAST(to_jsonb(t) AS text) FROM " + table
                    + " t ORDER BY 1").getResultList()) {
                rows.add(table + " " + row);
            }
        }
        return rows;
    }
}
