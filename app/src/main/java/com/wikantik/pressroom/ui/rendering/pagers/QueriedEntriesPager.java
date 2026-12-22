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


package com.wikantik.pressroom.ui.rendering.pagers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.EntryOrder;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntrySearchCriteria;
import com.wikantik.pressroom.pojos.wrapper.WeblogEntryWrapper;

/**
 * A pager whose entries come from one search that a subclass narrows: it owns
 * the lazily-loaded day map, the "more entries" flag and the log-and-carry-on
 * handling of a failed query, which the latest, day and month pagers used to
 * each copy.
 */
abstract class QueriedEntriesPager extends AbstractWeblogEntriesPager {

    private static final Logger log = LoggerFactory.getLogger(QueriedEntriesPager.class);

    private Map<Date, List<WeblogEntryWrapper>> entries;

    /** Are there more pages? */
    private boolean more;

    QueriedEntriesPager(EntriesPagerArgs args) {
        super(args);
    }

    /** Sets whatever range or filter is particular to this pager on the search. */
    protected abstract void narrow(WeblogEntrySearchCriteria wesc);

    @Override
    public final Map<Date, List<WeblogEntryWrapper>> getEntries() {
        if (entries == null) {
            entries = newDayMap();
            try {
                WeblogEntrySearchCriteria wesc = new WeblogEntrySearchCriteria();
                narrow(wesc);
                more = queryEntries(wesc, entries);
            } catch (Exception e) {
                log.error("ERROR: getting entry month map", e);
            }
        }
        return entries;
    }

    private boolean oldestFirst() {
        return weblog.entryOrder() == EntryOrder.OLDEST;
    }

    /**
     * An empty day map keyed in the blog's own order: newest day first by
     * default, oldest day first when the blog is set to {@code OLDEST}. The
     * subclasses create their entries map here so the day headings and the
     * query's sort order always agree.
     */
    private <V> Map<Date, V> newDayMap() {
        return oldestFirst() ? new TreeMap<>() : new TreeMap<>(Collections.reverseOrder());
    }

    /**
     * Runs the entry search described by {@code wesc} and wraps the results
     * into {@code target}, the same way for every subclass. The caller has
     * already set whatever date range applies -- day, month, or none at all
     * for the latest pager -- since that part is the one thing that
     * genuinely differs between them. Returns whether more entries exist
     * beyond what was requested.
     *
     * <p>{@code target} is filled in place, so it keeps whatever entries were
     * added before a failure part-way through; the caller logs the failure.
     */
    private boolean queryEntries(WeblogEntrySearchCriteria wesc,
            Map<Date, List<WeblogEntryWrapper>> target) throws WebloggerException {

        wesc.setWeblog(weblog);
        wesc.setCatName(catName);
        wesc.setTags(tags);
        wesc.setStatus(WeblogEntry.PubStatus.PUBLISHED);
        wesc.setLocale(locale);
        wesc.setOffset(offset);
        wesc.setMaxResults(length + 1);
        wesc.setSortOrder(oldestFirst()
                ? WeblogEntrySearchCriteria.SortOrder.ASCENDING
                : WeblogEntrySearchCriteria.SortOrder.DESCENDING);
        Map<Date, List<WeblogEntry>> mmap =
                weblogger.getWeblogEntryManager().getWeblogEntryObjectMap(wesc);

        boolean moreEntries = false;

        // need to wrap pojos
        int count = 0;
        for (Map.Entry<Date, List<WeblogEntry>> entry : mmap.entrySet()) {
            // now we need to go through each entry in a day and wrap
            List<WeblogEntryWrapper> wrapped = new ArrayList<>();
            List<WeblogEntry> unwrapped = entry.getValue();
            for (int i = 0; i < unwrapped.size(); i++) {
                if (count++ < length) {
                    wrapped.add(i, WeblogEntryWrapper.wrap(unwrapped.get(i), urlStrategy, weblogger));
                } else {
                    moreEntries = true;
                }
            }

            // done with that day, put it in the map
            if (!wrapped.isEmpty()) {
                target.put(entry.getKey(), wrapped);
            }
        }

        return moreEntries;
    }

    @Override
    public boolean hasMoreEntries() {
        return more;
    }
}
