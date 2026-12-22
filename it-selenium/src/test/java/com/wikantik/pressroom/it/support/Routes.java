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
package com.wikantik.pressroom.it.support;

import java.util.List;

/**
 * The catalogue of every HTTP GET route Pressroom's Spring MVC controllers expose.
 *
 * <p>This is a plain data class with no test logic so that two things can share
 * it without sharing a build dependency: {@code RouteSweepIT} in this module
 * drives it through a browser, and {@code RouteCoverageTest} in the app module
 * reads <em>this source file as text</em> and fails if a controller grows a
 * {@code @GetMapping} that is not listed here. The app module cannot import
 * from an integration-test module, so text is the only link -- see the comment
 * at the top of RouteCoverageTest for why that is deliberate rather than lazy.
 * The practical consequence: keep every route path in this file written as a
 * single string literal ({@code "/pressroom-ui/..."}, or the root-level SEO
 * routes {@code /sitemap-....xml} / {@code /robots.txt}), never assembled
 * from fragments, or the coverage guard will not see it.
 *
 * <p>Derived by reading
 * {@code com.wikantik.pressroom.ui.controllers.**} for {@code @GetMapping}
 * and {@code @RequestMapping(method = GET)},
 * {@code com.wikantik.pressroom.boot.SecurityConfig} (Spring Boot's
 * Java-config replacement for the old {@code WEB-INF/security.xml}) for the
 * URL-pattern to role mapping, and {@code PressroomHandlerInterceptor} plus
 * {@code BaseController} for the {@code weblog=} parameter rule: a controller
 * whose {@code isWeblogRequired()} is true (the {@code BaseController} default)
 * redirects to access-denied unless the request carries a {@code weblog}
 * parameter naming a real weblog.
 */
public final class Routes {

    /** The weblog seeded by {@code src/test/resources/seed-it-data.sql}. */
    public static final String WEBLOG_HANDLE = "it_weblog";

    private Routes() {
    }

    /**
     * The lowest role that can reach a route, from
     * {@code SecurityConfig.securityFilterChain}'s authorization rules. The
     * sweep logs in as the seeded admin, who holds both roles, so this is
     * documentation and grouping rather than a gate -- but it is the thing to
     * check first when a route starts redirecting to login.
     */
    public enum Role {
        /** No authorization rule matches and the controller sets isUserRequired() false. */
        ANONYMOUS,
        /** SecurityConfig grants {@code hasAnyAuthority("admin", "editor")}. */
        EDITOR,
        /** SecurityConfig grants {@code hasAuthority("admin")} only. */
        ADMIN
    }

    /**
     * How a known-broken route fails, so the "assert it is still broken" test
     * can be specific. A vague assertion here would keep passing after a fix.
     */
    public enum Breakage {
        /**
         * The controller returns a logical view name that no resolver can turn
         * into a real JSP, so the container 404s on the forward. Expect a
         * non-2xx status.
         */
        VIEW_NOT_RESOLVED,
        /**
         * The view definition resolves, but its content tile points at
         * empty.jsp. The page returns HTTP 200 with the full site chrome --
         * banner, menu, footer and even an {@code <h1 class="pressroom-page-title">}
         * from the layout -- and no form. Status-only assertions pass on it.
         * Expect 200 and no content marker.
         */
        EMPTY_CONTENT_TILE
    }

    /**
     * A route the sweep visits and asserts on.
     *
     * @param path   servlet path, no context path and no query string
     * @param role   lowest role that can reach it
     * @param query  query string without the leading '?', empty when none
     * @param marker CSS selector for an element that only the route's own
     *               content tile renders. Never a generic "body is non-empty"
     *               check: the tabbedpage layout supplies a heading, a menu and
     *               a footer even when the content tile is empty.
     */
    public record Route(String path, Role role, String query, String marker) {

        /** Path plus query, ready to hand to openPath(). */
        public String url() {
            return query.isEmpty() ? path : path + "?" + query;
        }

        @Override
        public String toString() {
            return url();
        }
    }

    /** A route deliberately left out of the sweep, with the reason recorded. */
    public record SkippedRoute(String path, Role role, String reason) {
        @Override
        public String toString() {
            return path;
        }
    }

    /** A route confirmed broken in the source, kept visible instead of omitted. */
    public record BrokenRoute(String path, Role role, String query, Breakage breakage, String reason) {

        public String url() {
            return query.isEmpty() ? path : path + "?" + query;
        }

        @Override
        public String toString() {
            return url();
        }
    }

    private static final String WEBLOG = "weblog=" + WEBLOG_HANDLE;

