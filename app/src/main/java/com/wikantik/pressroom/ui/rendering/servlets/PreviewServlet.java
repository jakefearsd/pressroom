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

import com.wikantik.pressroom.ui.rendering.model.ModelInitData;
import com.wikantik.pressroom.util.PressroomConstants;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.WeblogPermission;
import com.wikantik.pressroom.pojos.Theme;
import com.wikantik.pressroom.pojos.WeblogTheme;
import com.wikantik.pressroom.pojos.Template;
import com.wikantik.pressroom.pojos.ThemeTemplate.ComponentType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.PreviewRendering;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.ui.controllers.WeblogOwnership;
import com.wikantik.pressroom.ui.core.PressroomContext;
import com.wikantik.pressroom.ui.rendering.util.WeblogPreviewRequest;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.jsp.JspFactory;
import jakarta.servlet.jsp.PageContext;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


/**
 * Responsible for rendering weblog page previews.
 *
 * This servlet is used as part of the authoring interface to provide previews
 * of what a weblog will look like with a given theme.  It is not available
 * outside of the authoring interface.
 */
public class PreviewServlet extends WeblogRequestServlet<WeblogPreviewRequest> {

    private static final long serialVersionUID = 1L;

    private static final Logger log = LoggerFactory.getLogger(PreviewServlet.class);

    /** A media file of a weblog, under the preview root: the handle, then the id ({@code HTMLSanitizer}'s id rule). */
    private static final Pattern MEDIA_ROUTE = Pattern.compile("/([A-Za-z0-9_-]+)/mediaresource/([A-Za-z0-9-]{1,64})");

    private static final String MEDIA_SERVLET = "/pressroom-ui/rendering/media-resources";
    
    
    private final transient Weblogger weblogger;

    /**
     * Constructed by {@code ServletRegistrationConfig} with the (lazily
     * resolved) business-tier facade; there is no default constructor on
     * purpose, so the dependency is visible at the one place this servlet is
     * built.
     */
    public PreviewServlet(Weblogger weblogger) {
        this.weblogger = weblogger;
    }

    /**
     * Init method for this servlet
     */
    @Override
    public void init(ServletConfig servletConfig) throws ServletException {
        
        super.init(servletConfig);
        
        log.info("Initializing PreviewServlet");
    }
    
    
    /**
     * Handle GET requests for weblog pages.
     */
    @Override
    WeblogPreviewRequest parseRequest(HttpServletRequest request) throws WebloggerException {
        return new WeblogPreviewRequest(weblogger, request);
    }

    /**
     * The preview's media route, {@code /<handle>/mediaresource/<id>} under this servlet: what a
     * custom-domain blog's players fetch from in the owner's preview ({@code AvMarkup}, and what {@code
     * PreviewURLStrategy} gives every media URL). The preview runs on the main address, where the
     * domain's own {@code /mediaresource/<id>} is nobody's. Only the weblog's editors are handed the file,
     * forwarded to the media servlet, which applies every rule it applies to the domain's route (another
     * weblog's or an unknown id, a private folder, byte ranges); anyone else gets the 404 the rest of
     * the preview gives them.
     */
    @Override
    boolean answeredBeforeParsing(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        String pathInfo = request.getPathInfo();
        Matcher media = pathInfo == null ? null : MEDIA_ROUTE.matcher(pathInfo);
        if (media == null || !media.matches()) {
            return false;
        }
        Weblog weblog;
        try {
            weblog = weblogger.getWeblogManager().getWeblogByHandle(media.group(1), Boolean.TRUE);
        } catch (WebloggerException e) {
            log.debug("could not look up weblog {} for a preview media file", media.group(1), e);
            weblog = null;
        }
        if (weblog == null || !WeblogEditors.requesterMayEdit(weblog, weblogger.getUserManager())) {
            RenderingServletUtils.sendNotFound(response);
            return true;
        }
        request.getRequestDispatcher(MEDIA_SERVLET + '/' + weblog.getHandle() + '/' + media.group(2))
                .forward(request, response);
        return true;
    }

