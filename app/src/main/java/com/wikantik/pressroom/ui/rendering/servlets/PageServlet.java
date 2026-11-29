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

package com.wikantik.pressroom.ui.rendering.servlets;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.ui.rendering.model.ModelInitData;
import com.wikantik.pressroom.util.PressroomConstants;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.themes.ThemeManager;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.ThemeTemplate;
import com.wikantik.pressroom.pojos.ThemeTemplate.ComponentType;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.WeblogTheme;
import com.wikantik.pressroom.ui.core.PressroomContext;
import com.wikantik.pressroom.ui.rendering.FrontDoor;
import com.wikantik.pressroom.ui.rendering.RedirectResponder;
import com.wikantik.pressroom.ui.rendering.util.ModDateHeaderUtil;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;
import com.wikantik.pressroom.ui.rendering.util.cache.RenderCache;
import com.wikantik.pressroom.ui.rendering.util.cache.RenderCaches;
import com.wikantik.pressroom.util.cache.CachedContent;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.jsp.JspFactory;
import jakarta.servlet.jsp.PageContext;
import java.io.IOException;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Provides access to weblog pages.
 */
public class PageServlet extends WeblogRequestServlet<WeblogPageRequest> {

    private static final long serialVersionUID = 1L;

    private static final Logger log = LoggerFactory.getLogger(PageServlet.class);

    /**
     * Request attributes a 404 decided inside a weblog leaves for the
     * container's error page (pressroom-ui/errors/404.jsp), which offers the
     * reader the way back to that weblog rather than only the site root.
     * The error dispatch is a forward within the same request, so they
     * survive it. The name is raw author input: the JSP escapes it.
     */
    static final String NOT_FOUND_WEBLOG_NAME = "pressroom.notFound.weblogName";
    static final String NOT_FOUND_WEBLOG_URL = "pressroom.notFound.weblogUrl";
    // for caching
    private boolean excludeOwnerPages;
    private transient RenderCache<WeblogPageRequest> siteWideRenderCache;
    private transient RenderCache<WeblogPageRequest> weblogRenderCache;

    // Development theme reloading
    Boolean themeReload = false;

    private final transient Weblogger weblogger;
    private final transient RedirectResponder redirectResponder;

    /**
     * Constructed by {@code ServletRegistrationConfig} with the (lazily
     * resolved) business-tier facade; there is no default constructor on
     * purpose, so the dependency is visible at the one place this servlet is
     * built.
     */
    public PageServlet(Weblogger weblogger) {
        this.weblogger = weblogger;
        this.redirectResponder = new RedirectResponder(weblogger);
    }

    /**
     * Consult the redirect rules for a request this servlet has decided to
     * 404. Called ONLY after that decision -- the ordering is what makes a
     * rule unable to shadow live content.
     *
     * <p>With a locale, the path as the reader wrote it ({@code /de/a/b}) is
     * asked first: a locale then two segments used to be the mapper's
     * decline, which consulted it so, and reaches this seam since nested
     * page paths (sites phase 6). The path without the locale is asked after,
     * as it always was.
     */
    private boolean answeredByRedirect(WeblogPageRequest pageRequest, Weblog weblog,
            HttpServletRequest request, HttpServletResponse response) {
        String pathInfo = pageRequest.getPathInfo();
        String path = pathInfo == null ? "/" : "/" + pathInfo;
        String locale = pageRequest.getLocale();
        return locale != null && pathInfo != null
                && redirectResponder.answer(weblog, "/" + locale + path, request, response)
                || redirectResponder.answer(weblog, path, request, response);
    }

    /**
     * Init method for this servlet
     */
    @Override
    public void init(ServletConfig servletConfig) throws ServletException {

        super.init(servletConfig);

        log.info("Initializing PageServlet");

        this.excludeOwnerPages = WebloggerConfig
                .getBooleanProperty("cache.excludeOwnerEditPages");

        // one RenderCache per side of the site-wide question; which one a
        // request uses is decided once, in doGet
        this.siteWideRenderCache = RenderCaches.forPage(true);
        this.weblogRenderCache = RenderCaches.forPage(false);

        // Development theme reloading
        themeReload = WebloggerConfig.getBooleanProperty("themes.reload.mode");
    }

    @Override
    WeblogPageRequest parseRequest(HttpServletRequest request) throws WebloggerException {
        return new WeblogPageRequest(weblogger, request);
    }