    // ---------------------------------------------------------------- bucket a

    /**
     * Routes reachable with no request parameters at all.
     *
     * <p>Every controller behind these either overrides
     * {@code isWeblogRequired()} to false or is outside {@code /authoring/}.
     */
    private static final List<Route> NO_PARAMETERS = List.of(

            // LoginController.isUserRequired() is false and no SecurityConfig
            // authorization rule matches /pressroom-ui/login**, so this renders
            // logged out or logged in. Login.jsp's form is unconditional.
            new Route("/pressroom-ui/login.rol", Role.ANONYMOUS, "", "#loginForm"),

            // AdminLockedController is PUBLIC and renders without parameters:
            // no reason shows as "refused", no return path as the admin home.
            new Route("/pressroom-ui/admin-locked.rol", Role.ANONYMOUS, "", "#adminLockedPage"),

            // PasswordResetController.isUserRequired() is false, matching
            // LoginController; the form is unconditional.
            new Route("/pressroom-ui/forgotPassword.rol", Role.ANONYMOUS, "",
                    "form[action$='/pressroom-ui/forgotPassword!send.rol']"),

            // Landing page for authorization failures. PressroomHandlerInterceptor
            // redirects here; it previously had no handler at all, so every denial
            // produced a bare 404. denied.jsp's only distinctive element is its h1#accessDenied.
            new Route("/pressroom-ui/access-denied.rol", Role.ANONYMOUS, "", "h1#accessDenied"),
            // What / shows while no weblog is the front page; public.
            new Route("/pressroom-ui/siteDirectory.rol", Role.ANONYMOUS, "", "#siteDirectory"),

            // The reader's account page. AccountController needs only the global
            // "comment" action, which readers hold -- but Role has no READER and
            // the sweep signs in as the seeded admin, who holds "comment" too, so
            // EDITOR (whose role grants "comment") is the lowest role listed here.
            new Route("/pressroom-ui/account.rol", Role.EDITOR, "", "#accountPage"),


            // SeoController's sitemap index. Not HTML: Chrome's built-in XML
            // viewer keeps the source document's elements in the DOM (inside
            // #webkit-xml-viewer-source-xml), so the root element works as a
            // marker. PublicSurfaceIT asserts the document's content.
            new Route("/sitemap.xml", Role.ANONYMOUS, "", "sitemapindex"),

            // SeoController's generated robots policy (the static webapp
            // robots.txt is gone). Chrome wraps text/plain bodies in a <pre>.
            new Route("/robots.txt", Role.ANONYMOUS, "", "pre")
    );

    // ---------------------------------------------------------------- bucket b

    /**
     * Routes that need only {@code weblog=it_weblog}.
     *
     * <p>All of these sit under {@code /pressroom-ui/authoring/} and inherit
     * {@code BaseController.isWeblogRequired() == true}, so
     * {@code PressroomHandlerInterceptor} bounces them to access-denied without the
     * parameter.
     */
    private static final List<Route> WEBLOG_ONLY = List.of(

    );

    // ---------------------------------------------------------------- bucket c

