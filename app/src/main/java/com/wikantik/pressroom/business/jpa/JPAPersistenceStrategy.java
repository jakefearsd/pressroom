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

package com.wikantik.pressroom.business.jpa;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;


import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import org.eclipse.persistence.descriptors.DescriptorEvent;
import org.eclipse.persistence.descriptors.DescriptorEventAdapter;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityManager;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;

import com.wikantik.pressroom.business.DatabaseProvider;


/**
 * Responsible for the lowest-level interaction with the JPA API: it owns the
 * thread-local unit of work every JPA manager shares.
 * {@link PressroomPersistenceUnit} builds the factory it opens them from.
 *
 * <p>One unit of work per thread: the first accessor opens an EntityManager
 * and a transaction, {@link #flush()} commits (then runs the
 * {@link #runAfterCommit} actions, only on success), and {@link #release()}
 * rolls back whatever is left and closes it. A caller that never calls
 * {@code release()} leaks the thread's EntityManager into the next request on
 * a pooled thread.
 *
 * <p>Built once, as the {@code WebloggerBeanConfig} bean, from the
 * {@code DatabaseProvider}; the managers take it in their constructors.
 */
// Every EntityManager handed out by getEntityManager()/getThreadLocalEntityManager()
// is the one thread-local instance held in the threadLocalEntityManager field --
// its lifecycle spans the whole unit of work (many calls into this class) and is
// closed exactly once, in release(), not by whichever method happened to fetch it.
// PMD's CloseResource has no way to see that field-scoped ownership across the
// dozen accessor methods below that each call getEntityManager(...) and return
// without closing it -- closing it in any of them would tear down every other
// manager call still in flight on this thread within the same request/transaction.
@SuppressWarnings("PMD.CloseResource")
public class JPAPersistenceStrategy {

    private static final Logger log =
        LoggerFactory.getLogger(JPAPersistenceStrategy.class);

    /** In FROM, so it runs whatever the planner makes of the select list. */
    private static final String LOCK_UNTIL_COMMIT =
            "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(?1, 0))";

    /** The shared form of {@link #LOCK_UNTIL_COMMIT}: it waits only for the exclusive one. */
    private static final String LOCK_SHARED_UNTIL_COMMIT =
            "SELECT 1 FROM pg_advisory_xact_lock_shared(hashtextextended(?1, 0))";

    private static final String CURRENT_LOCK_TIMEOUT = "SELECT current_setting('lock_timeout')";

    /** Transaction-local, so a rollback restores it too. */
    private static final String SET_LOCK_TIMEOUT = "SELECT set_config('lock_timeout', ?1, true)";

    /** PostgreSQL's lock_not_available: a lock_timeout expired. */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    /**
     * The thread local EntityManager.
     */
    private final ThreadLocal<EntityManager> threadLocalEntityManager = new ThreadLocal<>();

    /**
     * Callbacks queued to run once the CURRENT unit of work actually
     * commits -- see {@link #runAfterCommit} and {@link #flush()}.
     */
    private final ThreadLocal<List<Runnable>> pendingPostCommitActions = new ThreadLocal<>();

    /**
     * Work queued to run inside the CURRENT unit of work just before it
     * commits -- see {@link #beforeCommit} and {@link #flush()}. One per type.
     */
    private final ThreadLocal<Map<Class<?>, BeforeCommit>> pendingPreCommitActions = new ThreadLocal<>();

    /**
     * Set when this thread's commit failed, until {@link #release()}: the
     * transaction is gone, but the unit of work's entities still hold what it
     * tried to write. See {@link #hasUncommittedWork()}.
     */
    private final ThreadLocal<Boolean> failedCommit = new ThreadLocal<>();

    /** Work that runs in the transaction, immediately before its commit. */
    @FunctionalInterface
    public interface BeforeCommit {
        void run() throws WebloggerException;
    }

