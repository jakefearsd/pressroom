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

package com.wikantik.pressroom.ui.rendering.model; 

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.FormatStyle;
import java.util.Locale;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.apache.commons.validator.routines.UrlValidator;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.BlogStanding;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MenuKind;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.util.I18nMessages;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.wrapper.MediaFileWrapper;
import com.wikantik.pressroom.pojos.wrapper.ThemeTemplateWrapper;
import com.wikantik.pressroom.pojos.wrapper.WeblogCategoryWrapper;
import com.wikantik.pressroom.pojos.wrapper.WeblogEntryWrapper;
import com.wikantik.pressroom.pojos.wrapper.WeblogPageWrapper;
import com.wikantik.pressroom.pojos.wrapper.WeblogWrapper;
import com.wikantik.pressroom.ui.controllers.WeblogOwnership;
import com.wikantik.pressroom.ui.rendering.FrontDoor;
import com.wikantik.pressroom.ui.rendering.pagers.WeblogEntriesDayPager;
import com.wikantik.pressroom.ui.rendering.pagers.WeblogEntriesLatestPager;
import com.wikantik.pressroom.ui.rendering.pagers.WeblogEntriesMonthPager;
import com.wikantik.pressroom.ui.rendering.pagers.WeblogEntriesPager;
import com.wikantik.pressroom.ui.rendering.pagers.WeblogEntriesPermalinkPager;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;


/**
 * Model which provides information needed to render a weblog page.
 */
public class PageModel implements Model {
    
    private static final Logger log = LoggerFactory.getLogger(PageModel.class);

    /**
     * Same allowlist as {@code CtaShortcode}: a stored canonical-URL override
     * is emitted straight into {@code <link rel="canonical">}, {@code og:url}
     * and the JSON-LD {@code mainEntityOfPage} -- so a {@code javascript:}/
     * {@code data:}/{@code file:} value must never reach any of those sites.
     * Save-time validation (EntryEditController/PageEditController) rejects
     * new ones; this catches rows written before that validation existed.
     */
    private static final UrlValidator CANONICAL_URL_VALIDATOR =
            new UrlValidator(new String[] {"http", "https"});

    private WeblogPageRequest pageRequest;
    private URLStrategy urlStrategy;
    private Map<String, String[]> requestParameters;
    private Weblog weblog;
    private FurtherReading furtherReading;
    private BlogStanding blogStanding;