    /**
     * Routes the sweep deliberately does not visit, each with its reason.
     *
     * <p>Most need the id of an entity nobody has created yet. Note that
     * seed-it-data.sql does pin three ids today --
     * {@code it-admin-0000-0000-0000-000000000001},
     * {@code it-weblog-0000-0000-0000-00000000001} and
     * {@code it-cat-0000-0000-0000-000000000001} -- so the user-editing routes
     * below could be promoted into the sweep as soon as somebody is willing to
     * couple this catalogue to those literals. Nothing entry-, media-file- or
     * template-shaped is seeded, so those genuinely have to wait for a fixture.
     *
     * <p>The rest are skipped for reasons that will not go away with more seed
     * data: they redirect somewhere that belongs to another page, they destroy
     * the session, or they only do anything before bootstrap.
     */
    private static final List<SkippedRoute> SKIPPED = List.of(

            // --- path templates the sweep cannot open literally ---

            new SkippedRoute("/sitemap-{handle}.xml", Role.ANONYMOUS,
                    "Path template, not an openable URL; the concrete "
                            + "/sitemap-it_weblog.xml is fetched and content-asserted by "
                            + "PublicSurfaceIT."),
            new SkippedRoute("/sitemap-site-pages.xml", Role.ANONYMOUS,
                    "A 404 until the site space has a published page, and the sweep "
                            + "publishes none; fetched and asserted while the front-door "
                            + "page is published by SitePagesIT."),
            new SkippedRoute("/pressroom-ui/resetPassword.rol", Role.ANONYMOUS,
                    "Needs a token= query parameter naming a live UserToken row; "
                            + "tokens are minted per forgot-password request, so there is "
                            + "no literal URL to sweep. Without one the required "
                            + "@RequestParam makes the request 400 rather than render a "
                            + "page. Covered by PasswordResetControllerTest."),
            new SkippedRoute("/pressroom-ui/unsubscribe.rol", Role.ANONYMOUS,
                    "Without a t= token signed with the site's generated "
                            + "mail.unsubscribe.secret (only a reply email carries one) the page "
                            + "answers 400 by design, which the sweep would count as broken. "
                            + "CommentsIT.aBadUnsubscribeLinkRendersThePagesErrorState renders "
                            + "that state under BrowserHealth.expectRefusal; the signed states "
                            + "are covered by UnsubscribeControllerTest."),

            new SkippedRoute("/pressroom-ui/app.rol", Role.EDITOR,
                    "The React admin's shell: every /pressroom-ui/app/** URL is forwarded to it, and those are "
                            + "swept below (APP). Opened as app.rol itself its URL is outside the router's "
                            + "basename, so the app draws its not-found screen: nothing of its own to assert."),
            new SkippedRoute("/pressroom-ui/app-messages.rol", Role.ANONYMOUS,
                    "A JSON endpoint (the React admin's message bundle), not a page; "
                            + "covered by AppMessagesControllerTest."),

            // --- need a seeded entity id ---

            // --- no page of their own ---

            new SkippedRoute("/pressroom-ui/home.rol", Role.ANONYMOUS,
                    "Returns redirect:/ -- the site front page, which is Velocity-rendered "
                            + "weblog content rather than a controller view. Belongs to a "
                            + "front-page test, not a controller sweep."),
            new SkippedRoute("/pressroom-ui/rendering/comments/session.rol", Role.ANONYMOUS,
                    "JSON for the comment form's page script, not a page: it needs "
                            + "entry= naming a published entry, and none is seeded, so "
                            + "without one it answers 404. CommentsControllerTest pins "
                            + "its contract."),
            new SkippedRoute("/pressroom-ui/rendering/reader.rol", Role.ANONYMOUS,
                    "JSON for the reader-state page script and the account page, not a "
                            + "page: it renders no markup a selector could find. "
                            + "ReaderStateControllerTest pins its contract."),
            new SkippedRoute("/pressroom-ui/login-redirect.rol", Role.EDITOR,
                    "A redirect: a signed-in user lands on the React admin's home, a "
                            + "visitor on the login page (SsoSignInIT and AuthoringJourneyIT "
                            + "assert the landing). It has no page of its own to sweep."),

            // --- would break the sweep itself ---

            new SkippedRoute("/pressroom-ui/logout.rol", Role.ANONYMOUS,
                    "logout-redirect.jsp calls session.invalidate() and cancels the "
                            + "remember-me cookie. Visiting it mid-sweep logs the sweep out and "
                            + "cascade-fails every later route. Needs its own test."),

            // --- only meaningful before bootstrap ---

            new SkippedRoute("/pressroom-ui/install/install.rol", Role.ANONYMOUS,
                    "Returns redirect:/ once the WebloggerProvider is bootstrapped; the install "
                            + "wizard views are unreachable on a running instance. Covering it "
                            + "means a deliberately un-migrated database."),
            new SkippedRoute("/pressroom-ui/install/install!bootstrap.rol", Role.ANONYMOUS,
                    "Same: returns redirect:/ when already bootstrapped, and triggering a "
                            + "real bootstrap mid-suite would reinitialise the app under the "
                            + "other tests.")
    );

    // ------------------------------------------------ the React admin's screens

