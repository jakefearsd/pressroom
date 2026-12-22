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

package com.wikantik.pressroom.ui.rendering.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.MenuKind;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.rendering.model.PageModel.MenuLink;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;
import com.wikantik.pressroom.util.I18nMessages;

/**
 * Turns a blog's stored menu rows into the links one request shows, and
 * answers the dropdown pages of a nav page. It is what {@link PageModel#getMenu}
 * and {@code getNavChildren} delegate to.
 *
 * <p>A page item counts only while the page is published (read from the
 * remembered published list, never a query per item), a category item only
 * while the category exists, and an item that resolves to nothing is left out
 * so the page still renders. A page that is the blog's front page links to the
 * blog root, and the posts item to {@code /posts} when the blog has a front
 * page and to the root otherwise, both by the URL strategy.
 */
final class OwnerMenuResolver {

    private static final Logger log = LoggerFactory.getLogger(OwnerMenuResolver.class);

    private final Weblogger weblogger;
    private final URLStrategy urlStrategy;
    private final WeblogPageRequest pageRequest;
    /** Whether the request is the plain post listing; asked only when the menu has a posts item. */
    private final BooleanSupplier onPostListing;

    OwnerMenuResolver(Weblogger weblogger, URLStrategy urlStrategy, WeblogPageRequest pageRequest,
            BooleanSupplier onPostListing) {
        this.weblogger = weblogger;
        this.urlStrategy = urlStrategy;
        this.pageRequest = pageRequest;
        this.onPostListing = onPostListing;
    }

    /** The menu of {@code target}; empty when it has no rows or the read fails (logged). */
    List<MenuLink> menuOf(Weblog target) {
        try {
            List<WeblogMenuItem> rows = weblogger.getWeblogMenuManager().getMenu(target);
            if (rows.isEmpty()) {
                return Collections.emptyList();
            }
            Map<String, WeblogPage> published = new HashMap<>();
            for (WeblogPage page : weblogger.getWeblogPageManager().getPublishedPages(target)) {
                published.put(page.getId(), page);
            }
            Map<String, WeblogCategory> categories = new HashMap<>();
            for (WeblogCategory category : target.getWeblogCategories()) {
                categories.put(category.getId(), category);
            }
            List<MenuLink> links = new ArrayList<>(rows.size());
            for (WeblogMenuItem row : rows) {
                MenuLink link = resolveItem(target, row, published, categories);
                if (link != null) {
                    links.add(link);
                }
            }
            return links;
        } catch (WebloggerException ex) {
            log.error("Error getting the menu for weblog - {}", target, ex);
            return Collections.emptyList();
        }
    }

    /** One row as a link, or null when it resolves to nothing (kind unknown, target gone, address unusable). */
    private MenuLink resolveItem(Weblog target, WeblogMenuItem row,
            Map<String, WeblogPage> published, Map<String, WeblogCategory> categories) {
        String label = StringUtils.trimToNull(row.getLabel());
        MenuKind kind = row.getKind();
        if (kind == null) {
            return null;
        }
        return switch (kind) {
            case PAGE -> pageLink(target, label, published.get(row.getPageId()), row.isShowChildren());
            case POSTS -> new MenuLink(label != null ? label
                    : I18nMessages.getMessages(pageRequest.getLocaleInstance()).getString("weblog.nav.posts"),
                    urlStrategy.getWeblogCollectionURL(target, pageRequest.getLocale(), null, null, null, -1, true),
                    onPostListing.getAsBoolean(), false);
            case CATEGORY -> categoryLink(target, label, categories.get(row.getCategoryId()));
            case URL -> label != null && isSafeOutsideUrl(row.getOutsideUrl())
                    ? new MenuLink(label, row.getOutsideUrl().trim(), false, true) : null;
        };
    }


    private MenuLink pageLink(Weblog target, String label, WeblogPage page, boolean showChildren) {
        if (page == null) {
            return null;
        }
        WeblogPage served = pageRequest.getPageSlug() == null ? null : pageRequest.getWeblogPageContent();
        String servedId = served == null ? null : served.getId();
        List<MenuLink> children = showChildren ? childLinks(target, page, servedId) : List.of();
        return new MenuLink(label != null ? label : page.getTitle(),
                urlStrategy.getWeblogStaticPageURL(target, page, false),
                page.getId().equals(servedId), false, children,
                children.stream().anyMatch(MenuLink::isCurrent));
    }


    /** A page item's dropdown: the same children the fallback nav's {@code PageModel#getNavChildren} gives. */
    private List<MenuLink> childLinks(Weblog target, WeblogPage parent, String servedId) {
        List<MenuLink> links = new ArrayList<>();
        for (WeblogPage child : navChildren(target, parent)) {
            links.add(new MenuLink(child.getTitle(),
                    urlStrategy.getWeblogStaticPageURL(target, child, false),
                    child.getId().equals(servedId), false));
        }
        return links;
    }


    /**
     * A parent's dropdown pages: published (read from the remembered published
     * list, no query of its own), shown in nav and not the front page, in nav
     * order. A failed read gives none, so the page still renders.
     */
    List<WeblogPage> navChildren(Weblog target, WeblogPage parent) {
        String frontPageId = target.getFrontPageId();
        try {
            return weblogger.getWeblogPageManager().getPublishedChildren(parent).stream()
                    .filter(page -> Boolean.TRUE.equals(page.getShowInNav()))
                    .filter(page -> frontPageId == null || !frontPageId.equals(page.getId()))
                    .toList();
        } catch (WebloggerException ex) {
            log.error("Error getting the subpages of page {}", parent.getId(), ex);
            return List.of();
        }
    }


    private MenuLink categoryLink(Weblog target, String label, WeblogCategory category) {
        if (category == null) {
            return null;
        }
        WeblogCategory served = pageRequest.getWeblogCategory();
        return new MenuLink(label != null ? label : category.getName(),
                urlStrategy.getWeblogCollectionURL(target, pageRequest.getLocale(),
                        category.getName(), null, null, -1, true),
                served != null && category.getId().equals(served.getId()), false);
    }


    /**
     * An outside address a link may carry: save-time rules already refuse
     * anything but http, https and mailto, and a row that predates or
     * bypasses them (the API is not the only writer) is dropped here too.
     */
    private static boolean isSafeOutsideUrl(String address) {
        if (StringUtils.isBlank(address)) {
            return false;
        }
        String lower = address.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://") || lower.startsWith("mailto:");
    }

}