    // Gated by the editors check below, not by how the site space is reached.
    @Override
    boolean siteSpaceOnlyByForward() {
        return false;
    }

    @Override
    void serve(HttpServletRequest request, HttpServletResponse response,
            WeblogPreviewRequest previewRequest, Weblog weblog) throws ServletException, IOException {

        log.debug("Entering");

        // A preview shows the weblog's unpublished drafts; the authoring path
        // admits any editor of any weblog and this servlet is outside
        // PressroomHandlerInterceptor, so only this weblog's editors may look,
        // and everyone else gets an unknown weblog's 404.
        if (!WeblogEditors.requesterMayEdit(weblog, weblogger.getUserManager())) {
            RenderingServletUtils.sendNotFound(response);
            return;
        }
        
        Weblog previewedWeblog = previewedWeblog(previewRequest, weblog);

        // WeblogPreviewRequest keeps no reference to the request it was parsed
        // from, so what the ladder needs from it is read here.
        PreviewKind kind = PreviewKind.of(request, previewRequest);
        if (kind == PreviewKind.SAVED_PAGE && !resolveSavedPage(previewRequest, weblog, response)) {
            return;
        }
        Template page = selectTemplate(kind, previewRequest, previewedWeblog);
        if (page == null) {
            // Either the tags rung refused outright (a tags preview without a
            // tags template must not fall through to the front page) or nothing
            // in the ladder matched. Both are a 404.
            RenderingServletUtils.sendNotFound(response);
            return;
        }
        
        
        log.debug("preview page found, dealing with it");
        
        String contentType = contentTypeOf(kind == PreviewKind.SAVED_PAGE ? null : previewRequest.getWeblogPageName());
        
        // looks like we need to render content
        Map<String, Object> model;
        try {
            model = buildModel(request, response, previewRequest, weblog);
        } catch (WebloggerException ex) {
            RenderingServletUtils.sendServerError(response, "ERROR building the rendering model for preview", ex);
            return;
        }
        
        
        if (kind == PreviewKind.SAVED_PAGE) {
            // an unpublished page's whole text: never indexed, never kept
            response.setHeader("X-Robots-Tag", "noindex");
            response.setHeader("Cache-Control", "no-store");
        }

        // as the owner's preview on the main address (PreviewRendering): a
        // custom-domain blog's players fetch from the media route above
        if (PreviewRendering.render(() -> RenderingServletUtils.renderAndFlush(page, model,
                PressroomConstants.TWENTYFOUR_KB_IN_BYTES, contentType,
                "page " + page.getId(),
                "Couldn't find renderer for preview page " + page.getId(),
                response)) == null) {
            return;
        }
        
        log.debug("Exiting");
    }

    /**
     * The weblog this preview renders. A theme preview ({@code ?theme=}) is a
     * throwaway copy of {@code weblog} on the previewed theme (or on its own
     * templates for {@code custom}), which is also what the request is told its
     * weblog is, because that is the object rendering reads; every other preview
     * is the weblog itself. Every theme lookup of the preview must go through
     * this weblog, never the live one, or it shows the live theme's templates.
     */
    private Weblog previewedWeblog(WeblogPreviewRequest previewRequest, Weblog weblog) {
        if (previewRequest.getThemeName() == null) {
            return weblog;
        }
        log.debug("preview theme = {}", previewRequest.getThemeName());
        Theme previewTheme = previewRequest.getTheme();
        Weblog copy = weblog.copy();
        if (previewTheme != null && previewTheme.isEnabled()) {
            copy.setEditorTheme(previewTheme.getId());
        } else if (WeblogTheme.CUSTOM.equals(previewRequest.getThemeName())) {
            copy.setEditorTheme(WeblogTheme.CUSTOM);
        }
        previewRequest.setWeblog(copy);
        return copy;
    }

