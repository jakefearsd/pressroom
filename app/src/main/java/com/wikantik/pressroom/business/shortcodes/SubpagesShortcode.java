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
package com.wikantik.pressroom.business.shortcodes;

import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;

/**
 * The {@code [subpages]} block: the current page's PUBLISHED child pages that show in the
 * navigation, in navigation order, each its title linked to its address and, when it has one,
 * its search description. A section page otherwise keeps its links to its children by hand,
 * and they go stale.
 *
 * <p>It takes no attributes (unknown ones are ignored, not refused). It renders only on a page
 * that is stored (a post, a missing subject, or a page with no id, such as an unsaved preview,
 * has no children), and renders the empty string, never the tag text, when there is nothing to
 * list.
 *
 * <p>It reads only its own weblog, so it reports nothing to {@link ShortcodeReads}: a child's
 * save, publish, trash, rename or delete moves the same {@code weblog.lastModified} the entry
 * HTML cache expires through. A failed lookup is logged and reported as {@code readFrom(null)}
 * so the degraded (empty) render is never kept. The editor preview's scratch page carries the
 * stored page's id ({@code PageRules.previewScratch}), so it lists the right children.
 */
public class SubpagesShortcode implements ShortcodeHandler {

    private static final Logger log = LoggerFactory.getLogger(SubpagesShortcode.class);

    private final Weblogger weblogger;

    /** @param weblogger the tier the children are read through; a lazy proxy is fine */
    public SubpagesShortcode(Weblogger weblogger) {
        this.weblogger = weblogger;
    }

    @Override
    public String getName() {
        return "subpages";
    }

    @Override
    public ShortcodeCard getCard() {
        return ShortcodeCard.snippet("subpages", "shortcode.subpages.label", "[subpages]");
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content) {
        return render(attributes, body, content, ShortcodeReads.IGNORED);
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                         ShortcodeReads reads) {
        if (!(content instanceof WeblogPage host) || host.getId() == null || host.getWeblog() == null) {
            return "";
        }
        try {
            List<WeblogPage> children = weblogger.getWeblogPageManager().getPublishedChildren(host).stream()
                    .filter(child -> child.getStatus() == WeblogPage.PubStatus.PUBLISHED
                            && !Boolean.FALSE.equals(child.getShowInNav()))
                    .toList();
            if (children.isEmpty()) {
                return "";
            }
            return BlockMarkup.finish(markup(host.getWeblog(), children));
        } catch (WebloggerException | RuntimeException e) {
            // A display path: the block is simply absent, and the null read keeps
            // this degraded render out of the entry cache.
            log.warn("[subpages] could not render for page {}", host.getId(), e);
            reads.readFrom(null);
            return "";
        }
    }

    private String markup(Weblog weblog, List<WeblogPage> children) {
        StringBuilder items = new StringBuilder(children.size() * 200);
        for (WeblogPage child : children) {
            StringBuilder item = new StringBuilder(200);
            // Page titles and descriptions are stored raw: escaped here, once.
            String title = StringUtils.defaultIfBlank(StringUtils.strip(child.getTitle()), child.getSlug());
            item.append(BlockMarkup.link("pb-subpage-title",
                    weblogger.getUrlStrategy().getWeblogStaticPageURL(weblog, child, true), BlockMarkup.esc(title)));
            if (StringUtils.isNotBlank(child.getSearchDescription())) {
                item.append(BlockMarkup.tag("p", "pb-subpage-desc", BlockMarkup.esc(child.getSearchDescription().strip())));
            }
            items.append(BlockMarkup.tag("li", "pb-subpage", item.toString()));
        }
        return BlockMarkup.tag("div", "pb-subpages", BlockMarkup.tag("ul", "pb-subpages-list", items.toString()));
    }
}
