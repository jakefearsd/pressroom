/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.  For additional information regarding
 * copyright in this work, please see the NOTICE file in the top level
 * directory of this distribution.
 */
package com.wikantik.pressroom.business.comments;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import javax.xml.parsers.DocumentBuilderFactory;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.CommentManager;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.ReaderComment;
import com.wikantik.pressroom.pojos.ReaderComment.Status;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.pojos.WeblogPermission;
import com.wikantik.pressroom.ui.core.security.sso.SsoLogCapture;
import com.wikantik.pressroom.util.GenericThrottle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every posting, trust and moderation rule, against the database: spec
 * criteria 4-13 and 18 at the service level, 31 for the log, and Review
 * Focus 1 and 5.
 */
class CommentServiceTest {

    private static final String ISSUER = "https://issuer.test/comments";
    private static final String BODY = "A thoughtful comment.";
    private static final String THREE_LINKS = "see http://a.example https://b.example HTTP://c.example";

    private final List<String> userNames = new ArrayList<>();
    private User owner;
    private User reader;
    private Weblog a;
    private Weblog b;
    private WeblogEntry ea;
    private WeblogEntry ea2;
    private WeblogEntry eb;
    private CommentNotifier notifier;
    private CommentService service;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        owner = TestUtils.setupUser("csowner");
        userNames.add(owner.getUserName());
        reader = newReader("reader-csreader1", "csreader1@example.com");
        a = TestUtils.setupWeblog("csbloga", owner);
        b = TestUtils.setupWeblog("csblogb", owner);
        TestUtils.endSession(true);
        setCommentsEnabled(a, true);
        setCommentsEnabled(b, true);
        ea = TestUtils.setupWeblogEntry("csea", TestUtils.getManagedWebsite(a), TestUtils.getManagedUser(owner));
        ea2 = TestUtils.setupWeblogEntry("csea2", TestUtils.getManagedWebsite(a), TestUtils.getManagedUser(owner));
        eb = TestUtils.setupWeblogEntry("cseb", TestUtils.getManagedWebsite(b), TestUtils.getManagedUser(owner));
        TestUtils.endSession(true);
        notifier = Mockito.spy(new MailCommentNotifier(TestUtils.weblogger(), new UnsubscribeTokens(TestUtils.weblogger())));
        service = new CommentService(TestUtils.weblogger(), notifier, unlimited(), unlimited());
    }

    @AfterEach
    void tearDown() throws Exception {
        // Comments go with their entries (DB cascade), then the weblogs and users.
        TestUtils.teardownWeblog(a.getId());
        TestUtils.teardownWeblog(b.getId());
        for (String name : userNames) {
            TestUtils.teardownUser(name);
        }
        TestUtils.endSession(true);
    }

    // ------------------------------------------------------------- criteria 4-8

    @Test
    void aReadersFirstCommentIsHeld() throws Exception {
        CommentOutcome out = post(reader, ea, BODY);

        assertTrue(out.ok());
        ReaderComment c = fetch(out.comment());
        assertEquals(Status.PENDING, c.getStatus());
        assertFalse(c.isAuthorIsOwner());
        assertEquals(BODY, c.getBody());
        assertEquals(reader.getId(), c.getAuthor().getId());
        assertEquals(ea.getId(), c.getEntry().getId());
        assertNull(c.getReplyTo());
        assertNotNull(c.getCreated());
        assertEquals(c.getCreated(), c.getStatusChanged());
    }

    @Test
    void afterApprovalTheNextIsPublishedButNotOnAnotherWeblog() throws Exception {
        ReaderComment first = post(reader, ea, BODY).comment();
        setStatus(first, Status.PUBLISHED);

        assertEquals(Status.PUBLISHED, post(reader, ea2, BODY).comment().getStatus(),
                "trusted on this weblog, on any of its entries");
        assertEquals(Status.PENDING, post(reader, eb, BODY).comment().getStatus(),
                "trust is earned per weblog");
    }

    @Test
    void threeLinksAreHeldEvenWhenTrusted() throws Exception {
        trust(reader, ea);

        assertEquals(Status.PENDING, post(reader, ea, THREE_LINKS).comment().getStatus());
        assertEquals(Status.PUBLISHED, post(reader, ea, "http://a.example https://b.example").comment().getStatus());
    }

    @Test
    void hidingOneSendsTheReaderBackToHeld() throws Exception {
        ReaderComment first = trust(reader, ea);
        assertEquals(Status.PUBLISHED, post(reader, ea, BODY).comment().getStatus());

        setStatus(first, Status.HIDDEN);

        assertEquals(Status.PENDING, post(reader, ea, BODY).comment().getStatus());
    }

    @Test
    void ownerCommentsAndRepliesArePublishedAndMarked() throws Exception {
        ReaderComment own = post(owner, ea, THREE_LINKS).comment();
        assertEquals(Status.PUBLISHED, fetch(own).getStatus(), "an owner is never held, links or not");
        assertTrue(fetch(own).isAuthorIsOwner());

        ReaderComment parent = trust(reader, ea);
        CommentOutcome viaPost = post(owner, ea.getId(), "Thanks", parent.getId());
        assertTrue(viaPost.ok());
        ReaderComment reply = fetch(viaPost.comment());
        assertEquals(Status.PUBLISHED, reply.getStatus());
        assertTrue(reply.isAuthorIsOwner());
        assertEquals(parent.getId(), reply.getReplyTo().getId());

        ReaderComment second = post(reader, ea, BODY).comment();
        CommentOutcome viaReply = service.reply(TestUtils.getManagedUser(owner), fetch(second), THREE_LINKS);
        TestUtils.endSession(true);
        assertTrue(viaReply.ok());
        ReaderComment reply2 = fetch(viaReply.comment());
        assertEquals(Status.PUBLISHED, reply2.getStatus());
        assertTrue(reply2.isAuthorIsOwner());
        assertEquals(second.getId(), reply2.getReplyTo().getId());

        List<ReaderComment> page = mgr().getPublishedForEntry(TestUtils.getManagedWeblogEntry(ea));
        assertEquals(Set.of(own.getId(), parent.getId(), second.getId()),
                page.stream().map(ReaderComment::getId).collect(Collectors.toSet()),
                "the replies sit under their parents, not in the list");
        ReaderComment shownParent = page.stream().filter(c -> c.getId().equals(parent.getId())).findFirst().get();
        assertEquals(reply.getId(), shownParent.getReply().getId());
        assertFalse(shownParent.isAuthorIsOwner(), "a reader's comment carries no badge");
    }

    // ------------------------------------------------------------- criteria 9-13

    @Test
    void badRepliesAreRefused() throws Exception {
        ReaderComment parent = trust(reader, ea);
        ReaderComment held = post(reader, ea, THREE_LINKS).comment();
        ReaderComment onOtherEntry = post(owner, ea2, BODY).comment();
        long before = countOn(a);

        assertSame(CommentRefusal.BAD_REPLY, post(reader, ea.getId(), "me too", parent.getId()).refusal(),
                "a non-owner reply");
        assertSame(CommentRefusal.BAD_REPLY,
                service.reply(TestUtils.getManagedUser(reader), fetch(parent), "me too").refusal(),
                "a non-owner reply, through reply()");
        assertSame(CommentRefusal.BAD_REPLY, post(owner, ea.getId(), "reply", held.getId()).refusal(),
                "a reply to a PENDING comment");
        assertSame(CommentRefusal.BAD_REPLY, post(owner, ea.getId(), "reply", onOtherEntry.getId()).refusal(),
                "a reply to another entry's comment");
        assertSame(CommentRefusal.BAD_REPLY, post(owner, ea.getId(), "reply", "no-such-comment").refusal(),
                "a reply to nothing");
        assertSame(CommentRefusal.NOT_FOUND, service.reply(TestUtils.getManagedUser(owner), null, "reply").refusal());
        TestUtils.endSession(true);
        assertEquals(before, countOn(a), "a refused reply stores nothing");

        ReaderComment reply = post(owner, ea.getId(), "reply", parent.getId()).comment();
        assertNotNull(reply, "the first reply is fine");

        assertSame(CommentRefusal.BAD_REPLY, post(owner, ea.getId(), "reply", reply.getId()).refusal(),
                "a reply to a reply");
        assertSame(CommentRefusal.BAD_REPLY, post(owner, ea.getId(), "again", parent.getId()).refusal(),
                "a second reply to the same comment");
        assertSame(CommentRefusal.BAD_REPLY,
                service.reply(TestUtils.getManagedUser(owner), fetch(parent), "again").refusal(),
                "a second reply, through reply()");
        TestUtils.endSession(true);

        // One reply per comment, ever: a hidden reply still counts, even after a
        // render (the reply stays on the parent, in whatever status it has).
        setStatus(reply, Status.HIDDEN);
        assertEquals(Status.HIDDEN,
                mgr().getPublishedForEntry(TestUtils.getManagedWeblogEntry(ea)).get(0).getReply().getStatus());
        TestUtils.endSession(true);
        assertSame(CommentRefusal.BAD_REPLY, post(owner, ea.getId(), "again", parent.getId()).refusal(),
                "a second reply while the first is hidden");
        assertEquals(before + 1, countOn(a));
    }

    /**
     * A render re-reads a parent with only its PUBLISHED reply, so a cached
     * parent can stop knowing about a hidden one. Deleting the parent must
     * still take the reply, in the database and in the cache.
     */
    @Test
    void deletingACommentTakesItsHiddenReplyEvenAfterARender() throws Exception {
        ReaderComment parent = trust(reader, ea);
        ReaderComment reply = service.reply(TestUtils.getManagedUser(owner), fetch(parent), "Thanks").comment();
        TestUtils.endSession(true);
        setStatus(reply, Status.HIDDEN);
        mgr().getPublishedForEntry(TestUtils.getManagedWeblogEntry(ea));
        TestUtils.endSession(true);

        delete(parent);

        assertNull(mgr().getComment(parent.getId()));
        assertNull(mgr().getComment(reply.getId()), "no reply is left behind");
        assertEquals(0, countOn(a));
    }

    @Test
    void bodyLimits() throws Exception {
        for (String empty : new String[] {null, "", "   \n\t "}) {
            assertSame(CommentRefusal.EMPTY_BODY, post(reader, ea, empty).refusal(), String.valueOf(empty));
        }
        assertSame(CommentRefusal.BODY_TOO_LONG, post(reader, ea, "x".repeat(CommentRules.MAX_BODY + 1)).refusal());
        ReaderComment mine = post(owner, ea, BODY).comment();
        assertSame(CommentRefusal.EMPTY_BODY,
                service.reply(TestUtils.getManagedUser(owner), fetch(mine), " ").refusal());
        assertSame(CommentRefusal.BODY_TOO_LONG, service.reply(TestUtils.getManagedUser(owner), fetch(mine),
                "x".repeat(CommentRules.MAX_BODY + 1)).refusal());
        TestUtils.endSession(true);
        assertEquals(1, countOn(a), "nothing but the owner's own comment");

        CommentOutcome longest = post(reader, ea, "  " + "x".repeat(CommentRules.MAX_BODY) + "\n");
        assertTrue(longest.ok());
        assertEquals("x".repeat(CommentRules.MAX_BODY), fetch(longest.comment()).getBody(), "stored trimmed");
    }

    /** An unlisted (inactive) blog is still readable, so its entries take comments. */
    @Test
    void anEntryOfAnUnlistedBlogTakesAComment() throws Exception {
        setActive(a, false);
        try {
            assertNull(post(reader, ea, BODY).refusal());
            assertNull(service.whyNot(reader, TestUtils.getManagedWeblogEntry(ea)));
            assertEquals(1, countOn(a));
        } finally {
            setActive(a, true);
        }
    }

    /** A hidden blog answers 404 on every page, so a comment on its entry is NOT_FOUND too. */
    @Test
    void anEntryOfAHiddenBlogIsNotFoundAndStoresNothing() throws Exception {
        setVisible(a, false);
        try {
            assertSame(CommentRefusal.NOT_FOUND, post(reader, ea, BODY).refusal());
            assertSame(CommentRefusal.NOT_FOUND, service.whyNot(reader, TestUtils.getManagedWeblogEntry(ea)));
            assertEquals(0, countOn(a));
        } finally {
            setVisible(a, true);
        }
    }

    @Test
    void notFoundClosedOffAndCustomDomainAreRefusedAndStoreNothing() throws Exception {
        Weblog wa = TestUtils.getManagedWebsite(a);
        User o = TestUtils.getManagedUser(owner);
        WeblogEntry draft = TestUtils.setupWeblogEntry("csdraft", wa, o, PubStatus.DRAFT);
        WeblogEntry scheduled = TestUtils.setupWeblogEntry("csscheduled", wa, o, PubStatus.SCHEDULED);
        WeblogEntry pending = TestUtils.setupWeblogEntry("cspending", wa, o, PubStatus.PENDING);
        WeblogEntry trashed = TestUtils.setupWeblogEntry("cstrashed", wa, o);
        TestUtils.endSession(true);
        TestUtils.weblogger().getWeblogEntryManager().trashWeblogEntry(TestUtils.getManagedWeblogEntry(trashed));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);

        for (WeblogEntry e : List.of(draft, scheduled, pending, trashed)) {
            assertSame(CommentRefusal.NOT_FOUND, post(reader, e, BODY).refusal(), e.getAnchor());
            assertSame(CommentRefusal.NOT_FOUND, post(owner, e, BODY).refusal(), e.getAnchor() + " (owner)");
        }
        assertSame(CommentRefusal.NOT_FOUND, post(reader, "no-such-entry", BODY, null).refusal());
        assertSame(CommentRefusal.NOT_FOUND, post(reader, null, BODY, null).refusal());
        assertSame(CommentRefusal.NOT_FOUND, service.whyNot(reader, null));

        setCommentsClosed(ea, true);
        assertSame(CommentRefusal.CLOSED, post(reader, ea, BODY).refusal());
        assertSame(CommentRefusal.CLOSED, post(owner, ea, BODY).refusal(), "closed is closed for owners too");
        assertSame(CommentRefusal.CLOSED, service.whyNot(reader, TestUtils.getManagedWeblogEntry(ea)));

        setCommentsEnabled(b, false);
        assertSame(CommentRefusal.COMMENTS_OFF, post(reader, eb, BODY).refusal());
        assertSame(CommentRefusal.COMMENTS_OFF, service.whyNot(reader, TestUtils.getManagedWeblogEntry(eb)));

        setCustomDomain(a, "comments.example.test");
        assertSame(CommentRefusal.CUSTOM_DOMAIN, post(reader, ea2, BODY).refusal());
        assertSame(CommentRefusal.CUSTOM_DOMAIN, service.whyNot(reader, TestUtils.getManagedWeblogEntry(ea2)));

        // The order of the checks: the entry, then comments on, then the domain, then closed.
        assertSame(CommentRefusal.CUSTOM_DOMAIN, post(reader, ea, BODY).refusal(), "custom domain before closed");
        setCommentsEnabled(a, false);
        assertSame(CommentRefusal.COMMENTS_OFF, post(reader, ea, BODY).refusal(), "comments off before the rest");
        assertSame(CommentRefusal.NOT_FOUND, post(reader, draft, BODY).refusal(), "an unpublished entry first");

        assertEquals(0, countOn(a));
        assertEquals(0, countOn(b));
        Mockito.verifyNoInteractions(notifier);
    }

    @Test
    void disabledAndPermissionlessAccountsAreRefused() throws Exception {
        assertSame(CommentRefusal.NOT_SIGNED_IN, service.whyNot(null, TestUtils.getManagedWeblogEntry(ea)));
        assertSame(CommentRefusal.NOT_SIGNED_IN, post(null, ea, BODY).refusal());
        assertNull(service.whyNot(reader, TestUtils.getManagedWeblogEntry(ea)), "a reader may post");

        // The session holds the account as it was at sign-in; it is disabled since.
        User inSession = reader;
        UserManager users = TestUtils.weblogger().getUserManager();
        User current = users.getUserByUserName(reader.getUserName(), null);
        current.setEnabled(Boolean.FALSE);
        users.saveUser(current);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        assertEquals(Boolean.TRUE, inSession.getEnabled(), "fixture: the session's copy still says enabled");
        assertSame(CommentRefusal.DISABLED, service.whyNot(inSession, TestUtils.getManagedWeblogEntry(ea)));
        assertSame(CommentRefusal.DISABLED, post(inSession, ea, BODY).refusal());
        assertSame(CommentRefusal.DISABLED, post(inSession, ea, "").refusal(), "disabled before the body");
        assertSame(CommentRefusal.DISABLED, service.reply(inSession, null, BODY).refusal(), "replies re-read too");
        assertSame(CommentRefusal.NOT_SIGNED_IN, service.reply(null, null, BODY).refusal());

        User gone = new User();
        gone.setUserName("reader-csnoaccount");
        assertSame(CommentRefusal.DISABLED, post(gone, ea, BODY).refusal(), "an account that no longer exists");
        assertFalse(deleteOwn(gone, "any-comment"));
        assertSame(CommentRefusal.DISABLED, post(new User(), ea, BODY).refusal(), "an account with no name");
        assertFalse(service.isOwner(null, TestUtils.getManagedWebsite(a)));

        User roleless = newReader("reader-csroleless", "csroleless@example.com");
        users.revokeRole("reader", TestUtils.getManagedUser(roleless));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        assertSame(CommentRefusal.NO_PERMISSION, service.whyNot(roleless, TestUtils.getManagedWeblogEntry(ea)));
        assertSame(CommentRefusal.NO_PERMISSION, post(roleless, ea, BODY).refusal());
        assertSame(CommentRefusal.NO_PERMISSION, post(roleless, "no-such-entry", BODY, null).refusal(),
                "permission before the entry");

        assertEquals(0, countOn(a));
    }

    @Test
    void theSixthIn10MinutesAndThe31stInADayAreRateLimited() throws Exception {
        CommentService limited = new CommentService(TestUtils.weblogger(), new MailCommentNotifier(TestUtils.weblogger(), new UnsubscribeTokens(TestUtils.weblogger())));

        for (int i = 0; i < 6; i++) {
            assertSame(CommentRefusal.EMPTY_BODY, post(limited, reader, ea, " ").refusal());
        }
        for (int i = 1; i <= 5; i++) {
            assertTrue(post(limited, reader, ea, BODY + " " + i).ok(), "comment " + i + ", refusals never count");
        }
        assertSame(CommentRefusal.RATE_LIMITED, post(limited, reader, ea, BODY).refusal(), "the sixth");
        assertEquals(5, countOn(a));

        // Owners count too, replies included.
        ReaderComment parent = null;
        for (int i = 1; i <= 4; i++) {
            parent = post(limited, owner, ea2, BODY + " " + i).comment();
        }
        assertTrue(limited.reply(TestUtils.getManagedUser(owner), fetch(parent), "a reply is the fifth").ok());
        TestUtils.endSession(true);
        assertSame(CommentRefusal.RATE_LIMITED, post(limited, owner, ea2, BODY).refusal());
        assertEquals(10, countOn(a));

        // The day, with the ten-minute window out of the way.
        CommentService daily = new CommentService(TestUtils.weblogger(), new MailCommentNotifier(TestUtils.weblogger(), new UnsubscribeTokens(TestUtils.weblogger())),
                unlimited(), CommentService.dailyThrottle(CommentLimits.fromConfig()));
        for (int i = 1; i <= 30; i++) {
            assertTrue(post(daily, reader, eb, BODY + " " + i).ok(), "comment " + i);
        }
        assertSame(CommentRefusal.RATE_LIMITED, post(daily, reader, eb, BODY).refusal(), "the 31st");
        assertEquals(30, countOn(b));
    }

    /**
     * M11 (ruling R9): the limits are configuration. The defaults above come from
     * pressroom.properties; a configured limit, here two in the window, is honoured
     * the same way, as allowed counts: the third is refused.
     */
    @Test
    void aConfiguredRateLimitIsHonoured() throws Exception {
        assertEquals(CommentLimits.DEFAULTS, CommentLimits.fromConfig(), "pressroom.properties holds the defaults");
        assertEquals(new CommentLimits(5, 600, 30), CommentLimits.DEFAULTS);

        CommentService two = new CommentService(TestUtils.weblogger(), new MailCommentNotifier(TestUtils.weblogger(), new UnsubscribeTokens(TestUtils.weblogger())),
                new CommentLimits(2, 600, 30));
        assertTrue(post(two, reader, ea, BODY + " 1").ok());
        assertTrue(post(two, reader, ea, BODY + " 2").ok());
        assertSame(CommentRefusal.RATE_LIMITED, post(two, reader, ea, BODY + " 3").refusal(), "the third");
        assertEquals(2, countOn(a));

        CommentService daily = new CommentService(TestUtils.weblogger(), new MailCommentNotifier(TestUtils.weblogger(), new UnsubscribeTokens(TestUtils.weblogger())),
                new CommentLimits(1000, 600, 1));
        assertTrue(post(daily, reader, eb, BODY).ok());
        assertSame(CommentRefusal.RATE_LIMITED, post(daily, reader, eb, BODY + " again").refusal(), "a day of one");
    }

    // ------------------------------------------------------------- criterion 18

    @Test
    void publishedChangesExpireTheWeblogPendingDoesNot() throws Exception {
        ReaderComment held = keeps("storing a held comment", () -> post(reader, ea, BODY).comment());
        expires("approving it", () -> setStatus(held, Status.PUBLISHED));
        Date approved = fetch(held).getStatusChanged();
        Thread.sleep(5);
        keeps("approving it again", () -> setStatus(held, Status.PUBLISHED));
        assertEquals(approved, fetch(held).getStatusChanged(), "a move to the same status is no move");
        ReaderComment reply = expires("an owner's reply", () -> {
            CommentOutcome out = service.reply(TestUtils.getManagedUser(owner), fetch(held), "Thanks");
            TestUtils.endSession(true);
            return out.comment();
        });
        expires("deleting the reply", () -> delete(reply));
        expires("a reply through post", () -> post(owner, ea.getId(), "Thanks", held.getId()).comment());
        expires("hiding a published comment", () -> setStatus(held, Status.HIDDEN));
        keeps("hidden back to held", () -> setStatus(held, Status.PENDING));
        keeps("deleting a held comment", () -> delete(held));
        ReaderComment own = expires("an owner's comment", () -> post(owner, ea, BODY).comment());
        expires("deleting a published comment", () -> delete(own));
        ReaderComment hidden = keeps("another held comment", () -> post(reader, ea, BODY).comment());
        keeps("held to hidden", () -> setStatus(hidden, Status.HIDDEN));
        keeps("deleting a hidden comment", () -> delete(hidden));
    }

    // ------------------------------------------------------------- an owner's limited session

    /**
     * An owner whose session carries a reader's rights only: no badge, no reply, and no
     * approval on the strength of comments that were published because they were the owner's.
     */
    @Test
    void anOwnerPostingAsAReaderGetsNoneOfAnOwnersRights() throws Exception {
        ReaderComment asOwner = fetch(post(owner, ea, BODY).comment());
        assertEquals(Status.PUBLISHED, asOwner.getStatus());

        CommentOutcome out = service.postAsReader(owner, ea.getId(), BODY, null);
        TestUtils.endSession(true);

        ReaderComment held = fetch(out.comment());
        assertEquals(Status.PENDING, held.getStatus());
        assertFalse(held.isAuthorIsOwner());

        ReaderComment readers = trust(reader, ea);
        assertEquals(CommentRefusal.BAD_REPLY,
                service.postAsReader(owner, ea.getId(), BODY, readers.getId()).refusal());
    }

    /** A limited member is a reader, no less: a comment approved as a reader's earns publication. */
    @Test
    void aMemberTrustedAsAReaderIsPublishedAsAReaderUntilOneIsHidden() throws Exception {
        ReaderComment first = fetch(service.postAsReader(owner, ea.getId(), BODY, null).comment());
        TestUtils.endSession(true);
        assertEquals(Status.PENDING, fetch(first).getStatus());
        setStatus(first, Status.PUBLISHED);

        ReaderComment second = service.postAsReader(owner, ea.getId(), BODY, null).comment();
        TestUtils.endSession(true);
        assertEquals(Status.PUBLISHED, fetch(second).getStatus());
        assertFalse(fetch(second).isAuthorIsOwner(), "published, but with no badge");

        setStatus(second, Status.HIDDEN);
        ReaderComment third = service.postAsReader(owner, ea.getId(), BODY, null).comment();
        TestUtils.endSession(true);
        assertEquals(Status.PENDING, fetch(third).getStatus());
    }

    /** For anyone who is no owner the two ways of posting are the same, trust included. */
    @Test
    void aTrustedReaderPostingAsAReaderIsPublished() throws Exception {
        trust(reader, ea);

        CommentOutcome out = service.postAsReader(reader, ea.getId(), BODY, null);
        TestUtils.endSession(true);

        assertEquals(Status.PUBLISHED, fetch(out.comment()).getStatus());
    }

    // ------------------------------------------------------------- Review Focus 1 and 5

    @Test
    void anAuthorOfAnotherWeblogIsHeldLikeAReader() throws Exception {
        User stranger = TestUtils.setupUser("csstranger");
        userNames.add(stranger.getUserName());
        TestUtils.endSession(true);
        assertFalse(service.isOwner(stranger, TestUtils.getManagedWebsite(a)));
        assertTrue(service.isOwner(owner, TestUtils.getManagedWebsite(a)));

        ReaderComment first = fetch(post(stranger, ea, BODY).comment());
        assertEquals(Status.PENDING, first.getStatus(), "an account is not an owner here");
        assertFalse(first.isAuthorIsOwner(), "and gets no badge");

        TestUtils.weblogger().getUserManager().grantWeblogPermission(TestUtils.getManagedWebsite(a),
                TestUtils.getManagedUser(stranger), List.of(WeblogPermission.POST));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        assertTrue(service.isOwner(stranger, TestUtils.getManagedWebsite(a)));

        ReaderComment second = fetch(post(stranger, ea, BODY).comment());
        assertEquals(Status.PUBLISHED, second.getStatus());
        assertTrue(second.isAuthorIsOwner());
        assertEquals(Status.PENDING, post(stranger, eb, BODY).comment().getStatus(),
                "still a reader on a weblog it is not a member of");
    }

    @Test
    void commentsOffStillAllowsModeration() throws Exception {
        ReaderComment first = post(reader, ea, BODY).comment();
        ReaderComment second = post(reader, ea, "second").comment();
        setCommentsEnabled(a, false);

        setStatus(first, Status.PUBLISHED);
        assertEquals(Status.PUBLISHED, fetch(first).getStatus());
        CommentOutcome reply = service.reply(TestUtils.getManagedUser(owner), fetch(first), "Thanks");
        TestUtils.endSession(true);
        assertTrue(reply.ok());
        service.delete(fetch(second), null);
        TestUtils.endSession(true);
        assertNull(mgr().getComment(second.getId()), "an unattributed delete (no actor) works too");

        assertSame(CommentRefusal.COMMENTS_OFF, post(reader, ea, BODY).refusal());
        assertSame(CommentRefusal.COMMENTS_OFF, post(owner, ea.getId(), "again", first.getId()).refusal(),
                "the public form stays shut, replies included");
        assertSame(CommentRefusal.COMMENTS_OFF, service.whyNot(reader, TestUtils.getManagedWeblogEntry(ea)));
    }

    @Test
    void heldCommentsCallTheNotifierPublishedOnesDoNot() throws Exception {
        ReaderComment held = post(reader, ea, BODY).comment();
        ArgumentCaptor<ReaderComment> told = ArgumentCaptor.forClass(ReaderComment.class);
        Mockito.verify(notifier).notifyHeld(told.capture());
        assertEquals(held.getId(), told.getValue().getId());

        ReaderComment own = post(owner, ea, BODY).comment();
        service.reply(TestUtils.getManagedUser(owner), fetch(own), "a reply");
        TestUtils.endSession(true);
        setStatus(held, Status.PUBLISHED);
        post(reader, ea, BODY);
        post(reader, ea, "");
        Mockito.verify(notifier, Mockito.times(1)).notifyHeld(Mockito.any());
    }

    /**
     * Part F: every stored reply, from moderation or the API ({@code reply})
     * and from the public form ({@code post} with {@code replyTo}), tells the
     * notifier once, after it commits; a top-level comment and a refused reply
     * tell it nothing.
     */
    @Test
    void storedRepliesTellTheReplyNotifierOnce() throws Exception {
        ReaderComment first = trust(reader, ea);
        ReaderComment second = post(reader, ea, BODY).comment();

        CommentOutcome viaPost = post(owner, ea.getId(), "Thanks", first.getId());
        CommentOutcome refused = post(owner, ea.getId(), "Again", first.getId());
        CommentOutcome viaReply = service.reply(TestUtils.getManagedUser(owner), fetch(second), "Thanks too");
        TestUtils.endSession(true);

        assertTrue(viaPost.ok());
        assertTrue(viaReply.ok());
        assertSame(CommentRefusal.BAD_REPLY, refused.refusal());
        ArgumentCaptor<ReaderComment> told = ArgumentCaptor.forClass(ReaderComment.class);
        Mockito.verify(notifier, Mockito.times(2)).notifyReplied(told.capture());
        assertEquals(List.of(viaPost.comment().getId(), viaReply.comment().getId()),
                told.getAllValues().stream().map(ReaderComment::getId).toList());
        assertEquals(first.getId(), told.getAllValues().get(0).getReplyTo().getId());
        assertNotNull(mgr().getComment(viaReply.comment().getId()), "told after the reply was stored");
    }

    /** A notifier that throws despite its contract does not fail the reply, which is already stored. */
    @Test
    void aReplyStandsWhenTheNotifierThrows() throws Exception {
        CommentNotifier throwing = Mockito.mock(CommentNotifier.class);
        Mockito.doThrow(new IllegalStateException("mail exploded")).when(throwing).notifyReplied(Mockito.any());
        CommentService withThrowing = new CommentService(TestUtils.weblogger(), throwing, unlimited(), unlimited());
        ReaderComment parent = trust(reader, ea);

        CommentOutcome out = withThrowing.reply(TestUtils.getManagedUser(owner), fetch(parent), "Thanks");
        TestUtils.endSession(true);

        assertTrue(out.ok());
        assertEquals(Status.PUBLISHED, fetch(out.comment()).getStatus());
        Mockito.verify(throwing).notifyReplied(Mockito.any());
    }

    /**
     * I2: a reader-deleted tombstone (HIDDEN, body erased) cannot be published by
     * anyone: publishing it would show an empty comment and restore nothing the
     * reader wrote. The rule is the service's, so every surface (the moderation
     * page, the API, MCP) gets the same answer. Anything else moves as asked.
     */
    @Test
    void aTombstoneCannotBePublished() throws Exception {
        ReaderComment c = post(reader, ea, BODY).comment();
        setStatus(c, Status.HIDDEN);
        assertTrue(deleteOwn(reader, c.getId()));
        assertEquals("", fetch(c).getBody(), "fixture: a tombstone");

        boolean moved = keeps("refusing to publish a tombstone",
                () -> service.changeStatus(fetch(c), Status.PUBLISHED, TestUtils.getManagedUser(owner)));
        TestUtils.endSession(true);

        assertFalse(moved, "a tombstone was published");
        assertEquals(Status.HIDDEN, fetch(c).getStatus());

        ReaderComment hidden = post(reader, ea2, BODY).comment();
        setStatus(hidden, Status.HIDDEN);
        assertTrue(service.changeStatus(fetch(hidden), Status.PUBLISHED, TestUtils.getManagedUser(owner)),
                "a hidden comment with its text is published again");
        TestUtils.endSession(true);
        assertEquals(Status.PUBLISHED, fetch(hidden).getStatus());
        assertTrue(service.changeStatus(fetch(hidden), Status.PUBLISHED, TestUtils.getManagedUser(owner)),
                "moving to the status it has is no refusal");
        TestUtils.endSession(true);
    }

    /**
     * M4: the tombstone keeps a reader's distrust alive (R5); an owner needs no
     * trust. An owner deleting their own hidden reply deletes it outright, so the
     * comment's one reply slot is free again; their own hidden top-level comment
     * goes outright too.
     */
    @Test
    void anOwnersOwnHiddenCommentOrReplyIsDeletedNotTombstoned() throws Exception {
        ReaderComment question = trust(reader, ea);
        ReaderComment reply = service.reply(TestUtils.getManagedUser(owner), fetch(question), "Thanks").comment();
        TestUtils.endSession(true);
        setStatus(reply, Status.HIDDEN);

        assertTrue(deleteOwn(owner, reply.getId()));
        assertNull(mgr().getComment(reply.getId()), "an owner's hidden reply is gone, not a tombstone");
        assertNull(fetch(question).getReply(), "the slot is free");
        assertTrue(service.reply(TestUtils.getManagedUser(owner), fetch(question), "Thanks again").ok(),
                "the owner can reply again");
        TestUtils.endSession(true);

        ReaderComment own = post(owner, ea2, BODY).comment();
        setStatus(own, Status.HIDDEN);
        assertTrue(deleteOwn(owner, own.getId()));
        assertNull(mgr().getComment(own.getId()), "an owner's own hidden comment is gone");
    }

    /**
     * M8: a rename outside the account page (Profile, User Admin) expires every
     * weblog that shows the account's published comments; the service does it for
     * them, and one weblog failing does not stop the rest.
     */
    @Test
    void expiringWhereAnAuthorIsShownBumpsEachWeblogWithTheirPublishedComments() throws Exception {
        trust(reader, ea);
        trust(reader, eb);
        Date beforeB = TestUtils.getManagedWebsite(b).getLastModified();

        expires("expiring where the reader is shown",
                () -> service.expireWhereShown(TestUtils.getManagedUser(reader)));
        assertTrue(TestUtils.getManagedWebsite(b).getLastModified().after(beforeB), "and the other weblog");

        User nobody = newReader("reader-csnobody1", "csnobody1@example.com");
        TestUtils.endSession(true);
        keeps("an author with nothing published", () -> service.expireWhereShown(TestUtils.getManagedUser(nobody)));
    }

    @Test
    void aReaderDeletesOnlyTheirOwn() throws Exception {
        ReaderComment mine = trust(reader, ea);
        CommentOutcome reply = service.reply(TestUtils.getManagedUser(owner), fetch(mine), "Thanks");
        TestUtils.endSession(true);
        ReaderComment theirs = post(owner, ea, BODY).comment();

        assertFalse(deleteOwn(reader, theirs.getId()), "not theirs");
        assertFalse(deleteOwn(reader, "no-such-comment"));
        assertFalse(deleteOwn(reader, null));
        assertFalse(deleteOwn(null, mine.getId()));
        assertNotNull(mgr().getComment(theirs.getId()));

        expires("deleting their published comment", () -> deleteOwn(reader, mine.getId()));
        assertNull(mgr().getComment(mine.getId()));
        assertNull(mgr().getComment(reply.comment().getId()), "the reply goes with it");

        ReaderComment later = post(reader, ea, BODY).comment();
        User current = TestUtils.weblogger().getUserManager().getUserByUserName(reader.getUserName(), null);
        current.setEnabled(Boolean.FALSE);
        TestUtils.weblogger().getUserManager().saveUser(current);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        assertFalse(deleteOwn(reader, later.getId()), "a disabled account writes nothing");
        assertNotNull(mgr().getComment(later.getId()));
    }

    // ------------------------------------------------------------- criterion 31

    @Test
    void noLogLineCarriesTheBody() throws Exception {
        String bodyMark = "BODYMARK" + UUID.randomUUID().toString().replace("-", "");
        String emailMark = "EMAILMARK" + UUID.randomUUID().toString().replace("-", "");
        User marked = newReader("reader-csmarked1", emailMark + "@example.com");
        TestUtils.endSession(true);

        List<String> lines;
        String id;
        try (SsoLogCapture capture = SsoLogCapture.everyLogger()) {
            ReaderComment c = post(marked, ea, "Hello " + bodyMark).comment();
            id = c.getId();
            setStatus(c, Status.PUBLISHED);
            service.reply(TestUtils.getManagedUser(owner), fetch(c), "Reply " + bodyMark);
            TestUtils.endSession(true);
            post(marked, ea, bodyMark + "x".repeat(CommentRules.MAX_BODY));
            ReaderComment c2 = post(marked, ea, "Again " + bodyMark).comment();
            deleteOwn(marked, c2.getId());
            delete(c);
            lines = capture.everything();
        }

        assertTrue(lines.stream().anyMatch(l -> l.contains(id)), "the capture saw the comment's own log lines");
        for (String line : lines) {
            assertFalse(line.contains(bodyMark), "a body was logged: " + line);
            assertFalse(line.contains(emailMark), "an email address was logged: " + line);
        }
    }

    /**
     * The comments logger writes at INFO through asyncPressroom, as pressroom.sso does: to pressroom.log and
     * the console both (LogRoutingTest pins the console half).
     */
    @Test
    void theCommentsLoggerWritesToPressroomLog() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document config = factory.newDocumentBuilder().parse(Path.of("src/main/resources/log4j2.xml").toFile());
        NodeList loggers = config.getElementsByTagName("Logger");
        Element comments = null;
        for (int i = 0; i < loggers.getLength(); i++) {
            Element logger = (Element) loggers.item(i);
            if ("pressroom.comments".equals(logger.getAttribute("name"))) {
                comments = logger;
            }
        }
        assertNotNull(comments, "log4j2.xml configures pressroom.comments");
        assertEquals("info", comments.getAttribute("level"));
        assertEquals("false", comments.getAttribute("additivity"));
        Element ref = (Element) comments.getElementsByTagName("AppenderRef").item(0);
        assertEquals("asyncPressroom", ref.getAttribute("ref"));
    }

    // ------------------------------------------------------------- review round 1

    /**
     * I1: two posts from one account at once. The ten-minute window allows one;
     * its check is held open until the second post reaches its own check, so
     * without a per-account lock across check, store and record, both pass.
     */
    @Test
    void aParallelBurstCannotOutrunTheRateLimit() throws Exception {
        CountDownLatch secondArrived = new CountDownLatch(1);
        AtomicInteger checks = new AtomicInteger();
        GenericThrottle oneAllowed = new GenericThrottle(0, 60_000, 1000) {
            @Override
            public boolean isAbusive(String clientId) {
                if (checks.incrementAndGet() == 1) {
                    try {
                        secondArrived.await(2, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                } else {
                    secondArrived.countDown();
                }
                return super.isAbusive(clientId);
            }
        };
        CommentService burst = new CommentService(TestUtils.weblogger(), Mockito.mock(CommentNotifier.class),
                oneAllowed, unlimited());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<CommentOutcome> outcomes = new ArrayList<>();
        try {
            List<Future<CommentOutcome>> posts = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                posts.add(pool.submit(() -> {
                    try {
                        return burst.post(reader, ea.getId(), BODY, null);
                    } finally {
                        TestUtils.endSession(true);
                    }
                }));
            }
            for (Future<CommentOutcome> post : posts) {
                outcomes.add(post.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, outcomes.stream().filter(CommentOutcome::ok).count(), "exactly the one allowed");
        assertEquals(List.of(CommentRefusal.RATE_LIMITED),
                outcomes.stream().filter(o -> !o.ok()).map(CommentOutcome::refusal).toList());
        assertEquals(1, countOn(a));
    }

    /** I2: a NUL reaches the service through JSON; it is dropped, not a 500. */
    @Test
    void aBodyWithANulIsStoredWithoutIt() throws Exception {
        CommentOutcome out = post(reader, ea, "a\u0000b");

        assertTrue(out.ok());
        assertEquals("ab", fetch(out.comment()).getBody());
        assertSame(CommentRefusal.EMPTY_BODY, post(reader, ea, "\u0000 \u0007").refusal());
    }

    /**
     * I3, ruling R5: a reader deleting their own HIDDEN comment must not erase
     * the owner's distrust. The row stays HIDDEN with its body erased, its
     * reply goes, no page changes, and the reader is still held.
     */
    @Test
    void deletingYourOwnHiddenCommentLeavesATombstoneAndNoTrust() throws Exception {
        trust(reader, ea);
        ReaderComment hidden = post(reader, ea, BODY).comment();
        assertEquals(Status.PUBLISHED, hidden.getStatus(), "fixture: trusted");
        ReaderComment reply = service.reply(TestUtils.getManagedUser(owner), fetch(hidden), "Thanks").comment();
        TestUtils.endSession(true);
        setStatus(hidden, Status.HIDDEN);

        boolean deleted = keeps("erasing a hidden comment", () -> deleteOwn(reader, hidden.getId()));

        assertTrue(deleted, "to the reader, it is gone");
        ReaderComment tombstone = fetch(hidden);
        assertNotNull(tombstone, "the row stays");
        assertEquals(Status.HIDDEN, tombstone.getStatus());
        assertEquals("", tombstone.getBody(), "the body is erased");
        assertNull(tombstone.getReply());
        assertNull(mgr().getComment(reply.getId()), "its reply goes");
        assertEquals(Status.PENDING, post(reader, ea, BODY).comment().getStatus(), "still not trusted");

        ReaderComment unanswered = post(reader, ea2, BODY).comment();
        setStatus(unanswered, Status.HIDDEN);
        assertTrue(deleteOwn(reader, unanswered.getId()));
        assertEquals("", fetch(unanswered).getBody(), "a hidden comment with no reply is erased too");
        assertEquals(Status.HIDDEN, fetch(unanswered).getStatus());
    }

    /**
     * I4: two replies to one comment at once. This request read the parent
     * with no reply; another request's reply commits first. The unique index
     * stops the second; it is a refusal, not a 500, and the session is clean.
     */
    @Test
    void aConcurrentSecondReplyIsRefusedNotAnError() throws Exception {
        ReaderComment parent = trust(reader, ea);
        ReaderComment seen = fetch(parent);
        assertNull(seen.getReply(), "this request sees no reply yet");

        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            other.submit(() -> {
                try {
                    return service.reply(TestUtils.getManagedUser(owner), fetch(parent), "first").ok();
                } finally {
                    TestUtils.endSession(true);
                }
            }).get(30, TimeUnit.SECONDS);
        } finally {
            other.shutdownNow();
        }

        CommentOutcome second = service.reply(TestUtils.getManagedUser(owner), seen, "second");
        TestUtils.endSession(false);

        assertSame(CommentRefusal.BAD_REPLY, second.refusal());
        assertEquals(2, countOn(a), "the parent and the first reply");
        assertTrue(post(reader, ea, BODY).ok(), "the failed transaction left nothing behind");
    }

    /**
     * Only the one-reply index's violation is a refusal; any other failed
     * commit, of a comment or a reply, is an error, records no hit and tells
     * nobody.
     */
    @Test
    void aFailedCommitIsAnErrorAndRecordsNothing() throws Exception {
        ReaderComment parent = post(owner, ea, BODY).comment();
        GenericThrottle oneAllowed = new GenericThrottle(0, 60_000, 1000);
        Weblogger failing = Mockito.spy(TestUtils.weblogger());
        Mockito.doThrow(new WebloggerException("commit failed")).when(failing).flush();
        CommentService broken = new CommentService(failing, notifier, oneAllowed, unlimited());

        assertThrows(WebloggerException.class, () -> broken.post(reader, ea.getId(), BODY, null));
        TestUtils.endSession(false);
        assertThrows(WebloggerException.class,
                () -> broken.reply(TestUtils.getManagedUser(owner), fetch(parent), "a reply"));
        TestUtils.endSession(false);

        Mockito.verifyNoInteractions(notifier);
        assertEquals(1, countOn(a), "only the owner's comment");
        CommentService working = new CommentService(TestUtils.weblogger(), notifier, oneAllowed, unlimited());
        assertTrue(post(working, reader, ea, BODY).ok(), "the failed post recorded no hit");
    }

    @Test
    void uniqueViolationsAreRecognisedBySqlStateOrIndexName() {
        assertTrue(CommentService.isUniqueViolation(
                new WebloggerException("commit failed", new SQLException("duplicate key", "23505"))));
        assertTrue(CommentService.isUniqueViolation(new WebloggerException(
                "ERROR: duplicate key value violates unique constraint \"rrc_reply_to_uq\"")));
        assertFalse(CommentService.isUniqueViolation(
                new WebloggerException("commit failed", new SQLException("foreign key", "23503"))));
        assertFalse(CommentService.isUniqueViolation(new WebloggerException(new IllegalStateException())));
        RuntimeException first = new RuntimeException("first");
        RuntimeException second = new RuntimeException("second", first);
        first.initCause(second);
        assertFalse(CommentService.isUniqueViolation(first), "a cyclic cause chain ends");
    }

    /** M1: a form that sends replyTo "" for a top-level comment is not refused. */
    @Test
    void aBlankReplyToIsATopLevelComment() throws Exception {
        for (String blank : new String[] {"", "  "}) {
            CommentOutcome out = post(reader, ea.getId(), BODY, blank);
            assertTrue(out.ok(), "[" + blank + "]");
            assertNull(fetch(out.comment()).getReplyTo());
        }
    }

    /** M2: a change that did not commit is not logged as made. */
    @Test
    void aModerationChangeIsLoggedOnlyOnceItCommits() throws Exception {
        ReaderComment held = post(reader, ea, BODY).comment();
        ReaderComment own = post(owner, ea, BODY).comment();
        Weblogger failing = Mockito.spy(TestUtils.weblogger());
        Mockito.doThrow(new WebloggerException("commit failed")).when(failing).flush();
        CommentService broken = new CommentService(failing, notifier, unlimited(), unlimited());

        List<String> lines;
        try (SsoLogCapture capture = SsoLogCapture.everyLogger()) {
            assertThrows(WebloggerException.class,
                    () -> broken.changeStatus(fetch(held), Status.HIDDEN, TestUtils.getManagedUser(owner)));
            TestUtils.endSession(false);
            assertThrows(WebloggerException.class,
                    () -> broken.changeStatus(fetch(own), Status.HIDDEN, TestUtils.getManagedUser(owner)));
            TestUtils.endSession(false);
            assertThrows(WebloggerException.class, () -> broken.delete(fetch(held), TestUtils.getManagedUser(owner)));
            TestUtils.endSession(false);
            lines = capture.everything();
        }

        for (String line : lines) {
            assertFalse(line.contains("comment " + held.getId()), line);
            assertFalse(line.contains("comment " + own.getId()), line);
        }
        assertEquals(Status.PENDING, fetch(held).getStatus(), "nothing was changed");
        assertEquals(Status.PUBLISHED, fetch(own).getStatus());
    }

    // ------------------------------------------------------------- helpers

    private interface Op<T> {
        T run() throws Exception;
    }

    private interface VoidOp {
        void run() throws Exception;
    }

    private <T> T expires(String what, Op<T> op) throws Exception {
        Date before = freshLastModified();
        T result = op.run();
        TestUtils.endSession(true);
        assertTrue(TestUtils.getManagedWebsite(a).getLastModified().after(before), what + " must expire the weblog");
        return result;
    }

    private void expires(String what, VoidOp op) throws Exception {
        expires(what, () -> {
            op.run();
            return null;
        });
    }

    private <T> T keeps(String what, Op<T> op) throws Exception {
        Date before = freshLastModified();
        T result = op.run();
        TestUtils.endSession(true);
        assertEquals(before, TestUtils.getManagedWebsite(a).getLastModified(), what + " changes no page");
        return result;
    }

    private void keeps(String what, VoidOp op) throws Exception {
        keeps(what, () -> {
            op.run();
            return null;
        });
    }

    /** A known lastModified, then a pause, so that a later bump is a later millisecond. */
    private Date freshLastModified() throws Exception {
        TestUtils.weblogger().getWeblogManager().saveWeblog(TestUtils.getManagedWebsite(a));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        Date known = TestUtils.getManagedWebsite(a).getLastModified();
        Thread.sleep(5);
        return known;
    }

    private static GenericThrottle unlimited() {
        return new GenericThrottle(Integer.MAX_VALUE, 60_000, 1000);
    }

    private static CommentManager mgr() {
        return TestUtils.weblogger().getCommentManager();
    }

    private User newReader(String userName, String email) throws Exception {
        User u = new User();
        u.setUserName(userName);
        u.setScreenName("Reader");
        u.setFullName("Reader");
        u.setEmailAddress(email);
        u.setPassword(User.SSO_PASSWORD_MARKER);
        u.setDateCreated(new Date());
        u.setEnabled(Boolean.TRUE);
        u.setSsoIssuer(ISSUER);
        u.setSsoSubject("sub-" + UUID.randomUUID());
        TestUtils.weblogger().getUserManager().addReader(u);
        TestUtils.weblogger().flush();
        userNames.add(userName);
        return u;
    }

    /** A post as one request: the user as a session holds it, then the session ends. */
    private CommentOutcome post(User who, WeblogEntry entry, String body) throws Exception {
        return post(service, who, entry, body);
    }

    private CommentOutcome post(User who, String entryId, String body, String replyTo) throws Exception {
        CommentOutcome out = service.post(who, entryId, body, replyTo);
        TestUtils.endSession(true);
        return out;
    }

    private static CommentOutcome post(CommentService with, User who, WeblogEntry entry, String body)
            throws Exception {
        CommentOutcome out = with.post(who, entry.getId(), body, null);
        TestUtils.endSession(true);
        return out;
    }

    /** A reader's comment, approved: the reader is now trusted on the entry's weblog. */
    private ReaderComment trust(User who, WeblogEntry entry) throws Exception {
        ReaderComment c = post(who, entry, BODY).comment();
        setStatus(c, Status.PUBLISHED);
        return c;
    }

    private void setStatus(ReaderComment c, Status status) throws Exception {
        service.changeStatus(fetch(c), status, TestUtils.getManagedUser(owner));
        TestUtils.endSession(true);
    }

    private void delete(ReaderComment c) throws Exception {
        service.delete(fetch(c), TestUtils.getManagedUser(owner));
        TestUtils.endSession(true);
    }

    private boolean deleteOwn(User who, String id) throws Exception {
        boolean done = service.deleteOwn(who, id);
        TestUtils.endSession(true);
        return done;
    }

    private static ReaderComment fetch(ReaderComment c) throws Exception {
        return mgr().getComment(c.getId());
    }

    private static long countOn(Weblog weblog) throws Exception {
        return mgr().countComments(TestUtils.getManagedWebsite(weblog), null);
    }

    private static void setActive(Weblog weblog, boolean on) throws Exception {
        Weblog w = TestUtils.getManagedWebsite(weblog);
        w.setActive(on);
        TestUtils.weblogger().getWeblogManager().saveWeblog(w);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private static void setVisible(Weblog weblog, boolean on) throws Exception {
        Weblog w = TestUtils.getManagedWebsite(weblog);
        w.setVisible(on);
        TestUtils.weblogger().getWeblogManager().saveWeblog(w);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private static void setCommentsEnabled(Weblog weblog, boolean on) throws Exception {
        Weblog w = TestUtils.getManagedWebsite(weblog);
        w.setCommentsEnabled(on);
        TestUtils.weblogger().getWeblogManager().saveWeblog(w);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private static void setCustomDomain(Weblog weblog, String domain) throws Exception {
        Weblog w = TestUtils.getManagedWebsite(weblog);
        w.setCustomDomain(domain);
        TestUtils.weblogger().getWeblogManager().saveWeblog(w);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private static void setCommentsClosed(WeblogEntry entry, boolean closed) throws Exception {
        WeblogEntry e = TestUtils.getManagedWeblogEntry(entry);
        e.setCommentsClosed(closed);
        TestUtils.weblogger().getWeblogEntryManager().saveWeblogEntry(e);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }
}