    /**
     * The business-tier facade, handed in through {@code initData} by the
     * servlet that loaded this model (plan Task 10). Protected so the preview
     * and search subclasses share it rather than locating their own.
     */
    protected Weblogger weblogger;
    
    
    /**
     * 
     * Creates an un-initialized new instance, Weblogger calls init() to complete
     * construction.
     */
    public PageModel() {}
    
    
    /** 
     * Template context name to be used for model.
     */
    @Override
    public String getModelName() {
        return "model";
    }
    
    
    /** 
     * Init page model based on request. 
     */
    @Override
    @SuppressWarnings("unchecked")
    public void init(Map<String, Object> initData) throws WebloggerException {
        
        this.pageRequest = ModelLoader.requireRequest(initData, WeblogPageRequest.class, "PageModel");
        
        // custom request parameters
        this.requestParameters = (Map<String, String[]>) initData.get("requestParameters");

        // the facade and the url strategy are both required -- no fallback
        weblogger = ModelLoader.requireWeblogger(initData);
        urlStrategy = ModelLoader.requireUrlStrategy(initData);

        // extract weblog object
        weblog = pageRequest.getWeblog();
    }    
    
    
    /**
     * Get the weblog locale used to render this page, null if no locale.
     */
    public String getLocale() {
        return pageRequest.getLocale();
    }
    
    
    /**
     * Get weblog being displayed.
     */
    public WeblogWrapper getWeblog() {
        return WeblogWrapper.wrap(weblog, urlStrategy, weblogger);
    }
    
    
    /**
     * Is this page considered a permalink?
     */
    public boolean isPermalink() {
        return pageRequest.getWeblogAnchor() != null;
    }
    
    
    /**
     * Is this page showing search results?
     */
    public boolean isSearchResults() {
        // the search results model will extend this class and override this
        return false;
    }
    
    
    /**
     * Absolute canonical URL of the page being rendered, for the
     * {@code <link rel="canonical">} tag emitted by the {@code #showSeoHead}
     * macro.
     *
     * <p>On permalinks a non-blank per-entry canonical-URL override wins (the
     * entry is syndicated from elsewhere and canonical credit belongs there);
     * a static page (a {@link WeblogPage} resolved from a bare
     * {@code /<handle>/<slug>} request) honors its own stored override the
     * same way. Otherwise this is the natural absolute URL of the request:
     * the entry permalink, the static page URL (same shape as
     * {@link com.wikantik.pressroom.ui.rendering.model.URLModel#staticPage},
     * so the canonical link matches the href readers actually follow), the
     * custom page URL, or the collection URL (home/category/date/tags --
     * keeping the page number, so page 2 canonicalizes to itself instead of
     * claiming to duplicate page 1). The post listing's collection URL is the
     * blog root, or {@code /posts} when the blog has a front door, whether
     * the listing was reached at /posts or by an old {@code ?page=} root
     * link. Returns null on search results pages,
     * which have no canonical form.
     */
    public String getCanonicalUrl() {
        if (isSearchResults()) {
            return null;
        }
        if (isPermalink()) {
            WeblogEntry entry = pageRequest.getWeblogEntry();
            if (entry != null && isHttpOrHttps(entry.getCanonicalUrl())) {
                return entry.getCanonicalUrl();
            }
            return urlStrategy.getWeblogEntryURL(weblog,
                    pageRequest.getLocale(), pageRequest.getWeblogAnchor(), true);
        }
        if (pageRequest.getPageSlug() != null) {
            WeblogPage page = pageRequest.getWeblogPageContent();
            if (page != null) {
                if (isHttpOrHttps(page.getCanonicalUrl())) {
                    return page.getCanonicalUrl();
                }
                // The one page-URL rule, absolute like every other branch
                // here (URLModel#staticPage asks for the relative form): the
                // blog root while this is its front page, at the root and at
                // the page's own slug alike.
                return urlStrategy.getWeblogStaticPageURL(weblog, page, true);
            }
        }
        if (weblog.isSiteSpace() && FrontDoor.DISCOVERY_TEMPLATE.equals(pageRequest.getWeblogPageName())) {
            // the discovery front page's one address is /, the site root
            return urlStrategy.getWeblogURL(weblog, null, true);
        }
        if (pageRequest.getWeblogPageName() != null) {
            return urlStrategy.getWeblogPageURL(weblog, pageRequest.getLocale(),
                    pageRequest.getWeblogPageName(), null,
                    pageRequest.getWeblogCategoryName(), pageRequest.getWeblogDate(),
                    pageRequest.getTags(), pageRequest.getPageNum(), true);
        }
        return urlStrategy.getWeblogCollectionURL(weblog, pageRequest.getLocale(),
                pageRequest.getWeblogCategoryName(), pageRequest.getWeblogDate(),
                pageRequest.getTags(), pageRequest.getPageNum(), true);
    }

    /**
     * Whether a stored canonical-URL override is non-blank AND an absolute
     * http(s) URL -- rows written before save-time validation existed may
     * carry a {@code javascript:}/{@code data:}/{@code file:} value, and
     * this is what keeps it out of the rendered head.
     */
    private static boolean isHttpOrHttps(String canonicalUrl) {
        return StringUtils.isNotBlank(canonicalUrl) && CANONICAL_URL_VALIDATOR.isValid(canonicalUrl);
    }


    /**
     * One resolved item of the owner's menu, ready to emit. Velocity does not
     * see record accessors, so the JavaBean getters are the contract. Neither
     * text is escaped: the template escapes both at emission.
     *
     * @param label    the visible text, raw
     * @param href     where it goes, raw (an outside address is as the owner typed it)
     * @param current  whether this is the page being served
     * @param external whether it leaves the blog (the template adds {@code rel="noopener"})
     * @param children the dropdown under a page item that shows its children: its published,
     *                 show-in-nav subpages in nav order; empty for any other item
     * @param currentSection whether one of the children is the page being served (the item
     *                 itself is then not {@code current}: {@code aria-current} stays on the exact page)
     */
    public record MenuLink(String label, String href, boolean current, boolean external,
            List<MenuLink> children, boolean currentSection) {

        /** A link with no dropdown. */
        public MenuLink(String label, String href, boolean current, boolean external) {
            this(label, href, current, external, List.of(), false);
        }

        public List<MenuLink> getChildren() {
            return children;
        }

        public boolean isCurrentSection() {
            return currentSection;
        }

        public String getLabel() {
            return label;
        }

        public String getHref() {
            return href;
        }

        public boolean isCurrent() {
            return current;
        }

        public boolean isExternal() {
            return external;
        }
    }


