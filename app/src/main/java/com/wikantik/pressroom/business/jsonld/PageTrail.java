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
package com.wikantik.pressroom.business.jsonld;

import java.util.ArrayList;
import java.util.List;

import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.jsonld.BreadcrumbJsonLd.Crumb;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;

/**
 * The trail of a child page, the one producer behind both the BreadcrumbList
 * JSON-LD and the visible crumbs, so the two cannot disagree: the site front
 * page (PLATFORM mode only: the caller passes none on a site), the blog (not
 * for the site space), each PUBLISHED ancestor top first, then the page.
 *
 * <p>Names are RAW (the blog's name, the pages' own titles, never an SEO meta
 * title): the JSON writer and the macro each escape once. A step with no name
 * or address, or at the same address as the step before it (a front-page
 * ancestor is the blog's root), is left out. A page with no parent, the front
 * page served at the root, or fewer than two remaining steps has no trail,
 * so every page that has none renders exactly as before.
 */
public final class PageTrail {

    private PageTrail() {
        // static use only
    }

    /**
     * @param blog      the page's weblog
     * @param page      the page being served
     * @param urls      the url strategy every address comes from
     * @param siteHome  the site's front page step, or null on a site (SITE mode)
     * @param canonical the page's canonical URL, else the strategy's address
     * @return the steps, or an empty list when the page has no trail
     */
    public static List<Crumb> steps(Weblog blog, WeblogPage page, URLStrategy urls, Crumb siteHome,
                                    String canonical) {
        if (blog == null || page == null || urls == null || page.getParent() == null) {
            return List.of();
        }
        String own = urls.getWeblogStaticPageURL(blog, page, true);
        if (own != null && own.equals(urls.getWeblogURL(blog, null, true))) {
            return List.of();
        }
        List<Crumb> raw = new ArrayList<>();
        if (siteHome != null) {
            raw.add(siteHome);
        }
        if (!blog.isSiteSpace()) {
            raw.add(new Crumb(blog.getName(), urls.getWeblogURL(blog, null, true)));
        }
        for (WeblogPage ancestor : page.getAncestors()) {
            if (ancestor.getStatus() == WeblogPage.PubStatus.PUBLISHED) {
                raw.add(new Crumb(ancestor.getTitle(), urls.getWeblogStaticPageURL(blog, ancestor, true)));
            }
        }
        raw.add(new Crumb(page.getTitle(), StringUtils.defaultIfBlank(canonical, own)));

        List<Crumb> steps = new ArrayList<>();
        String previous = null;
        for (Crumb crumb : raw) {
            if (StringUtils.isBlank(crumb.name()) || StringUtils.isBlank(crumb.url()) || crumb.url().equals(previous)) {
                continue;
            }
            previous = crumb.url();
            steps.add(new Crumb(crumb.name().trim(), crumb.url()));
        }
        return steps.size() < 2 ? List.of() : List.copyOf(steps);
    }
}
