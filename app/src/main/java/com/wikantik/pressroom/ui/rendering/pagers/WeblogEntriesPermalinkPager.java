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

import java.util.Date;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.business.StrandPlace;
import com.wikantik.pressroom.pojos.wrapper.WeblogEntryWrapper;
import com.wikantik.pressroom.pojos.wrapper.WeblogPageWrapper;
import com.wikantik.pressroom.util.Utilities;


/**
 *
 */
public class WeblogEntriesPermalinkPager extends AbstractWeblogEntriesPager {
    
    private static final Logger log = LoggerFactory.getLogger(WeblogEntriesPermalinkPager.class);
    
    WeblogEntry currEntry;
    // A neighbour is looked up once per render, whether or not there is one: the newest and
    // oldest posts have none on one side, and "none" must not repeat the query on every call.
    WeblogEntry nextEntry;
    private boolean nextResolved;
    WeblogEntry prevEntry;
    private boolean prevResolved;
    private StrandNav strandNav;
    private boolean strandNavResolved;
    
    // collection for the pager
    Map<Date, List<WeblogEntryWrapper>> entries;
    
    
    public WeblogEntriesPermalinkPager(EntriesPagerArgs args) {
        
        super(args);
        
        getEntries();
    }
    
    
    @Override
    public Map<Date, List<WeblogEntryWrapper>> getEntries() {
        if (entries == null) {
            try {
                WeblogEntryManager wmgr = weblogger.getWeblogEntryManager();
                currEntry = wmgr.getWeblogEntryByAnchor(weblog, entryAnchor);
                if (currEntry != null && currEntry.getStatus() == PubStatus.PUBLISHED) {
                    entries = Map.of(new Date(currEntry.getPubTime().getTime()), List.of(WeblogEntryWrapper.wrap(currEntry, urlStrategy, weblogger)));
                }
            } catch (WebloggerException | RuntimeException e) {
                log.error("ERROR: fetching entry {}", entryAnchor, e);
            }
        }
        
        return entries;
    }
    
    
    @Override
    public String getHomeLink() {
        return linkTo(null, dateString, 0);
    }
    
    
    @Override
    public String getHomeName() {
        return messageUtils.getString("weblogEntriesPager.single.home");
    }
    
    
    @Override
    public String getNextLink() {
        if (getNextEntry() != null) {
            return linkTo(nextEntry.getAnchor(), dateString, 0);
        }
        return null;
    }
    
    
    @Override
    public String getNextName() {
        if (getNextEntry() != null) {
            String title = Utilities.truncateEscaped(getNextEntry().getTitle(), 15, 20, "...");
            return messageUtils.getString("weblogEntriesPager.single.next", new Object[] {title});
        }
        return null;
    }
    
    
    @Override
    public String getPrevLink() {
        if (getPrevEntry() != null) {
            return linkTo(prevEntry.getAnchor(), dateString, 0);
        }
        return null;
    }
    
    
    @Override
    public String getPrevName() {
        if (getPrevEntry() != null) {
            String title = Utilities.truncateEscaped(getPrevEntry().getTitle(), 15, 20, "...");
            return messageUtils.getString("weblogEntriesPager.single.prev", new Object[] {title});
        }
        return null;
    }
    
    
    /**
     * The newer neighbouring entry, or null at the top of the weblog.
     *
     * <p>Public so a theme can render its own next/previous affordance from the
     * real entry. {@link #getNextName()} is not a substitute: it truncates the
     * title to 15-20 characters, which is fine for the shared
     * {@code #showNextPrevEntriesControl} macro's one-line "&laquo; a | Main |
     * b &raquo;" strip but produces "Why We Stopped Publi..." in a theme that
     * gives the neighbour a line of its own. The journal theme renders this
     * directly; see themes/journal/permalink.vm.
     */
    public WeblogEntry getNextEntry() {
        if (!nextResolved) {
            nextResolved = true;
            nextEntry = visibleNeighbour("next",
                    () -> weblogger.getWeblogEntryManager().getNextEntry(currEntry, null, locale));
        }
        return nextEntry;
    }


    /** The older neighbouring entry, or null at the foot of the weblog. Public for the same reason as {@link #getNextEntry()}. */
    public WeblogEntry getPrevEntry() {
        if (!prevResolved) {
            prevResolved = true;
            prevEntry = visibleNeighbour("prev",
                    () -> weblogger.getWeblogEntryManager().getPreviousEntry(currEntry, null, locale));
        }
        return prevEntry;
    }


    /** A neighbour lookup that may fail with a store error. */
    @FunctionalInterface
    private interface NeighbourLookup {
        WeblogEntry find() throws WebloggerException;
    }

    /**
     * The neighbour the lookup finds, or null when there is none, it is not
     * yet due, or the lookup fails (logged: losing the navigation is better
     * than losing the post).
     */
    private static WeblogEntry visibleNeighbour(String which, NeighbourLookup lookup) {
        try {
            WeblogEntry neighbour = lookup.find();
            // make sure that entry is published and not to future
            if (neighbour != null && neighbour.getPubTime().after(new Date())
                    && neighbour.getStatus() == PubStatus.PUBLISHED) {
                return null;
            }
            return neighbour;
        } catch (WebloggerException e) {
            log.error("ERROR: getting {} entry", which, e);
            return null;
        }
    }

    /**
     * The entry's place in its strand, or null unless it has a strand page
     * that exists, is PUBLISHED and is a strand, and the entry is one of that
     * strand's reader-visible parts. A theme shows the strand bar and the
     * part steps when this is set, and the blog's Older/Newer when it is not.
     */
    public StrandNav getStrandNav() {
        if (!strandNavResolved) {
            strandNavResolved = true;
            try {
                strandNav = resolveStrandNav();
            } catch (WebloggerException | RuntimeException e) {
                log.error("ERROR: getting strand navigation", e);
            }
        }
        return strandNav;
    }

    private StrandNav resolveStrandNav() throws WebloggerException {
        if (currEntry == null || currEntry.getStatus() != PubStatus.PUBLISHED
                || currEntry.getStrandPageId() == null) {
            return null;
        }
        WeblogPage page = weblogger.getWeblogPageManager().getPage(currEntry.getStrandPageId());
        // A strand is of its own blog only: another blog's page never frames
        // this post, whatever its strand_page_id says.
        if (page == null || page.getStatus() != WeblogPage.PubStatus.PUBLISHED
                || !Boolean.TRUE.equals(page.getStrand()) || !weblog.equals(page.getWeblog())) {
            return null;
        }
        List<WeblogEntry> parts = weblogger.getWeblogEntryManager().getStrandParts(page, true);
        return StrandPlace.of(parts, currEntry).map(place -> new StrandNav(
                WeblogPageWrapper.wrap(page, urlStrategy, weblogger), place.number(), place.total(),
                WeblogEntryWrapper.wrap(place.previous(), urlStrategy, weblogger),
                WeblogEntryWrapper.wrap(place.next(), urlStrategy, weblogger))).orElse(null);
    }

}