    /**
     * The blog owner's menu, resolved for this request: empty when the blog
     * has no menu rows, in which case a theme draws the nav it always did.
     * A page item counts only while the page is published (the remembered
     * published list, never a query per item), a category item only while
     * the category exists, and an item that resolves to nothing is left out
     * so the page still renders. A page that is the blog's front page links
     * to the blog root, and the posts item to {@code /posts} when the blog
     * has a front page and to the root otherwise, both by the URL strategy.
     * Takes the wrapper for the reason {@link #getNavPages} does.
     */
    public List<MenuLink> getMenu(WeblogWrapper menuWeblog) {
        Weblog target = menuWeblog.getPojo();
        List<WeblogMenuItem> rows;
        try {
            rows = weblogger.getWeblogMenuManager().getMenu(target);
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
            return resolveMenu(target, rows, published, categories);
        } catch (WebloggerException ex) {
            log.error("Error getting the menu for weblog - {}", menuWeblog, ex);
            return Collections.emptyList();
        }
    }


    private List<MenuLink> resolveMenu(Weblog target, List<WeblogMenuItem> rows,
            Map<String, WeblogPage> published, Map<String, WeblogCategory> categories) {
        List<MenuLink> links = new ArrayList<>(rows.size());
        for (WeblogMenuItem row : rows) {
            MenuLink link = resolveItem(target, row, published, categories);
            if (link != null) {
                links.add(link);
            }
        }
        return links;
    }