    /**
     * The EntityManagerFactory for this Pressroom instance.
     */
    private final EntityManagerFactory emf;
    
            
    /**
     * @param dbProvider where the database is and how to log in to it
     * @throws WebloggerException when the factory cannot be built or found
     */
    public JPAPersistenceStrategy(DatabaseProvider dbProvider) throws WebloggerException {
        this.emf = PressroomPersistenceUnit.createFactory(dbProvider);
    }

    /**
     * Reads the entity's row again, discarding unsaved changes to it.
     *
     * @param entity a managed entity; null and an entity no longer managed are ignored
     * @throws com.wikantik.pressroom.WebloggerException on any error
     */
    @SuppressFBWarnings(
            value = "DE_MIGHT_IGNORE",
            justification = "A refresh of an entity that is no longer managed is a no-op for "
                    + "the caller's purposes; the caller re-reads through the EntityManager "
                    + "either way, so there is nothing to log or act on.")
    public void refresh(Object entity) throws WebloggerException {
        if (entity == null) {
            return;
        }
        try {
            EntityManager em = getEntityManager(true);
            em.refresh(entity);
        } catch (Exception ignored) {
            // A refresh of an entity that is no longer managed is a no-op for
            // the caller's purposes; the caller re-reads through the
            // EntityManager either way. Nothing downstream can observe the
            // difference.
        }
    }
    /**
     * Registers a callback to run once the CURRENT unit of work actually
     * commits, i.e. after {@link #flush()}'s {@code commit()} call succeeds
     * -- not immediately.
     *
     * <p>Exists for state cached OUTSIDE the database (the motivating caller
     * is {@code VirtualHostRegistry}): invalidating such a cache the moment
     * a change is made, rather than once it is durable, leaves a window in
     * which a concurrent reader on a different connection can rebuild and
     * cache the cache from the still-uncommitted (pre-change) row -- and
     * with nothing invalidating it again afterward, that stale cache would
     * otherwise never be corrected. Queued rather than run immediately
     * because the actual commit happens later, in {@code flush()}, usually
     * called by the controller after one or more manager calls in the same
     * request.
     */
    public void runAfterCommit(Runnable action) {
        List<Runnable> actions = pendingPostCommitActions.get();
        if (actions == null) {
            actions = new ArrayList<>();
            pendingPostCommitActions.set(actions);
        }
        actions.add(action);
    }

    /**
     * The {@code type} action queued for the CURRENT unit of work, queued
     * from {@code factory} if there is none yet. It runs in {@link #flush()},
     * inside the transaction and just before the commit, in the order the
     * actions were first queued; {@link #release()} discards it.
     *
     * <p>For work that must see, and be serialised against, everything else
     * the transaction wrote: {@code TagAggregateStore} recounts the tags a
     * transaction touched here, so it takes each aggregate row lock once, in
     * one order, after all of the transaction's other writes.
     */
    public <T extends BeforeCommit> T beforeCommit(Class<T> type, Supplier<T> factory) {
        Map<Class<?>, BeforeCommit> actions = pendingPreCommitActions.get();
        if (actions == null) {
            actions = new LinkedHashMap<>();
            pendingPreCommitActions.set(actions);
        }
        return type.cast(actions.computeIfAbsent(type, k -> factory.get()));
    }

    /**
     * Flush changes to the datastore, commit transaction, release em.
     * @throws com.wikantik.pressroom.WebloggerException on any error
     */
    public void flush() throws WebloggerException {
        // Snapshot and clear BEFORE attempting the commit -- regardless of
        // whether it succeeds, these actions must not survive to leak into
        // whatever this thread does next (a pooled request-handling thread
        // reused for an unrelated later request). They are only actually run
        // below once the commit has genuinely succeeded.
        List<Runnable> actions = pendingPostCommitActions.get();
        pendingPostCommitActions.remove();
        Map<Class<?>, BeforeCommit> preCommit = pendingPreCommitActions.get();
        pendingPreCommitActions.remove();

        try {
            if (preCommit != null) {
                for (BeforeCommit action : preCommit.values()) {
                    action.run();
                }
            }
            EntityManager em = getEntityManager(true);
            em.getTransaction().commit();
        } catch (PersistenceException pe) {
            failedCommit.set(Boolean.TRUE);
            // Whatever a row-write listener queued inside the failed commit
            // must not run after a later, unrelated one on this thread.
            pendingPostCommitActions.remove();
            throw new WebloggerException(pe);
        }

        // Queued while committing: by a row-write listener (onRowWrite), which
        // runs inside the commit. Only a successful commit gets here.
        List<Runnable> queuedByTheCommit = pendingPostCommitActions.get();
        pendingPostCommitActions.remove();

        runAll(actions);
        runAll(queuedByTheCommit);
    }

