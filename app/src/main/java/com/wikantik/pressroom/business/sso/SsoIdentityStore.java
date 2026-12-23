package com.wikantik.pressroom.business.sso;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.jpa.JPAPersistenceStrategy;
import com.wikantik.pressroom.pojos.User;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * The SQL of {@code pressroom_sso_identity} (V070): which account each
 * (issuer, subject) belongs to. No entity maps it: every statement is native,
 * constant, and runs in the current unit of work, which the caller commits.
 */
@Component
public class SsoIdentityStore {

    private static final String FIND =
            "SELECT user_id FROM pressroom_sso_identity WHERE issuer = ?1 AND subject = ?2";
    private static final String OF = "SELECT issuer, subject FROM pressroom_sso_identity"
            + " WHERE user_id = ?1 ORDER BY issuer, subject";
    private static final String ISSUERS = "SELECT DISTINCT user_id, issuer FROM pressroom_sso_identity";
    /** To the millisecond the column holds. A row deleted and added again has another. */
    private static final String CONNECTED_AT = "SELECT CAST(extract(epoch FROM created) * 1000 AS bigint)"
            + " FROM pressroom_sso_identity WHERE user_id = ?1 AND issuer = ?2 AND subject = ?3";
    /** A conflict waits for an overlapping insert of the same pair, then stores nothing. */
    private static final String ADD = "INSERT INTO pressroom_sso_identity (issuer, subject, user_id)"
            + " VALUES (?1, ?2, ?3) ON CONFLICT DO NOTHING";
    private static final String REMOVE =
            "DELETE FROM pressroom_sso_identity WHERE user_id = ?1 AND issuer = ?2";
    private static final String MOVE_ALL =
            "UPDATE pressroom_sso_identity SET user_id = ?2 WHERE user_id = ?1";
    /** Stronger than the share a foreign key takes, so nobody else can add a row that names the account. */
    private static final String LOCK = "SELECT id FROM pressroom_user WHERE id = ?1 FOR UPDATE";

    /** One identity at a provider. */
    public record SsoIdentity(String issuer, String subject) { }

    private final Supplier<JPAPersistenceStrategy> strategy;

    /** @param strategy resolved on first use: the business tier is built lazily, after this bean */
    @Autowired
    public SsoIdentityStore(ObjectProvider<JPAPersistenceStrategy> strategy) {
        this.strategy = strategy::getObject;
    }

    /** @param strategy the business tier's own, for a manager that is part of it */
    public SsoIdentityStore(JPAPersistenceStrategy strategy) {
        this.strategy = () -> strategy;
    }

    /** The id of the account holding this identity. */
    public Optional<String> findUserId(String issuer, String subject) throws WebloggerException {
        return rows(query(FIND).setParameter(1, issuer).setParameter(2, subject)).stream()
                .findFirst().map(String.class::cast);
    }

    /** The providers each account holds an identity at, by account id, in one read. An account with none is absent. */
    public Map<String, Set<String>> issuersByAccount() throws WebloggerException {
        Map<String, Set<String>> issuers = new HashMap<>();
        for (Object row : rows(query(ISSUERS))) {
            Object[] columns = (Object[]) row;
            issuers.computeIfAbsent((String) columns[0], id -> new HashSet<>()).add((String) columns[1]);
        }
        return issuers;
    }

    /** The account's identities, ordered by issuer then subject. */
    public List<SsoIdentity> of(String userId) throws WebloggerException {
        List<SsoIdentity> identities = new ArrayList<>();
        for (Object row : rows(query(OF).setParameter(1, userId))) {
            Object[] columns = (Object[]) row;
            identities.add(new SsoIdentity((String) columns[0], (String) columns[1]));
        }
        return identities;
    }

    /**
     * When the account was given this identity, by the database's clock: for telling one connection from a
     * later one of the same identity by equality, never for comparing with another clock.
     *
     * @return epoch milliseconds, or empty when the account does not hold it
     */
    public Optional<Long> connectedAt(String userId, String issuer, String subject) throws WebloggerException {
        return rows(query(CONNECTED_AT).setParameter(1, userId).setParameter(2, issuer).setParameter(3, subject))
                .stream().findFirst().map(at -> ((Number) at).longValue());
    }

    /**
     * Gives the account this identity; nothing changes when it already holds it.
     *
     * @throws WebloggerException when another account holds it, or on a store problem
     */
    public void add(String userId, String issuer, String subject) throws WebloggerException {
        int added = write(query(ADD).setParameter(1, issuer).setParameter(2, subject).setParameter(3, userId));
        if (added == 0 && !findUserId(issuer, subject).equals(Optional.of(userId))) {
            throw new WebloggerException("the identity belongs to another account");
        }
    }

    /** Takes away the account's identities at this issuer. */
    public void remove(String userId, String issuer) throws WebloggerException {
        write(query(REMOVE).setParameter(1, userId).setParameter(2, issuer));
    }

    /** Gives every identity of one account to another. */
    public void moveAll(String fromUserId, String toUserId) throws WebloggerException {
        write(query(MOVE_ALL).setParameter(1, fromUserId).setParameter(2, toUserId));
    }

    /**
     * Holds these accounts until the unit of work ends, and reads them again as they are now. A write
     * elsewhere that names one of them (a comment, a save) is either waited for here or waits for this.
     * Always in one order, so two callers cannot each hold what the other wants.
     *
     * @param accounts managed in this unit of work, with no unsaved change
     * @throws WebloggerException when one of them no longer exists, or on a store problem
     */
    public void lockAccounts(User... accounts) throws WebloggerException {
        List<User> ordered = Stream.of(accounts).sorted(Comparator.comparing(User::getId)).toList();
        for (User account : ordered) {
            if (rows(query(LOCK).setParameter(1, account.getId())).isEmpty()) {
                throw new WebloggerException("the account no longer exists");
            }
            try {
                strategy.get().getEntityManager(true).refresh(account);
            } catch (PersistenceException e) {
                throw new WebloggerException("the account could not be read again", e);
            }
        }
    }

    private static List<?> rows(Query q) throws WebloggerException {
        try {
            return q.getResultList();
        } catch (PersistenceException e) {
            throw new WebloggerException("sign-in identities could not be read", e);
        }
    }

    /** Also writes the unit of work's pending changes first, so their failures arrive here too. */
    private static int write(Query q) throws WebloggerException {
        try {
            return q.executeUpdate();
        } catch (PersistenceException e) {
            throw new WebloggerException("sign-in identities could not be written", e);
        }
    }

    private Query query(String sql) {
        return strategy.get().getNativeQuery(sql);
    }
}
