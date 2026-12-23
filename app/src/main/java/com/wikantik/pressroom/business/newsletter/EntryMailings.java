package com.wikantik.pressroom.business.newsletter;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.jpa.JPAPersistenceStrategy;
import com.wikantik.pressroom.business.newsletter.MailingStatus.State;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * {@code pressroom_entry_mailing}: which posts wait to be mailed and which listmonk campaign was made for each.
 * It has no entity, so recording a send cannot write a post's row over an edit made meanwhile. Every method works
 * in the caller's unit of work, which the caller commits, except {@link #queue} and {@link #unqueue}.
 */
public class EntryMailings {

    /** What the task may send now, and what the editor is told is waiting: one rule, so they cannot disagree. */
    private static final String LIVE = " FROM pressroom_entry_mailing m JOIN weblogentry e ON e.id = m.entryid"
            + " JOIN weblog w ON w.id = e.websiteid WHERE m.state = 'WAITING' AND e.status = 'PUBLISHED'"
            + " AND e.newsletter_sent_at IS NULL AND w.visible AND m.auto_since = w.newsletter_auto_since";

    /** A post a person kept from being mailed stays so, however often it is published again. */
    private static final String QUEUE = "INSERT INTO pressroom_entry_mailing AS m (entryid, state, due_at, auto_since)"
            + " SELECT e.id, 'WAITING', ?2, w.newsletter_auto_since FROM weblogentry e"
            + " JOIN weblog w ON w.id = e.websiteid WHERE e.id = ?1 ON CONFLICT (entryid) DO UPDATE"
            + " SET state = 'WAITING', due_at = excluded.due_at, auto_since = excluded.auto_since, attempts = 0"
            + " WHERE m.state IS DISTINCT FROM 'CANCELLED'";
    private static final String DUE = "SELECT m.entryid" + LIVE + " AND m.due_at <= ?1 ORDER BY m.due_at, e.pubtime";
    private static final String IS_DUE = "SELECT m.attempts" + LIVE + " AND m.due_at <= ?1 AND e.id = ?2";
    private static final String WAITING = "SELECT m.attempts, m.due_at" + LIVE + " AND e.id = ?1";
    private static final String ENDED = "SELECT state FROM pressroom_entry_mailing"
            + " WHERE entryid = ?1 AND state <> 'WAITING'";
    private static final String END = "UPDATE pressroom_entry_mailing SET state = ?2, due_at = NULL"
            + " WHERE entryid = ?1 AND state = 'WAITING'";
    private static final String RETRY = "UPDATE pressroom_entry_mailing SET attempts = attempts + 1, due_at = ?2"
            + " WHERE entryid = ?1 AND state = 'WAITING'";
    private static final String CAMPAIGN = "SELECT campaign_id FROM pressroom_entry_mailing"
            + " WHERE entryid = ?1 AND campaign_id IS NOT NULL";
    private static final String SET_CAMPAIGN = "INSERT INTO pressroom_entry_mailing (entryid, campaign_id)"
            + " VALUES (?1, ?2) ON CONFLICT (entryid) DO UPDATE SET campaign_id = excluded.campaign_id";
    private static final String UNQUEUE = "UPDATE pressroom_entry_mailing SET state = NULL, due_at = NULL"
            + " WHERE entryid = ?1 AND state <> 'CANCELLED'";
    private static final String SENT_SINCE = "SELECT count(*) FROM weblogentry"
            + " WHERE websiteid = ?1 AND newsletter_sent_at > ?2";
    /** JPQL, so that the shared cache learns of it; the post's own update time stays as it was. */
    private static final String SENT = "UPDATE WeblogEntry e SET e.newsletterSentAt = ?1"
            + " WHERE e.id = ?2 AND e.newsletterSentAt IS NULL";

    private final JPAPersistenceStrategy strategy;

    public EntryMailings(JPAPersistenceStrategy strategy) {
        this.strategy = strategy;
    }

    /**
     * The post goes out at {@code due}, unless a person has said it should not. Committed on its own: it follows a
     * save that has committed, and failing must not leave that save's request with a broken transaction.
     */
    void queue(String entryId, Instant due) throws WebloggerException {
        commit(QUEUE, entryId, Timestamp.from(due));
    }