    /**
     * The screens the React admin has taken over from the JSPs (spec 2026-11-25-react-admin-migration-design,
     * A8 step 3): routes under {@code /pressroom-ui/app/}, rendered client-side from the API, so the sweep
     * waits for the marker. Each marker is an element only the screen itself emits; the screens keep the
     * ids and classes of the JSPs they replaced. The old {@code .rol} URLs are no longer routes: they
     * redirect ({@code LegacyAdminRedirectIT}). {@code RouteCoverageTest} only reads {@code .rol} literals, so
     * these are the sweep's own bookkeeping: add a row here when a screen migrates.
     */
    private static final List<Route> APP = List.of(

            // The main menu (it was menu.rol). The weblog list only renders when the user holds a permission,
            // which holds because seed-it-data.sql grants it_admin one on it_weblog.
            new Route("/pressroom-ui/app/", Role.EDITOR, "", "h2.mm_weblog_name"),

            // The overviews (admin UI robustness wave, stage 4): a blog's own page and the site admin's first screen.
            new Route("/pressroom-ui/app/weblogs/it_weblog", Role.EDITOR, "", "#weblog-overview"),
            new Route("/pressroom-ui/app/admin", Role.ADMIN, "", "#admin-overview"),

            // A blog's Traffic page: the page root is emitted whatever the state (not configured, no data yet,
            // or numbers), so the marker is the page's own wrapper.
            new Route("/pressroom-ui/app/weblogs/it_weblog/traffic", Role.EDITOR, "", "#trafficPage"),

            // Global Traffic: every blog's numbers from the local cache; the marker is the page's root div.
            new Route("/pressroom-ui/app/admin/traffic", Role.ADMIN, "", "#siteTrafficPage"),

            // Wave 3. Create weblog: the live address preview only this form emits.
            new Route("/pressroom-ui/app/weblogs/new", Role.EDITOR, "", "#handlePreview"),

            // Website settings: the section index in the rail (the form is the grid, so the rail proves the screen).
            new Route("/pressroom-ui/app/weblogs/it_weblog/settings", Role.EDITOR, "", "#settingsSectionIndex"),
            // Sites phase 1: the menu screen wraps its list, or the empty invitation, in #menu-screen.
            new Route("/pressroom-ui/app/weblogs/it_weblog/menu", Role.EDITOR, "", "#menu-screen"),

            // Redirects and Audit (admin UI robustness wave): each screen wraps all of its states in one marker.
            new Route("/pressroom-ui/app/weblogs/it_weblog/redirects", Role.EDITOR, "", "#redirects-screen"),
            new Route("/pressroom-ui/app/weblogs/it_weblog/audit", Role.EDITOR, "", "#audit-screen"),

            // Theme: the card grid, whichever state block the screen lands on.
            new Route("/pressroom-ui/app/weblogs/it_weblog/theme", Role.EDITOR, "", ".theme-cards"),

            // Templates: the add-a-template form is emitted whether or not any template exists.
            new Route("/pressroom-ui/app/weblogs/it_weblog/templates", Role.EDITOR, "", "#templateAdd"),

            // Stylesheet: the subtitle sits outside the screen's state branches (editor, copy button or notice).
            new Route("/pressroom-ui/app/weblogs/it_weblog/stylesheet", Role.EDITOR, "", "p.subtitle"),

            new Route("/pressroom-ui/app/weblogs/it_weblog/members", Role.EDITOR, "", "#memberPermissionsForm"),

            // The contact inbox: the delete form is emitted with an empty list too.
            new Route("/pressroom-ui/app/weblogs/it_weblog/inbox", Role.EDITOR, "", "#submissionsDeleteForm, .empty-state"),

            // Remove: the irreversible-removal warning, which only this confirmation carries.
            new Route("/pressroom-ui/app/weblogs/it_weblog/remove", Role.EDITOR, "", "span.warning"),

            // Wave 2: pages and media. The page list and its trash wrap the table or the empty invitation in a
            // marker emitted in both states; the media library always has its search form; the upload page its
            // drop zone; a new page its edit form. (A page's or a file's own editor needs a seeded id.)
            new Route("/pressroom-ui/app/weblogs/it_weblog/pages", Role.EDITOR, "", "#pages-list-marker"),
            new Route("/pressroom-ui/app/weblogs/it_weblog/pages/new", Role.EDITOR, "", "#pageEditForm"),
            new Route("/pressroom-ui/app/weblogs/it_weblog/pages/trash", Role.EDITOR, "", "#pages-trash-list-marker"),
            new Route("/pressroom-ui/app/weblogs/it_weblog/media", Role.EDITOR, "", "#mediaFileSearchForm"),
            new Route("/pressroom-ui/app/weblogs/it_weblog/media/upload", Role.EDITOR, "", "#mediaDropZone"),

            // Wave 4, site admin. Global Config's settings rail; Setup's three section headings; the
            // Businesses list wrapper and its create form; Maintenance's weblog picker.
            new Route("/pressroom-ui/app/admin/config", Role.ADMIN, "", ".settings-rail"),
            new Route("/pressroom-ui/app/admin/setup", Role.ADMIN, "", "h2.setup-section-title"),
            new Route("/pressroom-ui/app/admin/businesses", Role.ADMIN, "", "#businesses-list-marker"),
            new Route("/pressroom-ui/app/admin/businesses/new", Role.ADMIN, "", "#bean_name"),
            new Route("/pressroom-ui/app/admin/maintenance", Role.ADMIN, "", "#maintenanceWeblog"),

            // Wave 4, people: the user list, the create form (anchored on the username input by name), the
            // agent create form, an agent's page for the agent seed-it-data.sql creates, every live token on
            // the site, and the signed-in account's own profile and tokens.
            new Route("/pressroom-ui/app/admin/users", Role.ADMIN, "", "#userListPage"),
            new Route("/pressroom-ui/app/admin/users/new", Role.ADMIN, "", "input[name='bean.userName']"),
            new Route("/pressroom-ui/app/admin/agents/new", Role.ADMIN, "", "#agentCreateForm"),
            new Route("/pressroom-ui/app/admin/agents/it_agent", Role.ADMIN, "", "#agentPage"),
            new Route("/pressroom-ui/app/admin/tokens", Role.ADMIN, "", "#apiTokensPage"),
            new Route("/pressroom-ui/app/profile", Role.EDITOR, "", "input#userName[readonly]"),
            new Route("/pressroom-ui/app/profile/tokens", Role.EDITOR, "", "#profileTokensPage"),

            // Wave 1: the entry screens (they were entries.rol, entryAdd.rol, trash.rol, comments.rol and
            // categories.rol; entryEdit.rol and entryAddWithMediaFile.rol redirect into the editor).
            // The entry table renders only with entries, so the marker is the list's own wrapper, which is
            // emitted for an empty list too.
            new Route("/pressroom-ui/app/weblogs/it_weblog/entries", Role.EDITOR, "", "#entries-list-marker"),

            // The editor for a new entry: its form, whatever the weblog holds.
            new Route("/pressroom-ui/app/weblogs/it_weblog/entries/new", Role.EDITOR, "", "form#entry"),

            // The entry trash: the wrapper around the list region (table or empty-state invitation).
            new Route("/pressroom-ui/app/weblogs/it_weblog/trash", Role.EDITOR, "", "#trash-list-marker"),

            // The moderation list: its wrapper, emitted for an empty tab as for a full one.
            new Route("/pressroom-ui/app/weblogs/it_weblog/comments", Role.EDITOR, "", "#comments-list-marker"),

            // The cross-blog approval queue: its wrapper, emitted for an empty queue as for a full one.
            new Route("/pressroom-ui/app/comments", Role.EDITOR, "", "#comment-queue-marker"),

            // The category table itself (seed-it-data.sql seeds a category, so it renders).
            new Route("/pressroom-ui/app/weblogs/it_weblog/categories", Role.EDITOR, "", "table#category-table")
    );

