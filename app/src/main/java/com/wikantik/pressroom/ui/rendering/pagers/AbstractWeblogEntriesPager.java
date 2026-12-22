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

import com.wikantik.pressroom.ui.rendering.util.LocaleSegment;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.config.ConfigSource;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.wrapper.WeblogEntryWrapper;
import com.wikantik.pressroom.util.DateUtil;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.util.I18nMessages;

/**
 * An abstract implementation of a WeblogEntriesPager.
 *
 * This implementation lays out the basic functionality of an entries pager so
 * that subclasses can easily tweak only the few things necessary to handle
 * paging their own way.
 */
public abstract class AbstractWeblogEntriesPager implements WeblogEntriesPager {
    
    // message utils for doing i18n messages
    final I18nMessages messageUtils;
    
    // url strategy for building urls
    final URLStrategy urlStrategy;
    
    final Weblog weblog;
    final String locale;
    /** The business tier this pager queries; handed in by the model that built it. */
    final Weblogger weblogger;
    final String pageLink;
    final String entryAnchor;
    final String dateString;
    final String catName;
    
    final int offset;
    final int page;
    final int length;
    
    final List<String> tags;
    
    
    public AbstractWeblogEntriesPager(EntriesPagerArgs args) {

        this.urlStrategy = args.urlStrategy();
        this.weblogger = args.weblogger();

        this.weblog = args.weblog();
        this.locale = args.locale();
        this.pageLink = args.pageLink();
        this.entryAnchor = args.entryAnchor();
        this.dateString = args.dateString();
        this.catName = args.catName();

        this.tags = args.tags() != null ? args.tags() : Collections.emptyList();
        
        // make sure offset, length, and page are valid
        // an unreadable or non-positive limit takes the stock 30, never -1 (which made every page empty)
        int maxLength = ConfigSource.runtimeThenStatic().intOr("site.pages.maxEntries", 30, v -> v > 0);
        this.length = Math.min(weblog.getEntryDisplayCount(), maxLength);
        
        this.page = Math.max(0, args.page());
        // NOTE: must multiply by the clamped field, not the raw parameter. The
        // page number arrives straight off the query string and is not clamped
        // by WeblogPageRequest, so ?page=-1 used to produce a negative offset.
        // The entry query rejects that, the pager swallowed the failure, and the
        // weblog rendered with no entries at all.
        this.offset = AbstractPager.offsetOf(this.page, length);
        
        // get a message utils instance to handle i18n of messages.
        // Never null: I18nMessages.getMessages dereferences its argument.
        Locale viewLocale = locale != null
                ? LocaleSegment.toLocale(locale)
                : weblog.getLocaleInstance();
        this.messageUtils = I18nMessages.getMessages(viewLocale);
    }
    
    
    public boolean hasMoreEntries() {
        return false;
    }
    
    
    @Override
    public String getHomeLink() {
        return linkTo(entryAnchor, dateString, 0);
    }
    
    
    @Override
    public String getHomeName() {
        return messageUtils.getString("weblogEntriesPager.latest.home");
    }
    
    
    @Override
    public String getNextLink() {
        if (hasMoreEntries()) {
            return linkTo(entryAnchor, dateString, page + 1);
        }
        return null;
    }
    
    
    @Override
    public String getNextName() {
        if (hasMoreEntries()) {
            return messageUtils.getString("weblogEntriesPager.latest.next");
        }
        return null;
    }
    
    
    @Override
    public String getPrevLink() {
        if (page > 0) {
            return linkTo(entryAnchor, dateString, page - 1);
        }
        return null;
    }
    
    
    @Override
    public String getPrevName() {
        if (page > 0) {
            return messageUtils.getString("weblogEntriesPager.latest.prev");
        }
        return null;
    }
    
    
    @Override
    public String getNextCollectionLink() {
        return null;
    }
    
    
    @Override
    public String getNextCollectionName() {
        return null;
    }
    
    
    @Override
    public String getPrevCollectionLink() {
        return null;
    }
    
    
    @Override
    public String getPrevCollectionName() {
        return null;
    }
    
    
    /**
     * Parse data as either 6-char or 8-char format; a date after today is
     * today. Null for anything else.
     */
    protected Date parseDate(String dateString) {
        if (dateString == null || !StringUtils.isNumeric(dateString)) {
            return null;
        }
        SimpleDateFormat format;
        if (dateString.length() == 8) {
            format = DateUtil.get8charDateFormat();
        } else if (dateString.length() == 6) {
            format = DateUtil.get6charDateFormat();
        } else {
            return null;
        }
        format.setCalendar(Calendar.getInstance(
                weblog.getTimeZoneInstance(), weblog.getLocaleInstance()));
        Date parsed = format.parse(dateString, new ParsePosition(0));

        // make sure the requested date is not in the future
        Date today = getToday();
        return parsed.after(today) ? today : parsed;
    }
    
    
    /**
     * Return today based on current blog's timezone/locale.
     */
    protected Date getToday() {
        Calendar todayCal = Calendar.getInstance(weblog.getTimeZoneInstance(), weblog.getLocaleInstance());
        todayCal.setTime(new Date());
        return todayCal.getTime();
    }
    
    
    /**
     * The blog's pinned posts that lead this page, ahead of the day map. Only
     * the home listing has any (see {@link WeblogEntriesLatestPager}); every
     * other pager answers an empty list.
     */
    public List<WeblogEntryWrapper> getPinnedEntries() {
        return Collections.emptyList();
    }

    /**
     * The address of this listing as the pager stands, but at {@code pageNumber},
     * showing {@code anchor} (a permalink) and narrowed to {@code date}. The
     * weblog, locale, page link, category and tags are the pager's own; the
     * most fitting URL form is used: a page's, a permalink's or a collection's.
     */
    protected String linkTo(String anchor, String date, int pageNumber) {
        if (pageLink != null) {
            return urlStrategy.getWeblogPageURL(weblog, locale, pageLink, anchor, catName, date, tags, pageNumber, false);
        } else if (anchor != null) {
            return urlStrategy.getWeblogEntryURL(weblog, locale, anchor, true);
        }

        return urlStrategy.getWeblogCollectionURL(weblog, locale, catName, date, tags, pageNumber, false);
    }

}
