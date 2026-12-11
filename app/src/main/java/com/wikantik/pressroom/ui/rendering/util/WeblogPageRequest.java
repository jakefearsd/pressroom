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

package com.wikantik.pressroom.ui.rendering.util;

import java.time.YearMonth;
import java.util.Collections;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.PageTree;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.pojos.ReservedSlugs;
import com.wikantik.pressroom.pojos.ThemeTemplate;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.WeblogTemplate;
import com.wikantik.pressroom.util.Utilities;

import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A parsed request to the page servlet, {@code /pressroom-ui/rendering/page/*}
 * (the forward target of {@code WeblogRequestMapper}): which context was
 * asked for (entry, date, category, tags, custom page, the {@code /posts}
 * listing, or a static page's slug or nested path) and its one argument.
 *
 * <p>Parsing reads only the url and query string, never the database, and
 * throws {@link InvalidRequestException} for anything it cannot read (the
 * servlet answers 404). Everything else (entry, category, page content,
 * moved page) is resolved lazily by the getters and memoized, so a render
 * cache hit costs no lookups. It is the one request kind that may name the
 * site space, and it is the base class of {@link WeblogPreviewRequest}.
 * Built by {@code PageServlet}.
 */
public class WeblogPageRequest extends WeblogRequest {

    private static final Logger log = LoggerFactory.getLogger(WeblogPageRequest.class);

    private static final String PAGE_SERVLET = "/pressroom-ui/rendering/page";

    /** The post listing's own path, {@code /<handle>/posts}: a reserved slug, never a context. */
    private static final String POSTS_PATH = "posts";

    // lightweight attributes
    private String context;
    private String weblogAnchor;
    private String weblogPageName;
    private String weblogCategoryName;
    private String weblogDate;
    private List<String> tags;
    private int pageNum;
    private Map<String, String[]> customParams = Collections.emptyMap();

    // lightweight: the raw, unresolved path segment for a candidate bare-slug
    // page request (/<handle>/<slug>), set during parsing with no database
    // access. null on every other kind of request.
    private String pageSlug;

    // lightweight: the decoded page path asked for (/<handle>/<parent>/<slug>
    // is "parent/slug"), set with pageSlug; see getPagePath()
    private String pagePath;

    // lightweight: the request is /<handle>/posts, the post listing's own path
    private boolean postsPath;

    // heavyweight attributes
    private WeblogEntry weblogEntry;
    private ThemeTemplate weblogPage;
    private WeblogCategory weblogCategory;
    private WeblogPage weblogPageContent;
    private boolean weblogPageContentResolved;
    private WeblogPage movedPage;

    // Page hits
    private boolean websitePageHit;
    private boolean otherPageHit;

    public WeblogPageRequest() {
    }

    /** A request object that can look things up but parsed nothing. */
    public WeblogPageRequest(Weblogger weblogger) {
        super(weblogger);
    }

    /**
     * Construct the WeblogPageRequest by parsing the incoming url
     */
    public WeblogPageRequest(Weblogger weblogger, HttpServletRequest request)
            throws InvalidRequestException {

        // let our parent take care of their business first
        // parent determines weblog handle and locale if specified; a page
        // request is the one kind that may name the site space
        super(weblogger, request, true);

        String servlet = request.getServletPath();

        // we only want the path info left over from after our parents parsing
        String pathInfo = this.getPathInfo();

        // parse the request object and figure out what we've got
        log.debug("parsing path {}", pathInfo);

        // was this request bound for the right servlet?
        if (!isValidDestination(servlet)) {
            throw new InvalidRequestException(
                    "invalid destination for request, "
                            + request.getRequestURL());
        }

        parsePathInfo(pathInfo, request);
        parseQueryParameters(pathInfo, request);
        this.customParams = buildCustomParams(request);

        log.debug("context = {}", this.context);
        log.debug("weblogAnchor = {}", this.weblogAnchor);
        log.debug("weblogDate = {}", this.weblogDate);
        log.debug("weblogCategory = {}", this.weblogCategoryName);
        log.debug("tags = {}", this.tags);
        log.debug("weblogPage = {}", this.weblogPageName);
        log.debug("pageNum = {}", this.pageNum);
    }

    /**
     * Reads the view out of the path: which context was asked for, and the one
     * argument that context takes.
     *
     * <p>Extracted from the constructor, which was cyclomatic complexity 33
     * with all three parsing phases inline. The phases are independent -- this
     * one reads only the path, the next only the query string -- but written
     * end to end they read as one long decision.
     *
     * <p>We expect one of:
     * <pre>
     *   /entry/&lt;anchor&gt;      permalink
     *   /date/&lt;YYYYMMDD&gt;     date collection view
     *   /category/&lt;category&gt; category collection view
     *   /tags/&lt;tag&gt;+&lt;tag&gt;    tags
     *   /page/&lt;pagelink&gt;     custom page
     *   /posts                the post listing (no context)
     *   /&lt;slug&gt;               a page
     *   /&lt;parent&gt;/&lt;slug&gt;      a nested page (sites phase 6)
     * </pre>
     * A null or blank path is the weblog homepage.
     */
    private void parsePathInfo(String pathInfo, HttpServletRequest request)
            throws InvalidRequestException {

        if (pathInfo == null || pathInfo.isBlank()) {
            // default page
            websitePageHit = true;
            return;
        }

        // all views use 2 path elements
        String[] pathElements = pathInfo.split("/", 2);

        // the first part of the path always represents the context
        this.context = pathElements[0];

        if (pathElements.length == 2) {
            parseContextArgument(pathElements[1], request);
        } else {
            parseSinglePathElement(request);
        }
    }

    /** The {@code /<context>/<argument>} forms. */
    private void parseContextArgument(String argument, HttpServletRequest request)
            throws InvalidRequestException {

        switch (this.context) {
            case "entry" -> {
                this.weblogAnchor = decodeOrReject(argument, request);
                otherPageHit = true;
            }
            case "date" -> {
                if (!this.isValidDateString(argument)) {
                    throw new InvalidRequestException("invalid date, "
                            + request.getRequestURL());
                }
                this.weblogDate = argument;
                otherPageHit = true;
            }
            case "category" -> {
                this.weblogCategoryName = decodeOrReject(argument, request);
                otherPageHit = true;
            }
            case "page" -> {
                this.weblogPageName = argument;
                String tagsString = request.getParameter("tags");
                if (tagsString != null) {
                    this.tags = parseTags(tagsString, request);
                }
                // we do not want css etc stuff so filter out
                if (!argument.contains(".")) {
                    otherPageHit = true;
                }
            }
            case "tags" -> {
                this.tags = parseTags(argument.replace('+', ' '), request);
                otherPageHit = true;
            }
            default -> parsePagePath(argument, request);
        }
    }

    /**
     * A nested page's path, {@code /<parent>/<slug>} (sites phase 6): at most
     * {@link PageTree#MAX_DEPTH} segments, each decoded and each one a page's
     * slug could be. The last is the slug, resolved as a top-level slug is
     * (see {@link #getWeblogPageContent()}); the whole is the path its real
     * ancestors must spell. Anything else is the invalid request an unknown
     * context always was.
     */
    private void parsePagePath(String argument, HttpServletRequest request)
            throws InvalidRequestException {

        String[] rest = argument.split("/", -1);
        if (rest.length + 1 > PageTree.MAX_DEPTH) {
            throw new InvalidRequestException("page path deeper than pages go, "
                    + request.getRequestURL());
        }
        String slug = pageSegmentOrReject(this.context, request);
        StringBuilder path = new StringBuilder(slug);
        for (String segment : rest) {
            slug = pageSegmentOrReject(segment, request);
            path.append('/').append(slug);
        }
        this.pagePath = path.toString();
        this.pageSlug = slug;
        otherPageHit = true;
    }

    /** One segment of a page path, decoded, or the invalid request a segment no slug could be is. */
    private static String pageSegmentOrReject(String segment, HttpServletRequest request)
            throws InvalidRequestException {
        String decoded = decodeOrReject(segment, request);
        if (!isPageSegment(decoded)) {
            throw new InvalidRequestException("not a page path, " + request.getRequestURL());
        }
        return decoded;
    }

    /**
     * A single path element. It is either /tags (the one context that takes no
     * argument), /posts (the post listing, which is no context at all) or a
     * page slug: /&lt;handle&gt;/about.
     *
     * <p>Reserved words are rejected here (a cheap string check, no database);
     * resolving the slug against the database is deferred to
     * getWeblogPageContent() -- see its javadoc -- so that a cache hit never
     * pays for a lookup that its answer doesn't need. A slug that turns out not
     * to name a published page 404s at the servlet, not here.
     */
    private void parseSinglePathElement(HttpServletRequest request)
            throws InvalidRequestException {

        if ("tags".equals(this.context)) {
            return;
        }

        // /posts is the post listing, whether or not the blog has a front
        // door. Not a context: everything that asks "is this the home
        // listing?" (pins, "All" current, the default template, the cache
        // key) must answer as it does for the root.
        if (POSTS_PATH.equals(this.context)) {
            this.context = null;
            this.postsPath = true;
            return;
        }

        // decodeOrReject mirrors the entry/category branches above: URLModel#staticPage
        // encodes the slug with URLUtilities.encode (a space becomes '+'), and the
        // servlet container's own path decoding never touches '+' -- only URLDecoder
        // does. Without this, a slug with a space round-trips as a literal '+' and 404s.
        //
        // A segment that decodes to a slash is no slug either: kept, /a%2Fb
        // would read as the path a/b and share its cache key.
        String slug = decodeOrReject(this.context, request);
        if (!isPageSegment(slug)) {
            throw new InvalidRequestException("invalid index page, "
                    + request.getRequestURL());
        }
        this.pageSlug = slug;
        this.pagePath = slug;
        otherPageHit = true;
    }

    /**
     * Reads the query string.
     *
     * <p>Params are only honoured when the path carried no view of its own, or
     * on user-defined pages (for backwards compatibility). That is what keeps
     * path-based and query-param urls from being mixed. /posts takes the
     * listing's own parameters, date and cat (and page, below), never a
     * permalink's.
     */
    private void parseQueryParameters(String pathInfo, HttpServletRequest request)
            throws InvalidRequestException {

        if (this.postsPath) {
            parseDateAndCategory(request);
        } else if (pathInfo == null || this.weblogPageName != null) {

            // "entry" wins outright when present -- including when it is
            // present but empty, which suppresses "anchor" rather than falling
            // through to it. Collapsing these into a first-non-empty-of-the-two
            // would quietly change that.
            String anchor = request.getParameter("entry") != null
                    ? request.getParameter("entry")
                    : request.getParameter("anchor");
            if (StringUtils.isNotEmpty(anchor)) {
                this.weblogAnchor = anchor;
            }

            // only check for other params if we didn't find an anchor above or tags
            if (this.weblogAnchor == null && this.tags == null) {
                parseDateAndCategory(request);
            }
        }

        // page request param is supported in all views
        String pageInt = request.getParameter("page");
        if (pageInt != null) {
            try {
                this.pageNum = Integer.parseInt(pageInt);
            } catch (NumberFormatException ignored) {
                // A malformed "page" parameter is routine, not a request
                // error -- crawlers and hand-edited URLs send these
                // constantly; parsing simply keeps the default page.
            }
        }
    }

    /** The "date" and "cat" query parameters; a malformed date is not a request this weblog answers. */
    private void parseDateAndCategory(HttpServletRequest request) throws InvalidRequestException {
        String date = request.getParameter("date");
        if (date != null) {
            if (!this.isValidDateString(date)) {
                throw new InvalidRequestException("invalid date, "
                        + request.getRequestURL());
            }
            this.weblogDate = date;
        }

        String cat = request.getParameter("cat");
        if (cat != null) {
            this.weblogCategoryName = decodeOrReject(cat, request);
        }
    }

    /**
     * Everything in the query string that this class did not claim, which is
     * what a template author sees.
     */
    private static Map<String, String[]> buildCustomParams(HttpServletRequest request) {
        Map<String, String[]> params = new HashMap<>(request.getParameterMap());
        params.remove("entry");
        params.remove("anchor");
        params.remove("date");
        params.remove("cat");
        params.remove("page");
        params.remove("tags");
        return params;
    }

    /**
     * Whether a decoded path segment could be a page's slug, at any depth: not
     * reserved (nor blank), and no slash. Shared with WeblogRequestMapper,
     * which declines a page path that fails it, so the redirect seam still
     * answers what no page could ever be.
     */
    public static boolean isPageSegment(String decoded) {
        return !ReservedSlugs.isReserved(decoded) && decoded.indexOf('/') < 0;
    }

    boolean isValidDestination(String servlet) {
        return servlet != null && PAGE_SERVLET.equals(servlet);
    }

    /**
     * The page for a bare slug on this weblog, or null. Drafts are invisible
     * here rather than at the servlet: an unpublished page must be
     * indistinguishable from one that does not exist.
     */
    private WeblogPage lookUpPage(String slug) {
        if (slug == null) {
            return null;
        }
        try {
            Weblog weblog = getWeblog();
            if (weblog == null) {
                return null;
            }
            WeblogPage page = weblogger()
                    .getWeblogPageManager().getPageBySlug(weblog, slug);
            return page != null && page.getStatus() == WeblogPage.PubStatus.PUBLISHED
                    ? page : null;
        } catch (WebloggerException ex) {
            log.error("Error looking up page {}", slug, ex);
            return null;
        }
    }

    /**
     * Decode and split a tag list, refusing lists longer than
     * tags.queries.maxIntersectionSize.
     *
     * The ceiling is a cost guard: each additional tag adds another join to the
     * entry intersection query. It applies to every way a tag list can enter a
     * page request -- the /tags/ path and the ?tags= parameter that custom
     * pages accept -- because both end up in the same query.
     */
    private static List<String> parseTags(String tagsString, HttpServletRequest request)
            throws InvalidRequestException {

        List<String> parsed = Utilities.splitStringAsTags(decodeOrReject(tagsString, request));

        int maxSize = WebloggerConfig.getIntProperty("tags.queries.maxIntersectionSize", 3);
        if (parsed.size() > maxSize) {
            throw new InvalidRequestException("max number of tags allowed is "
                    + maxSize + ", " + request.getRequestURL());
        }

        return parsed;
    }

    private boolean isValidDateString(String dateString) {
        // string must be 6 (yyyyMM) or 8 (yyyyMMdd) ASCII digits naming a
        // month or day the calendar has: 20261301 and 20260231 are the shape
        // of a date and no date, and answered an empty listing at an address
        // of their own
        if (dateString == null || !(dateString.length() == 6 || dateString.length() == 8)
                || !dateString.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return false;
        }
        int year = Integer.parseInt(dateString.substring(0, 4));
        int month = Integer.parseInt(dateString.substring(4, 6));
        if (year < 1 || month < 1 || month > 12) {
            return false;
        }
        return dateString.length() == 6
                || Integer.parseInt(dateString.substring(6, 8)) <= YearMonth.of(year, month).lengthOfMonth()
                && Integer.parseInt(dateString.substring(6, 8)) >= 1;
    }

    /** Whether this is {@code /<handle>/posts}, the post listing's own path. */
    public boolean isPostsPath() {
        return postsPath;
    }

    /**
     * Turns a plain root request into its blog's front page: sets
     * {@link #getPageSlug()} to the page's slug and the page content, so the
     * cache key, the template and the model are exactly those of
     * {@code /<handle>/<slug>}. Asked by the page servlet before it builds the
     * cache key.
     *
     * <p>Changes nothing and answers false for {@code /posts}, for a root
     * carrying a listing parameter ({@code page} &gt; 0, {@code cat},
     * {@code date}, or a permalink's {@code entry}), for a locale view, for a
     * blog without a front page (the site space never has one), and when the
     * id does not name a PUBLISHED page of this blog or the lookup fails: a
     * blog root is never a 404, it lists posts.
     *
     * <p>The lookup is the page manager's published-page list, which it
     * remembers per weblog stamp and the nav reads on every render anyway: no
     * query of its own once warm.
     *
     * @return true when this request is now the front page's
     */
    public boolean resolveFrontDoor() {
        if (!isPlainRoot()) {
            return false;
        }
        Weblog weblog = getWeblog();
        if (weblog == null || !weblog.hasFrontDoor()) {
            return false;
        }
        WeblogPage front = publishedPage(weblog, weblog.getFrontPageId());
        if (front == null) {
            return false;
        }
        this.pageSlug = front.getSlug();
        this.pagePath = front.getPath();
        setWeblogPageContent(front);
        return true;
    }

    /** The bare blog root: no path, no locale, no view or listing parameter. */
    private boolean isPlainRoot() {
        return getPathInfo() == null && getLocale() == null && !postsPath
                && context == null && pageSlug == null && weblogPageName == null
                && weblogAnchor == null && weblogDate == null && weblogCategoryName == null
                && tags == null && pageNum <= 0;
    }

    /** The PUBLISHED page of this weblog with that id, or null (unknown, a draft, another blog's, a failed lookup). */
    private WeblogPage publishedPage(Weblog weblog, String id) {
        try {
            for (WeblogPage page : weblogger().getWeblogPageManager().getPublishedPages(weblog)) {
                if (id.equals(page.getId())) {
                    return page;
                }
            }
        } catch (WebloggerException ex) {
            log.error("Error looking up the front page of weblog {}; listing posts instead",
                    weblog.getHandle(), ex);
        }
        return null;
    }

    /**
     * The first path segment ({@code entry}, {@code date}, {@code category}, {@code tags}, {@code page}), or the slug's first segment on a page request; null for the home page and for {@code /posts}.
     */
    public String getContext() {
        return context;
    }

    public void setContext(String context) {
        this.context = context;
    }

    /**
     * The entry anchor, from {@code /entry/<anchor>} or the {@code entry}/{@code anchor} query parameter; null when no entry was asked for.
     */
    public String getWeblogAnchor() {
        return weblogAnchor;
    }

    public void setWeblogAnchor(String weblogAnchor) {
        this.weblogAnchor = weblogAnchor;
    }

    /**
     * The custom page's link name from {@code /page/<name>}; null on every other request. A name containing a dot is a theme file such as a stylesheet.
     */
    public String getWeblogPageName() {
        return weblogPageName;
    }

    public void setWeblogPageName(String weblogPage) {
        this.weblogPageName = weblogPage;
    }

    /**
     * The decoded category name from {@code /category/<name>} or {@code ?cat=}; null when none. Use {@link #getWeblogCategory()} for the category itself.
     */
    public String getWeblogCategoryName() {
        return weblogCategoryName;
    }

    public void setWeblogCategoryName(String weblogCategory) {
        this.weblogCategoryName = weblogCategory;
    }

    /**
     * The date filter, six or eight digits, from {@code /date/<date>} or {@code ?date=}; null when none.
     */
    public String getWeblogDate() {
        return weblogDate;
    }

    public void setWeblogDate(String weblogDate) {
        this.weblogDate = weblogDate;
    }

    /**
     * The zero-based result page from {@code ?page=}; 0 when absent or malformed.
     */
    public int getPageNum() {
        return pageNum;
    }

    public void setPageNum(int pageNum) {
        this.pageNum = pageNum;
    }

    /**
     * The query parameters this class did not claim (everything but entry, anchor, date, cat, page and tags), for template authors; never null.
     */
    public Map<String, String[]> getCustomParams() {
        return customParams;
    }

    public void setCustomParams(Map<String, String[]> customParams) {
        this.customParams = customParams;
    }

    /**
     * The tags from {@code /tags/<a>+<b>} or a custom page's {@code ?tags=}, at most {@code tags.queries.maxIntersectionSize}; null when none.
     */
    public List<String> getTags() {
        return tags;
    }

    public void setTags(List<String> tags) {
        this.tags = tags;
    }

    /**
     * The entry for {@link #getWeblogAnchor()}, looked up on first call; null when no anchor was given, no entry has it, or the lookup fails (logged).
     */
    public WeblogEntry getWeblogEntry() {

        if (weblogEntry == null && weblogAnchor != null) {
            try {
                WeblogEntryManager wmgr = weblogger()
                        .getWeblogEntryManager();
                weblogEntry = wmgr.getWeblogEntryByAnchor(getWeblog(),
                        weblogAnchor);
            } catch (WebloggerException ex) {
                log.error("Error getting weblog entry {}", weblogAnchor, ex);
            }
        }

        return weblogEntry;
    }

    public void setWeblogEntry(WeblogEntry weblogEntry) {
        this.weblogEntry = weblogEntry;
    }

    /**
     * The theme template for {@link #getWeblogPageName()}, looked up on first call; null when no custom page was named or the lookup fails (logged).
     */
    public ThemeTemplate getWeblogPage() {

        if (weblogPage == null && weblogPageName != null) {
            try {
                weblogPage = weblogger().getThemeManager().getTheme(getWeblog()).getTemplateByLink(
                        weblogPageName);
            } catch (WebloggerException ex) {
                log.error("Error getting weblog page {}", weblogPageName, ex);
            }
        }

        return weblogPage;
    }

    public void setWeblogPage(WeblogTemplate weblogPage) {
        this.weblogPage = weblogPage;
    }

    /**
     * The raw, unresolved path segment of a candidate bare-slug page request
     * (/<handle>/<slug>), or null on every other kind of request. Set during
     * parsing with no database access -- this is the field cache-key
     * generation reads, precisely so that generating a key never resolves
     * the page it might name. The one other writer is
     * {@link #resolveFrontDoor()}, which gives a plain root its front page's
     * slug from the page manager's remembered published pages, so the root
     * shares that page's key.
     */
    public String getPageSlug() {
        return pageSlug;
    }

    public void setPageSlug(String pageSlug) {
        this.pageSlug = pageSlug;
    }

    /**
     * The page path this request asked for, decoded: {@code services/photography}
     * for a nested page, the slug itself for a top-level one, the front page's
     * path once {@link #resolveFrontDoor()} has made a root its page. Null on
     * every other kind of request. Set during parsing with no database access;
     * it is what the cache key carries, so a request for the wrong parent never
     * shares the bytes of the page's real address. A slug set alone (by
     * {@link #setPageSlug}) is its own path.
     */
    public String getPagePath() {
        return pagePath != null ? pagePath : pageSlug;
    }

    public void setPagePath(String pagePath) {
        this.pagePath = pagePath;
    }

    /**
     * The published page whose slug is this request's last segment but whose
     * real path is another, or null: the page the servlet answers with a 301
     * when no redirect rule has. Resolved with {@link #getWeblogPageContent()}.
     */
    public WeblogPage getMovedPage() {
        getWeblogPageContent();
        return movedPage;
    }

    /**
     * The published {@link WeblogPage} resolved from {@link #getPageSlug()},
     * or null on every other kind of request, when the slug does not name
     * a published page, or when that page's path is not
     * {@link #getPagePath()} (then it is {@link #getMovedPage()}). Resolved
     * lazily, on first call, against the database -- and memoized,
     * including a null answer, so that repeat calls (the servlet's template
     * selection, then the model, on the same request) cost one lookup rather
     * than one each. A cache hit never
     * reaches this getter at all, since the servlet only calls it after a
     * cache miss.
     */
    public WeblogPage getWeblogPageContent() {
        if (!weblogPageContentResolved) {
            WeblogPage page = lookUpPage(pageSlug);
            // The last segment names the page; the rest must be its real
            // ancestors. A mismatch (an old address after a move, a wrong
            // parent) is no content -- the servlet's decided 404 -- and the
            // page is remembered for the 301 that follows.
            if (page != null && !page.getPath().equals(getPagePath())) {
                movedPage = page;
                page = null;
            }
            weblogPageContent = page;
            weblogPageContentResolved = true;
        }
        return weblogPageContent;
    }

    public void setWeblogPageContent(WeblogPage weblogPageContent) {
        this.weblogPageContent = weblogPageContent;
        this.weblogPageContentResolved = true;
    }

    /**
     * The category for {@link #getWeblogCategoryName()}, looked up on first call; null when none was named, none matches, or the lookup fails (logged).
     */
    public WeblogCategory getWeblogCategory() {

        if (weblogCategory == null && weblogCategoryName != null) {
            try {
                WeblogEntryManager wmgr = weblogger()
                        .getWeblogEntryManager();
                weblogCategory = wmgr.getWeblogCategoryByName(getWeblog(),
                        weblogCategoryName);
            } catch (WebloggerException ex) {
                log.error("Error getting weblog category {}", weblogCategoryName, ex);
            }
        }

        return weblogCategory;
    }

    public void setWeblogCategory(WeblogCategory weblogCategory) {
        this.weblogCategory = weblogCategory;
    }

    /**
     * Checks if is website page hit.
     * 
     * @return true, if is website page hit
     */
    public boolean isWebsitePageHit() {
        return websitePageHit;
    }

    /**
     * Sets the website page hit.
     * 
     * @param websitePageHit
     *            the new website page hit
     */
    public void setWebsitePageHit(boolean websitePageHit) {
        this.websitePageHit = websitePageHit;
    }

    /**
     * Checks if is other page hit.
     * 
     * @return true, if is other page hit
     */
    public boolean isOtherPageHit() {
        return otherPageHit;
    }

    /**
     * Sets the other page hit.
     * 
     * @param otherPageHit
     *            the new other page hit
     */
    public void setOtherPageHit(boolean otherPageHit) {
        this.otherPageHit = otherPageHit;
    }

}