    // ------------------------------------------------------------ known broken

    /**
     * Routes confirmed broken by reading the source. They are listed rather than
     * quietly omitted so that fixing one fails the sweep and forces this list to
     * shrink -- a route that silently disappears from the catalogue is exactly
     * how untested pages come back.
     *
     * <p>Each claim below was checked against
     * {@code PressroomViewResolver.init()}, the controller's return value, and the
     * contents of {@code WEB-INF/jsps/}.
     */
    private static final List<BrokenRoute> BROKEN = List.of(
            // Empty, and that is the point of keeping it.
            //
            // It previously held six routes, all since deleted outright (dead
            // handlers whose views had gone years earlier) rather than swept.
            //
            // Add an entry here when a route is found broken and cannot be fixed
            // immediately: RouteSweepIT asserts these are STILL broken, so the
            // eventual fix fails the test and forces the route into the real sweep.
    );

    // -------------------------------------------------------------- accessors

    /** Routes the sweep visits and asserts real content on. */
    public static List<Route> covered() {
        return java.util.stream.Stream.of(NO_PARAMETERS, WEBLOG_ONLY, APP).flatMap(List::stream).toList();
    }

    /** Routes reachable with no request parameters. */
    public static List<Route> noParameters() {
        return NO_PARAMETERS;
    }

    /** Routes needing only {@code weblog=it_weblog}. */
    public static List<Route> weblogOnly() {
        return WEBLOG_ONLY;
    }

    /** The React admin's screens (client-rendered). */
    public static List<Route> app() {
        return APP;
    }

    /** Routes left out of the sweep, each carrying its reason. */
    public static List<SkippedRoute> skipped() {
        return SKIPPED;
    }

    /** Routes confirmed broken, asserted to stay broken until somebody fixes them. */
    public static List<BrokenRoute> broken() {
        return BROKEN;
    }
}
