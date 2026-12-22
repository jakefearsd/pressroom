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
/* Created on Jul 16, 2003 */
package com.wikantik.pressroom.business.search.lucene;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.apache.lucene.index.IndexWriter;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.WeblogEntry;

/**
 * Brings one entry's document in line with the entry as the database holds it
 * now: the old document is dropped, and a new one added when the entry is
 * published. It is given the id and re-reads the entry itself, because it runs
 * on another thread and anything the caller held is detached.
 *
 * @author Mindaugas Idzelis (min@idzelis.com)
 */
public class ReIndexEntryOperation extends WriteToIndexOperation {

    private static final Logger log = LoggerFactory.getLogger(
            ReIndexEntryOperation.class);

    private final Weblogger pressroom;
    private final String entryId;
    /** The entry as just read; null when it no longer exists. */
    private WeblogEntry entry;

    public ReIndexEntryOperation(Weblogger pressroom, LuceneIndexManager mgr, String entryId) {
        super(mgr, pressroom);
        this.pressroom = pressroom;
        this.entryId = entryId;
    }

    @Override
    protected boolean prepare() {
        if (pressroom == null) {
            log.error("Weblogger unavailable; cannot re-index weblog entry");
            return false;
        }
        try {
            entry = pressroom.getWeblogEntryManager().getWeblogEntry(entryId);
        } catch (WebloggerException ex) {
            // nothing is known about the entry: its document stays as it is
            log.error("Could not read entry {} to reindex it", entryId, ex);
            return false;
        }
        return true;
    }

    @Override
    protected void write(IndexWriter writer) throws IOException {
        // Delete the old document -- always, whether or not a new one follows.
        // An entry deleted out from under this queued job (it re-reads as
        // null) or trashed since the job was queued must not leave a stale
        // document behind.
        writer.deleteDocuments(IndexUtil.document(DocumentKind.ENTRY, entryId));

        // Only a published entry belongs in the search index; by the time
        // this runs on its own thread the entry may have moved on, so the
        // check is made here and not trusted from the caller.
        if (entry != null && entry.isPublished()) {
            writer.addDocument(IndexDocuments.entry(manager, entry));
        }
    }
}
