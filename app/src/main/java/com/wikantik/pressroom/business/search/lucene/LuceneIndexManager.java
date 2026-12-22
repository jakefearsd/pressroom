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

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.business.discovery.DiscoveryEligibility;
import org.apache.lucene.index.Term;
import org.apache.lucene.queries.mlt.MoreLikeThis;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.en.EnglishAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.index.DocValues;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.ReaderUtil;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.StoredFields;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.store.Directory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.InitializationException;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.search.IndexManager;
import com.wikantik.pressroom.business.search.SearchHit;
import com.wikantik.pressroom.business.search.SearchHits;
import com.wikantik.pressroom.business.search.SearchSpec;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.wrapper.WeblogEntryWrapper;

/**
 * Lucene implementation of IndexManager. This is the central entry point into
 * the Lucene searching API.
 *
 * <p>Whether the index on disk is trusted at startup rests on two files in the
 * index directory, which answer different questions:
 * <ul>
 * <li>{@code .index-inconsistent} (the in-use marker): did the last run shut
 * down cleanly? {@link #initialize()} creates it and {@link #shutdown()}
 * deletes it, so finding it at startup means a run died with writes possibly
 * half-done; the index is emptied and fully rebuilt.</li>
 * <li>{@code .index-schema} (the schema marker): does the index hold a
 * <em>completed</em> build in the current layout? It is written only when a
 * full rebuild commits (a site with nothing to index still completes one),
 * never when an empty index is created. A start that finds it missing,
 * unreadable or naming another version empties the index and rebuilds. So a
 * rebuild that fails, or a JVM stopped during it, leaves no current marker,
 * and the next start rebuilds again instead of trusting an empty index.
 * Searches during that rebuild see the empty index until its single commit.
 * Deleting the index deletes both files.</li>
 * </ul>
 * 
 * @author Mindaugas Idzelis (min@idzelis.com)
 * @author mraible (formatting and making indexDir configurable)
 */
public class LuceneIndexManager implements IndexManager {

    private final Weblogger pressroom;

    private static final Logger log = LoggerFactory.getLogger(LuceneIndexManager.class);

    /** The index layout version; an index stamped with anything else is rebuilt at startup. */
    // 3: every document carries a kind (entry or page), and pages are indexed
    static final int SCHEMA_VERSION = 3;

    private boolean searchEnabled;

    private final IndexFiles files;

    /** Package-private for the tests that close it from outside. */
    final SharedSearchers searchers;

    private final IndexedWeblogNames indexedNames = new IndexedWeblogNames();

    // volatile: written during initialize() (the bootstrap thread) and read
    // via isInconsistentAtStartup() from whatever thread later asks -- an
    // admin request thread, unrelated to the one that bootstrapped search.
    private volatile boolean inconsistentAtStartup;

    /**
     * Scheduled index writes that have not ended: counted when handed to the
     * thread manager, uncounted when the write ends, however it ends. A task
     * the thread manager drops unrun stays counted, which is the safe
     * direction: {@link #shutdown} then keeps the in-use marker.
     */
    private final AtomicInteger unfinishedWrites = new AtomicInteger();

    // Serialises index writes -- only one IndexWriter may hold the
    // directory's lock -- and nothing else: searches never take it.
    private final ReentrantLock writeLock = new ReentrantLock();

    /** About how long a result's passage is. */
    private static final int SNIPPET_CHARS = 160;

    /**
     * The one analyzer this manager's parsing, snippets, MoreLikeThis and
     * index writers use (Lucene analyzers are thread-safe and reusable). Made
     * with the manager and never closed: it lives as long as the manager, and
     * a search may still run after {@link #shutdown()} (see acquireSearcher).
     * The writers wrap it in a {@code LimitTokenCountAnalyzer} each, whose
     * close does not close it.
     */
    private final Analyzer analyzer;

    /** The tier an {@link IndexOperation} resolves entry authors through. */
    Weblogger weblogger() {
        return pressroom;
    }