    /**
     * Handle GET requests for weblog pages.
     */
    // The CachedContent returned by RenderingServletUtils.renderAndFlush() is
    // already flushed and closed internally before it comes back -- nothing
    // left for this method to close. (The cache-hit object has its own
    // justification, on servedFromCache below.)
    @SuppressWarnings("PMD.CloseResource")
    @Override
    void serve(HttpServletRequest request, HttpServletResponse response,
            WeblogPageRequest pageRequest, Weblog weblog) throws ServletException, IOException {

        log.debug("Entering");

        // is this the site-wide weblog?
        boolean isSiteWide = WebloggerRuntimeConfig.isSiteWideWeblog(pageRequest.getWeblogHandle());

        // the site-wide question is asked once, here, and answered by holding
        // the cache it selects for the rest of the request
        RenderCache<WeblogPageRequest> renderCache =
                isSiteWide ? siteWideRenderCache : weblogRenderCache;

        // determine the lastModified date for this content
        long lastModified = renderCache.lastModified(weblog);
        // what this render is built from, read before it reads anything: a
        // rendering is cached against this, never against when it finished
        RenderCache.Basis basis = renderCache.basis(weblog);

        // 304 Not Modified handling.
        // We skip this for logged in users to avoid the scenerio where a user
        // views their weblog, logs in, then gets a 304 without the 'edit' links
        if (!pageRequest.isLoggedIn()) {
            if (ModDateHeaderUtil.respondIfNotModified(request, response,
                    lastModified)) {
                return;
            }
            ModDateHeaderUtil.setLastModifiedHeader(response, lastModified);
        }

        // A blog with a front door shows its front page at the plain root.
        // Resolved before the key, so the root is cached as /<handle>/<slug>
        // (the same page, the same bytes) and selectTemplate takes the page
        // branch; anything that does not resolve leaves a listing, never a 404.
        pageRequest.resolveFrontDoor();

        // generate cache key
        String cacheKey = renderCache.generateKey(pageRequest);

        // Development only. Reload if theme has been modified
        if (reloadsTheme(weblog, pageRequest.getPathInfo())) {
            RenderingServletUtils.reloadThemeFromDisk(weblog, renderCache,
                    weblogger.getThemeManager());
        }

        if (servedFromCache(request, response, pageRequest, renderCache,
                cacheKey, basis)) {
            return;
        }

        log.debug("Looking for template to use for rendering");

        // figure out what template to use
        ThemeTemplate page = selectTemplate(pageRequest, weblog, weblogger.getThemeManager());
        if (page == null) {
            // A decided 404 -- one of the redirect consultation seams. The
            // ordering IS the safety property: a rule is only ever asked
            // about a request nothing serves, so it cannot shadow live
            // content (see RedirectResponder). After the rules, a page whose
            // slug is the last segment but whose path is another answers
            // 301 to its address (sites phase 6): an owner's rule wins.
            if (!answeredByRedirect(pageRequest, weblog, request, response)
                    && !answeredAsMovedPage(pageRequest, weblog, request, response)) {
                sendNotFoundInWeblog(request, response, weblog);
            }
            return;
        }

        log.debug("page found, dealing with it");

        // validation. make sure that request input makes sense.
        String rejection = rejectionReason(pageRequest, weblog, page, isSiteWide,
                weblogger.getWeblogEntryManager());
        if (rejection != null) {
            log.debug("page failed validation, bailing out: {}", rejection);
            redirectOrNotFound(pageRequest, weblog, request, response);
            return;
        }

        // Multi-locale weblogs are gone (see Weblog.isEnableMultiLang's
        // removal above): a weblog's default view always shows every
        // locale now, so forcing pageRequest.getLocale() to the weblog's own
        // locale here -- the old showAllLangs=false behaviour -- no longer
        // has anything to trigger it.

        // hit counting used to gate on isWebsitePageHit()/isOtherPageHit()
        // here; Umami owns traffic counting now (see WeblogPageRequest).

        // looks like we need to render content
        // set the content deviceType
        String contentType = resolveContentType(page);

        Map<String, Object> model;
        try {
            model = buildModel(request, response, pageRequest, isSiteWide);
        } catch (WebloggerException ex) {
            RenderingServletUtils.sendServerError(response, "Error building the rendering model for page", ex);
            return;
        }

        CachedContent rendererOutput = RenderingServletUtils.renderAndFlush(page, model,
                PressroomConstants.TWENTYFOUR_KB_IN_BYTES, contentType,
                "page " + page.getId(),
                "Couldn't find renderer for page " + page.getId(), response);
        if (rendererOutput == null) {
            return;
        }

        cacheRendered(request, pageRequest, renderCache, cacheKey, rendererOutput, basis);

        log.debug("Exiting");
    }


