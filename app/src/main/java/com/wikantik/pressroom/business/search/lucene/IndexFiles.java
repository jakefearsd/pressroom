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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

/**
 * The index directory and the two marker files in it that say whether the
 * index may be trusted at startup. {@link LuceneIndexManager}'s class comment
 * explains the markers and how they work together.
 */
final class IndexFiles {

    private static final Logger log = LoggerFactory.getLogger(IndexFiles.class);

    private static final String IN_USE_MARKER = ".index-inconsistent";
    private static final String SCHEMA_MARKER = ".index-schema";

    private final String indexDir;
    private final int schemaVersion;
    private final File inUseMarker;

    @SuppressFBWarnings(
            value = "PATH_TRAVERSAL_IN",
            justification = "indexDir is search.index.dir, operator configuration (pressroom.properties or "
                    + "PRESSROOM_SEARCH_INDEX_DIR); no request reaches it.")
    IndexFiles(String indexDir, int schemaVersion) {
        this.indexDir = indexDir;
        this.schemaVersion = schemaVersion;
        this.inUseMarker = new File(indexDir, IN_USE_MARKER);
    }

    /**
     * Starts a run. An in-use marker left by an unclean shutdown deletes the index;
     * otherwise the marker is set for this run, and a missing index
     * directory is created and counts as inconsistent.
     *
     * @return whether the index cannot be trusted and must be rebuilt
     */
    @SuppressFBWarnings(
            value = "PATH_TRAVERSAL_IN",
            justification = "indexDir is search.index.dir, operator configuration (pressroom.properties or "
                    + "PRESSROOM_SEARCH_INDEX_DIR); no request reaches it.")
    boolean beginRun() {
        if (inUseMarker.exists()) {
            log.debug("Index inconsistent: marker exists");
            delete();
            return true;
        }
        boolean inconsistent = false;
        try {
            File makeIndexDir = new File(indexDir);
            if (!makeIndexDir.exists()) {
                if (!makeIndexDir.mkdirs()) {
                    log.error("Unable to create search index directory: {}", indexDir);
                }
                inconsistent = true;
                log.debug("Index inconsistent: new");
            }
            if (!inUseMarker.createNewFile()) {
                // We only reach this line when inUseMarker.exists()
                // was already false (the check above), so a false return here
                // means the marker was created by someone else between that
                // check and this call, not a normal outcome.
                log.warn("Search index consistency marker already existed unexpectedly: {}",
                        inUseMarker);
            }
        } catch (IOException e) {
            log.error("Error creating search index consistency marker", e);
        }
        return inconsistent;
    }

    /**
     * The run ends with every write done: the next start may trust the index.
     */
    void endRun() {
        if (!inUseMarker.delete() && inUseMarker.exists()) {
            // A marker that stays makes the next start rebuild needlessly.
            // exists() is checked only when delete() reports failure, so a
            // marker never created (search disabled, initialize() not run)
            // does not warn on every shutdown.
            log.warn("Unable to delete search index consistency marker: {}", inUseMarker);
        }
    }

    /**
     * The Lucene directory, whether or not it holds an index yet; null (logged)
     * when it cannot be opened.
     */
    Directory directory() {

        try {
            return FSDirectory.open(Path.of(indexDir));
        } catch (IOException e) {
            log.error("Problem accessing index directory", e);
        }
        return null;
    }

    /** Whether the index is a completed build in the current layout. A marker that cannot be read is a no. */
    boolean schemaIsCurrent() {
        try {
            return String.valueOf(schemaVersion)
                    .equals(Files.readString(Path.of(indexDir, SCHEMA_MARKER), StandardCharsets.UTF_8).trim());
        } catch (IOException | RuntimeException e) {
            log.debug("Search index schema marker unreadable; treating the index as outdated", e);
            return false;
        }
    }

    /** Records a completed build in the current layout. */
    void writeSchemaMarker() {
        try {
            Files.writeString(Path.of(indexDir, SCHEMA_MARKER), String.valueOf(schemaVersion),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            // without it the next start rebuilds again: slow, never wrong
            log.error("Unable to write the search index schema marker", e);
        }
    }

    /** Sets the in-use marker again after {@link #delete}, which removes it with everything else. */
    void markInUse() {
        try {
            if (!inUseMarker.exists() && !inUseMarker.createNewFile()) {
                log.warn("Search index consistency marker could not be created: {}", inUseMarker);
            }
        } catch (IOException e) {
            log.error("Error creating search index consistency marker", e);
        }
    }

    /** Whether there is an index to open. */
    boolean exists() {
        try (Directory dir = directory()) {
            // null (logged by directory()) means an unusable search.index.dir:
            // no index, not a failed start of the whole site
            return dir != null && DirectoryReader.indexExists(dir);
        } catch (IOException e) {
            log.error("Problem accessing index directory", e);
        }
        return false;
    }

    /** Deletes every file in the directory, both markers included. */
    void delete() {
        try (FSDirectory directory = FSDirectory.open(Path.of(indexDir))) {
            for (String file : directory.listAll()) {
                Files.delete(Path.of(indexDir, file));
            }
        } catch (IOException ex) {
            log.error("Problem accessing index directory", ex);
        }
    }

    /** Writes an index with no documents, so that searches find nothing rather than fail. */
    void createEmpty(Analyzer analyzer) {
        try (Directory dir = directory()) {
            if (dir == null) {
                // logged by directory(); there is nowhere to write an index
                return;
            }
            // no document is added, so the shared analyzer needs no token limit
            try (IndexWriter writer = new IndexWriter(dir, new IndexWriterConfig(analyzer))) {
                // an empty commit is what writes the first segments file; no
                // schema marker: an empty index is not a completed build
                writer.commit();
            }
        } catch (IOException e) {
            log.error("Error creating index", e);
        }
    }
}
