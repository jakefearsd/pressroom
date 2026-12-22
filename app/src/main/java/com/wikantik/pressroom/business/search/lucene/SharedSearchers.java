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

package com.wikantik.pressroom.business.search.lucene;

import java.io.IOException;
import java.util.function.Supplier;

import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.store.AlreadyClosedException;
import org.apache.lucene.store.Directory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The searchers every search shares, refreshed by each index write before the
 * write returns. Lucene's {@link SearcherManager} hands them out; this class
 * adds what a long-lived manager needs around it: opening on first use,
 * replacing searchers that were closed or could not be refreshed, and never
 * making a search wait for a write.
 */
final class SharedSearchers {

    private static final Logger log = LoggerFactory.getLogger(SharedSearchers.class);

    // A search that finds its searchers closed under it reopens them; this
    // bounds how often before it gives up (see acquire).
    private static final int MAX_ACQUIRE_ATTEMPTS = 3;

    private final Supplier<Directory> directory;

    /**
     * Null until first use and after {@link #close}. Searches read it without
     * a lock (volatile); it is changed only under this object's monitor.
     * Package-private for the tests that close it from outside.
     */
    volatile SearcherManager searcherManager;

    /** @param directory where the index is, asked each time searchers are opened */
    SharedSearchers(Supplier<Directory> directory) {
        this.directory = directory;
    }

    /**
     * Opens searchers on the index as it is on disk, retiring any already held
     * rather than overwriting the only reference to them (and leaking their
     * files).
     *
     * @throws IllegalArgumentException when the index was written with an incompatible codec
     */
    synchronized void reopen() throws IOException {
        close();
        searcherManager = new SearcherManager(directory.get(), null);
    }

    /**
     * The current searcher, with a reference counted for the caller, who
     * must hand it to {@link #release} exactly once, in a
     * {@code finally}. Never blocks on an index write: a write in progress is
     * simply not visible yet, and every write {@linkplain #refresh
     * refreshes} the searchers before it returns.
     *
     * <p>The reference is what keeps the reader open past a later refresh,
     * which drops the manager's own reference to the reader it supersedes: a
     * search reads its hits' stored fields ({@code convertHitsToEntryList})
     * after the query, and a write can land in between.
     *
     * <p>Searchers closed between reading the field and acquiring from them
     * (a failed refresh, {@link #close}) are discarded and reopened, so
     * that race costs a reopen, not a failed search. A search after
     * the manager shut down therefore reopens searchers nothing will close, as
     * the lazily opened reader always did.
     *
     * @throws IOException if there is no readable index on disk (the
     *     searchers are opened on first use)
     */
    // `current` is the manager's own long-lived SearcherManager, published to
    // the field, not a resource this method owns: close()
    // closes it, on re-initialise, a failed refresh and shutdown.
    @SuppressWarnings("PMD.CloseResource")
    IndexSearcher acquire() throws IOException {
        for (int attempt = 1; ; attempt++) {
            SearcherManager current = searcherManager;
            if (current == null) {
                synchronized (this) {
                    current = searcherManager;
                    if (current == null) {
                        current = new SearcherManager(directory.get(), null);
                        searcherManager = current;
                    }
                }
            }
            try {
                return current.acquire();
            } catch (AlreadyClosedException closed) {
                // A failed refresh or close() closed these searchers
                // between the read above and the acquire: drop them (if
                // nothing has replaced them yet) and open fresh ones. Bounded,
                // so a manager that keeps closing under us fails the search
                // rather than spinning.
                if (attempt >= MAX_ACQUIRE_ATTEMPTS) {
                    throw closed;
                }
                discard(current);
            }
        }
    }

    /**
     * Lets go of a searcher {@link #acquire} returned; its reader
     * closes once nothing else holds it. A failure to close is logged, not
     * thrown: the caller is finished with the reader either way, and its
     * answer does not depend on the close. That includes a reader already
     * closed ({@code AlreadyClosedException}, unchecked), so a release can
     * never fail a search that has its answer.
     *
     * <p>Decrements the reader directly rather than through the manager that
     * handed it out, which {@link #reopen} or {@link #close} may have
     * closed and replaced since.
     */
    void release(IndexSearcher acquired) {
        try {
            acquired.getIndexReader().decRef();
        } catch (IOException | AlreadyClosedException ex) {
            log.warn("Unable to close a search index reader.", ex);
        }
    }

    /**
     * Makes the latest commit visible to every search that starts after this
     * returns; each index write calls it before it is done. Searches already
     * running finish on the reader they hold, which closes when the last of
     * them lets go.
     *
     * <p>If no searchers are open yet there is nothing to refresh: the first
     * search opens them on the latest commit. Reading the field under the
     * monitor matters there: a search opening them concurrently either
     * finished before this looks (and is refreshed) or starts after it (and
     * opens the commit this write made).
     *
     * <p>A refresh that fails (the reader closed behind the manager's back,
     * an I/O error) is logged and the searchers are discarded, so the next
     * search reopens them from disk rather than every search failing, or
     * answering without this write, from then on.
     */
    // `current` is the field's SearcherManager, owned (and closed) by
    // close(), not by this method.
    @SuppressWarnings("PMD.CloseResource")
    void refresh() {
        SearcherManager current;
        synchronized (this) {
            current = searcherManager;
        }
        if (current == null) {
            return;
        }
        try {
            current.maybeRefreshBlocking();
        } catch (IOException | IllegalStateException ex) {
            log.error("Unable to refresh the search index reader; reopening it on the next search", ex);
            discard(current);
        }
    }

    /**
     * Closes and forgets {@code failed}, but only if it is still the
     * installed instance: never one a concurrent re-initialise, or another
     * search's reopen, has put in its place since.
     */
    // The == is deliberate identity, as above.
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private synchronized void discard(SearcherManager failed) {
        if (searcherManager == failed) {
            close();
        }
    }

    /**
     * Drops the manager's reference to its current reader and forgets the
     * searchers, so the next search opens fresh ones. The reader closes now,
     * or when the last search still holding it lets go. A close that fails
     * (the reader already closed behind the manager's back) is logged; the
     * searchers are forgotten either way.
     */
    // It is closed, explicitly, below; try-with-resources would not fit: the
    // field must be cleared first, and a failed close is logged, not thrown.
    @SuppressWarnings("PMD.CloseResource")
    synchronized void close() {
        SearcherManager current = searcherManager;
        searcherManager = null;
        if (current != null) {
            try {
                current.close();
            } catch (IOException | IllegalStateException ex) {
                log.warn("Unable to close the search index reader.", ex);
            }
        }
    }
}