    /**
     * Development only (themes.reload.mode): a shared theme is reloaded from
     * disk before a render, except for a stylesheet request.
     */
    private boolean reloadsTheme(Weblog weblog, String pathInfo) {
        return themeReload
                && !WeblogTheme.CUSTOM.equals(weblog.getEditorTheme())
                && (pathInfo == null || !pathInfo.endsWith(".css"));
    }

    /**
     * Answers a request for a page's old or wrong address with a 301 to its
     * real one, plus the reader's query string: the page whose slug is the
     * request's last segment, published, at another path (moved, its parent
     * renamed or deleted, or asked for under the wrong parent). The address
     * is the URL strategy's, as every page link is, so a custom domain, the
     * context path and a front page's root come with it. A locale in the old
     * address is not carried over: multi-locale weblogs are gone, so a locale
     * view is never served (see rejectionReason) and the bare address is the
     * one that answers. Never cached: this returns before anything is rendered.
     *
     * @return true when the 301 was written
     */
    @SuppressFBWarnings(
            value = "UNVALIDATED_REDIRECT",
            justification = "The Location is the URL strategy's address for a published page of this "
                    + "weblog, built from the weblog's own root and the page's stored slugs, each "
                    + "segment encoded; only the reader's query string follows it, after a '?'.")
    private boolean answeredAsMovedPage(WeblogPageRequest pageRequest, Weblog weblog,
            HttpServletRequest request, HttpServletResponse response) {
        WeblogPage moved = pageRequest.getMovedPage();
        if (moved == null) {
            return false;
        }
        // Found by its slug, so it has one: the strategy always has an address for it.
        String address = weblogger.getUrlStrategy().getWeblogStaticPageURL(weblog, moved, true);
        String query = RedirectResponder.originalQueryString(request);
        response.setStatus(HttpServletResponse.SC_MOVED_PERMANENTLY);
        response.setHeader("Location", query == null ? address : address + "?" + query);
        return true;
    }

    /** A decided 404, where a redirect rule may answer instead. */
    private void redirectOrNotFound(WeblogPageRequest pageRequest, Weblog weblog,
            HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (!answeredByRedirect(pageRequest, weblog, request, response)) {
            sendNotFoundInWeblog(request, response, weblog);
        }
    }

    /**
     * A 404 for a request inside a weblog: leaves the weblog's name and
     * address for the container's error page (see NOT_FOUND_WEBLOG_NAME),
     * then sends the 404.
     */
    private void sendNotFoundInWeblog(HttpServletRequest request, HttpServletResponse response,
                                      Weblog weblog) throws IOException {
        request.setAttribute(NOT_FOUND_WEBLOG_NAME, weblog.getName());
        request.setAttribute(NOT_FOUND_WEBLOG_URL,
                weblogger.getUrlStrategy().getWeblogURL(weblog, null, false));
        RenderingServletUtils.sendNotFound(response);
    }

    /**
     * The model the template renders against, or null when building it failed
     * and a 500 has already been sent.
     *
     * <p>Kept apart from doGet because it is the one step here that is about
     * Velocity rather than about http: everything else in the request decides
     * what to serve or whether to serve it, while this decides what the
     * template can see.
     */
    private Map<String, Object> buildModel(HttpServletRequest request,
                                           HttpServletResponse response,
                                           WeblogPageRequest pageRequest,
                                           boolean isSiteWide) throws WebloggerException {

        Map<String, Object> model = new HashMap<>();
        PageContext pageContext = JspFactory.getDefaultFactory()
                .getPageContext(this, request, response, "", false,
                        PressroomConstants.EIGHT_KB_IN_BYTES, true);

        // special hack for menu tag
        request.setAttribute("pageRequest", pageRequest);

        Map<String, Object> initData = ModelInitData
                .forRequest(pageRequest, weblogger.getUrlStrategy())
                .requestParameters(request.getParameterMap())
                .pageContext(pageContext)
                .build();

        RenderingServletUtils.loadModels("rendering.pageModels", model, initData, isSiteWide,
                weblogger);
        return model;

    }