    /**
     * Runs each action whatever the others do. The commit has succeeded, so a
     * failing action is logged rather than reported as a failed save, and it
     * must not cost the actions after it (a cache invalidation lost here
     * would leave the cache stale with nothing to correct it).
     */
    private static void runAll(List<Runnable> actions) {
        if (actions == null) {
            return;
        }
        for (Runnable action : actions) {
            try {
                action.run();
            } catch (RuntimeException e) {
                log.error("An after-commit action failed; the others still run", e);
            }
        }
    }

    /**
     * Runs {@code onWrite} each time a row of {@code type} is inserted,
     * updated or deleted, on the committing thread and inside its commit --
     * whichever manager call or dirty-checked edit the write came from.
     * {@link #runAfterCommit} works from there: the action runs once that
     * commit has succeeded.
     */
    public void onRowWrite(Class<?> type, Runnable onWrite) {
        DescriptorEventAdapter listener = new DescriptorEventAdapter() {
            @Override
            public void postWrite(DescriptorEvent event) {
                onWrite.run();
            }

            @Override
            public void postDelete(DescriptorEvent event) {
                onWrite.run();
            }
        };
        emf.unwrap(JpaEntityManagerFactory.class).getServerSession()
                .getDescriptor(type).getEventManager().addListener(listener);
    }
    
    /**
     * Release database session, rolls back any uncommitted changes. Tolerates
     * being called more than once: the {@code Weblogger} bean's {@code
     * destroyMethod="shutdown"} and a caller invoking {@code
     * Weblogger.shutdown()} directly can both reach here for the same
     * instance (see {@link #shutdown()}'s javadoc for the exact dual-
     * invocation), and {@code JPAWebloggerImpl.shutdown()} calls {@code
     * release()} before closing the {@code EntityManagerFactory}, so a second
     * pass lands here against an already-closed factory. Once closed,
     * {@code EntityManagerFactory.createEntityManager()} throws {@code
     * IllegalStateException}, which without this guard was caught below and
     * logged at ERROR on every graceful stop.
     */
    // Not try-with-resources: the EntityManager is acquired inside the guarded
    // block, its failed close is logged at debug (a rollback failure is the
    // error worth reporting), and the thread-local is removed after both.
    @SuppressWarnings("PMD.UseTryWithResources")
    public void release() {
        // Whatever this thread's transaction did or did not commit, any
        // post-commit actions queued via runAfterCommit() and never drained
        // by a flush() call (an exception before the controller reached it,
        // or simply no save this request) must not survive to run against a
        // LATER, unrelated transaction on a thread a pool hands out again.
        pendingPostCommitActions.remove();
        pendingPreCommitActions.remove();
        failedCommit.remove();

        if (emf == null || !emf.isOpen()) {
            threadLocalEntityManager.remove();
            return;
        }
        EntityManager em = null;
        try {
            em = getEntityManager(false);
            if (isTransactionActive(em)) {
                em.getTransaction().rollback();
            }
        } catch (Exception e) {
            log.error("error during releasing database session", e);
        } finally {
            if (em != null) {
                try {
                    em.close();
                } catch (Exception e) {
                    log.debug("error during closing EntityManager", e);
                }
            }
            threadLocalEntityManager.remove();
        }
    }
    