    /** One row as a link, or null when it resolves to nothing (kind unknown, target gone, address unusable). */
    private MenuLink resolveItem(Weblog target, WeblogMenuItem row,
            Map<String, WeblogPage> published, Map<String, WeblogCategory> categories) {
        String label = StringUtils.trimToNull(row.getLabel());
        MenuKind kind = row.getKind();
        if (kind == MenuKind.PAGE) {
            return pageLink(target, label, published.get(row.getPageId()), row.isShowChildren());
        }
        if (kind == MenuKind.POSTS) {
            return new MenuLink(label != null ? label
                    : I18nMessages.getMessages(pageRequest.getLocaleInstance()).getString("weblog.nav.posts"),
                    urlStrategy.getWeblogCollectionURL(target, pageRequest.getLocale(), null, null, null, -1, true),
                    isPostListing(), false);
        }
        if (kind == MenuKind.CATEGORY) {
            return categoryLink(target, label, categories.get(row.getCategoryId()));
        }
        if (kind == MenuKind.URL && label != null && isSafeOutsideUrl(row.getOutsideUrl())) {
            return new MenuLink(label, row.getOutsideUrl().trim(), false, true);
        }
        return null;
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


    /** A page item's dropdown: the same children the fallback nav's {@link #getNavChildren} gives. */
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
    private List<WeblogPage> navChildren(Weblog target, WeblogPage parent) {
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


    /** The plain post listing: not an entry, a page, a category, a tag, a date archive or a search. */
    private boolean isPostListing() {
        return !isSearchResults() && pageRequest.getWeblogAnchor() == null
                && pageRequest.getPageSlug() == null
                && pageRequest.getWeblogCategoryName() == null && pageRequest.getWeblogCategory() == null
                && pageRequest.getWeblogDate() == null
                && (pageRequest.getTags() == null || pageRequest.getTags().isEmpty());
    }


    /**
     * Get weblog entry being displayed or null if none specified by request.
     */
    public WeblogEntryWrapper getWeblogEntry() {
        if(pageRequest.getWeblogEntry() != null) {
            return WeblogEntryWrapper.wrap(pageRequest.getWeblogEntry(), urlStrategy, weblogger);
        }
        return null;
    }
    
    
    /**
     * The same blog's nearest and most related posts, for the post being
     * displayed; both lists empty on any other page. Built once per render.
     * A failed read costs the page these two sections, never the post: it is
     * logged and the lists are empty.
     */
    public FurtherReading getFurtherReading() {
        if (furtherReading == null) {
            furtherReading = FurtherReading.NONE;
            WeblogEntry entry = pageRequest.getWeblogEntry();
            if (entry != null) {
                try {
                    furtherReading = FurtherReading.of(entry, urlStrategy, weblogger);
                } catch (WebloggerException e) {
                    log.error("ERROR: picking further reading for entry {}", entry.getId(), e);
                }
            }
        }
        return furtherReading;
    }


    /**
     * What this blog has published (published, not-future posts and the
     * newest one's time), for the blog line under a post's title. Built once
     * per render, with one query. It is as old as the page cache entry, which
     * expires when the blog changes. A failed read is logged and the line is
     * left out (the standing then counts no posts).
     */
    public BlogStanding getBlogStanding() {
        if (blogStanding == null) {
            blogStanding = BlogStanding.NONE;
            if (weblog != null) {
                try {
                    blogStanding = weblogger.getWeblogEntryManager().getBlogStanding(weblog, new Date());
                } catch (WebloggerException e) {
                    log.error("ERROR: counting the posts of weblog {}", weblog.getHandle(), e);
                }
            }
        }
        return blogStanding;
    }


    /**
     * The static page being rendered, or null on every other weblog view.
     *
     * <p>A {@link WeblogPageWrapper} rather than the raw pojo since the DI
     * wave: the page's rendered content comes from the tier's
     * {@code EntryRenderer}, which the wrapper reaches through the facade it
     * holds -- the entity itself no longer renders.
     */
    public WeblogPageWrapper getPage() {
        WeblogPage page = pageRequest.getWeblogPageContent();
        return page == null ? null : WeblogPageWrapper.wrap(page, urlStrategy, weblogger);
    }


    /**
     * Resolves {@link #getPage()}'s {@code ogImageId} to its
     * {@link MediaFileWrapper}, or null if the page has no Open Graph image
     * set, isn't being rendered, or the id no longer resolves (the media
     * file was deleted independently). Mirrors
     * {@link WeblogEntryWrapper#getOgImage()}; lives here rather than on
     * {@link WeblogPageWrapper} because it predates that wrapper.
     */
    public MediaFileWrapper getPageOgImage() {
        WeblogPage page = pageRequest.getWeblogPageContent();
        if (page == null || page.getOgImageId() == null) {
            return null;
        }
        try {
            MediaFile mediaFile = weblogger
                    .getMediaFileManager().getMediaFile(page.getOgImageId());
            return MediaFileWrapper.wrap(mediaFile, urlStrategy, weblogger);
        } catch (Exception ex) {
            log.debug("Could not resolve media file {}", page.getOgImageId(), ex);
            return null;
        }
    }


    /**
     * The site theme's logo: the blog's {@code siteLogoId} when it is, at
     * this render, a public image of that blog
     * ({@link WeblogOwnership#publicImage}), else null, and the theme shows
     * the text wordmark. Checked on every render rather than trusted from the
     * save, because the file can since have been deleted, moved into a
     * private folder or belong elsewhere; a failed lookup also gives null
     * (the lookup logs it), so a page never fails over its logo. Takes the
     * wrapper for the reason {@link #getNavPages} does.
     */
    public MediaFileWrapper getSiteLogo(WeblogWrapper logoWeblog) {
        Weblog target = logoWeblog.getPojo();
        MediaFile logo = WeblogOwnership.publicImage(weblogger, target.getSiteLogoId(), target);
        return logo == null ? null : MediaFileWrapper.wrap(logo, urlStrategy, weblogger);
    }


    /**
     * The blog's own favicon for the head, or null for the platform's. The
     * stored id is checked on every render (the same rule as
     * {@link #getSiteLogo}): the file can since have been deleted, moved into
     * a private folder or belong elsewhere, and anything that is not now a
     * public image of this blog gives null, so the head falls back to the
     * platform tag. A failed lookup also gives null (the lookup logs it), so
     * a page never fails over its favicon. Takes the wrapper for the reason
     * {@link #getNavPages} does.
     */
    public MediaFileWrapper getFavicon(WeblogWrapper faviconWeblog) {
        Weblog target = faviconWeblog.getPojo();
        MediaFile icon = WeblogOwnership.publicImage(weblogger, target.getFaviconId(), target);
        return icon == null ? null : MediaFileWrapper.wrap(icon, urlStrategy, weblogger);
    }


    /**
     * Published top-level pages that belong in navigation, in nav order -- the
     * source for {@code #showPageLinks} in every bundled theme. A page with a
     * parent is never here: it is its parent's dropdown ({@link #getNavChildren}).
     *
     * <p>Takes the {@link WeblogWrapper} that {@code $model.weblog} hands
     * templates (not the raw {@link Weblog} pojo): every theme calls this
     * with {@code $model.weblog} or a {@code $weblog} macro parameter that
     * traces back to it, and Velocity resolves an overload by the argument's
     * actual type, so a {@code Weblog}-typed parameter here would silently
     * fail to match and render nothing.
     */
    public List<WeblogPage> getNavPages(WeblogWrapper navWeblog) {
        // The front page is the blog's root, which the blog's name links.
        String frontPageId = navWeblog.getFrontPageId();
        try {
            return weblogger.getWeblogPageManager()
                    .getPublishedPages(navWeblog.getPojo()).stream()
                    .filter(page -> page.getParent() == null)
                    .filter(page -> Boolean.TRUE.equals(page.getShowInNav()))
                    .filter(page -> frontPageId == null || !frontPageId.equals(page.getId()))
                    .collect(Collectors.toList());
        } catch (WebloggerException ex) {
            log.error("Error getting nav pages for weblog - {}", navWeblog, ex);
            return Collections.emptyList();
        }
    }


    /**
     * The dropdown under one top-level nav page: its published, show-in-nav
     * subpages in nav order, never the front page. Empty when there are none,
     * and then the nav draws the page as a plain item. Takes the wrapper for
     * the reason {@link #getNavPages} does.
     */
    public List<WeblogPageWrapper> getNavChildren(WeblogWrapper navWeblog, WeblogPage parent) {
        return navChildren(navWeblog.getPojo(), parent).stream()
                .map(page -> WeblogPageWrapper.wrap(page, urlStrategy, weblogger))
                .collect(Collectors.toList());
    }


    /**
     * Get weblog entry being displayed or null if none specified by request.
     */
    public ThemeTemplateWrapper getWeblogPage() {
        if(pageRequest.getWeblogPageName() != null) {
            return ThemeTemplateWrapper.wrap(pageRequest.getWeblogPage());
        } else {
            try {
                return ThemeTemplateWrapper.wrap(weblogger.getThemeManager().getTheme(weblog).getDefaultTemplate());
            } catch (WebloggerException ex) {
                log.error("Error getting default page", ex);
            }
        }
        return null;
    }
    
    
    /**
     * Get weblog category specified by request, or null if the category name
     * found in the request does not exist in the current weblog.
     */
    public WeblogCategoryWrapper getWeblogCategory() {
        if(pageRequest.getWeblogCategory() != null) {
            return WeblogCategoryWrapper.wrap(pageRequest.getWeblogCategory(), urlStrategy, weblogger);
        }
        return null;
    }
    
    
    /**
     * The date archive this request names, as the URL carries it
     * ({@code yyyyMM} or {@code yyyyMMdd}), or null off a date archive.
     */
    public String getWeblogDate() {
        return pageRequest.getWeblogDate();
    }

    /**
     * The date archive as a reader would name it, in the weblog's language:
     * "October 2026" for a month, "October 22, 2026" for a day (the
     * locale's long date). Null off a date archive, and for a date the URL
     * syntax allows but the calendar does not (month 13): such an archive
     * simply lists nothing, and a heading naming it would be a guess.
     */
    public String getWeblogDateLabel() {
        String date = pageRequest.getWeblogDate();
        if (date == null) {
            return null;
        }
        Locale locale = weblog.getLocaleInstance();
        try {
            if (date.length() == 8) {
                return LocalDate.parse(date, DateTimeFormatter.BASIC_ISO_DATE)
                        .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale));
            }
            // LLLL is the stand-alone month name: "Oktober 2026", and the
            // nominative in languages that inflect it after a day number
            return YearMonth.parse(date, DateTimeFormatter.ofPattern("uuuuMM", Locale.ROOT))
                    .format(DateTimeFormatter.ofPattern("LLLL uuuu", locale));
        } catch (DateTimeParseException e) {
            log.debug("No label for date archive {}", date, e);
            return null;
        }
    }