    /**
     * Writes the cached rendering of this request, if there is one to write.
     *
     * <p>The three conditions guarding the read are the caching policy, not an
     * optimisation: an owner viewing their own weblog must not be served a copy
     * rendered for anonymous readers (it would be missing their edit links),
     * and either "skipCache" is an explicit request for freshly rendered
     * output -- the parameter only from an author of the weblog.
     *
     * @return true when the response has been completed from cache and the
     *         caller must return; false when the request has to be rendered
     */
    // False positive for CloseResource: the object read here is owned by the
    // render cache and may still be serving other concurrent requests. Closing
    // it would pull the content out from under them.
    @SuppressWarnings("PMD.CloseResource")
    private boolean servedFromCache(HttpServletRequest request, HttpServletResponse response,
                                    WeblogPageRequest pageRequest,
                                    RenderCache<WeblogPageRequest> renderCache,
                                    String cacheKey, RenderCache.Basis basis) throws IOException {

        if (!cacheReadable(request, pageRequest)) {
            return false;
        }

        CachedContent cachedContent = renderCache.get(cacheKey, basis);
        if (cachedContent == null) {
            log.debug("MISS {}", cacheKey);
            return false;
        }

        log.debug("HIT {}", cacheKey);

        // hit counting used to gate on isWebsitePageHit()/isOtherPageHit()
        // here; Umami owns traffic counting now (see WeblogPageRequest).

        response.setContentLength(cachedContent.length());
        response.setContentType(cachedContent.getContentType());
        cachedContent.writeTo(response.getOutputStream());
        return true;
    }

    /**
     * Stores this rendering, unless the caching policy says not to.
     *
     * <p>Note the asymmetry with the read side: a "skipCache" query PARAMETER
     * suppresses the read but not the write, so an author can force a fresh
     * render and have the result repopulate the cache under their own key.
     * Only the request ATTRIBUTE -- set internally, for content that must never
     * be cached -- suppresses both.
     */
    private void cacheRendered(HttpServletRequest request, WeblogPageRequest pageRequest,
                               RenderCache<WeblogPageRequest> renderCache,
                               String cacheKey, CachedContent rendererOutput,
                               RenderCache.Basis basis) {

        if ((!this.excludeOwnerPages || !pageRequest.isLoggedIn())
                && request.getAttribute("skipCache") == null) {
            log.debug("PUT {}", cacheKey);
            renderCache.put(cacheKey, rendererOutput, basis);
        } else {
            log.debug("SKIPPED {}", cacheKey);
        }
    }


    /**
     * Whether this request may be answered from cache. The write side asks the
     * same question minus the "skipCache" query parameter, which suppresses a
     * read without suppressing the write that repopulates it.
     */
    private boolean cacheReadable(HttpServletRequest request, WeblogPageRequest pageRequest) {
        return (!this.excludeOwnerPages || !pageRequest.isLoggedIn())
                && request.getAttribute("skipCache") == null
                && !forcesFreshRender(request, pageRequest);
    }

    /**
     * A "skipCache" query parameter from an author of the weblog. From anyone
     * else it is ignored: any reader could add it to any url, and each such
     * request was a full render that then overwrote the shared entry, a free
     * way to make the server render on every hit (code review, 2026-11-03).
     * The permission is asked only when the parameter is present.
     */
    private boolean forcesFreshRender(HttpServletRequest request, WeblogPageRequest pageRequest) {
        return request.getParameter("skipCache") != null
                && pageRequest.isLoggedIn()
                && WeblogEditors.userMayEdit(pageRequest.getWeblog(), pageRequest.getUser(),
                        weblogger.getUserManager());
    }


    /**
     * Whether {@code link} names the weblog's theme stylesheet. Under its
     * handle the site space serves that and no other template: its pages live
     * at /&lt;slug&gt;, and a theme's other linked templates (frontpage's
     * directory) are no site address. A lookup that fails is a no, so the
     * request 404s.
     */
    private static boolean isStylesheetLink(String link, Weblog weblog, ThemeManager themes) {
        try {
            ThemeTemplate stylesheet = themes.getTheme(weblog).getStylesheet();
            return stylesheet != null && link != null && link.equals(stylesheet.getLink());
        } catch (Exception e) {
            log.warn("Could not look up the stylesheet of weblog {}", weblog.getHandle(), e);
            return false;
        }
    }

