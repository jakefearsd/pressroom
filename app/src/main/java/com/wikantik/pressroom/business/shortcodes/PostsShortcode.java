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
package com.wikantik.pressroom.business.shortcodes;

import java.text.DateFormat;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntrySearchCriteria;
import com.wikantik.pressroom.pojos.wrapper.MediaFileWrapper;
import com.wikantik.pressroom.pojos.wrapper.WeblogEntryWrapper;

/**
 * The {@code [posts count="3" category="News" title="Latest"]} block: this
 * weblog's newest published entries (always newest first, whatever the
 * weblog's {@code entryOrder} says), each with its featured image as a
 * thumbnail, its title and its date.
 *
 * <p>It reads only its own weblog, so it reports nothing to
 * {@link ShortcodeReads}: the cached entry HTML expires through
 * {@code weblog.lastModified}, which every publish, edit, trash and
 * scheduled promotion moves (PostsShortcodeFreshnessTest). The one exception
 * is a failed query, reported as {@code readFrom(null)} so the degraded
 * (empty) render is never cached. No post text is read, so a post that lists
 * posts cannot recurse.
 *
 * <p>No posts (or an unknown category) renders the empty string, not null:
 * the block is simply absent rather than left as written.
 */
public class PostsShortcode implements ShortcodeHandler {

    private static final Logger log = LoggerFactory.getLogger(PostsShortcode.class);

    static final int DEFAULT_COUNT = 3;
    static final int MAX_COUNT = 12;

    /** A thumbnail is a quarter of a wide column, half of a narrow one. */
    private static final String SIZES = "(min-width: 48rem) 25vw, 50vw";

    private final Weblogger weblogger;

    /** @param weblogger the tier the posts and their media are read through; a lazy proxy is fine */
    public PostsShortcode(Weblogger weblogger) {
        this.weblogger = weblogger;
    }

    @Override
    public String getName() {
        return "posts";
    }

    @Override
    public ShortcodeCard getCard() {
        return ShortcodeCard.snippet("posts", "shortcode.posts.label",
                "[posts count=\"3\" title=\"Latest articles\"]").withSchema();
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content) {
        return render(attributes, body, content, ShortcodeReads.IGNORED);
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                         ShortcodeReads reads) {
        Weblog weblog = content == null ? null : content.getWeblog();
        if (weblog == null) {
            return null;
        }
        List<WeblogEntry> posts;
        try {
            posts = newest(weblog, count(attributes.get("count")), StringUtils.trimToNull(attributes.get("category")));
            if (posts.isEmpty()) {
                return "";
            }
            return BlockMarkup.finish(markup(weblog, posts, attributes.get("title"), reads));
        } catch (WebloggerException | RuntimeException e) {
            // A display path: the text stays as the author wrote it, and the
            // null read keeps this degraded render out of the entry cache.
            log.warn("[posts] could not render for weblog {}", weblog.getHandle(), e);
            reads.readFrom(null);
            return null;
        }
    }

    private List<WeblogEntry> newest(Weblog weblog, int count, String category) throws WebloggerException {
        WeblogEntrySearchCriteria wesc = new WeblogEntrySearchCriteria();
        wesc.setWeblog(weblog);
        wesc.setStatus(WeblogEntry.PubStatus.PUBLISHED);
        wesc.setSortBy(WeblogEntrySearchCriteria.SortBy.PUBLICATION_TIME);
        wesc.setSortOrder(WeblogEntrySearchCriteria.SortOrder.DESCENDING);
        wesc.setMaxResults(count);
        wesc.setCatName(category);
        return weblogger.getWeblogEntryManager().getWeblogEntries(wesc);
    }

    /** The author's count, clamped to 1..12; absent or not a whole number is the default. */
    private static int count(String value) {
        try {
            return Math.clamp(Integer.parseInt(StringUtils.trim(value)), 1, MAX_COUNT);
        } catch (NumberFormatException e) {
            return DEFAULT_COUNT;
        }
    }

    private String markup(Weblog weblog, List<WeblogEntry> posts, String title, ShortcodeReads reads) {
        DateFormat dates = DateFormat.getDateInstance(DateFormat.MEDIUM, weblog.getLocaleInstance());
        dates.setTimeZone(weblog.getTimeZoneInstance());

        StringBuilder items = new StringBuilder(posts.size() * 320);
        for (WeblogEntry post : posts) {
            if (!items.isEmpty()) {
                items.append('\n');
            }
            items.append(item(weblog, post, dates, reads));
        }
        StringBuilder html = new StringBuilder(items.length() + 120);
        if (StringUtils.isNotBlank(title)) {
            html.append(BlockMarkup.tag("h2", "pb-posts-title", BlockMarkup.esc(title.trim()))).append('\n');
        }
        html.append(BlockMarkup.tag("div", "pb-posts-list", items.toString()));
        return BlockMarkup.tag("div", "pb-posts", html.toString());
    }

    private String item(Weblog weblog, WeblogEntry post, DateFormat dates, ShortcodeReads reads) {
        WeblogEntryWrapper wrapped = WeblogEntryWrapper.wrap(post, weblogger.getUrlStrategy(), weblogger);
        String permalink = wrapped.getPermalink();
        StringBuilder html = new StringBuilder(320);

        MediaFileWrapper image = PublicMedia.resolve(weblogger, weblog, post.getFeaturedImageId(), true, reads);
        if (image != null) {
            html.append(BlockMarkup.tag("div", "pb-post-media",
                    BlockMarkup.link(null, permalink, ImageMarkup.picture(image, SIZES, null)))).append('\n');
        }

        StringBuilder text = new StringBuilder(160);
        String date = post.getPubTime() == null ? null : dates.format(post.getPubTime());
        if (date != null) {
            text.append(BlockMarkup.tag("p", "pb-post-date", date)).append('\n');
        }
        // Entry titles are stored escaped: bare, never escaped again. A post without one is linked by
        // its date (or its anchor), never by an empty link.
        String title = StringUtils.isNotBlank(post.getTitle()) ? post.getTitle()
                : date != null ? date : BlockMarkup.esc(post.getAnchor());
        text.append(BlockMarkup.tag("h3", "pb-post-title", BlockMarkup.link(null, permalink, title)));
        html.append(BlockMarkup.tag("div", "pb-post-body", text.toString()));
        return BlockMarkup.tag("div", "pb-post", html.toString());
    }
}