    /**
     * The Content-Type of the preview: that of the template named on the url
     * ({@code pageLink}, null for none) when the servlet container knows its
     * extension, CSS for the {@code _css} template, else HTML.
     */
    private static String contentTypeOf(String pageLink) {
        String mimeType = pageLink != null ? PressroomContext.getServletContext().getMimeType(pageLink) : null;
        if (mimeType != null) {
            return mimeType + "; charset=utf-8";
        }
        if ("_css".equals(pageLink)) {
            // TODO: store content-type for each page so this hack is unnecessary
            return "text/css; charset=utf-8";
        }
        return "text/html; charset=utf-8";
    }

    /**
     * Makes this preview the saved page {@code ?previewPage} names, draft or published, as though
     * the page servlet were serving it: its slug, its path and the page itself, so the model's
     * {@code page}, canonical URL and current nav item are the published page's. The id resolves
     * only through {@link WeblogOwnership#page} against the weblog in the path (the real one, not a
     * theme preview's copy), so another weblog's page, a trashed one, an unknown or blank id are all
     * the 404 sent here, and false comes back. So is any page for a caller without {@code POST} on the
     * weblog: what the pages API asks for, so a contributor who may only write drafts of posts, and
     * never opens a page in the admin, does not read one here either.
     */
    private boolean resolveSavedPage(WeblogPreviewRequest previewRequest, Weblog weblog,
                                     HttpServletResponse response) throws IOException {
        WeblogPage saved = WeblogEditors.requesterHolds(weblog, weblogger.getUserManager(), WeblogPermission.POST)
                ? WeblogOwnership.page(weblogger, previewRequest.getPreviewPage(), weblog) : null;
        if (saved == null) {
            RenderingServletUtils.sendNotFound(response);
            return false;
        }
        previewRequest.setPageSlug(saved.getSlug());
        previewRequest.setPagePath(saved.getPath());
        previewRequest.setWeblogPageContent(saved);
        return true;
    }

    /**
     * The model the preview template renders against. A failure to build it
     * is thrown; the caller answers 500.
     *
     * <p>Note the url strategy: preview links have to point back into the
     * preview, carrying the theme being previewed, or every link on the page
     * would leave the preview and show the live weblog instead.
     */
    private Map<String, Object> buildModel(HttpServletRequest request,
                                           HttpServletResponse response,
                                           WeblogPreviewRequest previewRequest,
                                           Weblog weblog) throws WebloggerException {

        Map<String, Object> model = new HashMap<>();
        PageContext pageContext = JspFactory.getDefaultFactory().getPageContext(
                this, request, response,"", false, PressroomConstants.EIGHT_KB_IN_BYTES, true);
        
        // populate the rendering model
        // the url strategy is the preview's own, carrying the theme being previewed
        Map<String, Object> initData = ModelInitData
                .forRequest(previewRequest,
                        weblogger.getUrlStrategy().getPreviewURLStrategy(previewRequest.getThemeName()))
                .pageContext(pageContext)
                .build();
        
        RenderingServletUtils.loadModels("rendering.previewModels", model, initData,
                WebloggerRuntimeConfig.isSiteWideWeblog(weblog.getHandle()), weblogger);

        return model;
    }

    /**
     * What a preview request asks to see, which decides the template ladder.
     */
    private enum PreviewKind {
        /** The editor's live-preview shell for an entry ({@code ?shell=true}). */
        ENTRY_SHELL,
        /** The page editor's live-preview shell ({@code ?shell=true&kind=page}). */
        PAGE_SHELL,
        /** A saved page, draft or published ({@code ?previewPage=}). */
        SAVED_PAGE,
        /** Whatever the url names: a template, the tags index, a permalink or the front page. */
        URL;

        static PreviewKind of(HttpServletRequest request, WeblogPreviewRequest previewRequest) {
            if ("true".equals(request.getParameter("shell"))) {
                return "page".equals(request.getParameter("kind")) ? PAGE_SHELL : ENTRY_SHELL;
            }
            return previewRequest.getPreviewPage() != null ? SAVED_PAGE : URL;
        }
    }