    /**
     * Store object using an existing transaction.
     * @param obj the object to persist
     * @return the object persisted
     * @throws com.wikantik.pressroom.WebloggerException on any error
     */
    public Object store(Object obj) throws WebloggerException {
        EntityManager em = getEntityManager(true);
        if (!em.contains(obj)) {
            // If entity is not managed we can assume it is new
            em.persist(obj);
        }
        return obj;
    }
    
    /**
     * Remove object from persistence storage.
     * @param clazz the class of object to remove
     * @param id the id of the object to remove
     * @throws WebloggerException on any error deleting object
     */
    public void remove(Class<?> clazz, String id) throws WebloggerException {
        EntityManager em = getEntityManager(true);
        Object po = em.find(clazz, id);
        em.remove(po);
    }
    
    /**
     * Remove object from persistence storage.
     * @param po the persistent object to remove
     * @throws com.wikantik.pressroom.WebloggerException on any error
     */
    public void remove(Object po) throws WebloggerException {
        EntityManager em = getEntityManager(true);
        em.remove(po);
    }
    
    /**
     * Remove object from persistence storage.
     * @param pos the persistent objects to remove
     * @throws com.wikantik.pressroom.WebloggerException on any error
     */
    public void removeAll(Collection<?> pos) throws WebloggerException {
        EntityManager em = getEntityManager(true);
        for (Object obj : pos) {
            em.remove(obj);
        }
    }
    
    /**
     * Retrieve object, no transaction needed.
     * @param clazz the class of object to retrieve
     * @param id the id of the object to retrieve
     * @return the object retrieved
     * @throws WebloggerException on any error retrieving object
     */
    public <T> T load(Class<T> clazz, String id) throws WebloggerException {
        EntityManager em = getEntityManager(false);
        return em.find(clazz, id);
    }
    
    /**
     * Whether this thread's unit of work may see anything other than what is
     * committed: it has begun a transaction (every write does: {@code store},
     * {@code remove}, a bulk update, a flushing query) that has not committed
     * yet, or its commit failed and it has not been released.
     *
     * <p>For caches of values read through the unit of work: while this is
     * true they must neither answer nor be filled. The weblog it saved may
     * carry a {@code lastModified} that never commits, or one that commits
     * with changes the no-flush queries ({@link #getNamedQuery}) could not
     * see; either, remembered, would be served as current. A unit of work
     * that has only read sees exactly what is committed, apart from edits
     * made to managed entities and never saved, which no query flushes.
     */
    public boolean hasUncommittedWork() {
        if (failedCommit.get() != null) {
            return true;
        }
        EntityManager em = threadLocalEntityManager.get();
        return isTransactionActive(em);
    }

    /**
     * Return true if a transaction is active on the current EntityManager.
     * @param em the persistence manager
     * @return true if the persistence manager is not null and has an active
     *         transaction
     */
    private boolean isTransactionActive(EntityManager em) {
        return em != null && em.getTransaction().isActive();
    }
    
    /**
     * Get the EntityManager associated with the current thread of control.
     * @param isTransactionRequired true if a transaction is begun if not
     * already active
     * @return the EntityManager
     */
    public EntityManager getEntityManager(boolean isTransactionRequired) {
        EntityManager em = getThreadLocalEntityManager();
        if (isTransactionRequired && !em.getTransaction().isActive()) {
            em.getTransaction().begin();
        }
        return em;
    }
    
    /**
     * Get the current ThreadLocal EntityManager
     */
    private EntityManager getThreadLocalEntityManager() {
        EntityManager em = threadLocalEntityManager.get();
        if (em == null) {
            em = emf.createEntityManager();
            threadLocalEntityManager.set(em);
        }
        return em;
    }
    
    /**
     * Get named query that does not see this unit of work's unwritten changes (FlushModeType.COMMIT)
     * @param queryName the name of the query
     * @throws com.wikantik.pressroom.WebloggerException on any error
     */
    public Query getNamedQuery(String queryName)
    throws WebloggerException {
        EntityManager em = getEntityManager(false);
        Query q = em.createNamedQuery(queryName);
        // Not flushed first, for speed, and callers rely on it: the query
        // answers from what is in the database, not from pending changes.
        q.setFlushMode(FlushModeType.COMMIT);
        return q;
    }