    /**
     * The manager over the configured index directory ({@code search.index.dir}).
     * There must be only one per directory: a second would contend for
     * Lucene's write lock and clear the first one's in-use marker.
     */
    public LuceneIndexManager(Weblogger pressroom) {
        // system properties in the value are already expanded by WebloggerConfig
        this(pressroom, WebloggerConfig.getProperty("search.index.dir").replace('/', File.separatorChar));
    }

    /** Over a given index directory, so that a test need not share the configured one. */
    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "search.enabled, compared with false in any case, is operator configuration "
                    + "(pressroom.properties or the environment); no request reaches it.")
    LuceneIndexManager(Weblogger pressroom, String indexDir) {
        this.pressroom = pressroom;
        this.searchEnabled = !"false".equalsIgnoreCase(WebloggerConfig.getProperty("search.enabled"));
        this.files = new IndexFiles(indexDir, SCHEMA_VERSION);
        this.searchers = new SharedSearchers(files::directory);
        this.analyzer = newAnalyzer();

        log.info("search enabled: {}", this.searchEnabled);
        log.info("index dir: {}", indexDir);
    }

    @Override
    public void initialize() throws InitializationException {

        // only initialize the index if search is enabled
        if (!this.searchEnabled) {
            return;
        }

        inconsistentAtStartup = files.beginRun();

        // An index laid out by an earlier build, one whose stamp cannot be
        // read (fail closed), or one whose last full build never completed
        // is emptied and rebuilt in the background; the rebuild writes the
        // stamp when it commits (see the class comment).
        if (!files.schemaIsCurrent()) {
            log.info("Index schema is not a completed version {} build; rebuilding the index.", SCHEMA_VERSION);
            inconsistentAtStartup = true;
            files.delete();
            files.createEmpty(analyzer);
            // delete() removes every file, the in-use marker too
            files.markInUse();
        }

        if (files.exists()) {
            openSearcherOrReplaceIndex();
        } else {
            log.debug("Creating index");
            inconsistentAtStartup = true;
            files.delete();
            files.createEmpty(analyzer);
        }

        if (inconsistentAtStartup) {
            log.info("Index was inconsistent. Rebuilding index in the background...");
            try {
                rebuildWeblogIndex();
            } catch (WebloggerException ex) {
                log.error("ERROR: scheduling re-index operation", ex);
            }
        } else {
            // the index holds each blog's name as it is now: learn them,
            // so the first rename after this start is caught
            noteEveryWeblog();
            log.info("Index initialized and ready for use.");
        }
    }

    /**
     * Opens the searchers on the existing index; one that cannot be read
     * (an IllegalArgumentException is an incompatible codec) is replaced by
     * an empty index and scheduled for a rebuild.
     */
    private void openSearcherOrReplaceIndex() {
        try {
            searchers.reopen();
        } catch (IOException | IllegalArgumentException ex) {
            log.warn("Failed to open search index, scheduling rebuild.", ex);
            inconsistentAtStartup = true;
            files.delete();
            // an empty index in its place, as on the unclean-shutdown
            // path: until the rebuild commits, searches (which never wait
            // for it) find nothing rather than fail
            files.createEmpty(analyzer);
        }
    }

    @Override
    public void rebuildWeblogIndex() throws WebloggerException {
        scheduleIndexOperation(new RebuildWebsiteIndexOperation(pressroom, this, null));
    }

    @Override
    public void rebuildWeblogIndex(Weblog website) throws WebloggerException {
        scheduleIndexOperation(new RebuildWebsiteIndexOperation(pressroom, this, website));
    }

    @Override
    public void removeWeblogIndex(Weblog website) throws WebloggerException {
        scheduleIndexOperation(new RemoveWebsiteIndexOperation(pressroom, this, website));
    }

    @Override
    public void addEntryReIndexOperation(WeblogEntry entry) throws WebloggerException {
        scheduleIndexOperation(new ReIndexEntryOperation(pressroom, this, entry.getId()));
    }

    @Override
    public void removeEntryIndexOperation(WeblogEntry entry) throws WebloggerException {
        executeIndexOperationNow(new RemoveEntryOperation(this, entry.getId()));
    }

    @Override
    public void noteWeblog(Weblog weblog) {
        // runs on every blog save, including those a publish causes: an
        // in-memory compare, and nothing it does may fail the save
        if (weblog == null) {
            return;
        }
        String handle = weblog.getHandle();
        try {
            if (handle == null) {
                return;
            }
            if (indexedNames.note(weblog)) {
                // the name, tagline and each post's category name are part of each of the blog's posts
                rebuildWeblogIndex(weblog);
            }
        } catch (WebloggerException | RuntimeException e) {
            log.warn("Could not reindex renamed weblog {}", handle, e);
        }
    }

    /**
     * Learns every blog's name and tagline as the index now holds them, so
     * {@link #noteWeblog} catches the first rename after a start. Called when a full rebuild commits and at startup
     * over a current index. A failure leaves the names unlearned: logged, and
     * a rename is then caught from its blog's second save, as before.
     */
    void noteEveryWeblog() {
        try {
            for (Weblog blog : pressroom.getWeblogManager().getWeblogs(null, null, null, null, 0, -1)) {
                if (blog.getHandle() != null) {
                    indexedNames.note(blog);
                }
            }
        } catch (WebloggerException | RuntimeException e) {
            log.warn("Could not read the blogs' names; a blog renamed before its next save is reindexed late", e);
        }
    }

    /**
     * A full rebuild has committed: the index now holds a completed build in
     * the current layout, so the schema marker may say so, and it holds every
     * blog's current name.
     */
    void fullRebuildCompleted() {
        files.writeSchemaMarker();
        noteEveryWeblog();
    }

    @Override
    public SearchHits find(SearchSpec spec, URLStrategy urlStrategy) throws WebloggerException {
        boolean needsBlog = spec.scope() != SearchSpec.Scope.SITE;
        if (needsBlog && (spec.weblogHandle() == null || spec.weblogHandle().isBlank())) {
            // never fall through to a search of the whole site
            throw new IllegalArgumentException(spec.scope() + " search needs a blog handle");
        }
        Set<String> eligibleHandles = null;
        if (spec.scope() != SearchSpec.Scope.BLOG) {
            eligibleHandles = eligibleHandles();
            if (eligibleHandles.isEmpty()) {
                return SearchHits.NONE;
            }
        }

        // try-with-resources: the operation holds a counted reference to the
        // searcher it queried (see acquireSearcher), and it must hold it
        // past the query, through convertHitsToEntryList's stored-field
        // reads -- a write landing in between would otherwise close the
        // reader under this search. Closing the operation here
        // lets go on every path out: hits, no hits, a query the parser
        // rejected, a conversion that threw.
        try (SearchOperation search = new SearchOperation(this)) {
            search.setTerm(spec.words());
            if (spec.scope() == SearchSpec.Scope.BLOG) {
                search.setWeblogHandle(spec.weblogHandle());
            } else {
                search.restrictToSite(eligibleHandles);
                if (spec.scope() == SearchSpec.Scope.OTHER_BLOGS) {
                    search.excludeHandle(spec.weblogHandle());
                }
            }
            if (spec.category() != null) {
                search.setCategory(spec.category());
            }
            if (spec.locale() != null) {
                search.setLocale(spec.locale());
            }

            executeIndexOperationNow(search);
            if (search.getResultsCount() >= 0) {
                return convertHitsToEntryList(search.getResults().scoreDocs, search, spec,
                        search.isAnyWordFallback(), urlStrategy);
            }
            throw new WebloggerException("Error executing search");
        }
    }

    @Override
    public List<String> moreLikeThis(WeblogEntry entry, int max) {
        if (!searchEnabled || entry == null || entry.getId() == null || max <= 0
                || entry.getWebsite() == null || entry.getWebsite().getHandle() == null) {
            return List.of();
        }
        IndexSearcher searcher = null;
        try {
            searcher = acquireSearcher();
            return similar(searcher, entry, max);
        } catch (IOException | RuntimeException e) {
            log.warn("Could not pick posts like entry {}; the page falls back to tags", entry.getId(), e);
            return List.of();
        } finally {
            if (searcher != null) {
                releaseSearcher(searcher);
            }
        }
    }

    @Override
    public void reindexPage(WeblogPage page) {
        // runs after every page save commits: queued, never waited on, and
        // nothing it does may reach the save
        if (page == null || page.getId() == null) {
            return;
        }
        try {
            scheduleIndexOperation(new ReIndexPageOperation(pressroom, this, page.getId()));
        } catch (RuntimeException e) {
            log.warn("Could not schedule reindexing page {}", page.getId(), e);
        }
    }

    @Override
    public void removePage(WeblogPage page) {
        if (page == null || page.getId() == null) {
            return;
        }
        try {
            scheduleIndexOperation(new RemovePageOperation(this, page.getId()));
        } catch (RuntimeException e) {
            log.warn("Could not schedule removing page {} from the index", page.getId(), e);
        }
    }

    @Override
    public List<String> findPages(SearchSpec spec, int max) {
        if (spec.scope() == SearchSpec.Scope.BLOG
                && (spec.weblogHandle() == null || spec.weblogHandle().isBlank())) {
            // never fall through to a search of the whole site
            throw new IllegalArgumentException("BLOG page search needs a blog handle");
        }
        if (!searchEnabled || max <= 0 || spec.scope() == SearchSpec.Scope.OTHER_BLOGS) {
            return List.of();
        }
        Set<String> handles = null;
        if (spec.scope() == SearchSpec.Scope.SITE) {
            // the blogs the site's post search covers, and the site's own
            // pages; fails closed with it: no blog list, no pages
            handles = new HashSet<>(eligibleHandles());
            if (handles.isEmpty()) {
                return List.of();
            }
            handles.add(Weblog.SITE_SPACE_HANDLE);
        }
        try (SearchOperation search = new SearchOperation(this, DocumentKind.PAGE)) {
            search.setTerm(spec.words());
            if (handles == null) {
                search.setWeblogHandle(spec.weblogHandle());
            } else {
                search.restrictToSite(handles);
            }
            executeIndexOperationNow(search);
            // a query the parser rejects, or an index that could not be
            // read (the operation logged it): the post search reports it
            if (search.getResultsCount() <= 0) {
                return List.of();
            }
            ScoreDoc[] hits = search.getResults().scoreDocs;
            StoredFields stored = search.getSearcher().storedFields();
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < Math.min(max, hits.length); i++) {
                ids.add(stored.document(hits[i].doc).get(FieldConstants.ID));
            }
            return ids;
        } catch (IOException | RuntimeException e) {
            log.warn("Could not search the pages; the results show posts only", e);
            return List.of();
        }
    }

    /**
     * Terms are drawn from the entry's stored title and rendered text and from
     * its own tag names (tags are indexed but not stored, and no field keeps
     * term vectors), analysed as the index was.
     */
    private List<String> similar(IndexSearcher searcher, WeblogEntry entry, int max) throws IOException {
        Query query = similarQuery(searcher, entry);
        if (query == null) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        StoredFields stored = searcher.storedFields();
        for (ScoreDoc hit : searcher.search(query, max).scoreDocs) {
            String id = stored.document(hit.doc).get(FieldConstants.ID);
            if (id != null && !id.equals(entry.getId())) {
                ids.add(id);
            }
        }
        return ids;
    }

    /**
     * The query {@link #moreLikeThis} runs for {@code entry}, or null when
     * the entry is not in the index. Posts only, the entry's own document
     * found by id and kind. MoreLikeThis weighs each term by its rarity among
     * the documents holding the field ({@code IndexReader.getDocCount}), so
     * pages, whose text is in fields of their own, leave its choice of terms
     * and their weights as they were.
     */
    Query similarQuery(IndexSearcher searcher, WeblogEntry entry) throws IOException {
        TopDocs own = searcher.search(IndexUtil.document(DocumentKind.ENTRY, entry.getId()), 1);
        if (own.scoreDocs.length == 0) {
            return null;
        }
        Document doc = searcher.storedFields().document(own.scoreDocs[0].doc);
        Map<String, java.util.Collection<Object>> text = new java.util.LinkedHashMap<>();
        // a field the document lacks is no text, never the word "null"
        text.put(FieldConstants.TITLE, List.of(java.util.Objects.toString(doc.get(FieldConstants.TITLE), "")));
        text.put(FieldConstants.CONTENT, List.of(java.util.Objects.toString(doc.get(FieldConstants.CONTENT), "")));
        text.put(FieldConstants.TAGS, entry.getTags().stream().map(t -> (Object) t.getName()).toList());

        MoreLikeThis like = new MoreLikeThis(searcher.getIndexReader());
        like.setAnalyzer(analyzer);
        like.setFieldNames(new String[] {FieldConstants.TITLE, FieldConstants.TAGS, FieldConstants.CONTENT});
        like.setMinTermFreq(1);
        like.setMinDocFreq(2);
        like.setBoost(true);
        Query similar = like.like(text);

        BooleanQuery.Builder query = new BooleanQuery.Builder().add(similar, BooleanClause.Occur.MUST);
        query.add(new TermQuery(new Term(FieldConstants.KIND, FieldConstants.KIND_ENTRY)),
                BooleanClause.Occur.FILTER);
        query.add(new TermQuery(IndexUtil.handleTerm(entry.getWebsite().getHandle())),
                BooleanClause.Occur.FILTER);
        query.add(new TermQuery(new Term(FieldConstants.ID, entry.getId())), BooleanClause.Occur.MUST_NOT);
        query.add(SearchOperation.notFuture(now()), BooleanClause.Occur.FILTER);
        return query.build();
    }

    /**
     * The handles of the blogs discovery would list, asked of the weblog
     * manager at query time so hiding a blog takes effect without a reindex.
     *
     * @return the handles; empty both when no blog is eligible and when the
     *         list cannot be read, so the caller finds nothing, never everything
     */
    private Set<String> eligibleHandles() {
        try {
            Set<String> handles = new HashSet<>();
            for (Weblog blog : pressroom.getWeblogManager().getWeblogs(Boolean.TRUE, Boolean.TRUE, null, null, 0, -1)) {
                if (DiscoveryEligibility.isEligible(blog) && blog.getHandle() != null) {
                    handles.add(blog.getHandle());
                }
            }
            return handles;
        } catch (WebloggerException | RuntimeException e) {
            log.error("Could not list the blogs a site search may reach; returning no hits", e);
            return Set.of();
        }
    }

    /** The lock every index write holds for its whole writer session. */
    public ReentrantLock getWriteLock() {
        return writeLock;
    }

    @Override
    public boolean isInconsistentAtStartup() {
        return inconsistentAtStartup;
    }

    /**
     * The analyzer the index is built and searched with: this manager's one
     * shared instance.
     */
    public Analyzer getAnalyzer() {
        return analyzer;
    }

    /** A new analyzer of the configured class ({@code lucene.analyzer.class}), English when that fails. */
    static Analyzer newAnalyzer() {
        final String className = WebloggerConfig.getProperty("lucene.analyzer.class");
        try {
            final Class<?> clazz = Class.forName(className);
            return (Analyzer) clazz.getConstructor().newInstance();
        } catch (final ClassNotFoundException e) {
            log.error("failed to lookup analyzer class: {}", className, e);
            return instantiateDefaultAnalyzer();
        } catch (final NoSuchMethodException | InstantiationException | IllegalAccessException | InvocationTargetException e) {
            log.error("failed to instantiate analyzer: {}", className, e);
            return instantiateDefaultAnalyzer();
        }
    }

    private static Analyzer instantiateDefaultAnalyzer() {
        return new EnglishAnalyzer();
    }

    private void scheduleIndexOperation(final IndexOperation op) {
        try {
            // only if search is enabled
            if (this.searchEnabled) {
                log.debug("Starting scheduled index operation: {}", op.getClass().getName());
                handOver(op);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("Error executing operation", e);
        }
    }

    /** Counts the write as unfinished until it ends, or until the thread manager refuses it. */
    private void handOver(final IndexOperation op) throws InterruptedException {
        if (op instanceof WriteToIndexOperation write) {
            unfinishedWrites.incrementAndGet();
            write.whenEnded(unfinishedWrites::decrementAndGet);
        }
        try {
            pressroom.getThreadManager().executeInBackground(op);
        } catch (InterruptedException | RuntimeException refused) {
            if (op instanceof WriteToIndexOperation) {
                unfinishedWrites.decrementAndGet();
            }
            throw refused;
        }
    }

    private void executeIndexOperationNow(final IndexOperation op) {
        try {
            // only if search is enabled
            if (this.searchEnabled) {
                log.debug("Executing index operation now: {}", op.getClass().getName());
                pressroom.getThreadManager().executeInForeground(op);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("Error executing operation", e);
        }
    }

    /** A searcher to be handed back to {@link #releaseSearcher} exactly once; see {@link SharedSearchers#acquire}. */
    public IndexSearcher acquireSearcher() throws IOException {
        return searchers.acquire();
    }

    /** See {@link SharedSearchers#release}. */
    public void releaseSearcher(IndexSearcher acquired) {
        searchers.release(acquired);
    }

    /** Makes the latest commit visible to later searches; see {@link SharedSearchers#refresh}. */
    void refreshSearcher() {
        searchers.refresh();
    }

    /** The directory holding the index, or null (logged) when it cannot be opened. */
    public Directory getIndexDirectory() {
        return files.directory();
    }

    @Override
    public void release() {
        // no-op
    }

    @Override
    public synchronized void shutdown() {
        int unfinished = unfinishedWrites.get();
        if (unfinished > 0) {
            // These writes are lost with the process; the next start's
            // initialize() finds the marker and rebuilds the index.
            log.warn("Search index shut down with {} index write(s) unfinished; "
                    + "keeping the in-use marker so the next start rebuilds the index", unfinished);
        } else {
            files.endRun();
        }

        // Drop the manager's own reference: the reader closes now, or when a
        // search still converting on it lets go. The searchers are also
        // forgotten, so a write that straggles in after shutdown has nothing
        // to refresh.
        searchers.close();
    }

    /**
     * Convert hits to entries.
     *
     * @param hits
     *            the hits
     * @param search
     *            the search
     * @throws WebloggerException
     *             the weblogger exception
     */
    SearchHits convertHitsToEntryList(
        ScoreDoc[] hits,
        SearchOperation search,
        SearchSpec spec,
        boolean anyWordFallback,
        URLStrategy urlStrategy)
        throws WebloggerException {

        List<SearchHit> results = new ArrayList<>();
        boolean blogScope = spec.scope() == SearchSpec.Scope.BLOG;
        boolean siteScope = spec.scope() == SearchSpec.Scope.SITE;

        // determine offset: past the end, or negative (an overflowed page
        // number), is the first page
        int offset = spec.offset();
        if (offset < 0 || offset >= hits.length) {
            offset = 0;
        }

        // determine limit
        int limit = spec.limit();
        if (offset + limit > hits.length) {
            limit = hits.length - offset;
        }

        try {
            Set<String> categories = new TreeSet<>();
            Set<String> categorySet = new TreeSet<>();
            Map<String, Integer> perBlog = new TreeMap<>();
            WeblogEntryManager weblogMgr = pressroom.getWeblogEntryManager();
            StoredFields stored = search.getSearcher().storedFields();

            // how many of the hits considered each blog holds, not only this
            // page's; only the front page's "more from this blog" reads it
            if (siteScope) {
                perBlog = countPerBlog(search.getSearcher().getIndexReader(), hits);
            }
            Query words = search.getParsedQuery();

            WeblogEntry entry;
            Document doc;
            Timestamp now = now();
            for (int i = offset; i < offset + limit; i++) {
                doc = stored.document(hits[i].doc);
                entry = weblogMgr.getWeblogEntry(doc.getField(FieldConstants.ID).stringValue());

                if (!blogScope && doc.getField(FieldConstants.CATEGORY) != null) {
                    categorySet.add(doc.getField(FieldConstants.CATEGORY).stringValue());
                }

                // maybe null if search result returned inactive user
                // or entry's user is not the requested user.
                // but don't return future posts, and -- now that a trashed
                // (or otherwise unpublished) entry can survive as a live row
                // rather than disappearing on delete -- don't resolve a
                // stale index document back into a reader-visible entry
                // either. The de-index on trash is best-effort (swallowed
                // failures, no retry), so a stale document is not
                // hypothetical: this is what keeps search safe by
                // construction rather than relying on the index always
                // being current, the same defence ReIndexEntryOperation
                // already applies on the write side.
                // The site and other-blog scopes apply the discovery rule again
                // here: the index flag and the blog set can be stale.
                if (entry != null && entry.isPublished() && !entry.getPubTime().after(now)
                        && (blogScope || (DiscoveryEligibility.isEligible(entry)
                                && !isExcluded(spec, entry)))) {
                    WeblogEntryWrapper wrapped = WeblogEntryWrapper.wrap(entry, urlStrategy, pressroom);
                    results.add(new SearchHit(wrapped, snippet(doc, words, wrapped), !blogScope));
                }
            }

            if (!categorySet.isEmpty()) {
                categories = categorySet;
            }

            // What this page had to drop (a stale document: its entry gone or
            // no longer published) is not counted either. The query already
            // left out future-dated entries; this covers what the index has
            // not caught up with.
            int dropped = limit - results.size();
            return new SearchHits(results, hits.length - dropped, anyWordFallback, perBlog, categories,
                    search.isCapped());

        } catch (IOException e) {
            throw new WebloggerException(e);
        }
    }

    /**
     * Each blog's number of hits, read from the handle's doc values. Doc
     * values are read forward only, segment by segment, so the hits (in score
     * order) are visited in document order.
     */
    static Map<String, Integer> countPerBlog(IndexReader reader, ScoreDoc[] hits) throws IOException {
        int[] docs = new int[hits.length];
        for (int i = 0; i < hits.length; i++) {
            docs[i] = hits[i].doc;
        }
        Arrays.sort(docs);
        Map<String, Integer> counts = new TreeMap<>();
        List<LeafReaderContext> leaves = reader.leaves();
        LeafReaderContext leaf = null;
        SortedDocValues handles = null;
        for (int doc : docs) {
            if (leaf == null || doc >= leaf.docBase + leaf.reader().maxDoc()) {
                leaf = leaves.get(ReaderUtil.subIndex(doc, leaves));
                handles = DocValues.getSorted(leaf.reader(), FieldConstants.WEBSITE_HANDLE);
            }
            if (handles.advanceExact(doc - leaf.docBase)) {
                counts.merge(handles.lookupOrd(handles.ordValue()).utf8ToString(), 1, Integer::sum);
            }
        }
        return counts;
    }

    /** The searched blog's own post, in "other blogs": handles compared by the index's one rule. */
    private static boolean isExcluded(SearchSpec spec, WeblogEntry entry) {
        return spec.scope() == SearchSpec.Scope.OTHER_BLOGS
                && java.util.Objects.equals(IndexUtil.handleKey(entry.getWebsite().getHandle()),
                        IndexUtil.handleKey(spec.weblogHandle()));
    }

    /**
     * The passage of the stored text with the words marked; a post whose
     * words are only in its title, tags or summary shows the excerpt its
     * list entry shows instead, escaped here because the excerpt is plain text.
     */
    private String snippet(Document doc, Query words, WeblogEntryWrapper entry) {
        String marked = Snippets.html(doc.get(FieldConstants.CONTENT), words, analyzer, SNIPPET_CHARS);
        if (!marked.isEmpty()) {
            return marked;
        }
        try {
            return Snippets.escape(entry.getExcerpt());
        } catch (RuntimeException e) {
            // a display path: no passage, the hit still shows
            log.warn("Could not read the list excerpt for a search hit", e);
            return "";
        }
    }

    /** The instant a search treats as "now" when hiding future entries; a seam for tests. */
    Timestamp now() {
        return new Timestamp(new Date().getTime());
    }
}
