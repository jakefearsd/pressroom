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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.DocValues;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.ReaderUtil;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.StoredFields;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.store.AlreadyClosedException;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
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

    // The searchers every search shares, refreshed by each index write before
    // the write returns. Searches read it without a lock (volatile, and
    // created lazily under this object's monitor); see acquireSearcher.
    private volatile SearcherManager searcherManager;
    private final Weblogger pressroom;

    private static final Logger log = LoggerFactory.getLogger(LuceneIndexManager.class);

    /** The index layout version; an index stamped with anything else is rebuilt at startup. */
    // 3: every document carries a kind (entry or page), and pages are indexed
    static final int SCHEMA_VERSION = 3;

    private static final String SCHEMA_MARKER = ".index-schema";

    private boolean searchEnabled = true;

    private final String indexDir;

    private final File indexConsistencyMarker;

    // volatile: written during initialize() (the bootstrap thread) and read
    // via isInconsistentAtStartup() from whatever thread later asks -- an
    // admin request thread, unrelated to the one that bootstrapped search.
    private volatile boolean inconsistentAtStartup;

    // Serialises index writes -- only one IndexWriter may hold the
    // directory's lock -- and nothing else: searches never take it.
    /** Each blog's searchable name and tagline as last noted, by handle (see {@link #noteWeblog}). */
    private final java.util.concurrent.ConcurrentMap<String, String> blogText =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Each blog's category names as last noted, id to name, by handle: a post's
     * document carries its category's name, so a renamed category is a change to
     * every post in it (see {@link #noteWeblog}).
     */
    private final java.util.concurrent.ConcurrentMap<String, Map<String, String>> blogCategories =
            new java.util.concurrent.ConcurrentHashMap<>();

    private final ReentrantLock writeLock = new ReentrantLock();

    // A search that finds its searchers closed under it reopens them; this
    // bounds how often before it gives up (see acquireSearcher).
    private static final int MAX_ACQUIRE_ATTEMPTS = 3;

    /** About how long a result's passage is. */
    private static final int SNIPPET_CHARS = 160;

    /**
     * The one analyzer this manager's parsing, snippets, MoreLikeThis and
     * index writers use (Lucene analyzers are thread-safe and reusable). Made
     * with the manager and never closed: it lives as long as the manager, and
     * a search may still run after {@link #shutdown()} (see acquireSearcher).
     * The writers wrap it in a {@code LimitTokenCountAnalyzer} each, whose
     * close does not close it. It used to be built by reflection for every
     * parse, snippet and MoreLikeThis call and never closed (final review, C3).
     */
    private final Analyzer analyzer;


    /** The tier an {@link IndexOperation} resolves entry authors through. */
    Weblogger weblogger() {
        return pressroom;
    }

    /**
     * Creates a new lucene index manager. This should only be created once.
     * Creating the index manager more than once will definitely result in
     * errors. The preferred way of getting an index is through the
     * PressroomContext.
     * 
     * @param pressroom - the weblogger instance
     */
    @SuppressFBWarnings(
            value = {"PATH_TRAVERSAL_IN", "IMPROPER_UNICODE"},
            justification = "indexDir is search.index.dir, operator configuration (pressroom.properties or "
                    + "PRESSROOM_SEARCH_INDEX_DIR); no request reaches it. search.enabled, compared with "
                    + "false in any case, is operator configuration too.")
    public LuceneIndexManager(Weblogger pressroom) {
        this.pressroom = pressroom;

        // check config to see if the internal search is enabled
        String enabled = WebloggerConfig.getProperty("search.enabled");
        if ("false".equalsIgnoreCase(enabled)) {
            this.searchEnabled = false;
        }

        // we also need to know what our index directory is
        // Note: system property expansion is now handled by WebloggerConfig
        String searchIndexDir = WebloggerConfig.getProperty("search.index.dir");
        this.indexDir = searchIndexDir.replace('/', File.separatorChar);

        // a little debugging
        log.info("search enabled: {}", this.searchEnabled);
        log.info("index dir: {}", this.indexDir);

        String test = indexDir + File.separator + ".index-inconsistent";
        indexConsistencyMarker = new File(test);

        this.analyzer = newAnalyzer();
    }

    /**
     * @inheritDoc
     */
    @Override
    public void initialize() throws InitializationException {

        // only initialize the index if search is enabled
        if (!this.searchEnabled) {
            return;
        }

        checkConsistencyMarker();

        // An index laid out by an earlier build, one whose stamp cannot be
        // read (fail closed), or one whose last full build never completed
        // is emptied and rebuilt in the background; the rebuild writes the
        // stamp when it commits (see the class comment).
        if (!schemaIsCurrent()) {
            log.info("Index schema is not a completed version {} build; rebuilding the index.", SCHEMA_VERSION);
            inconsistentAtStartup = true;
            deleteIndex();
            createIndex(getIndexDirectory());
            // deleteIndex() removes every file, the in-use marker too
            markInUse();
        }

        if (indexExists()) {
            openSearcherOrReplaceIndex();
        } else {
            log.debug("Creating index");
            inconsistentAtStartup = true;
            deleteIndex();
            createIndex(getIndexDirectory());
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
     * An inconsistency marker left by an unclean shutdown deletes the index;
     * otherwise the marker is set for this run, and a missing index
     * directory is created and counts as inconsistent.
     */
    @SuppressFBWarnings(
            value = "PATH_TRAVERSAL_IN",
            justification = "indexDir is search.index.dir, operator configuration (pressroom.properties or "
                    + "PRESSROOM_SEARCH_INDEX_DIR); no request reaches it.")
    private void checkConsistencyMarker() {
        if (indexConsistencyMarker.exists()) {
            log.debug("Index inconsistent: marker exists");
            inconsistentAtStartup = true;
            deleteIndex();
            return;
        }
        try {
            File makeIndexDir = new File(indexDir);
            if (!makeIndexDir.exists()) {
                if (!makeIndexDir.mkdirs()) {
                    log.error("Unable to create search index directory: {}", indexDir);
                }
                inconsistentAtStartup = true;
                log.debug("Index inconsistent: new");
            }
            if (!indexConsistencyMarker.createNewFile()) {
                // We only reach this line when indexConsistencyMarker.exists()
                // was already false (the check above), so a false return here
                // means the marker was created by someone else between that
                // check and this call, not a normal outcome.
                log.warn("Search index consistency marker already existed unexpectedly: {}",
                        indexConsistencyMarker);
            }
        } catch (IOException e) {
            log.error("Error creating search index consistency marker", e);
        }
    }

    /**
     * Opens the searchers on the existing index; one that cannot be read
     * (an IllegalArgumentException is an incompatible codec) is replaced by
     * an empty index and scheduled for a rebuild.
     */
    private void openSearcherOrReplaceIndex() {
        try {
            synchronized(this) {
                // retire any searchers already held rather than
                // overwrite the only reference to them (and leak
                // their files): a no-op on the one startup call today
                closeSearcherManager();
                searcherManager = new SearcherManager(getIndexDirectory(), null);
            }
        } catch (IOException | IllegalArgumentException ex) {
            log.warn("Failed to open search index, scheduling rebuild.", ex);
            inconsistentAtStartup = true;
            deleteIndex();
            // an empty index in its place, as on the unclean-shutdown
            // path: until the rebuild commits, searches (which never wait
            // for it) find nothing rather than fail
            createIndex(getIndexDirectory());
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
    public void addEntryIndexOperation(WeblogEntry entry) throws WebloggerException {
        scheduleIndexOperation(new AddEntryOperation(pressroom, this, entry));
    }

    @Override
    public void addEntryReIndexOperation(WeblogEntry entry) throws WebloggerException {
        scheduleIndexOperation(new ReIndexEntryOperation(pressroom, this, entry));
    }

    @Override
    public void removeEntryIndexOperation(WeblogEntry entry) throws WebloggerException {
        executeIndexOperationNow(new RemoveEntryOperation(pressroom, this, entry));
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
            String searchable = searchableText(weblog);
            String before = blogText.put(handle, searchable);
            Map<String, String> categoriesNow = categoryNames(weblog);
            Map<String, String> categoriesBefore = blogCategories.put(handle, categoriesNow);
            if (before != null && !before.equals(searchable)
                    || categoriesBefore != null && anyRenamed(categoriesBefore, categoriesNow)) {
                // the name, tagline and each post's category name are part of each of the blog's posts
                rebuildWeblogIndex(weblog);
            }
        } catch (WebloggerException | RuntimeException e) {
            log.warn("Could not reindex renamed weblog {}", handle, e);
        }
    }

    private static Map<String, String> categoryNames(Weblog weblog) {
        Map<String, String> names = new java.util.HashMap<>();
        for (com.wikantik.pressroom.pojos.WeblogCategory category : weblog.getWeblogCategories()) {
            names.put(category.getId(), category.getName());
        }
        return names;
    }

    /** Whether a category present in both had its name changed; one added or removed changes no post. */
    private static boolean anyRenamed(Map<String, String> before, Map<String, String> now) {
        for (Map.Entry<String, String> category : now.entrySet()) {
            if (before.containsKey(category.getKey())
                    && !java.util.Objects.equals(before.get(category.getKey()), category.getValue())) {
                return true;
            }
        }
        return false;
    }

    private static String searchableText(Weblog weblog) {
        String tagline = weblog.getTagline();
        return weblog.getName() + "\n" + (tagline == null ? "" : tagline);
    }

    /**
     * Learns every blog's name and tagline as the index now holds them, so
     * {@link #noteWeblog} catches the first rename after a start (which used
     * to be only recorded). Called when a full rebuild commits and at startup
     * over a current index. A failure leaves the names unlearned: logged, and
     * a rename is then caught from its blog's second save, as before.
     */
    void noteEveryWeblog() {
        try {
            for (Weblog blog : pressroom.getWeblogManager().getWeblogs(null, null, null, null, 0, -1)) {
                if (blog.getHandle() != null) {
                    blogText.put(blog.getHandle(), searchableText(blog));
                    blogCategories.put(blog.getHandle(), categoryNames(blog));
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
        writeSchemaMarker();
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
        TopDocs own = searcher.search(IndexUtil.document(FieldConstants.KIND_ENTRY, entry.getId()), 1);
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
                pressroom.getThreadManager().executeInBackground(op);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("Error executing operation", e);
        }
    }

    /**
     * @param op
     */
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

    /**
     * The current searcher, with a reference counted for the caller, who
     * must hand it to {@link #releaseSearcher} exactly once, in a
     * {@code finally}. Never blocks on an index write: a write in progress is
     * simply not visible yet, and every write {@linkplain #refreshSearcher
     * refreshes} the searchers before it returns.
     *
     * <p>The reference is what keeps the reader open past a later refresh,
     * which drops the manager's own reference to the reader it supersedes: a
     * search reads its hits' stored fields ({@code convertHitsToEntryList})
     * after the query, and a write can land in between.
     *
     * <p>Searchers closed between reading the field and acquiring from them
     * (a failed refresh, {@code shutdown()}) are discarded and reopened, so
     * that race costs a reopen, not a failed search. A search after
     * {@code shutdown()} therefore reopens searchers nothing will close, as
     * the lazily opened reader always did.
     *
     * @throws IOException if there is no readable index on disk (the
     *     searchers are opened on first use)
     */
    // `current` is the manager's own long-lived SearcherManager, published to
    // the field, not a resource this method owns: closeSearcherManager()
    // closes it, on re-initialise, a failed refresh and shutdown.
    @SuppressWarnings("PMD.CloseResource")
    public IndexSearcher acquireSearcher() throws IOException {
        for (int attempt = 1; ; attempt++) {
            SearcherManager current = searcherManager;
            if (current == null) {
                synchronized (this) {
                    current = searcherManager;
                    if (current == null) {
                        current = new SearcherManager(getIndexDirectory(), null);
                        searcherManager = current;
                    }
                }
            }
            try {
                return current.acquire();
            } catch (AlreadyClosedException closed) {
                // A failed refresh or shutdown() closed these searchers
                // between the read above and the acquire: drop them (if
                // nothing has replaced them yet) and open fresh ones. Bounded,
                // so a manager that keeps closing under us fails the search
                // rather than spinning.
                if (attempt >= MAX_ACQUIRE_ATTEMPTS) {
                    throw closed;
                }
                discardSearcherManager(current);
            }
        }
    }

    /**
     * Lets go of a searcher {@link #acquireSearcher} returned; its reader
     * closes once nothing else holds it. A failure to close is logged, not
     * thrown: the caller is finished with the reader either way, and its
     * answer does not depend on the close. That includes a reader already
     * closed ({@code AlreadyClosedException}, unchecked), so a release can
     * never fail a search that has its answer.
     *
     * <p>Decrements the reader directly rather than through the manager that
     * handed it out, which a re-initialise or {@code shutdown()} may have
     * closed and replaced since.
     */
    public void releaseSearcher(IndexSearcher acquired) {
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
    // closeSearcherManager(), not by this method.
    @SuppressWarnings("PMD.CloseResource")
    void refreshSearcher() {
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
            discardSearcherManager(current);
        }
    }

    /**
     * Closes and forgets {@code failed}, but only if it is still the
     * installed instance: never one a concurrent re-initialise, or another
     * search's reopen, has put in its place since.
     */
    // The == is deliberate identity, as above.
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private synchronized void discardSearcherManager(SearcherManager failed) {
        if (searcherManager == failed) {
            closeSearcherManager();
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
    private synchronized void closeSearcherManager() {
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

    /**
     * Get the directory that is used by the lucene index. This method will
     * return null if there is no index at the directory location.
     * 
     * @return Directory The directory containing the index, or null if error.
     */
    public Directory getIndexDirectory() {

        try {
            return FSDirectory.open(Path.of(indexDir));
        } catch (IOException e) {
            log.error("Problem accessing index directory", e);
        }
        return null;
    }

    private boolean schemaIsCurrent() {
        try {
            return String.valueOf(SCHEMA_VERSION)
                    .equals(Files.readString(Path.of(indexDir, SCHEMA_MARKER), StandardCharsets.UTF_8).trim());
        } catch (IOException | RuntimeException e) {
            log.debug("Search index schema marker unreadable; treating the index as outdated", e);
            return false;
        }
    }

    private void writeSchemaMarker() {
        try {
            Files.writeString(Path.of(indexDir, SCHEMA_MARKER), String.valueOf(SCHEMA_VERSION),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            // without it the next start rebuilds again: slow, never wrong
            log.error("Unable to write the search index schema marker", e);
        }
    }

    private void markInUse() {
        try {
            if (!indexConsistencyMarker.exists() && !indexConsistencyMarker.createNewFile()) {
                log.warn("Search index consistency marker could not be created: {}", indexConsistencyMarker);
            }
        } catch (IOException e) {
            log.error("Error creating search index consistency marker", e);
        }
    }

    private boolean indexExists() {
        try {
            // getIndexDirectory() returns null on its own IOException
            // (caught and logged there already), and DirectoryReader
            // .indexExists(null) throws an uncaught NullPointerException
            // rather than the IOException this method's catch expects --
            // an inaccessible/invalid search.index.dir would otherwise
            // abort Weblogger bootstrap with an NPE instead of degrading
            // gracefully, which is what every other caller in this class
            // treats "no index yet" as.
            Directory dir = getIndexDirectory();
            return dir != null && DirectoryReader.indexExists(dir);
        } catch (IOException e) {
            log.error("Problem accessing index directory", e);
        }
        return false;
    }

    
    private void deleteIndex() {
        
        try(FSDirectory directory = FSDirectory.open(Path.of(indexDir))) {
            
            String[] files = directory.listAll();
            for (String file : files) {
                Files.delete(Path.of(indexDir, file));
            }
        } catch (IOException ex) {
             log.error("Problem accessing index directory", ex);
        }

    }

    private void createIndex(Directory dir) {
        if (dir == null) {
            // getIndexDirectory() already logged the underlying IOException
            // that produced this; there is nothing further to do without a
            // Directory to write an index into. Guards the same gap fixed
            // in indexExists() above -- new IndexWriter(null, config) throws
            // an uncaught NullPointerException, not the IOException this
            // method's catch expects.
            return;
        }

        // no document is added, so the shared analyzer needs no token limit
        IndexWriterConfig config = new IndexWriterConfig(analyzer);

        try (IndexWriter writer = new IndexWriter(dir, config)) {
            // an empty commit is what writes the first segments file; no
            // schema marker: an empty index is not a completed build
            writer.commit();
        } catch (IOException e) {
            log.error("Error creating index", e);
        }
    }

    @Override
    public void release() {
        // no-op
    }

    @Override
    public synchronized void shutdown() {

        // A failed delete here means the next startup's initialize() sees
        // the marker still present and concludes (wrongly) that the
        // previous shutdown was unclean, forcing an unnecessary full index
        // rebuild -- worth a log line to explain that rebuild after the
        // fact. exists() is checked only when delete() itself reports
        // failure, so a marker that was never created (search disabled, or
        // initialize() never ran) does not log a spurious warning on every
        // shutdown.
        if (!indexConsistencyMarker.delete() && indexConsistencyMarker.exists()) {
            log.warn("Unable to delete search index consistency marker: {}", indexConsistencyMarker);
        }

        // Drop the manager's own reference: the reader closes now, or when a
        // search still converting on it lets go. The searchers are also
        // forgotten, so a write that straggles in after shutdown has nothing
        // to refresh.
        closeSearcherManager();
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