    /**
     * The site space's discovery front page: its theme's own template of that
     * name (frontpage ships one, in its fd chrome), else the shared plain
     * fallback, so a site space on journal, travel, portfolio or a forked
     * theme still renders {@code /}. A lookup that fails falls back too:
     * {@code /} is never a 404 or a 500.
     */
    private static ThemeTemplate discoveryTemplate(Weblog weblog, ThemeManager themes) {
        return TemplateLookup.namedOr(weblog, themes, FrontDoor.DISCOVERY_TEMPLATE,
                "templates/weblog/discovery.vm");
    }

    /**
     * The template that renders this request, or {@code null} when nothing
     * does and the answer is a 404.
     *
     * <p>Extracted from {@code doGet}, which reached 380 lines doing eight
     * separate jobs and could only be exercised end to end. The order of the
     * branches below is the behaviour: an explicitly named page never falls
     * through to the default (asking for a page that does not exist is a
     * 404, not the front page), while a tags index and a permalink fall back
     * to the default template when the theme has no template of their own.
     */
    static ThemeTemplate selectTemplate(WeblogPageRequest pageRequest, Weblog weblog, ThemeManager themes) {

        // A static page: getPageSlug() is the syntactic signal, set during
        // parsing with no database access, that this request's single path
        // segment looked like a page slug. Only inside this branch do we
        // resolve it -- getWeblogPageContent() is the deferred database
        // lookup -- so that a cache hit, or a request that never gets this
        // far, never pays for it. An unresolved slug (unknown, or a draft
        // this reader is not entitled to see) is a 404, not a fall-through
        // to the branches below: a page slug never doubles as a permalink or
        // the weblog's default view.
        if (pageRequest.getPageSlug() != null) {
            return pageRequest.getWeblogPageContent() == null ? null : staticPageTemplate(weblog, themes);
        }

        // If request specified the page, then go with that. No fallback: this
        // one 404s rather than quietly serving the default template -- except
        // the site space's discovery front page, which / forwards to whatever
        // theme the site runs.
        if ("page".equals(pageRequest.getContext())) {
            if (weblog.isSiteSpace()) {
                if (FrontDoor.DISCOVERY_TEMPLATE.equals(pageRequest.getWeblogPageName())) {
                    return discoveryTemplate(weblog, themes);
                }
                if (!isStylesheetLink(pageRequest.getWeblogPageName(), weblog, themes)) {
                    return null;
                }
            }
            return pageRequest.getWeblogPage();
        }

        ThemeTemplate page = null;

        // A tags index uses the theme's tagsIndex template when it has one
        // and otherwise falls back to the default template below, whose pager
        // already filters by pageRequest.getTags(). No bundled theme ships a
        // tagsIndex template, and every theme's permalink links its tags here,
        // so without the fallback every tag link 404ed. An unknown tag
        // combination is still a 404, through rejectionReason.
        if ("tags".equals(pageRequest.getContext()) && pageRequest.getTags() != null) {
            page = templateForAction(weblog, themes, ComponentType.TAGSINDEX);
        }

        // If this is a permalink then look for a permalink template
        if (pageRequest.getWeblogAnchor() != null) {
            page = templateForAction(weblog, themes, ComponentType.PERMALINK);
        }

        // if we haven't found a page yet then try our default page
        if (page == null) {
            try {
                page = themes.getTheme(weblog).getDefaultTemplate();
            } catch (Exception e) {
                log.error("Error getting default page for weblog = {}", weblog.getHandle(), e);
            }
        }

        return page;
    }

    /**
     * The template for a static page: the theme may override with a custom
     * template named _page; otherwise the shipped default renders it.
     * Falling back rather than 404ing means a theme does not have to know
     * pages exist.
     */
    private static ThemeTemplate staticPageTemplate(Weblog weblog, ThemeManager themes) {
        return TemplateLookup.namedOr(weblog, themes, "_page", "templates/weblog/page.vm");
    }

    /** The theme's template for this action, or null when it has none or the lookup fails. */
    private static ThemeTemplate templateForAction(Weblog weblog, ThemeManager themes, ComponentType action) {
        return TemplateLookup.byAction(weblog, themes, action, action.toString());
    }

