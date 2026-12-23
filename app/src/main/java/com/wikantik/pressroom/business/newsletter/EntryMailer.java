package com.wikantik.pressroom.business.newsletter;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.EntryChangeListener;
import com.wikantik.pressroom.business.EntryChanged;
import com.wikantik.pressroom.business.ListmonkClient;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.newsletter.MailingStatus.State;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Mails posts to their weblog's listmonk list: at once when a person asks ({@link #send}), and an hour after
 * publication on a weblog set to do so ({@link #entryChanged} queues, {@link #sendDue} sends).
 *
 * <p><b>Nobody is mailed twice.</b> A campaign's id is committed before the campaign is started, and a later try
 * uses that same campaign, first updated to the post as it is now: when listmonk says it was already started, the
 * earlier try, whose answer was lost, did go out. A draft whose id was never committed is never started.
 *
 * <p>The caller owns the permission rule and the wording of each outcome.
 */
public class EntryMailer implements EntryChangeListener {

    private static final Logger log = LoggerFactory.getLogger(EntryMailer.class);

    /** The runtime properties an administrator sets for every email. */
    public static final String REPLY_TO = "newsletter.replyTo";
    public static final String POSTAL_ADDRESS = "newsletter.postalAddress";

    /** From publication to the email: time to correct the post, unpublish it, or keep it from being mailed. */
    static final Duration DELAY = Duration.ofHours(1);

    /** A post dated further back than this when it is published is an import, not news. */
    static final Duration NEWS = Duration.ofDays(1);

    /** The waits after each failed try; the try after the last one is the last. */
    private static final List<Duration> RETRIES = List.of(Duration.ofMinutes(5), Duration.ofMinutes(15),
            Duration.ofHours(1), Duration.ofHours(3), Duration.ofHours(6));

    /** Once this many of a weblog's posts were mailed within a day, the next is left to a person. */
    static final int DAILY_LIMIT = 3;
    private static final Duration DAY = Duration.ofDays(1);

    /** Posts being sent or cancelled right now, by the task or a person. Pressroom is one JVM, so a set is enough. */
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    private final Weblogger weblogger;
    private final EntryMailings mailings;
    private final Supplier<ListmonkClient> listmonk;
    private final InstantSource clock;

    /** @param weblogger the business tier, lazily; {@code listmonk} is asked on each use */
    public EntryMailer(Weblogger weblogger, EntryMailings mailings, Supplier<ListmonkClient> listmonk,
                       InstantSource clock) {
        this.weblogger = weblogger;
        this.mailings = mailings;
        this.listmonk = listmonk;
        this.clock = clock;
    }

    /** How a send ended. */
    public enum Outcome {
        /** The campaign is started and the entry stamped. */
        SENT,
        /** Only a published entry can be sent. */
        NOT_PUBLISHED,
        /** The entry has been sent, or is being sent right now. */
        ALREADY_SENT,
        /** The weblog has no newsletter list. */
        NO_LIST,
        /** The site has no listmonk API credentials. */
        NOT_CONFIGURED,
        /** listmonk refused or could not be reached; sending again is safe. */
        SEND_FAILED,
        /** The campaign went but the entry could not be stamped. */
        SENT_NOT_RECORDED
    }

    /**
     * What happened and, for the two failures, the exception's raw message (escape it for markup).
     *
     * @param detail null unless the outcome is a failure
     */
    public record Result(Outcome outcome, String detail) {
        static Result of(Outcome outcome) {
            return new Result(outcome, null);
        }
    }

    /** Whether the site can create campaigns at all. */
    public boolean isConfigured() {
        return listmonk.get().isCampaignConfigured();
    }

    // -------------------------------------------------------------- automatic

    /**
     * Queues a post that has just been published on a weblog that mails its new posts. Any other arrival at or
     * departure from PUBLISHED ends a wait left from before, so that a post taken back and published again later
     * is not found overdue and mailed on the spot.
     */
    @Override
    public void entryChanged(EntryChanged change) throws WebloggerException {
        boolean published = change.isPublished();
        if (published == (change.previousStatus() == PubStatus.PUBLISHED)) {
            return;
        }
        WeblogEntry entry = change.entry();
        if (published && isNews(entry)) {
            mailings.queue(entry.getId(), clock.instant().plus(DELAY));
        } else {
            mailings.unqueue(entry.getId());
        }
    }

    private boolean isNews(WeblogEntry entry) {
        Weblog weblog = entry.getWebsite();
        Timestamp published = entry.getPubTime();
        return weblog.isNewsletterAuto() && entry.getNewsletterSentAt() == null && published != null
                // a date typed in the editor has no seconds
                && !published.toInstant().isBefore(
                        weblog.getNewsletterAutoSince().toInstant().truncatedTo(ChronoUnit.MINUTES))
                && published.toInstant().isAfter(clock.instant().minus(NEWS));
    }

    /** How the automatic email of this post stands; null when it was sent or none is planned. */
    public MailingStatus status(WeblogEntry entry) throws WebloggerException {
        return entry.getNewsletterSentAt() == null ? mailings.status(entry) : null;
    }

    /**
     * Keeps a waiting post from being mailed automatically, for good, and commits that.
     *
     * @return false when it was not waiting, or is being mailed at this moment
     */
    public boolean cancel(WeblogEntry entry) throws WebloggerException {
        String id = entry.getId();
        if (!inFlight.add(id)) {
            return false;
        }
        try {
            boolean waiting = mailings.end(id, State.CANCELLED);
            weblogger.flush();
            return waiting;
        } finally {
            inFlight.remove(id);
        }
    }

    /** Mails every post whose time has come. One that fails is put off, and never holds up the others. */
    public void sendDue() throws WebloggerException {
        List<String> due = mailings.due(clock.instant());
        weblogger.release();
        for (String id : due) {
            if (!inFlight.add(id)) {
                continue;
            }
            try {
                sendIfStillDue(id);
            } catch (WebloggerException | RuntimeException e) {
                log.error("Post {} could not be mailed", id, e);
                weblogger.release();
                putOff(id);
            } finally {
                inFlight.remove(id);
                weblogger.release();
            }
        }
    }

    /** Asked again for each post: sending the ones before it takes a while, and a person may have said no. */
    private void sendIfStillDue(String id) throws WebloggerException {
        Instant now = clock.instant();
        if (mailings.attemptsIfDue(id, now).isEmpty()) {
            return;
        }
        WeblogEntry entry = weblogger.getWeblogEntryManager().getWeblogEntry(id);
        Weblog weblog = entry.getWebsite();
        // A post whose campaign may have gone already is settled, not counted.
        if (mailings.campaign(id).isEmpty() && mailings.sentWithin(weblog.getId(), DAY, now) >= DAILY_LIMIT) {
            log.warn("Post {} is not mailed: weblog {} has mailed {} posts in the last day", id, weblog.getHandle(),
                    DAILY_LIMIT);
            mailings.end(id, State.LIMITED);
            weblogger.flush();
            return;
        }
        Result result = sendClaimed(entry);
        switch (result.outcome()) {
            case SENT -> log.info("Mailed post {} to the list of weblog {}", id, weblog.getHandle());
            case ALREADY_SENT, NOT_PUBLISHED -> log.debug("Post {} needs no mailing: {}", id, result.outcome());
            case NO_LIST, NOT_CONFIGURED, SEND_FAILED, SENT_NOT_RECORDED -> {
                weblogger.release();
                putOff(id);
            }
        }
    }

    /** After a failed try: the next one's time, or the end of it. */
    private void putOff(String id) {
        try {
            Instant now = clock.instant();
            Optional<Integer> failed = mailings.attemptsIfDue(id, now);
            if (failed.isEmpty()) {
                return;
            }
            if (failed.get() < RETRIES.size()) {
                mailings.retryAt(id, now.plus(RETRIES.get(failed.get())));
            } else {
                log.error("Post {} is not mailed: every try failed. It can still be sent from its editor.", id);
                mailings.end(id, State.FAILED);
            }
            weblogger.flush();
        } catch (WebloggerException e) {
            log.error("Could not put off mailing post {}; it is tried again next run", id, e);
        }
    }

    // ---------------------------------------------------------------- sending

    /** Mails {@code entry} to its weblog's list now and stamps it, or says why not. */
    public Result send(WeblogEntry entry) {
        if (!inFlight.add(entry.getId())) {
            return Result.of(Outcome.ALREADY_SENT);
        }
        try {
            return sendClaimed(entry);
        } finally {
            inFlight.remove(entry.getId());
        }
    }

    /** {@link #send} for a caller that holds the post's place in {@link #inFlight}. */
    private Result sendClaimed(WeblogEntry entry) {
        if (!entry.isPublished()) {
            return Result.of(Outcome.NOT_PUBLISHED);
        }
        if (entry.getNewsletterSentAt() != null) {
            return Result.of(Outcome.ALREADY_SENT);
        }
        if (StringUtils.isBlank(entry.getWebsite().getNewsletterListUuid())) {
            return Result.of(Outcome.NO_LIST);
        }
        ListmonkClient client = listmonk.get();
        if (!client.isCampaignConfigured()) {
            return Result.of(Outcome.NOT_CONFIGURED);
        }
        try {
            startCampaign(entry, client);
        } catch (IOException | WebloggerException e) {
            log.error("Error mailing post {}", entry.getId(), e);
            return new Result(Outcome.SEND_FAILED, e.getMessage());
        }
        // It is with the subscribers now: nothing from here on may be reported as an ordinary failure.
        try {
            Instant at = clock.instant();
            mailings.sent(entry, at);
            entry.setNewsletterSentAt(Timestamp.from(at));
            weblogger.flush();
            return Result.of(Outcome.SENT);
        } catch (WebloggerException e) {
            log.error("Post {} was mailed, but recording that failed", entry.getId(), e);
            return new Result(Outcome.SENT_NOT_RECORDED, e.getMessage());
        }
    }

    /** Returns once the post's campaign has been started, by this call or an earlier one. */
    private void startCampaign(WeblogEntry entry, ListmonkClient client) throws IOException, WebloggerException {
        String id = entry.getId();
        String list = entry.getWebsite().getNewsletterListUuid();
        NewsletterEmail email = email(entry);
        Optional<Long> earlier = mailings.campaign(id);
        if (earlier.isEmpty()) {
            long campaign = client.createCampaign(list, email);
            mailings.setCampaign(id, campaign);
            weblogger.flush();
            client.startCampaign(campaign);
        } else if (client.updateCampaign(earlier.get(), list, email)) {
            // Still a draft; the post or the list may have been corrected since it was made.
            client.startCampaign(earlier.get());
        } else {
            log.info("Campaign {} of post {} had already been started", earlier.get(), id);
        }
    }

    private NewsletterEmail email(WeblogEntry entry) throws IOException {
        Weblog weblog = entry.getWebsite();
        URLStrategy urls = weblogger.getUrlStrategy();
        String home = urls.getWeblogURL(weblog, null, true);
        if (!home.startsWith("http")) {
            // Site URL is not set and nobody has visited since the start, so every link would lead nowhere.
            throw new IOException("The site's own address is not known. Set Site URL in Global Config");
        }
        return NewsletterEmail.of(entry, weblogger.getEntryRenderer().transformedText(entry),
                urls.getWeblogEntryURL(weblog, null, entry.getAnchor(), true), home,
                WebloggerRuntimeConfig.getProperty(REPLY_TO), WebloggerRuntimeConfig.getProperty(POSTAL_ADDRESS));
    }
}