    /**
     * Returns the list of tags specified in the request /tags/foo+bar
     */
    public List<String> getTags() {
        return pageRequest.getTags();
    }
    

    /**
     * A map of entries representing this page. The collection is grouped by 
     * days of entries.  Each value is a list of entry objects keyed by the 
     * date they were published.
     */
    public WeblogEntriesPager getWeblogEntriesPager() {
        return getWeblogEntriesPager(null);
    }
    
    
    /**
     * A map of entries representing this page - with entries restricted by category.
     * The collection is grouped by days of entries.  
     * Each value is a list of entry objects keyed by the date they were published.
     * @param catArgument Category restriction (null or "nil" for no restriction)
     */
    public WeblogEntriesPager getWeblogEntriesPager(String catArgument) {
        return getWeblogEntriesPager(catArgument, null);
    }
    
    
    /**
     * A map of entries representing this page - with entries restricted by tag.
     * The collection is grouped by days of entries.  
     * Each value is a list of entry objects keyed by the date they were published.
     * @param tagArgument tag restriction (null or "nil" for no restriction)
     */
    public WeblogEntriesPager getWeblogEntriesPagerByTag(String tagArgument) {
        return getWeblogEntriesPager(null, tagArgument);
    }
    
    
    private WeblogEntriesPager getWeblogEntriesPager(String catArgument, String tagArgument) {
        
        // category specified by argument wins over request parameter
        String cat = pageRequest.getWeblogCategoryName();
        if (catArgument != null && !StringUtils.isEmpty(catArgument) && !"nil".equals(catArgument)) {
            cat = catArgument;
        }
        
        List<String> tags = pageRequest.getTags();
        if (tagArgument != null && !StringUtils.isEmpty(tagArgument) && !"nil".equals(tagArgument)) {
            tags = new ArrayList<>();
            tags.add(tagArgument);
        }
        
        return newEntriesPager(new EntriesPagerQuery(cat, tags));
    }