    /**
     * Why this request cannot be served, or {@code null} when it can.
     *
     * <p>Returns a reason rather than a boolean deliberately. Every one of
     * these ends in the same bare 404, and when one fires wrongly -- a
     * permalink readers say is missing, a locale view that will not open --
     * the log line used to read only "page failed validation", which is the
     * same sentence for eight different causes.
     */
    static String rejectionReason(WeblogPageRequest pageRequest, Weblog weblog,
            ThemeTemplate page, boolean isSiteWide, WeblogEntryManager wmgr) {

        // The frontpage theme's discovery template is hidden so that a blog
        // on that theme does not serve the site's front page by name; in the
        // site space, selectTemplate has already narrowed the names to it.
        if (pageRequest.getWeblogPageName() != null && page.isHidden()
                && !(weblog.isSiteSpace() && FrontDoor.DISCOVERY_TEMPLATE.equals(pageRequest.getWeblogPageName()))) {
            return "template is hidden";
        }
        // A theme's site-search template renders the site's search at
        // /search (SearchServlet), never a page: no weblog serves it by name,
        // whether or not its theme declares it hidden.
        if (SearchServlet.SITE_SEARCH_TEMPLATE.equals(pageRequest.getWeblogPageName())) {
            return "template is hidden";
        }

        // multi-locale weblogs are gone: a request naming a locale view is
        // never servable, the same outcome this check already produced for
        // every real weblog (the flag defaulted false and nothing could turn
        // it on for a bundled theme).
        if (pageRequest.getLocale() != null) {
            return "locale view requested but the weblog does not enable multiple languages";
        }

        if (pageRequest.getWeblogAnchor() != null) {
            // (A per-entry locale mismatch was checked here too, but
            // pageRequest.getLocale() != null already returned above -- this
            // branch is only ever reached with a null locale.)
            return permalinkRejection(pageRequest.getWeblogEntry());
        }

        if (pageRequest.getWeblogCategoryName() != null) {
            // category specified. category must exist.
            return pageRequest.getWeblogCategory() == null ? "no category by that name" : null;
        }

        if (pageRequest.getTags() != null && !pageRequest.getTags().isEmpty()) {
            return tagsRejection(pageRequest.getTags(), isSiteWide ? null : weblog, wmgr);
        }

        return null;
    }

    /** A permalink's entry must exist and be published before the current time. */
    private static String permalinkRejection(WeblogEntry entry) {
        if (entry == null) {
            return "no entry with that anchor";
        }
        if (!entry.isPublished()) {
            return "entry is not published";
        }
        if (new Date().before(entry.getPubTime())) {
            return "entry is scheduled for the future";
        }
        return null;
    }

    /** Some entry of the weblog (of the site, when null) must carry every tag asked for. */
    private static String tagsRejection(List<String> tags, Weblog weblog, WeblogEntryManager wmgr) {
        try {
            return wmgr.getTagComboExists(tags, weblog) ? null : "no entries carry that combination of tags";
        } catch (WebloggerException ex) {
            return "tag lookup failed: " + ex.getMessage();
        }
    }

    /**
     * The content type this template renders as: its own declaration, else the
     * type implied by its link's extension, else HTML.
     *
     * <p>The middle case is what lets a custom template named
     * {@code something.css} be served as a stylesheet rather than as markup a
     * browser refuses to apply.
     */
    static String resolveContentType(ThemeTemplate page) {
        if (StringUtils.isNotEmpty(page.getOutputContentType())) {
            return page.getOutputContentType() + "; charset=utf-8";
        }

        final String defaultContentType = "text/html; charset=utf-8";
        if (page.getLink() == null) {
            return defaultContentType;
        }

        String mimeType = PressroomContext.getServletContext().getMimeType(page.getLink());
        return mimeType != null ? mimeType + "; charset=utf-8" : defaultContentType;
    }

    /**
     * Handle POST requests the same as GET, with caching disabled.
     *
     * <p>Nothing in {@code WeblogRequestMapper} forwards a POST here anymore
     * (that was comment-submission forwarding, now removed with the comment
     * subsystem); this stays as a defensive fallback for a direct POST to
     * the servlet path.
     */
    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {

        // make sure caching is disabled
        request.setAttribute("skipCache", "true");

        // handle just like a GET request
        this.doGet(request, response);
    }
}
