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

package com.wikantik.pressroom.pojos.wrapper;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.util.Excerpts;

/**
 * The template view of a static page ({@code $model.page}).
 *
 * <p>Every accessor a template reads is a plain delegate except
 * {@link #getRenderedContent()}, which goes through the tier's
 * {@code EntryRenderer} -- the entity no longer renders itself (DI wave,
 * plan Task 14). Like the other wrappers it holds the facade and the
 * request's {@link URLStrategy} (preview-aware) rather than locating either.
 */
public final class WeblogPageWrapper {

    private final WeblogPage pojo;
    private final URLStrategy urlStrategy;
    private final Weblogger weblogger;

    private WeblogPageWrapper(WeblogPage toWrap, URLStrategy strat, Weblogger weblogger) {
        this.pojo = toWrap;
        this.urlStrategy = strat;
        this.weblogger = weblogger;
    }

    /** Wraps a page; null in, null out. */
    public static WeblogPageWrapper wrap(WeblogPage toWrap, URLStrategy strat, Weblogger weblogger) {
        if (toWrap == null) {
            return null;
        }
        return new WeblogPageWrapper(toWrap, strat, weblogger);
    }

    public String getId() {
        return this.pojo.getId();
    }

    public WeblogWrapper getWeblog() {
        return WeblogWrapper.wrap(this.pojo.getWeblog(), urlStrategy, weblogger);
    }

    public String getSlug() {
        return this.pojo.getSlug();
    }

    public String getTitle() {
        return this.pojo.getTitle();
    }

    /**
     * The page's weblog-relative address, its ancestors' slugs then its own
     * ({@link WeblogPage#getPath}). Raw: a link goes through
     * {@code $url.staticPage($page)}, never this.
     */
    public String getPath() {
        return this.pojo.getPath();
    }

    /** The page this one sits under, wrapped, or null for a top-level page. */
    public WeblogPageWrapper getParent() {
        return wrap(this.pojo.getParent(), urlStrategy, weblogger);
    }

    /** The page's ancestors, wrapped, the top-level one first; empty at the top level. */
    public List<WeblogPageWrapper> getAncestors() {
        List<WeblogPageWrapper> ancestors = new ArrayList<>();
        for (WeblogPage ancestor : this.pojo.getAncestors()) {
            ancestors.add(wrap(ancestor, urlStrategy, weblogger));
        }
        return ancestors;
    }

    /** The page's source text, in Markdown, before shortcode expansion. */
    public String getContent() {
        return this.pojo.getContent();
    }

    /**
     * The page's content, rendered through the same pipeline entries use:
     * shortcodes, then markdown, then sanitization.
     */
    public String getRenderedContent() {
        return weblogger.getEntryRenderer().pageContent(this.pojo);
    }

    /**
     * The opening sentences of the page's content, as plain text (see
     * {@link Excerpts#opening}): what describes a page with no search
     * description of its own. Not escaped.
     */
    public String getExcerpt() {
        return Excerpts.opening(getRenderedContent(), this.pojo.getWeblog().getLocaleInstance());
    }

    public WeblogPage.PubStatus getStatus() {
        return this.pojo.getStatus();
    }

    public Boolean getStrand() {
        return this.pojo.getStrand();
    }

    /**
     * The reader-visible parts of this page, in order, when it is a strand
     * (published, and not scheduled for later); empty for any other page.
     */
    public List<WeblogEntryWrapper> getParts() {
        List<WeblogEntryWrapper> parts = new ArrayList<>();
        if (!Boolean.TRUE.equals(pojo.getStrand())) {
            return parts;
        }
        try {
            for (WeblogEntry part : weblogger.getWeblogEntryManager().getStrandParts(pojo, true)) {
                parts.add(WeblogEntryWrapper.wrap(part, urlStrategy, weblogger));
            }
        } catch (WebloggerException e) {
            throw new IllegalStateException("reading the parts of strand " + pojo.getId(), e);
        }
        return parts;
    }

    public Boolean getShowInNav() {
        return this.pojo.getShowInNav();
    }

    public int getNavOrder() {
        return this.pojo.getNavOrder();
    }

    public Timestamp getCreated() {
        return this.pojo.getCreated();
    }

    public Timestamp getUpdated() {
        return this.pojo.getUpdated();
    }

    public String getMetaTitle() {
        return this.pojo.getMetaTitle();
    }

    public String getSearchDescription() {
        return this.pojo.getSearchDescription();
    }

    public String getCanonicalUrl() {
        return this.pojo.getCanonicalUrl();
    }

    public Boolean getNoindex() {
        return this.pojo.getNoindex();
    }

    public String getOgImageId() {
        return this.pojo.getOgImageId();
    }

    /** The underlying entity, for the few template sites that need the raw values. */
    public WeblogPage getPojo() {
        return this.pojo;
    }
}