    /** The post no longer waits, nor is there a reason to show; a person's no stands. Committed on its own. */
    void unqueue(String entryId) throws WebloggerException {
        commit(UNQUEUE, entryId);
    }

    /** The posts to mail now, the longest due first. */
    List<String> due(Instant now) throws WebloggerException {
        return rows(sql(DUE).setParameter(1, Timestamp.from(now))).stream().map(String.class::cast).toList();
    }

    /** How often mailing this post has failed, when it is still to be mailed now; else empty. */
    Optional<Integer> attemptsIfDue(String entryId, Instant now) throws WebloggerException {
        return first(sql(IS_DUE).setParameter(1, Timestamp.from(now)).setParameter(2, entryId))
                .map(attempts -> ((Number) attempts).intValue());
    }

    /** How the automatic email of this post stands, or null when there is nothing to say. */
    MailingStatus status(WeblogEntry entry) throws WebloggerException {
        Optional<Object[]> waiting = first(sql(WAITING).setParameter(1, entry.getId())).map(Object[].class::cast);
        if (waiting.isPresent()) {
            Object[] row = waiting.get();
            return new MailingStatus(((Number) row[0]).intValue() == 0 ? State.WAITING : State.RETRYING,
                    ((Timestamp) row[1]).toInstant());
        }
        State ended = first(sql(ENDED).setParameter(1, entry.getId())).map(state -> State.valueOf((String) state))
                .orElse(null);
        // Publishing again gives a failed or limited post another turn, so only a person's no outlasts that.
        return ended == null || ended != State.CANCELLED && entry.getStatus() != PubStatus.PUBLISHED
                ? null : new MailingStatus(ended, null);
    }

    /** Ends the wait. @return false when the post was not waiting */
    boolean end(String entryId, State state) throws WebloggerException {
        return write(sql(END).setParameter(1, entryId).setParameter(2, state.name())) > 0;
    }

    void retryAt(String entryId, Instant at) throws WebloggerException {
        write(sql(RETRY).setParameter(1, entryId).setParameter(2, Timestamp.from(at)));
    }

    /** The campaign made for this post that may already have been started. */
    Optional<Long> campaign(String entryId) throws WebloggerException {
        return first(sql(CAMPAIGN).setParameter(1, entryId)).map(id -> ((Number) id).longValue());
    }

    void setCampaign(String entryId, long campaignId) throws WebloggerException {
        write(sql(SET_CAMPAIGN).setParameter(1, entryId).setParameter(2, campaignId));
    }

    /** How many of the weblog's posts were mailed, by hand or not, in the last {@code window}. */
    long sentWithin(String weblogId, Duration window, Instant now) throws WebloggerException {
        return first(sql(SENT_SINCE).setParameter(1, weblogId)
                .setParameter(2, Timestamp.from(now.minus(window)))).map(count -> ((Number) count).longValue())
                .orElse(0L);
    }

    /** Marks the post as mailed. */
    void sent(WeblogEntry entry, Instant at) throws WebloggerException {
        write(strategy.getEntityManager(true).createQuery(SENT).setParameter(1, Timestamp.from(at)).setParameter(2, entry.getId()));
    }

    private void commit(String sql, Object... parameters) throws WebloggerException {
        try (EntityManager em = strategy.getEntityManager(false).getEntityManagerFactory().createEntityManager()) {
            em.getTransaction().begin();
            Query query = em.createNativeQuery(sql);
            for (int i = 0; i < parameters.length; i++) {
                query.setParameter(i + 1, parameters[i]);
            }
            query.executeUpdate();
            em.getTransaction().commit();
        } catch (PersistenceException e) {
            throw new WebloggerException("post mailings could not be written", e);
        }
    }

    private Query sql(String sql) {
        return strategy.getNativeQuery(sql);
    }

    private static Optional<Object> first(Query query) throws WebloggerException {
        return rows(query).stream().findFirst().map(Object.class::cast);
    }

    private static List<?> rows(Query query) throws WebloggerException {
        try {
            return query.getResultList();
        } catch (PersistenceException e) {
            throw new WebloggerException("post mailings could not be read", e);
        }
    }

    private static int write(Query query) throws WebloggerException {
        try {
            return query.executeUpdate();
        } catch (PersistenceException e) {
            throw new WebloggerException("post mailings could not be written", e);
        }
    }
}
