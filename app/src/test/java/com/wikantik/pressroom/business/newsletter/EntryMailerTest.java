package com.wikantik.pressroom.business.newsletter;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.EntryChanged;
import com.wikantik.pressroom.business.ListmonkClient;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.runnable.NewsletterTask;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.business.newsletter.EntryMailer.Outcome;
import com.wikantik.pressroom.business.newsletter.MailingStatus.State;
import com.wikantik.pressroom.config.StaticConfigOverride;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Posts mailed to a weblog's list, by hand and on their own, against the real database and a listmonk that
 * answers as 7.0.0-beta.3 does (spec 2026-12-23-automatic-newsletter-design.md; the numbers name its items).
 */
class EntryMailerTest {

    private static final String LIST = "2f0f1b0c-1111-2222-3333-444455556666";
    private static final Duration HOUR = Duration.ofHours(1);

    private final ListmonkClient listmonk = mock(ListmonkClient.class);
    private Instant now;
    private EntryMailer mailer;
    private User user;
    private Weblog blog;

    private StaticConfigOverride siteUrl;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        siteUrl = StaticConfigOverride.set("site.absoluteurl", "https://blog.test");
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS); // what a column holds
        mailer = new EntryMailer(TestUtils.weblogger(), new EntryMailings(TestUtils.persistenceStrategy()),
                () -> listmonk, () -> now);
        when(listmonk.isCampaignConfigured()).thenReturn(true);
        when(listmonk.createCampaign(any(), any())).thenReturn(7L, 8L, 9L, 10L, 11L);
        when(listmonk.updateCampaign(anyLong(), any(), any())).thenReturn(true);
        user = TestUtils.setupUser("mailerUser" + System.nanoTime());
        blog = TestUtils.setupWeblog("mailer" + System.nanoTime(), user);
        TestUtils.endSession(true);
        automatic(now.minus(Duration.ofDays(1)));
    }

    @AfterEach
    void tearDown() throws Exception {
        siteUrl.close();
        TestUtils.endSession(false);
        TestUtils.teardownWeblog(blog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    // --------------------------------------------------------- which posts

    /** 1. */
    @Test
    void aPublishedPostIsMailedAnHourLaterAndOnce() throws Exception {
        String id = published("first", now);

        assertEquals(new MailingStatus(State.WAITING, now.plus(HOUR)), statusOf(id));
        passes(Duration.ofMinutes(59));
        verify(listmonk, never()).createCampaign(any(), any());

        passes(Duration.ofMinutes(1));
        verify(listmonk).createCampaign(eq(LIST), any());
        verify(listmonk).startCampaign(7L);
        assertNotNull(entry(id).getNewsletterSentAt());
        assertNull(statusOf(id));

        passes(Duration.ofHours(5));
        verify(listmonk, times(1)).createCampaign(any(), any());
    }

    @Test
    void aBlogWithTheSettingOffMailsNothing() throws Exception {
        automatic(null);
        String id = published("quiet", now);

        assertNull(statusOf(id));
        passes(Duration.ofHours(2));
        verify(listmonk, never()).createCampaign(any(), any());
    }

    /** 2. */
    @Test
    void whatWasPublishedBeforeTheSettingAndWhatIsDatedBackAreNotMailed() throws Exception {
        published("older", now.minus(Duration.ofHours(30)));
        automatic(now.minus(Duration.ofHours(2)));
        published("sinceButEarlier", now.minus(Duration.ofHours(3)));
        automatic(now.minus(Duration.ofDays(9)));
        published("imported", now.minus(Duration.ofHours(25)));

        passes(Duration.ofHours(2));

        verify(listmonk, never()).createCampaign(any(), any());
    }

    /** 3. */
    @Test
    void savingAPublishedPostAgainMovesNothing() throws Exception {
        String id = published("edited", now);
        Instant due = now.plus(HOUR);
        now = now.plus(Duration.ofMinutes(30));

        change(id, e -> e.setText("Corrected text."));

        assertEquals(new MailingStatus(State.WAITING, due), statusOf(id));
    }

    /** The editor sends a time without its seconds, which must not undo what was queued. */
    @Test
    void changingTheDateOfAWaitingPostDoesNotLoseItsEmail() throws Exception {
        automatic(now.minusSeconds(30));
        String id = published("redated", now);

        change(id, e -> e.setPubTime(Timestamp.from(now.minus(Duration.ofHours(2)))));

        assertEquals(State.WAITING, statusOf(id).state());
        passes(HOUR);
        verify(listmonk).createCampaign(any(), any());
    }

    @Test
    void aPostDatedTheMinuteTheSettingWasTurnedOnIsNew() throws Exception {
        automatic(now);
        String id = published("sameminute", now.truncatedTo(ChronoUnit.MINUTES));

        assertEquals(State.WAITING, statusOf(id).state());
    }

    /** 3. */
    @Test
    void unpublishingStopsTheEmailAndPublishingAgainStartsANewHour() throws Exception {
        String id = published("pulled", now);
        change(id, e -> e.setStatus(PubStatus.DRAFT));

        assertNull(statusOf(id));
        passes(Duration.ofHours(2));
        verify(listmonk, never()).createCampaign(any(), any());

        change(id, e -> e.setStatus(PubStatus.PUBLISHED));
        assertEquals(new MailingStatus(State.WAITING, now.plus(HOUR)), statusOf(id));
        passes(Duration.ZERO);
        verify(listmonk, never()).createCampaign(any(), any());
        passes(HOUR);
        verify(listmonk).createCampaign(any(), any());
    }

    /** 2 and 3. The wait it left behind must not make it overdue the moment it is back. */
    @Test
    void aPostTakenBackAndPublishedAgainDaysLaterIsNotMailed() throws Exception {
        String id = published("later", now);
        change(id, e -> e.setStatus(PubStatus.DRAFT));
        now = now.plus(Duration.ofDays(2));

        change(id, e -> e.setStatus(PubStatus.PUBLISHED));

        assertNull(statusOf(id));
        passes(HOUR);
        verify(listmonk, never()).createCampaign(any(), any());
    }

    /** 2. */
    @Test
    void aPostAlreadyMailedIsNotMailedAgainWhenPublishedAgain() throws Exception {
        String id = published("again", now);
        assertEquals(Outcome.SENT, mailer.send(entry(id)).outcome());
        change(id, e -> e.setStatus(PubStatus.DRAFT));
        change(id, e -> e.setStatus(PubStatus.PUBLISHED));

        assertNull(statusOf(id));
        passes(HOUR);
        verify(listmonk, times(1)).createCampaign(any(), any());
    }

    /** 4. */
    @Test
    void turningTheSettingOffStopsWhatWaitsAndOnDoesNotReviveIt() throws Exception {
        String id = published("switched", now);
        automatic(null);
        assertNull(statusOf(id));
        passes(HOUR);
        automatic(now);

        assertNull(statusOf(id));
        passes(HOUR);
        verify(listmonk, never()).createCampaign(any(), any());
    }

    /** A blog a site administrator has hidden answers 404 to readers: no mail points at it. */
    @Test
    void aHiddenBlogsPostIsNotMailed() throws Exception {
        published("hidden", now);
        Weblog managed = TestUtils.weblogger().getWeblogManager().getWeblog(blog.getId());
        managed.setVisible(Boolean.FALSE);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.endSession(true);

        passes(HOUR);

        verify(listmonk, never()).createCampaign(any(), any());
    }

    /** 5 and 12. */
    @Test
    void thePostGoesAsItStandsWithAddressesThatWorkFromAnInbox() throws Exception {
        String id = published("typo", now);
        change(id, e -> {
            e.setTitle("Fixed &amp; final");
            e.setText("See [the other](/other) post.");
        });

        passes(HOUR);

        ArgumentCaptor<NewsletterEmail> sent = ArgumentCaptor.forClass(NewsletterEmail.class);
        verify(listmonk).createCampaign(eq(LIST), sent.capture());
        assertEquals("Fixed & final", sent.getValue().subject());
        assertTrue(sent.getValue().html().contains(">the other</a>"), sent.getValue().html());
        assertTrue(sent.getValue().html().matches("(?s).*href=\"https?://[^\"]*/other\".*"), sent.getValue().html());
    }

    /** After a restart nobody may have visited yet, and links to nowhere cannot be taken back. */
    @Test
    void aPostWaitsWhileTheSitesOwnAddressIsUnknown() throws Exception {
        String id = published("noaddress", now);
        String visited = WebloggerRuntimeConfig.getAbsoluteContextURL();
        try (StaticConfigOverride _ = StaticConfigOverride.set("site.absoluteurl", null)) {
            WebloggerRuntimeConfig.setAbsoluteContextURL(null);
            passes(HOUR);
        } finally {
            WebloggerRuntimeConfig.setAbsoluteContextURL(visited);
        }

        verify(listmonk, never()).createCampaign(any(), any());
        assertEquals(State.RETRYING, statusOf(id).state());
    }

    /** The email is not an edit: a feed reader must not see the post change an hour after it was published. */
    @Test
    void mailingAPostDoesNotCountAsAnEdit() throws Exception {
        String id = published("untouched", now);
        Timestamp before = entry(id).getUpdateTime();

        passes(HOUR);

        assertNotNull(entry(id).getNewsletterSentAt());
        assertEquals(before, entry(id).getUpdateTime());
    }

    // --------------------------------------------------------- never twice

    /** 6. listmonk started the campaign but its answer was lost: the retry finds it started and mails nobody again. */
    @Test
    void aLostAnswerIsSettledByAskingAboutTheSameCampaign() throws Exception {
        String id = published("lost", now);
        doThrow(new IOException("timed out")).when(listmonk).startCampaign(7L);
        when(listmonk.updateCampaign(eq(7L), any(), any())).thenReturn(false);

        passes(HOUR);
        assertNull(entry(id).getNewsletterSentAt());
        assertEquals(new MailingStatus(State.RETRYING, now.plus(Duration.ofMinutes(5))), statusOf(id));

        passes(Duration.ofMinutes(5));
        assertNotNull(entry(id).getNewsletterSentAt());
        verify(listmonk, times(1)).createCampaign(any(), any());
        verify(listmonk, times(1)).startCampaign(7L);
    }

    /** 6. A draft listmonk will not start has not gone out: it is tried again, not taken for sent. */
    @Test
    void aDraftThatIsNotStartedIsNotTakenForSent() throws Exception {
        String id = published("refused", now);
        doThrow(new IOException("400")).doThrow(new IOException("400")).doNothing().when(listmonk).startCampaign(7L);

        passes(HOUR);
        assertNull(entry(id).getNewsletterSentAt());
        passes(Duration.ofMinutes(5));
        assertNull(entry(id).getNewsletterSentAt());

        passes(Duration.ofMinutes(15));
        assertNotNull(entry(id).getNewsletterSentAt());
        verify(listmonk, times(1)).createCampaign(any(), any());
    }

    /** 5. Corrected between a failed try and the next, the post goes out corrected. */
    @Test
    void aRetryMailsThePostAsItIsNow() throws Exception {
        String id = published("retrytypo", now);
        doThrow(new IOException("down")).doNothing().when(listmonk).startCampaign(7L);
        passes(HOUR);
        change(id, e -> e.setTitle("Corrected"));

        passes(Duration.ofMinutes(5));

        ArgumentCaptor<NewsletterEmail> sent = ArgumentCaptor.forClass(NewsletterEmail.class);
        verify(listmonk).updateCampaign(eq(7L), eq(LIST), sent.capture());
        assertEquals("Corrected", sent.getValue().subject());
        assertNotNull(entry(id).getNewsletterSentAt());
    }

    /** 7. */
    @Test
    void aSendByHandAfterALostAnswerDoesNotMailAgainEither() throws Exception {
        automatic(null);
        String id = published("byhand", now);
        doThrow(new IOException("timed out")).when(listmonk).startCampaign(7L);
        when(listmonk.updateCampaign(eq(7L), any(), any())).thenReturn(false);

        assertEquals(Outcome.SEND_FAILED, mailer.send(entry(id)).outcome());
        TestUtils.endSession(false);
        assertEquals(Outcome.SENT, mailer.send(entry(id)).outcome());

        verify(listmonk, times(1)).createCampaign(any(), any());
        assertEquals(Outcome.ALREADY_SENT, mailer.send(entry(id)).outcome());
    }

    @Test
    void aSendByHandTakesThePlaceOfTheAutomaticOne() throws Exception {
        String id = published("now", now);

        assertEquals(Outcome.SENT, mailer.send(entry(id)).outcome());
        passes(Duration.ofHours(2));

        verify(listmonk, times(1)).createCampaign(any(), any());
    }

    /** A double click, or the task and a person at once: the second finds the first still in flight. */
    @Test
    void anOverlappingSecondSendIsRefusedNotMailedTwice() throws Exception {
        String id = published("overlap", now);
        CountDownLatch inFlight = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(listmonk.createCampaign(any(), any())).thenAnswer(invocation -> {
            inFlight.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
            return 7L;
        });
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Outcome> first = pool.submit(() -> {
                try {
                    return mailer.send(TestUtils.weblogger().getWeblogEntryManager().getWeblogEntry(id)).outcome();
                } finally {
                    TestUtils.weblogger().release();
                }
            });
            assertTrue(inFlight.await(10, TimeUnit.SECONDS));
            assertEquals(Outcome.ALREADY_SENT, mailer.send(entry(id)).outcome());
            release.countDown();
            assertEquals(Outcome.SENT, first.get(10, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        verify(listmonk, times(1)).createCampaign(any(), any());
    }

    // ------------------------------------------------------- when it fails

    /** 8. */
    @Test
    void aFailingSendIsTriedSixTimesThenStopsAndCanStillBeSentByHand() throws Exception {
        String id = published("down", now);
        when(listmonk.createCampaign(any(), any())).thenThrow(new IOException("down"));

        passes(HOUR);
        for (Duration wait : new Duration[] {Duration.ofMinutes(5), Duration.ofMinutes(15), Duration.ofHours(1),
                Duration.ofHours(3), Duration.ofHours(6)}) {
            assertEquals(new MailingStatus(State.RETRYING, now.plus(wait)), statusOf(id));
            passes(wait);
        }
        assertEquals(new MailingStatus(State.FAILED, null), statusOf(id));
        passes(Duration.ofDays(1));
        verify(listmonk, times(6)).createCampaign(any(), any());

        org.mockito.Mockito.doReturn(7L).when(listmonk).createCampaign(any(), any());
        assertEquals(Outcome.SENT, mailer.send(entry(id)).outcome());
    }

    /** One post that cannot be mailed must not hold up another. */
    @Test
    void oneFailingPostDoesNotStopTheNext() throws Exception {
        String bad = published("bad", now.minusSeconds(60));
        String good = published("good", now);
        when(listmonk.createCampaign(any(), any())).thenThrow(new IllegalStateException("cannot render")).thenReturn(8L);

        passes(HOUR);

        assertNull(entry(bad).getNewsletterSentAt());
        assertEquals(State.RETRYING, statusOf(bad).state());
        assertNotNull(entry(good).getNewsletterSentAt());
    }

    @Test
    void aSiteThatLosesItsCredentialsRetriesInsteadOfForgetting() throws Exception {
        String id = published("nocreds", now);
        when(listmonk.isCampaignConfigured()).thenReturn(false);

        passes(HOUR);

        assertEquals(State.RETRYING, statusOf(id).state());
    }

    /** 9. */
    @Test
    void theFourthPostOfADayIsLeftForAPerson() throws Exception {
        for (int i = 0; i < 4; i++) {
            published("many" + i, now.plusSeconds(-60 + i));
        }

        passes(HOUR);

        verify(listmonk, times(3)).createCampaign(any(), any());
        WeblogEntry fourth = TestUtils.weblogger().getWeblogEntryManager().getWeblogEntryByAnchor(
                TestUtils.getManagedWebsite(blog), "many3");
        assertEquals(new MailingStatus(State.LIMITED, null), mailer.status(fourth));
        assertEquals(Outcome.SENT, mailer.send(fourth).outcome());
    }

    /** 9. */
    @Test
    void whatAPersonSendsCountsTowardsTheLimitButIsNeverStoppedByIt() throws Exception {
        for (int i = 0; i < 4; i++) {
            assertEquals(Outcome.SENT, mailer.send(entry(published("hand" + i, now))).outcome());
        }
        String id = published("fifth", now);

        passes(HOUR);

        assertEquals(new MailingStatus(State.LIMITED, null), statusOf(id));
    }

    @Test
    void theTaskSendsWhatIsDue() throws Exception {
        EntryMailer due = mock(EntryMailer.class);
        Weblogger tier = mock(Weblogger.class);
        when(tier.getEntryMailer()).thenReturn(due);
        NewsletterTask task = new NewsletterTask();
        task.init(tier, "NewsletterTask");

        task.runTask();

        verify(due).sendDue();
        assertEquals(1, task.getInterval());
    }

    // ---------------------------------------------------------- who decides

    /** 14. */
    @Test
    void aPersonCanKeepAPostFromBeingMailedForGood() throws Exception {
        String id = published("private", now);

        assertTrue(mailer.cancel(entry(id)));

        assertEquals(new MailingStatus(State.CANCELLED, null), statusOf(id));
        change(id, e -> e.setStatus(PubStatus.DRAFT));
        assertEquals(new MailingStatus(State.CANCELLED, null), statusOf(id));
        change(id, e -> e.setStatus(PubStatus.PUBLISHED));
        passes(Duration.ofHours(2));
        verify(listmonk, never()).createCampaign(any(), any());
    }

    /** Saying it was stopped while the mail is on its way would be untrue. */
    @Test
    void aPostBeingMailedRightNowIsNotCancelled() throws Exception {
        String id = published("going", now);
        List<Boolean> answers = new ArrayList<>();
        doAnswer(_ -> {
            answers.add(mailer.cancel(TestUtils.weblogger().getWeblogEntryManager().getWeblogEntry(id)));
            return null;
        }).when(listmonk).startCampaign(anyLong());

        passes(HOUR);

        assertEquals(List.of(false), answers);
        assertNotNull(entry(id).getNewsletterSentAt());
    }

    @Test
    void thereIsNothingToCancelOnAPostThatIsNotWaiting() throws Exception {
        automatic(null);
        String id = published("idle", now);

        assertEquals(false, mailer.cancel(entry(id)));
    }

    @Test
    void aSendIsRefusedForWhatCannotBeSent() throws Exception {
        String id = published("checks", now);
        WeblogEntry entry = entry(id);

        when(listmonk.isCampaignConfigured()).thenReturn(false);
        assertEquals(Outcome.NOT_CONFIGURED, mailer.send(entry).outcome());
        entry.getWebsite().setNewsletterListUuid(" ");
        assertEquals(Outcome.NO_LIST, mailer.send(entry).outcome());
        entry.setStatus(PubStatus.DRAFT);
        assertEquals(Outcome.NOT_PUBLISHED, mailer.send(entry).outcome());
        TestUtils.endSession(false);
        verify(listmonk, never()).createCampaign(any(), any());
    }

    // ------------------------------------------------------------- fixture

    private interface Change {
        void to(WeblogEntry entry);
    }

    private static WeblogEntryManager entries() {
        return TestUtils.weblogger().getWeblogEntryManager();
    }

    private void automatic(Instant since) throws Exception {
        Weblog managed = TestUtils.weblogger().getWeblogManager().getWeblog(blog.getId());
        managed.setNewsletterListUuid(LIST);
        managed.setNewsletterAutoSince(since == null ? null : Timestamp.from(since));
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.endSession(true);
    }

    /** A post published at {@code at}, by the save every route uses. */
    private String published(String anchor, Instant at) throws Exception {
        WeblogEntry entry = TestUtils.setupWeblogEntry(anchor, TestUtils.getManagedWebsite(blog),
                TestUtils.getManagedUser(user), PubStatus.DRAFT);
        TestUtils.endSession(true);
        change(entry.getId(), e -> {
            e.setPubTime(Timestamp.from(at));
            e.setStatus(PubStatus.PUBLISHED);
        });
        return entry.getId();
    }

    /** Saves a change and tells this mailer, as the manager tells the running one. */
    private void change(String id, Change change) throws Exception {
        WeblogEntry entry = entry(id);
        PubStatus before = entry.getStatus();
        change.to(entry);
        entries().saveWeblogEntry(entry);
        TestUtils.weblogger().flush();
        mailer.entryChanged(new EntryChanged(entry, before, entry.getStatus(), false));
        TestUtils.endSession(true);
    }

    private WeblogEntry entry(String id) throws Exception {
        TestUtils.endSession(false);
        return entries().getWeblogEntry(id);
    }

    private MailingStatus statusOf(String id) throws Exception {
        return mailer.status(entry(id));
    }

    private void passes(Duration time) throws Exception {
        now = now.plus(time);
        mailer.sendDue();
        TestUtils.endSession(false);
    }
}