    /**
     * The template this preview renders with, or null for a 404.
     *
     * <p>A ladder, in order: the editor's shell, then a saved page
     * ({@code ?previewPage}), then a page named on the url,
     * then the tags index, then the permalink template, then the theme's
     * default. One rung does not fall through -- a tags-index request against a
     * theme with no tags template returns null rather than dropping to the
     * default, because rendering the front page for a /tags preview would tell
     * an author their tags page works when the theme has no such page at all.
     *
     * @param previewedWeblog the weblog on the theme being previewed, see
     *        {@link #previewedWeblog}
     */
    private Template selectTemplate(PreviewKind kind, WeblogPreviewRequest previewRequest,
                                    Weblog previewedWeblog) {

        switch (kind) {
            case ENTRY_SHELL:
                return previewShell(previewedWeblog);
            case PAGE_SHELL:
                return previewPageShell(previewedWeblog);
            case SAVED_PAGE:
                // already resolved by serve: PageServlet's two rungs
                return TemplateLookup.namedOr(previewedWeblog, weblogger.getThemeManager(), "_page",
                        "templates/weblog/page.vm");
            default:
                break;
        }

        Template page = null;

        if ("page".equals(previewRequest.getContext())) {
            page = previewRequest.getWeblogPage();

        } else if ("tags".equals(previewRequest.getContext())
                && previewRequest.getTags() == null) {
            page = templateForAction(previewedWeblog, ComponentType.TAGSINDEX, "tagsIndex");
            // deliberately no fall-through: null here means 404
            return page;

        } else if (previewRequest.getWeblogAnchor() != null) {
            page = templateForAction(previewedWeblog, ComponentType.PERMALINK, "permalink");
        }

        if (page == null) {
            try {
                page = weblogger.getThemeManager().getTheme(previewedWeblog).getDefaultTemplate();
            } catch (WebloggerException re) {
                log.error("Error getting default page for preview", re);
            }
        }
        return page;
    }

    /**
     * The theme's live-preview shell: stylesheet, asset macros and one empty
     * article, which the editor fills over {@code postMessage} with the
     * fragment the entry preview API route rendered.
     *
     * <p>The same two-rung shape as {@code PageServlet}'s {@code _page}
     * lookup, for the same reason. A theme may ship its own {@code _preview}
     * -- only the theme knows the classes its reading column is styled
     * through -- and one that has never heard of the editor falls back to the
     * shared shell, so every theme previews in its own stylesheet whether or
     * not it was written for this.
     *
     * <p>Never null: a shell request is a request the editor has already
     * committed to framing, so an empty surface in the weblog's stylesheet
     * beats a 404 in an iframe.
     */
    private Template previewShell(Weblog previewedWeblog) {
        return TemplateLookup.namedOr(previewedWeblog, weblogger.getThemeManager(), "_preview",
                "templates/weblog/preview.vm");
    }

    /**
     * The page editor's shell: a page is laid out by the theme's page template,
     * not by a post's reading column, so its preview is framed like that page,
     * with the page title the editor sends above the article it fills. The
     * same two rungs as {@link #previewShell}: the theme's own
     * {@code _previewPage}, else the shared one, a wide column. Never null, for
     * the same reason.
     */
    private Template previewPageShell(Weblog previewedWeblog) {
        return TemplateLookup.namedOr(previewedWeblog, weblogger.getThemeManager(), "_previewPage",
                "templates/weblog/previewPage.vm");
    }

    /**
     * One template by action, or null when the theme does not define it or
     * cannot be read. Failing soft here is what lets the ladder above try the
     * next rung.
     */
    private Template templateForAction(Weblog weblog, ComponentType action, String label) {
        return TemplateLookup.byAction(weblog, weblogger.getThemeManager(), action, label);
    }
}