    /**
     * What a page's entries pager is asked for: the category and tags it is
     * restricted to, after any template argument has been merged with the
     * request's own.
     */
    protected record EntriesPagerQuery(String category, List<String> tags) {
    }

    /** The one place a page model builds its pager; a preview overrides it. */
    protected WeblogEntriesPager newEntriesPager(EntriesPagerQuery query) {
        String dateString = pageRequest.getWeblogDate();

        // determine which mode to use
        PagerConstructor mode;
        if (pageRequest.getWeblogAnchor() != null) {
            mode = WeblogEntriesPermalinkPager::new;
        } else if (dateString != null && dateString.length() == 8) {
            mode = WeblogEntriesDayPager::new;
        } else if (dateString != null && dateString.length() == 6) {
            mode = WeblogEntriesMonthPager::new;
        } else {
            mode = WeblogEntriesLatestPager::new;
        }
        return mode.create(
                urlStrategy, weblogger,
                weblog,
                pageRequest.getLocale(),
                pageRequest.getWeblogPageName(),
                pageRequest.getWeblogAnchor(),
                pageRequest.getWeblogDate(),
                query.category(),
                query.tags(),
                pageRequest.getPageNum());
    }

    /** The constructor all the entries pagers share. */
    @FunctionalInterface
    protected interface PagerConstructor {
        WeblogEntriesPager create(URLStrategy strat, Weblogger weblogger, Weblog weblog,
                String locale, String pageLink, String entryAnchor, String dateString,
                String catName, List<String> tags, int page);
    }

    /**
     * Get request parameter by name.
     */
    public String getRequestParameter(String paramName) {
        if (requestParameters != null) {
            String[] values = requestParameters.get(paramName);
            if (values != null && values.length > 0) {
                return values[0];
            }
        }
        return null;
    }

}