    /**
     * Get named TypedQuery that does not see this unit of work's unwritten changes (FlushModeType.COMMIT)
     * Preferred over getNamedQuery(String) due to it being typesafe.
     * @param queryName the name of the query
     * @param resultClass return type of query
     * @throws com.wikantik.pressroom.WebloggerException on any error
     */
    public <T> TypedQuery<T> getNamedQuery(String queryName, Class<T> resultClass)
            throws WebloggerException {
        EntityManager em = getEntityManager(false);
        TypedQuery<T> q = em.createNamedQuery(queryName, resultClass);
        // Not flushed first, for speed, and callers rely on it: the query
        // answers from what is in the database, not from pending changes.
        q.setFlushMode(FlushModeType.COMMIT);
        return q;
    }

    /**
     * Get named query with default flush mode (usually FlushModeType.AUTO)
     * FlushModeType.AUTO writes this unit of work's changes to the database before the
     * statement runs, so that it sees them. It does not commit them; {@link #flush()} does.
     *
     * @param queryName the name of the query
     * @param resultClass return type of query
     * @throws com.wikantik.pressroom.WebloggerException on any error
     */
    public <T> TypedQuery<T> getNamedQueryFlushFirst(String queryName, Class<T> resultClass)
            throws WebloggerException {
        EntityManager em = getEntityManager(true);
        return em.createNamedQuery(queryName, resultClass);
    }

    /**
     * Create query from queryString that does not see this unit of work's unwritten changes (FlushModeType.COMMIT)
     * @param queryString the query
     * @throws com.wikantik.pressroom.WebloggerException on any error
     */
    public Query getDynamicQuery(String queryString)
    throws WebloggerException {
        EntityManager em = getEntityManager(false);
        Query q = em.createQuery(queryString);
        // Not flushed first, for speed, and callers rely on it: the query
        // answers from what is in the database, not from pending changes.
        q.setFlushMode(FlushModeType.COMMIT);
        return q;
    }

    /**
     * Create TypedQuery from queryString that does not see this unit of work's unwritten changes (FlushModeType.COMMIT)
     * Preferred over getDynamicQuery(String) due to it being typesafe.
     * @param queryString the query
     * @param resultClass return type of query
     * @throws com.wikantik.pressroom.WebloggerException on any error
     */
    public <T> TypedQuery<T> getDynamicQuery(String queryString, Class<T> resultClass)
            throws WebloggerException {
        EntityManager em = getEntityManager(false);
        TypedQuery<T> q = em.createQuery(queryString, resultClass);
        // Not flushed first, for speed, and callers rely on it: the query
        // answers from what is in the database, not from pending changes.
        q.setFlushMode(FlushModeType.COMMIT);
        return q;
    }

    /**
     * Get named update query with default flush mode (usually FlushModeType.AUTO)
     * FlushModeType.AUTO writes this unit of work's changes to the database before the
     * statement runs, so that it sees them. It does not commit them; {@link #flush()} does.
     * @param queryName the name of the query
     * @throws com.wikantik.pressroom.WebloggerException on any error
     */
    public Query getNamedUpdate(String queryName)
    throws WebloggerException {
        EntityManager em = getEntityManager(true);
        return em.createNamedQuery(queryName);
    }

    /**
     * Native SQL in the current transaction (one is begun if none is
     * active). Default flush mode, so pending changes are written first.
     * For the little JPQL cannot express -- {@code TagAggregateStore}'s
     * {@code INSERT ... ON CONFLICT} and recounts -- and only with constant
     * SQL; values go through parameters.
     * @param sql the statement, never built from input
     */
    public Query getNativeQuery(String sql) {
        EntityManager em = getEntityManager(true);
        return em.createNativeQuery(sql);
    }

