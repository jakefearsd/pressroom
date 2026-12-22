/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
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
package com.wikantik.pressroom.business.discovery;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;

/**
 * Turns the ids {@link FrontPagePicker} chose into the entries and weblogs the page shows, on
 * every request: anything that was deleted or stopped being eligible since the snapshot was
 * built is left out, and a headline that went is replaced. Display path: an entity that cannot
 * be loaded is left out of the page, never an error.
 */
final class FrontPageResolver {

    private static final Logger log = LoggerFactory.getLogger(FrontPageResolver.class);

    private final Weblogger weblogger;

    FrontPageResolver(Weblogger weblogger) {
        this.weblogger = weblogger;
    }

    FrontPageSelection resolve(DiscoverySnapshot s, DiscoverySnapshot.FrontPageIds ids) {
        WeblogEntry headline = ids.headline() == null ? null : entry(ids.headline());
        List<WeblogEntry> popular = new ArrayList<>(entries(ids.popular()));
        List<WeblogEntry> different = new ArrayList<>(entries(ids.different()));
        List<WeblogEntry> latest = new ArrayList<>(entries(ids.latest()));
        List<Weblog> cardWeblogs = new ArrayList<>();
        List<List<WeblogEntry>> cardEntries = new ArrayList<>();
        for (DiscoverySnapshot.CardIds card : ids.cards()) {
            Weblog weblog = weblog(card.weblogId());
            if (weblog != null) {
                cardWeblogs.add(weblog);
                cardEntries.add(new ArrayList<>(entries(card.entryIds())));
            }
        }
        if (headline == null) {
            headline = replacementHeadline(s, ids.headline(), popular, different, cardEntries, latest);
        }
        List<BlogCard> cards = new ArrayList<>();
        for (int i = 0; i < cardWeblogs.size(); i++) {
            if (!cardEntries.get(i).isEmpty()) {
                cards.add(new BlogCard(cardWeblogs.get(i), cardEntries.get(i)));
            }
        }
        List<Weblog> allBlogs = weblogs(ids.allBlogs());
        allBlogs.sort(Comparator.comparing(FrontPageResolver::sortName, String.CASE_INSENSITIVE_ORDER));
        List<Weblog> activeBlogs = weblogs(ids.activeBlogs());
        // ranked only when the headline has views of its own: the newest post,
        // or a replacement taken from the newest, is not "most read"
        boolean ranked = headline != null && s.scores.containsKey(headline.getId());
        return new FrontPageSelection(headline, ranked, popular, cards, different, allBlogs, latest,
                activeBlogs);
    }

    /**
     * The headline when the memoized one stopped being eligible. Never a
     * random pick: the best-ranked, then newest, survivor not already on the
     * page; if every survivor is on the page, the best-ranked, then newest,
     * of those, moved out of its section so it is not shown twice. Null only
     * when no candidate survives at all.
     */
    private WeblogEntry replacementHeadline(DiscoverySnapshot s, String dropped, List<WeblogEntry> popular,
            List<WeblogEntry> different, List<List<WeblogEntry>> cardEntries, List<WeblogEntry> latest) {
        List<List<WeblogEntry>> sections = new ArrayList<>();
        sections.add(popular);
        sections.addAll(cardEntries);
        sections.add(different);
        sections.add(latest);
        Map<String, List<WeblogEntry>> shownIn = new HashMap<>();
        for (List<WeblogEntry> section : sections) {
            for (WeblogEntry entry : section) {
                shownIn.put(entry.getId(), section);
            }
        }
        List<DiscoveryCandidate> order = new ArrayList<>(s.ranked);
        order.addAll(s.newestFirst);
        Set<String> tried = new HashSet<>();
        if (dropped != null) {
            tried.add(dropped);
        }
        for (DiscoveryCandidate c : order) {
            if (!shownIn.containsKey(c.entryId()) && tried.add(c.entryId())) {
                WeblogEntry entry = entry(c.entryId());
                if (entry != null) {
                    return entry;
                }
            }
        }
        for (DiscoveryCandidate c : order) {
            List<WeblogEntry> section = shownIn.get(c.entryId());
            WeblogEntry moved = section == null ? null : takeOut(section, c.entryId());
            if (moved != null) {
                return moved;
            }
        }
        return null;
    }

    /** Removes the entry with this id from the section and returns it; null when it is not there. */
    private static WeblogEntry takeOut(List<WeblogEntry> section, String entryId) {
        for (Iterator<WeblogEntry> it = section.iterator(); it.hasNext();) {
            WeblogEntry entry = it.next();
            if (entry.getId().equals(entryId)) {
                it.remove();
                return entry;
            }
        }
        return null;
    }

    private static String sortName(Weblog weblog) {
        return weblog.getName() == null ? "" : weblog.getName();
    }

    List<WeblogEntry> entries(List<String> ids) {
        List<WeblogEntry> result = new ArrayList<>(ids.size());
        for (String id : ids) {
            WeblogEntry entry = entry(id);
            if (entry != null) {
                result.add(entry);
            }
        }
        return result;
    }

    /** The entry, or null when it is gone or no longer eligible. */
    private WeblogEntry entry(String id) {
        try {
            WeblogEntry entry = weblogger.getWeblogEntryManager().getWeblogEntry(id);
            return DiscoveryEligibility.isEligible(entry) ? entry : null;
        } catch (WebloggerException e) {
            // display path: an entry that cannot be read is left out of the page
            log.warn("Discovery could not load entry {}", id, e);
            return null;
        }
    }

    /** The weblogs named, in order, less any that cannot be loaded or are no longer eligible. */
    private List<Weblog> weblogs(List<String> ids) {
        List<Weblog> result = new ArrayList<>();
        for (String id : ids) {
            Weblog weblog = weblog(id);
            if (weblog != null) {
                result.add(weblog);
            }
        }
        return result;
    }

    /** The weblog, or null when it is gone or no longer eligible. */
    private Weblog weblog(String id) {
        try {
            Weblog weblog = weblogger.getWeblogManager().getWeblog(id);
            return DiscoveryEligibility.isEligible(weblog) ? weblog : null;
        } catch (WebloggerException e) {
            // display path: a weblog that cannot be read is left out of the page
            log.warn("Discovery could not load weblog {}", id, e);
            return null;
        }
    }
}
