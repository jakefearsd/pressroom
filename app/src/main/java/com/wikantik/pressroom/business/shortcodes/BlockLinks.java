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

import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.BookingLink;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;

/**
 * Where a block's {@code href} may point: an absolute http(s) URL (the
 * booking-link rule, {@link BookingLink#isHttpUrl}), a {@code mailto:}
 * address, a {@code #fragment} on the same page, or the slug of one of the
 * block's own weblog's PUBLISHED pages ({@code about} or {@code /about}: one
 * leading slash is taken off), which becomes that page's address, nested or
 * not. A child page may also be named by its full path ({@code
 * services/photography} or {@code /services/photography}), accepted only
 * when it is the page's real path (sites phase 6). Anything
 * else (another scheme, {@code tel:} included, which the sanitizer would strip;
 * a draft or trashed page; an unknown slug) resolves to null and the block
 * drops the link, never the block.
 */
final class BlockLinks {

    private static final Logger log = LoggerFactory.getLogger(BlockLinks.class);

    /** {@code mailto:} and an address without whitespace, quotes or angle brackets. */
    private static final Pattern MAILTO = Pattern.compile("(?i)mailto:[^\\s\"'<>]+");

    /** {@code #} and a name without whitespace, quotes or angle brackets. */
    private static final Pattern FRAGMENT = Pattern.compile("#[^\\s\"'<>]+");

    private BlockLinks() {
    }

    /**
     * The URL {@code href} names, or null when it names nothing a block may
     * link to.
     *
     * @param reads told {@code null} when the page lookup fails, so the entry
     *              cache does not keep a render that dropped a link it could
     *              not check; a page of {@code weblog} itself is no foreign
     *              read (saving a page moves the weblog's lastModified)
     */
    static String resolve(Weblogger weblogger, Weblog weblog, String href, ShortcodeReads reads) {
        String value = StringUtils.trimToNull(href);
        if (value == null) {
            return null;
        }
        if (BookingLink.isHttpUrl(value) || MAILTO.matcher(value).matches() || FRAGMENT.matcher(value).matches()) {
            return value;
        }
        if (value.charAt(0) == '/') {
            value = value.substring(1);
            if (value.isEmpty()) {
                return null;
            }
        }
        if (value.indexOf(':') >= 0 || weblog == null) {
            // another scheme (javascript:, data:, ...), or no weblog to own a page
            return null;
        }
        // A page's full path (services/photography) is resolved by its last
        // segment, the slug, and kept only when it is the page's real path.
        int lastSlash = value.lastIndexOf('/');
        String slug = value.substring(lastSlash + 1);
        if (slug.isEmpty()) {
            return null;
        }
        try {
            WeblogPage page = weblogger.getWeblogPageManager().getPageBySlug(weblog, slug);
            if (page == null || page.getStatus() != WeblogPage.PubStatus.PUBLISHED
                    || lastSlash >= 0 && !value.equals(page.getPath())) {
                return null;
            }
            return weblogger.getUrlStrategy().getWeblogStaticPageURL(weblog, page, true);
        } catch (WebloggerException | RuntimeException e) {
            // a handler never throws: any failure drops the link, and the render is not kept
            log.warn("A block could not look up page {} of weblog {}", slug, weblog.getHandle(), e);
            reads.readFrom(null);
            return null;
        }
    }
}