    /**
     * Takes a PostgreSQL transaction-scoped advisory lock on {@code key},
     * waiting at most {@code timeoutSeconds} for whoever holds it; it is
     * released when the current unit of work commits or rolls back
     * ({@link #flush()}, {@link #release()}).
     *
     * <p>It is taken on the connection that will commit, not on a pooled
     * read connection in autocommit, where it would end with the statement:
     * EclipseLink begins the database transaction for a native query run in
     * an active transaction ({@code QueryImpl.executeReadQuery}), once. Do not
     * begin it here as well: {@code UnitOfWork.beginEarlyTransaction} does not
     * check whether it already has, a second call nests the transaction, and
     * the commit then ends only the inner level, leaving the connection idle
     * in transaction and the lock held ({@code EntryAnchorUniquenessTest}
     * pins both: held until the commit, released by it). Nothing is flushed
     * first, so a caller that has not written yet holds no row lock while it
     * waits here.
     *
     * <p>The wait is bounded by a transaction-local {@code lock_timeout},
     * put back as it was once the lock is held, so no other statement of the
     * transaction inherits it. A timeout aborts the database transaction; the
     * caller must fail the unit of work, which {@link #release()} rolls back.
     *
     * @param key names what is locked; hashed to PostgreSQL's 64-bit lock key
     * @param timeoutSeconds the longest wait; 0 waits forever
     * @return false when the wait timed out
     */
    public boolean lockUntilCommit(String key, int timeoutSeconds) throws WebloggerException {
        return lockUntilCommit(LOCK_UNTIL_COMMIT, key, timeoutSeconds);
    }

    /**
     * {@link #lockUntilCommit(String, int)} in shared mode: holders of the
     * shared lock on {@code key} never wait for one another, only for a holder
     * of the exclusive one, which in turn waits for all of them. Everything
     * else (the transaction it is taken in, the bounded wait, the release at
     * commit or rollback) is as there.
     *
     * @return false when the wait timed out; the caller must fail the unit of work
     */
    public boolean lockSharedUntilCommit(String key, int timeoutSeconds) throws WebloggerException {
        return lockUntilCommit(LOCK_SHARED_UNTIL_COMMIT, key, timeoutSeconds);
    }

    private boolean lockUntilCommit(String lockSql, String key, int timeoutSeconds) throws WebloggerException {
        EntityManager em = getEntityManager(true);
        Object previous = nativeQuery(em, CURRENT_LOCK_TIMEOUT).getSingleResult();
        nativeQuery(em, SET_LOCK_TIMEOUT).setParameter(1, timeoutSeconds + "s").getSingleResult();
        try {
            nativeQuery(em, lockSql).setParameter(1, key).getSingleResult();
        } catch (PersistenceException e) {
            if (hasSqlState(e, LOCK_NOT_AVAILABLE)) {
                return false;
            }
            throw new WebloggerException("Could not take lock " + key, e);
        }
        nativeQuery(em, SET_LOCK_TIMEOUT).setParameter(1, previous).getSingleResult();
        return true;
    }

    private static Query nativeQuery(EntityManager em, String sql) {
        Query q = em.createNativeQuery(sql);
        q.setFlushMode(FlushModeType.COMMIT);
        return q;
    }

    private static boolean hasSqlState(Throwable failure, String sqlState) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sqlState.equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Shut down the EntityManagerFactory. Tolerates being called more than
     * once: the {@code Weblogger} bean's {@code destroyMethod="shutdown"} and
     * a caller invoking {@code Weblogger.shutdown()} directly can both reach
     * here for the same instance, and EclipseLink's {@code EntityManagerFactory.close()}
     * throws {@code IllegalStateException} on a second close. {@link #release()}
     * guards against this same dual invocation, since {@code
     * JPAWebloggerImpl.shutdown()} calls {@code release()} before this method
     * on every pass.
     */
    public void shutdown() {
        if (emf != null && emf.isOpen()) {
            emf.close();
        }
    }
}
