package com.wikantik.pressroom.ui.restapi;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.boot.SecurityConfig;
import com.wikantik.pressroom.boot.WebMvcConfig;
import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.pojos.ApiToken;
import com.wikantik.pressroom.pojos.GlobalPermission;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPermission;
import com.wikantik.pressroom.ui.controllers.PressroomHandlerInterceptor;
import com.wikantik.pressroom.ui.restapi.auth.ApiAuthenticationEntryPoint;
import com.wikantik.pressroom.ui.restapi.mcp.ApiCall;
import com.wikantik.pressroom.ui.restapi.mcp.ApiReply;
import com.wikantik.pressroom.ui.restapi.mcp.ApiRoute;
import com.wikantik.pressroom.ui.restapi.mcp.ApiRouteTable;
import com.wikantik.pressroom.ui.restapi.mcp.ApiRouteTables;
import com.wikantik.pressroom.ui.restapi.mcp.McpEndpointServlet;
import com.wikantik.pressroom.ui.restapi.mcp.McpToolCatalog;
import com.wikantik.pressroom.ui.restapi.mcp.McpToolExecutor;
import com.wikantik.pressroom.ui.restapi.mcp.ResolvedAction;
import com.wikantik.pressroom.ui.restapi.mcp.ResolvedTool;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.ObjectMapper;

import static com.wikantik.pressroom.pojos.ApiToken.Role.ADMIN;
import static com.wikantik.pressroom.pojos.ApiToken.Role.POST;
import static com.wikantik.pressroom.pojos.ApiToken.Role.READ;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/**
 * The API authorization matrix (spec 2026-11-20, caller kind and auth matrix,
 * Task 4): for every route in the API route table and every kind of caller,
 * whether the authorization layers let the request through and, if not,
 * which refusal it gets. It is the oracle a new route, or a new client such
 * as a React admin, is checked against.
 *
 * <p><b>The expected answers are hand-written, not derived from the code they
 * check.</b> {@link #ROWS} holds one row per route stating what that route
 * requires (the token role, the global permission, the weblog permission,
 * whether a password or no credential at all is accepted, whether a pinned
 * token may call it although it names no weblog), taken from the public
 * contract in {@code docs/api/README.md} and the JSP pages the routes mirror,
 * never read from {@code UISecurityEnforced}, {@code @AdminScoped} or
 * {@code @WeblogScopeExempt}. Each cell is computed from its row and its
 * caller by {@link #expected}, a few lines that restate the error contract.
 * A route with no row fails, named by method and path.
 *
 * <p><b>Harness.</b> Requests go through the real security chains
 * ({@link SecurityConfig}, via {@code springSecurity()}, as in
 * {@code ApiPasswordScopeTest}) and a real {@code DispatcherServlet} built
 * from the production {@link WebMvcConfig}, so {@code
 * PressroomHandlerInterceptor} and {@code ApiScopeInterceptor} decide in their
 * real order (the recipe of {@code WeblogSettingsApiDispatchTest}). Every real
 * API controller is registered (collaborators null), so the routes dispatched
 * are exactly the route table's. A test-only terminal interceptor, ordered
 * after the production ones, answers {@value #REACHED} to any request that
 * gets to it, so no handler (business code) ever runs.
 *
 * <p><b>Body binding.</b> Interceptors run before Spring resolves handler
 * arguments, so the terminal interceptor answers before any {@code
 * @RequestBody} is read or validated: a 400 from body parsing cannot mask an
 * authorization answer (criterion 3). Writes still carry a well-formed body
 * ({@code {}}, or a multipart content type for the upload route, whose
 * mapping requires one).
 *
 * <p><b>Servlet filters outside Spring Security are not dispatched here.</b>
 * The requests go through the security chains and the {@code
 * DispatcherServlet} only, so a servlet filter registered with the container
 * outside Spring Security never runs here: what such a filter answers is
 * pinned by its own tests.
 *
 * <p><b>What "reached" means.</b> The authorization layers let the request
 * through. A refusal a handler makes itself is outside this matrix and
 * pinned where it is made: {@code TokensApi} refuses every token caller
 * (403, {@code TokensApiTest}), and {@code AdminAccountGuard} refuses changes
 * to admin and agent accounts ({@code AdminApiTest}).
 *
 * <p><b>The site.</b> Every {@code {handle}} names the weblog {@value #TARGET}.
 * {@code root} is a site admin. {@code owen} owns {@value #TARGET} and
 * {@value #OTHER} (weblog {@code ADMIN} on both). {@code abe} holds {@code
 * POST} on {@value #TARGET}, {@code dora} {@code EDIT_DRAFT}, {@code sam}
 * nothing; {@code robot} is an agent account holding {@code POST} on
 * {@value #TARGET}. Everyone but {@code root} holds the ordinary global
 * {@code weblog} role, so the global column tells a site admin from everyone
 * else and nothing finer: no caller here lacks the {@code login} action. The
 * permission stub answers with the real {@code implies} ladders over these
 * grants.
 *
 * <p><b>Session callers</b> (spec 2026-11-25, A3) read as an unpinned {@code ADMIN}-role token of the same
 * user: the user's own permissions, no token ceiling. They write with the session's CSRF token.
 *
 * <p><b>Adding a route</b>: add its row to {@link #ROWS}, stating what it
 * should require; if the matrix disagrees, either the row or the route is
 * wrong, and the difference is the conversation to have.
 */
class ApiAuthorizationMatrixTest {

    /** What the terminal interceptor answers: the request passed every authorization layer. */
    static final int REACHED = 299;
    private static final String REACHED_BODY = "{\"matrix\":\"reached\"}";

    /** The weblog every {@code {handle}} names. */
    private static final String TARGET = "own";
    /** A second weblog {@code owen} owns, to pin a token to. */
    private static final String OTHER = "other";

    // ------------------------------------------------------------------ the oracle

    /** Global permissions, weakest first. */
    private static final List<String> GLOBAL_LADDER =
            List.of(GlobalPermission.LOGIN, GlobalPermission.WEBLOG, GlobalPermission.ADMIN);
    /** Weblog permissions, weakest first. */
    private static final List<String> WEBLOG_LADDER =
            List.of(WeblogPermission.EDIT_DRAFT, WeblogPermission.POST, WeblogPermission.ADMIN);

    private static final String NO_GLOBAL = null;
    private static final String SITE_LOGIN = GlobalPermission.LOGIN;
    private static final String SITE_ADMIN = GlobalPermission.ADMIN;
    private static final String NO_WEBLOG = null;
    private static final String ON_DRAFT = WeblogPermission.EDIT_DRAFT;
    private static final String ON_POST = WeblogPermission.POST;
    private static final String ON_ADMIN = WeblogPermission.ADMIN;

    /** What a route accepts beyond a bearer token. */
    enum Flag {
        /** No credential needed ({@code permitAll}); nothing below the chain asks for one. */
        PUBLIC,
        /** HTTP Basic is accepted too (the token resource). */
        PASSWORD_TOO,
        /** A pinned token may call it although it names no weblog. */
        PIN_EXEMPT,
        /**
         * Only an interactive session may call it (SA-18): every token caller is refused 403 whatever its
         * role, after the pin (a token pinned elsewhere still sees 404), and a password is refused with the
         * chain's 401 as on every non-token resource.
         */
        SESSION_ONLY
    }

    /**
     * What one route requires. {@code role} is the least token role, {@code
     * global} the global permission ({@code null}: none asked), {@code weblog}
     * the permission on the {@code {handle}} weblog ({@code null}: none asked).
     * Whether it names a weblog is read off its path.
     */
    record Row(String key, ApiToken.Role role, String global, String weblog, Set<Flag> flags) {
        boolean namesAWeblog() {
            return key.contains("{handle}");
        }

        boolean has(Flag flag) {
            return flags.contains(flag);
        }
    }

    private static Row row(String route, ApiToken.Role role, String global, String weblog, Flag... flags) {
        return new Row(route.trim().replaceAll("\\s+", " "), role, global, weblog, Set.of(flags));
    }

    /** One row per route of the API route table. Sections follow {@code docs/api/README.md}. */
    static final List<Row> ROWS = List.of(
            // --- Meta: ping needs nothing; me any token, pinned or not
            row("GET    /v1/ping",                                    READ,  NO_GLOBAL,  NO_WEBLOG, Flag.PUBLIC,
                    Flag.PIN_EXEMPT),
            row("GET    /v1/me",                                      READ,  NO_GLOBAL,  NO_WEBLOG, Flag.PIN_EXEMPT),
            row("GET    /v1/meta",                                    READ,  NO_GLOBAL,  NO_WEBLOG, Flag.PIN_EXEMPT),
            row("GET    /v1/me/profile",                              READ,  NO_GLOBAL,  NO_WEBLOG, Flag.PIN_EXEMPT),
            row("GET    /v1/me/weblogs",                              READ,  NO_GLOBAL,  NO_WEBLOG, Flag.PIN_EXEMPT),
            // The cross-blog comment queue: no weblog named, so a pinned token passes the pin only on the
            // exemption, then is refused as session-only like every token.
            row("GET    /v1/me/comments",                             READ,  NO_GLOBAL,  NO_WEBLOG, Flag.PIN_EXEMPT,
                    Flag.SESSION_ONLY),
            row("GET    /v1/meta/weblog-options",                     READ,  NO_GLOBAL,  NO_WEBLOG, Flag.PIN_EXEMPT),

            // --- The token resource: a password too. Not pin-exempt, and the
            //     role ceiling still applies to a token; TokensApi then refuses
            //     every token itself (outside this matrix). The role and pin
            //     columns here record what the interceptors do today, not a
            //     published contract: the contract is that no token gets in.
            row("GET    /v1/tokens",                                  READ,  NO_GLOBAL,  NO_WEBLOG, Flag.PASSWORD_TOO),
            row("POST   /v1/tokens",                                  POST,  NO_GLOBAL,  NO_WEBLOG, Flag.PASSWORD_TOO),
            row("DELETE /v1/tokens/{id}",                             POST,  NO_GLOBAL,  NO_WEBLOG, Flag.PASSWORD_TOO),

            // --- Entries: reads READ; writes a POST- or ADMIN-role token and, on the weblog, what the JSP
            //     editor asks: EDIT_DRAFT, the contributor's level (spec 2026-11-21 owner decisions, Task 3).
            //     Past this layer the handler holds a contributor to the editor's rules (a publish is
            //     submitted for review, only their own drafts and pending entries change); the sentinel
            //     stops before that, so EntriesWriteApiDispatchTest pins it. Restore and delete-forever
            //     take POST, as the Trash page does (EntriesTrashApi).
            row("GET    /v1/weblogs/{handle}/entries",                READ,  SITE_LOGIN, ON_DRAFT),
            row("GET    /v1/weblogs/{handle}/entries/{id}",           READ,  SITE_LOGIN, ON_DRAFT),
            row("GET    /v1/weblogs/{handle}/entries/by-anchor/{anchor}", READ, SITE_LOGIN, ON_DRAFT),
            row("GET    /v1/weblogs/{handle}/entries/{id}/revisions", READ,  SITE_LOGIN, ON_DRAFT),
            row("GET    /v1/weblogs/{handle}/entries/{id}/revisions/{revisionId}", READ, SITE_LOGIN, ON_DRAFT),
            row("POST   /v1/weblogs/{handle}/entries",                POST,  SITE_LOGIN, ON_DRAFT),
            row("PATCH  /v1/weblogs/{handle}/entries/{id}",           POST,  SITE_LOGIN, ON_DRAFT),
            row("DELETE /v1/weblogs/{handle}/entries/{id}",           POST,  SITE_LOGIN, ON_DRAFT),
            row("POST   /v1/weblogs/{handle}/entries/{id}/restore",   POST,  SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/entries/{id}/delete-forever", POST, SITE_LOGIN, ON_POST),
            // Duplicate and send-newsletter are the entries list's and the editor's own POST-level actions.
            row("POST   /v1/weblogs/{handle}/entries/{id}/duplicate", POST,  SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/entries/{id}/send-newsletter", POST, SITE_LOGIN, ON_POST,
                    Flag.SESSION_ONLY),
            row("POST   /v1/weblogs/{handle}/entries/{id}/cancel-newsletter", POST, SITE_LOGIN, ON_POST,
                    Flag.SESSION_ONLY),
            row("POST   /v1/weblogs/{handle}/entries/{id}/preview",   POST,  SITE_LOGIN, ON_DRAFT),
            row("POST   /v1/weblogs/{handle}/entries/preview",        POST,  SITE_LOGIN, ON_DRAFT),
            row("POST   /v1/weblogs/{handle}/entries/{id}/revisions/{revisionId}/restore", POST, SITE_LOGIN, ON_DRAFT),
            row("POST   /v1/weblogs/{handle}/entries/{id}/revisions/{revisionId}/keep", POST, SITE_LOGIN, ON_DRAFT),
            row("POST   /v1/weblogs/{handle}/entries/{id}/revisions/{revisionId}/unkeep", POST, SITE_LOGIN, ON_DRAFT),

            // --- Categories and tags: reading them is a contributor's too, as the entry editor shows them
            //     (CategoriesReadApi); changing them is a publisher's (POST), as on the Categories page
            row("GET    /v1/weblogs/{handle}/categories",             READ,  SITE_LOGIN, ON_DRAFT),
            row("POST   /v1/weblogs/{handle}/categories",             POST,  SITE_LOGIN, ON_POST),
            row("PATCH  /v1/weblogs/{handle}/categories/{id}",        POST,  SITE_LOGIN, ON_POST),
            row("DELETE /v1/weblogs/{handle}/categories/{id}",        POST,  SITE_LOGIN, ON_POST),
            row("GET    /v1/weblogs/{handle}/tags",                   READ,  SITE_LOGIN, ON_DRAFT),

            // --- Media: reading is a contributor's too, as the editor's image chooser (MediaReadApi);
            //     every change is as the Media Files pages (POST)
            row("GET    /v1/weblogs/{handle}/media",                  READ,  SITE_LOGIN, ON_DRAFT),
            row("GET    /v1/weblogs/{handle}/media/{id}",             READ,  SITE_LOGIN, ON_DRAFT),
            row("POST   /v1/weblogs/{handle}/media",                  POST,  SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/media/imports",          POST,  SITE_LOGIN, ON_POST),
            row("PATCH  /v1/weblogs/{handle}/media/{id}",             POST,  SITE_LOGIN, ON_POST),
            row("DELETE /v1/weblogs/{handle}/media/{id}",             POST,  SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/media/{id}/crop",        POST,  SITE_LOGIN, ON_POST),
            row("PUT    /v1/weblogs/{handle}/media/{id}/content",     POST,  SITE_LOGIN, ON_POST),
            row("GET    /v1/weblogs/{handle}/media/directories",      READ,  SITE_LOGIN, ON_DRAFT),
            row("POST   /v1/weblogs/{handle}/media/directories",      POST,  SITE_LOGIN, ON_POST),
            row("DELETE /v1/weblogs/{handle}/media/directories/{id}", POST,  SITE_LOGIN, ON_POST),
            row("PATCH  /v1/weblogs/{handle}/media/directories/{id}", POST,  SITE_LOGIN, ON_POST),

            // --- Pages: as the Pages page (POST)
            row("GET    /v1/weblogs/{handle}/pages",                  READ,  SITE_LOGIN, ON_POST),
            row("GET    /v1/weblogs/{handle}/pages/{id}",             READ,  SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/pages",                  POST,  SITE_LOGIN, ON_POST),
            row("PATCH  /v1/weblogs/{handle}/pages/{id}",             POST,  SITE_LOGIN, ON_POST),
            row("DELETE /v1/weblogs/{handle}/pages/{id}",             POST,  SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/pages/{id}/restore",     POST,  SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/pages/{id}/preview",     POST,  SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/pages/preview",          POST,  SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/pages/{id}/delete-forever", POST, SITE_LOGIN, ON_POST),
            row("PUT    /v1/weblogs/{handle}/pages/{id}/parts",       POST,  SITE_LOGIN, ON_POST),
            row("GET    /v1/weblogs/{handle}/pages/{id}/revisions",   READ,  SITE_LOGIN, ON_POST),
            row("GET    /v1/weblogs/{handle}/pages/{id}/revisions/{revisionId}", READ, SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/pages/{id}/revisions/{revisionId}/restore", POST, SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/pages/{id}/revisions/{revisionId}/keep", POST, SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/pages/{id}/revisions/{revisionId}/unkeep", POST, SITE_LOGIN, ON_POST),

            // --- Redirects: POST permission (docs/dev/routing.md)
            row("GET    /v1/weblogs/{handle}/redirects",              READ,  SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/redirects",              POST,  SITE_LOGIN, ON_POST),
            row("DELETE /v1/weblogs/{handle}/redirects/{id}",         POST,  SITE_LOGIN, ON_POST),

            // --- Comments: moderation is for the weblog's authors (POST), as on the Comments page
            row("GET    /v1/weblogs/{handle}/comments",               READ,  SITE_LOGIN, ON_POST),
            row("GET    /v1/weblogs/{handle}/comments/{id}",          READ,  SITE_LOGIN, ON_POST),
            row("PATCH  /v1/weblogs/{handle}/comments/{id}",          POST,  SITE_LOGIN, ON_POST),
            row("DELETE /v1/weblogs/{handle}/comments/{id}",          POST,  SITE_LOGIN, ON_POST),
            row("POST   /v1/weblogs/{handle}/comments/{id}/replies",  POST,  SITE_LOGIN, ON_POST),

            // --- Audits: reads, READ is enough
            row("GET    /v1/weblogs/{handle}/audit/seo",              READ,  SITE_LOGIN, ON_DRAFT),
            row("GET    /v1/weblogs/{handle}/audit/seo/entries/{id}", READ,  SITE_LOGIN, ON_DRAFT),
            row("GET    /v1/weblogs/{handle}/audit/media",            READ,  SITE_LOGIN, ON_DRAFT),

            // --- Traffic: a weblog admin, as the Traffic page; a READ token is enough
            row("GET    /v1/weblogs/{handle}/traffic",                READ,  SITE_LOGIN, ON_ADMIN),

            // --- Members: the weblog admin reads who holds a role, as the Members page
            row("GET    /v1/weblogs/{handle}/members",                READ,  SITE_LOGIN, ON_ADMIN),

            // --- Session-only (SA-18): the weblog admin's own screens, in the admin app only. Every token
            //     caller reads 403 (after the pin's 404), whatever its role; the session reads as the
            //     permission says. The permission is the page's: ADMIN, the inbox's POST.
            row("POST   /v1/weblogs/{handle}/members",                ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),
            row("PATCH  /v1/weblogs/{handle}/members/{userName}",     ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),
            row("DELETE /v1/weblogs/{handle}/members/{userName}",     ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),
            row("POST   /v1/weblogs/{handle}/themes/custom",          ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),
            row("GET    /v1/weblogs/{handle}/templates",              ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),
            row("POST   /v1/weblogs/{handle}/templates",              ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),
            row("GET    /v1/weblogs/{handle}/templates/{id}",         ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),
            row("PATCH  /v1/weblogs/{handle}/templates/{id}",         ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),
            row("DELETE /v1/weblogs/{handle}/templates/{id}",         ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),
            row("GET    /v1/weblogs/{handle}/stylesheet",             ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),
            row("PUT    /v1/weblogs/{handle}/stylesheet",             ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),
            row("DELETE /v1/weblogs/{handle}/stylesheet",             ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),
            row("POST   /v1/weblogs/{handle}/stylesheet/copy-from-shared", ADMIN, SITE_LOGIN, ON_ADMIN,
                    Flag.SESSION_ONLY),
            row("POST   /v1/weblogs/{handle}/stylesheet/revert",      ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),
            row("GET    /v1/weblogs/{handle}/submissions",            ADMIN, SITE_LOGIN, ON_POST,  Flag.SESSION_ONLY),
            row("POST   /v1/weblogs/{handle}/submissions/read",       ADMIN, SITE_LOGIN, ON_POST,  Flag.SESSION_ONLY),
            row("DELETE /v1/weblogs/{handle}/submissions/{id}",       ADMIN, SITE_LOGIN, ON_POST,  Flag.SESSION_ONLY),
            row("DELETE /v1/weblogs/{handle}",                        ADMIN, SITE_LOGIN, ON_ADMIN, Flag.SESSION_ONLY),

            // --- Session-only (SA-18), wave 4: the site admin's own screens and the caller's profile writes.
            //     A site admin reads as the user list does; the profile writes as the caller's own read.
            row("GET    /v1/admin/agents",                            ADMIN, SITE_ADMIN, NO_WEBLOG, Flag.SESSION_ONLY),
            row("POST   /v1/admin/agents",                            ADMIN, SITE_ADMIN, NO_WEBLOG, Flag.SESSION_ONLY),
            row("GET    /v1/admin/agents/{userName}",                 ADMIN, SITE_ADMIN, NO_WEBLOG, Flag.SESSION_ONLY),
            row("PATCH  /v1/admin/agents/{userName}",                 ADMIN, SITE_ADMIN, NO_WEBLOG, Flag.SESSION_ONLY),
            row("POST   /v1/admin/agents/{userName}/tokens",          ADMIN, SITE_ADMIN, NO_WEBLOG, Flag.SESSION_ONLY),
            row("DELETE /v1/admin/agents/{userName}/tokens/{id}",     ADMIN, SITE_ADMIN, NO_WEBLOG, Flag.SESSION_ONLY),
            row("GET    /v1/admin/tokens",                            ADMIN, SITE_ADMIN, NO_WEBLOG, Flag.SESSION_ONLY),
            row("DELETE /v1/admin/tokens/{id}",                       ADMIN, SITE_ADMIN, NO_WEBLOG, Flag.SESSION_ONLY),
            row("GET    /v1/admin/accounts",                          ADMIN, SITE_ADMIN, NO_WEBLOG, Flag.SESSION_ONLY),
            row("PATCH  /v1/admin/users/{userName}/weblogs",          ADMIN, SITE_ADMIN, NO_WEBLOG, Flag.SESSION_ONLY),
            row("POST   /v1/admin/users/{userName}/weblogs/take-over", ADMIN, SITE_ADMIN, NO_WEBLOG,
                    Flag.SESSION_ONLY),
            row("PATCH  /v1/me/profile",                              READ,  NO_GLOBAL,  NO_WEBLOG, Flag.SESSION_ONLY),
            row("PUT    /v1/me/password",                             READ,  NO_GLOBAL,  NO_WEBLOG, Flag.SESSION_ONLY),
            row("GET    /v1/me/sign-ins",                             READ,  NO_GLOBAL,  NO_WEBLOG, Flag.SESSION_ONLY),
            row("POST   /v1/me/sign-ins",                             READ,  NO_GLOBAL,  NO_WEBLOG, Flag.SESSION_ONLY),
            row("DELETE /v1/me/sign-ins/{kind}",                      READ,  NO_GLOBAL,  NO_WEBLOG, Flag.SESSION_ONLY),

            // --- A weblog's shared themes: the owner's, with an ADMIN token, as the settings read
            row("GET    /v1/weblogs/{handle}/themes",                 ADMIN, SITE_LOGIN, ON_ADMIN),

            // --- Weblogs: the list is the site admin's; create follows the Create Weblog page;
            //     one weblog's settings are its owner's, with an ADMIN token
            row("GET    /v1/weblogs",                                 ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("POST   /v1/weblogs",                                 POST,  SITE_LOGIN, NO_WEBLOG),
            // The read is the contributor's: the entry editor and the admin frame both ask for the weblog's
            // time zone, locale and name as an Author or Limited member (MembersIT found the editor blank at 403).
            row("GET    /v1/weblogs/{handle}",                        READ,  SITE_LOGIN, ON_DRAFT),
            row("PATCH  /v1/weblogs/{handle}",                        ADMIN, SITE_LOGIN, ON_ADMIN),
            // --- The business profiles a weblog may point at: its owner's, with an ADMIN token, as the
            //     settings form that offers them
            row("GET    /v1/weblogs/{handle}/businesses",             ADMIN, SITE_LOGIN, ON_ADMIN),
            // --- The related-blog picks: whoever may read the settings that name the related blogs, the
            //     weblog's owner with an ADMIN token (spec 2026-12-17-related-blogs, "API and MCP")
            row("GET    /v1/weblogs/{handle}/related-posts",          ADMIN, SITE_LOGIN, ON_ADMIN),
            // --- The blogs the settings form offers as related: the same owner, as the settings themselves
            row("GET    /v1/weblogs/{handle}/related-blogs/candidates", ADMIN, SITE_LOGIN, ON_ADMIN),
            // --- The menu sits with the blog's settings (spec 2026-11-28 sites from pages: "Menu and site
            //     settings use the existing weblog-settings permission"): its owner's, with an ADMIN token,
            //     the read as well as the replace
            row("GET    /v1/weblogs/{handle}/menu",                   ADMIN, SITE_LOGIN, ON_ADMIN),
            row("PUT    /v1/weblogs/{handle}/menu",                   ADMIN, SITE_LOGIN, ON_ADMIN),

            // --- Site administration: a site admin with an ADMIN token
            row("GET    /v1/admin/users",                             ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("GET    /v1/admin/site-pages",                        ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("GET    /v1/admin/traffic",                           ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("GET    /v1/admin/traffic/{handle}",                  ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("GET    /v1/admin/users/{userName}",                  ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("POST   /v1/admin/users",                             ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("PATCH  /v1/admin/users/{userName}",                  ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("POST   /v1/admin/users/{userName}/password-link",    ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("GET    /v1/admin/users/{userName}/weblogs",          ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("GET    /v1/admin/config",                            ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("GET    /v1/admin/config/definitions",                ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("PATCH  /v1/admin/config",                            ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("GET    /v1/admin/revisions",                         ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("POST   /v1/admin/revisions/sweep",                   ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("GET    /v1/admin/discovery",                         ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("POST   /v1/admin/discovery/refresh",                 ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("GET    /v1/admin/analytics",                         ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("POST   /v1/admin/analytics/sync",                    ADMIN, SITE_ADMIN, NO_WEBLOG),
            // --- The site's own theme: the Theme screen on the site space, which the weblog routes withhold.
            row("GET    /v1/admin/site-theme",                        ADMIN, SITE_ADMIN, NO_WEBLOG, Flag.SESSION_ONLY),
            row("PUT    /v1/admin/site-theme",                        ADMIN, SITE_ADMIN, NO_WEBLOG, Flag.SESSION_ONLY),
            // --- Business profiles: the site admin's, as the Businesses screen
            row("GET    /v1/admin/businesses",                        ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("GET    /v1/admin/businesses/{id}",                   ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("POST   /v1/admin/businesses",                        ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("PATCH  /v1/admin/businesses/{id}",                   ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("DELETE /v1/admin/businesses/{id}",                   ADMIN, SITE_ADMIN, NO_WEBLOG),

            // --- Maintenance actions: the site admin's, as the Maintenance screen. They name a
            //     weblog, so a token pinned to it may run them (the pin is a ceiling on weblogs);
            //     they ask no permission on it. The README once said every /admin/** route refuses
            //     a pinned token; it was narrowed to the routes that name no weblog (2026-11-20)
            row("POST   /v1/admin/weblogs/{handle}/actions/flush-cache",  ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("POST   /v1/admin/weblogs/{handle}/actions/rebuild-index", ADMIN, SITE_ADMIN, NO_WEBLOG),
            row("POST   /v1/admin/weblogs/{handle}/actions/regenerate-renditions", ADMIN, SITE_ADMIN, NO_WEBLOG));

    /** How a caller authenticates. */
    enum Kind { ANONYMOUS, PASSWORD, TOKEN, SESSION }

    /** A person in the fixture: their global role and their weblog roles. */
    record Person(String name, String global, Map<String, String> weblogs, boolean agent) {
        boolean hasGlobal(String asked) {
            return GLOBAL_LADDER.indexOf(global) >= GLOBAL_LADDER.indexOf(asked);
        }

        /** A site admin holds every weblog permission. */
        boolean holds(String handle, String asked) {
            if (GlobalPermission.ADMIN.equals(global)) {
                return true;
            }
            String held = weblogs.get(handle);
            return held != null && WEBLOG_LADDER.indexOf(held) >= WEBLOG_LADDER.indexOf(asked);
        }
    }

    private static final Person ROOT = new Person("root", GlobalPermission.ADMIN, Map.of(), false);
    private static final Person OWEN = new Person("owen", GlobalPermission.WEBLOG,
            Map.of(TARGET, WeblogPermission.ADMIN, OTHER, WeblogPermission.ADMIN), false);
    private static final Person ABE = new Person("abe", GlobalPermission.WEBLOG,
            Map.of(TARGET, WeblogPermission.POST), false);
    private static final Person DORA = new Person("dora", GlobalPermission.WEBLOG,
            Map.of(TARGET, WeblogPermission.EDIT_DRAFT), false);
    private static final Person SAM = new Person("sam", GlobalPermission.WEBLOG, Map.of(), false);
    private static final Person ROBOT = new Person("robot", GlobalPermission.WEBLOG,
            Map.of(TARGET, WeblogPermission.POST), true);
    private static final List<Person> PEOPLE = List.of(ROOT, OWEN, ABE, DORA, SAM, ROBOT);

    /** One kind of caller: how it authenticates, as whom, and its token's ceiling. */
    record Who(String name, Kind kind, Person person, ApiToken.Role role, String pin) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static Who token(String name, Person person, ApiToken.Role role, String pin) {
        return new Who(name, Kind.TOKEN, person, role, pin);
    }

    static final List<Who> CALLERS = List.of(
            new Who("anonymous", Kind.ANONYMOUS, null, null, null),
            new Who("password(site admin)", Kind.PASSWORD, ROOT, null, null),
            token("READ token(site admin)", ROOT, READ, null),
            token("POST token(site admin)", ROOT, POST, null),
            token("ADMIN token(site admin)", ROOT, ADMIN, null),
            token("ADMIN token(site admin, pinned here)", ROOT, ADMIN, TARGET),
            token("ADMIN token(owner)", OWEN, ADMIN, null),
            token("ADMIN token(owner, pinned here)", OWEN, ADMIN, TARGET),
            token("ADMIN token(owner, pinned elsewhere)", OWEN, ADMIN, OTHER),
            token("ADMIN token(POST member)", ABE, ADMIN, null),
            token("ADMIN token(POST member, pinned elsewhere)", ABE, ADMIN, OTHER),
            token("ADMIN token(EDIT_DRAFT member)", DORA, ADMIN, null),
            token("ADMIN token(no role)", SAM, ADMIN, null),
            token("POST token(agent, POST member)", ROBOT, POST, null),
            // A session caller has the signed-in user's own permissions and no token ceiling: the cells read
            // as an unpinned ADMIN-role token of the same user (spec 2026-11-25, A3). Writes carry the
            // session's CSRF token, as the admin app sends it.
            session("session(site admin)", ROOT),
            session("session(owner)", OWEN),
            session("session(POST member)", ABE),
            session("session(EDIT_DRAFT member)", DORA),
            session("session(no role)", SAM));

    private static Who session(String name, Person person) {
        return new Who(name, Kind.SESSION, person, null, null);
    }

    /**
     * The cell: what {@code who} gets on {@code row}. The error contract, in
     * the order the layers apply it: the chain (401), the global permission
     * (403), the weblog permission (404 for a caller who may not see the
     * weblog: no role on it, or a token pinned elsewhere; 403 for a member
     * below the level), then the token's ceiling: its pin (404) and its role
     * (403). The global refusal comes first by design: on a site-admin route
     * that names no weblog, a pinned token whose owner is not a site admin
     * gets 403, and only a site admin's pinned token reaches the pin's 404.
     */
    static int expected(Row row, Who who) {
        if (row.has(Flag.PUBLIC)) {
            return REACHED;
        }
        if (who.kind() == Kind.ANONYMOUS || (who.kind() == Kind.PASSWORD && !row.has(Flag.PASSWORD_TOO))) {
            return 401;
        }
        Person person = who.person();
        if (row.global() != null && !person.hasGlobal(row.global())) {
            return 403;
        }
        boolean pinAllowsTarget = who.pin() == null || TARGET.equals(who.pin());
        if (row.weblog() != null && (!pinAllowsTarget || !person.holds(TARGET, row.weblog()))) {
            boolean member = pinAllowsTarget && person.holds(TARGET, WeblogPermission.EDIT_DRAFT);
            return member ? 403 : 404;
        }
        if (who.kind() == Kind.TOKEN) {
            boolean pinAllowsRoute = row.namesAWeblog() ? pinAllowsTarget : who.pin() == null || row.has(Flag.PIN_EXEMPT);
            if (!pinAllowsRoute) {
                return 404;
            }
            if (row.has(Flag.SESSION_ONLY)) {
                return 403;
            }
            if (who.role().ordinal() < row.role().ordinal()) {
                return 403;
            }
        }
        return REACHED;
    }

    // ------------------------------------------------------------------ the harness

    private static MockWeblogger tier;
    private static WebloggerProvider provider;
    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mockMvc;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<String, ApiToken> TOKENS = new HashMap<>();
    private static final AtomicInteger REQUESTS = new AtomicInteger();
    private static final String RAW_TOKEN_PREFIX = "prs_matrix_";
    /** Routes whose mapping requires a multipart body. */
    private static final Set<String> MULTIPART = Set.of("POST /v1/weblogs/{handle}/media",
            "PUT /v1/weblogs/{handle}/media/{id}/content");

    /**
     * Stands in for the MCP SDK's transport behind the real {@link McpEndpointServlet}: answers
     * {@value #REACHED} to whatever the servlet lets through.
     */
    static final class ReachedTransport extends HttpServlet {
        private static final long serialVersionUID = 1L;

        @Override
        protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
            response.setStatus(REACHED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(REACHED_BODY);
        }
    }

    /**
     * The MCP endpoint as the container serves it, after the security chain: the real servlet with
     * its own token-only check, the transport behind it {@link ReachedTransport}.
     */
    private static final McpEndpointServlet MCP_ENDPOINT =
            new McpEndpointServlet(new ReachedTransport(), new ApiProblemWriter(new ObjectMapper()));

    /** Answers {@value #REACHED} to whatever gets past the production interceptors. */
    static final class Terminal implements HandlerInterceptor {
        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
                throws IOException {
            response.setStatus(REACHED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(REACHED_BODY);
            return false;
        }
    }

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import(SecurityConfig.class)
    static class MatrixConfig {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        WebloggerProvider webloggerProvider() {
            return provider;
        }

        @Bean
        PressroomHandlerInterceptor pressroomHandlerInterceptor() {
            return new PressroomHandlerInterceptor(provider, tier.weblogger());
        }

        @Bean
        WebMvcConfig webMvcConfig(PressroomHandlerInterceptor pressroomHandlerInterceptor) {
            return new WebMvcConfig(pressroomHandlerInterceptor);
        }

        @Bean
        ApiExceptionHandler apiExceptionHandler() {
            return new ApiExceptionHandler();
        }

        /** The terminal interceptor, after the production ones (the registry sorts by order, stably). */
        @Bean
        WebMvcConfigurer terminalInterceptor() {
            return new WebMvcConfigurer() {
                @Override
                public void addInterceptors(InterceptorRegistry registry) {
                    registry.addInterceptor(new Terminal()).order(Ordered.LOWEST_PRECEDENCE);
                }
            };
        }
    }

    @BeforeAll
    static void setUp() throws Exception {
        tier = MockWeblogger.create();
        provider = mock(WebloggerProvider.class);
        when(provider.isBootstrapped()).thenReturn(true);
        when(provider.getWeblogger()).thenReturn(tier.weblogger());
        stubTheSite();

        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(MatrixConfig.class);
        // Registered as finished singletons, so nothing is injected into them: only their mappings matter.
        context.addBeanFactoryPostProcessor(factory -> ApiRouteTables.controllers()
                .forEach(controller -> factory.registerSingleton(controller.getClass().getName(), controller)));
        context.refresh();
        mockMvc = webAppContextSetup(context).apply(springSecurity())
                .addFilter((request, response, chain) -> MCP_ENDPOINT.service(request, response), "/api/mcp")
                .build();
    }

    @AfterAll
    static void tearDown() {
        if (context != null) {
            context.close();
        }
    }

    private static void stubTheSite() throws Exception {
        Map<String, Weblog> weblogs = new HashMap<>();
        for (String handle : List.of(TARGET, OTHER)) {
            Weblog weblog = new Weblog();
            weblog.setId("weblog-" + handle);
            weblog.setHandle(handle);
            weblog.setName("Blog " + handle);
            weblog.setActive(Boolean.TRUE);
            weblog.setSiteSpace(false);
            weblogs.put(handle, weblog);
            when(tier.weblogManager().getWeblogByHandle(handle)).thenReturn(weblog);
        }
        Map<String, Person> byName = new HashMap<>();
        Map<String, User> users = new HashMap<>();
        for (Person person : PEOPLE) {
            User user = new User();
            user.setUserName(person.name());
            user.setPassword(TestUtils.TEST_PASSWORD_HASH);
            user.setEnabled(Boolean.TRUE);
            if (person.agent()) {
                user.setKind(User.Kind.AGENT);
            }
            byName.put(person.name(), person);
            users.put(person.name(), user);
            when(tier.userManager().getUserByUserName(person.name())).thenReturn(user);
            when(tier.userManager().getRoles(user)).thenReturn(
                    GlobalPermission.ADMIN.equals(person.global()) ? List.of("admin") : List.of("editor"));
        }
        // A session signs in as <name>#<n> (see sessionOf): the lookup answers the account behind the suffix.
        when(tier.userManager().getUserByUserName(argThat(name -> name != null && name.contains("#"))))
                .thenAnswer(call -> users.get(((String) call.getArgument(0)).replaceFirst("#.*$", "")));
        // The real ladders (GlobalPermission/WeblogPermission.implies) over the fixture's grants.
        when(tier.userManager().checkPermission(any(), any())).thenAnswer(call -> {
            Person person = byName.get(((User) call.getArgument(1)).getUserName());
            if (call.getArgument(0) instanceof GlobalPermission asked) {
                return new GlobalPermission(List.of(person.global())).implies(asked);
            }
            if (call.getArgument(0) instanceof WeblogPermission asked) {
                if (GlobalPermission.ADMIN.equals(person.global())) {
                    return true;
                }
                String level = person.weblogs().get(asked.getObjectId());
                return level != null && new WeblogPermission(weblogs.get(asked.getObjectId()), List.of(level))
                        .implies(asked);
            }
            return false;
        });
        for (Who who : CALLERS) {
            if (who.kind() == Kind.TOKEN) {
                ApiToken token = new ApiToken();
                token.setId("token-" + TOKENS.size());
                token.setUser(users.get(who.person().name()));
                token.setScopeRole(who.role());
                token.setScopeWeblog(who.pin());
                TOKENS.put(Integer.toString(CALLERS.indexOf(who)), token);
            }
        }
        // Each request presents a fresh raw token naming its caller, so the throttle (keyed by token) never trips.
        when(tier.apiTokenManager().authenticate(anyString())).thenAnswer(call -> {
            String raw = call.getArgument(0);
            return raw.startsWith(RAW_TOKEN_PREFIX)
                    ? TOKENS.get(raw.substring(RAW_TOKEN_PREFIX.length(), raw.lastIndexOf('_'))) : null;
        });
    }

    /**
     * One request as {@code who}. Each comes from its own address, so the
     * throttle (keyed by address without a token) never trips either.
     */
    private static MvcResult send(Who who, String method, String path, String query, String body,
                                  String contentType) throws Exception {
        int n = REQUESTS.incrementAndGet();
        MockHttpServletRequestBuilder request = request(HttpMethod.valueOf(method), URI.create("/api" + path + query))
                .servletPath("/api").pathInfo(UriUtils.decode(path, StandardCharsets.UTF_8))
                .with(r -> {
                    r.setRemoteAddr("10.29." + n / 250 + "." + (n % 250 + 1));
                    return r;
                });
        if (who.kind() == Kind.PASSWORD) {
            request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                    (who.person().name() + ":" + TestUtils.TEST_PASSWORD).getBytes(StandardCharsets.UTF_8)));
        } else if (who.kind() == Kind.TOKEN) {
            request.header("Authorization", "Bearer " + RAW_TOKEN_PREFIX + CALLERS.indexOf(who) + "_" + n);
        }
        if (who.kind() == Kind.SESSION) {
            request.session(sessionOf(who.person(), n));
            if (!"GET".equals(method)) {
                request.with(csrf().asHeader());
            }
        }
        if (body != null) {
            request.contentType(contentType).content(body);
        }
        return mockMvc.perform(request).andReturn();
    }

    /**
     * The session form login leaves: the stock details, and the one authority the user's global role gives.
     * A session caller is throttled by its signed-in user name (the admin app makes many calls), so a user
     * who is five sessions' cells over the whole route table would pass the 120-a-minute budget once the table
     * grew past it (wave 4). Each request therefore signs in under {@code <name>#<n>}, which the user lookup in
     * {@link #stubTheSite} answers as {@code <name>}; the throttle has its own tests.
     */
    private static MockHttpSession sessionOf(Person person, int request) {
        UsernamePasswordAuthenticationToken auth = UsernamePasswordAuthenticationToken.authenticated(
                person.name() + "#" + request, null, List.of(new SimpleGrantedAuthority(
                        GlobalPermission.ADMIN.equals(person.global()) ? "admin" : "editor")));
        auth.setDetails(new WebAuthenticationDetailsSource().buildDetails(new MockHttpServletRequest()));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(auth));
        return session;
    }

    private static String concretePath(String template) {
        return template.replace("{handle}", TARGET).replaceAll("\\{([^}/]+)\\}", "$1-1");
    }

    private static MvcResult send(Who who, ApiRoute route) throws Exception {
        String path = concretePath(route.pathTemplate());
        boolean write = !"GET".equals(route.method());
        if (MULTIPART.contains(route.key())) {
            return send(who, route.method(), path, "", "", "multipart/form-data; boundary=matrix");
        }
        return send(who, route.method(), path, "", write ? "{}" : null, MediaType.APPLICATION_JSON_VALUE);
    }

    private static String label(int status) {
        return status == REACHED ? "reached" : Integer.toString(status);
    }

    private static Map<String, Row> rowsByKey() {
        Map<String, Row> rows = new LinkedHashMap<>();
        ROWS.forEach(r -> rows.put(r.key(), r));
        return rows;
    }

    /** The routes the dispatch context serves, read from its own handler mapping. */
    private static ApiRouteTable liveRoutes() {
        return ApiRouteTable.from(context.getBean(RequestMappingHandlerMapping.class));
    }

    private static void assertCell(int expected, MvcResult result, String cell) throws Exception {
        int status = result.getResponse().getStatus();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(label(expected), label(status), cell + " answered " + label(status) + ": " + body);
        if (expected != REACHED) {
            String type = result.getResponse().getContentType();
            assertTrue(type != null && type.startsWith("application/problem+json"),
                    cell + ": a refusal under /api is problem+json, was " + type + ": " + body);
        }
    }

    // ------------------------------------------------------------------ criterion 1: every route has a row

    @Test
    void everyRouteHasExactlyOneRowAndEveryRowNamesALiveRoute() {
        Set<String> live = new TreeSet<>();
        liveRoutes().all().forEach(r -> live.add(r.key()));
        Set<String> real = new TreeSet<>();
        ApiRouteTables.real().all().forEach(r -> real.add(r.key()));
        assertEquals(real, live, "the matrix dispatches to a different route table than ApiRouteTables.real()");

        Set<String> rows = new LinkedHashSet<>();
        List<String> duplicated = new ArrayList<>();
        ROWS.forEach(r -> {
            if (!rows.add(r.key())) {
                duplicated.add(r.key());
            }
        });
        Set<String> missing = new TreeSet<>(live);
        missing.removeAll(rows);
        Set<String> stale = new TreeSet<>(rows);
        stale.removeAll(live);
        assertEquals(List.of(), duplicated, "routes with two rows");
        assertEquals(Set.of(), missing, "routes with no row in the authorization matrix");
        assertEquals(Set.of(), stale, "rows naming no live route");
    }

    /**
     * Site facts and the caller's profile are asked exactly as {@code GET /v1/me}
     * is: the same role, global permission, weblog permission and flags, so a
     * later change to either side surfaces here.
     */
    @Test
    void metaAndProfileRowsEqualTheMeRow() {
        Row me = ROWS.stream().filter(r -> r.key().equals("GET /v1/me")).findFirst().orElseThrow();
        for (String key : List.of("GET /v1/meta", "GET /v1/me/profile", "GET /v1/me/weblogs")) {
            Row row = ROWS.stream().filter(r -> r.key().equals(key)).findFirst().orElseThrow();
            assertEquals(new Row(key, me.role(), me.global(), me.weblog(), me.flags()), row, key);
        }
    }

    /** The members list is asked exactly as the traffic read is: the weblog's admin, any token role. */
    @Test
    void membersRowEqualsTheTrafficRow() {
        Row traffic = ROWS.stream().filter(r -> r.key().equals("GET /v1/weblogs/{handle}/traffic"))
                .findFirst().orElseThrow();
        String key = "GET /v1/weblogs/{handle}/members";
        Row row = ROWS.stream().filter(r -> r.key().equals(key)).findFirst().orElseThrow();
        assertEquals(new Row(key, traffic.role(), traffic.global(), traffic.weblog(), traffic.flags()), row, key);
    }

    /** A crop is a media write: asked exactly as the media patch is. */
    @Test
    void cropRowEqualsTheMediaPatchRow() {
        Row patch = ROWS.stream().filter(r -> r.key().equals("PATCH /v1/weblogs/{handle}/media/{id}"))
                .findFirst().orElseThrow();
        String key = "POST /v1/weblogs/{handle}/media/{id}/crop";
        Row row = ROWS.stream().filter(r -> r.key().equals(key)).findFirst().orElseThrow();
        assertEquals(new Row(key, patch.role(), patch.global(), patch.weblog(), patch.flags()), row, key);
    }

    /** Replacing a file's content is a media write: asked exactly as the media patch is. */
    @Test
    void replaceRowEqualsTheMediaPatchRow() {
        Row patch = ROWS.stream().filter(r -> r.key().equals("PATCH /v1/weblogs/{handle}/media/{id}"))
                .findFirst().orElseThrow();
        String key = "PUT /v1/weblogs/{handle}/media/{id}/content";
        Row row = ROWS.stream().filter(r -> r.key().equals(key)).findFirst().orElseThrow();
        assertEquals(new Row(key, patch.role(), patch.global(), patch.weblog(), patch.flags()), row, key);
    }

    /** The site-wide traffic read is asked exactly as the user list is: a site admin, an ADMIN token, no weblog. */
    @Test
    void siteTrafficRowEqualsTheUsersRow() {
        Row users = ROWS.stream().filter(r -> r.key().equals("GET /v1/admin/users")).findFirst().orElseThrow();
        String key = "GET /v1/admin/traffic";
        Row row = ROWS.stream().filter(r -> r.key().equals(key)).findFirst().orElseThrow();
        assertEquals(new Row(key, users.role(), users.global(), users.weblog(), users.flags()), row, key);
    }

    /**
     * The business profiles (spec 2026-11-20-api-gap-resources-design, Task 5, criterion 5): the
     * admin reads are asked as the user list, the writes as the user create and patch, and the
     * weblog's picker as the weblog's settings read.
     */
    @Test
    void businessRowsEqualTheirReferenceRows() {
        Map<String, String> references = Map.of(
                "GET /v1/admin/businesses", "GET /v1/admin/users",
                "GET /v1/admin/businesses/{id}", "GET /v1/admin/users",
                "POST /v1/admin/businesses", "POST /v1/admin/users",
                "PATCH /v1/admin/businesses/{id}", "PATCH /v1/admin/users/{userName}",
                "DELETE /v1/admin/businesses/{id}", "PATCH /v1/admin/users/{userName}",
                "GET /v1/weblogs/{handle}/businesses", "PATCH /v1/weblogs/{handle}");
        references.forEach((key, reference) -> {
            Row ref = ROWS.stream().filter(r -> r.key().equals(reference)).findFirst().orElseThrow();
            Row row = ROWS.stream().filter(r -> r.key().equals(key)).findFirst().orElseThrow();
            assertEquals(new Row(key, ref.role(), ref.global(), ref.weblog(), ref.flags()), row, key);
        });
    }

    // ------------------------------------------------------------------ criteria 2-4: the cells

    @TestFactory
    Stream<DynamicTest> everyRouteAnswersEveryCallerAsItsRowSays() {
        Map<String, Row> rows = rowsByKey();
        List<DynamicTest> cells = new ArrayList<>();
        for (ApiRoute route : liveRoutes().all()) {
            Row row = rows.get(route.key());
            if (row == null) {
                cells.add(DynamicTest.dynamicTest(route.key() + " | no row",
                        () -> fail(route.key() + " has no row in ApiAuthorizationMatrixTest.ROWS")));
                continue;
            }
            for (Who who : CALLERS) {
                int expected = expected(row, who);
                String cell = route.key() + " | " + who + " | expect " + label(expected);
                cells.add(DynamicTest.dynamicTest(cell, () -> assertCell(expected, send(who, route), cell)));
            }
        }
        return cells.stream();
    }

    /** The rule is not vacuous: across the matrix every outcome occurs. */
    @Test
    void theMatrixExercisesEveryOutcome() {
        Set<Integer> outcomes = new TreeSet<>();
        ROWS.forEach(row -> CALLERS.forEach(who -> outcomes.add(expected(row, who))));
        assertEquals(new TreeSet<>(List.of(REACHED, 401, 403, 404)), outcomes);
    }

    // ------------------------------------------------------------------ criterion 5: MCP

    /** A tool call as the MCP endpoint makes it, for a token caller: one action per controller. */
    record McpSample(String tool, String action, Map<String, Object> args) { }

    private static final Map<String, Object> W = Map.of("weblog", TARGET);
    private static final Map<String, Object> W_ID = Map.of("weblog", TARGET, "id", "id-1");

    static final List<McpSample> MCP_SAMPLES = List.of(
            new McpSample("whoami", "", Map.of()),
            new McpSample("site_info", "", Map.of()),
            new McpSample("weblogs", "list", Map.of()),
            new McpSample("weblogs", "create", Map.of()),
            new McpSample("weblogs", "get", W),
            new McpSample("weblogs", "update", W),
            new McpSample("entries", "get", W_ID),
            new McpSample("entries", "create", W),
            new McpSample("entries", "restore", W_ID),
            new McpSample("categories", "list", W),
            new McpSample("categories", "create", W),
            new McpSample("media", "list", W),
            new McpSample("media", "import", W),
            new McpSample("media", "crop", W_ID),
            new McpSample("pages", "update", W_ID),
            new McpSample("redirects", "delete", W_ID),
            new McpSample("comments", "reply", W_ID),
            new McpSample("audits", "seo", W),
            new McpSample("traffic", "get", W),
            new McpSample("traffic", "site", Map.of()),
            new McpSample("weblogs", "list_members", W),
            new McpSample("businesses", "list", Map.of()),
            new McpSample("weblogs", "list_businesses", W),
            new McpSample("weblogs", "list_related_posts", W),
            new McpSample("weblogs", "list_related_blog_candidates", W),
            new McpSample("weblogs", "set_menu", W),
            new McpSample("users", "list", Map.of()),
            new McpSample("maintenance", "flush_cache", W));

    private static final List<ResolvedTool> TOOLS = McpToolCatalog.resolve(ApiRouteTables.real());

    private static ResolvedTool tool(String name) {
        return TOOLS.stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
    }

    private static ResolvedAction.Variant variant(McpSample sample) {
        return tool(sample.tool()).actions().get(sample.action()).select(sample.args());
    }

    /**
     * Every controller an MCP tool reaches has a sample, so a new controller
     * family behind a tool gains one here.
     */
    @Test
    void theMcpSamplesCoverEveryControllerBehindATool() {
        Set<String> behindTools = new TreeSet<>();
        TOOLS.forEach(t -> t.actions().values().forEach(a -> a.variants()
                .forEach(v -> behindTools.add(v.route().handler().getBeanType().getSimpleName()))));
        Set<String> sampled = new TreeSet<>();
        MCP_SAMPLES.forEach(s -> sampled.add(variant(s).route().handler().getBeanType().getSimpleName()));
        assertEquals(behindTools, sampled);
    }

    /**
     * A tool call answers exactly as its route's cell, for every token caller.
     * The dispatcher stands in for the container forward
     * ({@code InProcessApiDispatcher}): it sends the call through the same
     * chains and interceptors with the same token, as the forward runs with
     * the MCP request's security context (pinned in a real container by
     * {@code InProcessDispatchContainerTest} and {@code McpIT}).
     */
    @TestFactory
    Stream<DynamicTest> aToolCallAnswersAsItsRouteDoes() {
        Map<String, Row> rows = rowsByKey();
        List<DynamicTest> cells = new ArrayList<>();
        for (McpSample sample : MCP_SAMPLES) {
            String routeKey = variant(sample).route().key();
            for (Who who : CALLERS) {
                if (who.kind() != Kind.TOKEN) {
                    continue;
                }
                int expected = expected(rows.get(routeKey), who);
                String cell = "mcp " + sample.tool() + (sample.action().isEmpty() ? "" : "." + sample.action())
                        + " -> " + routeKey + " | " + who + " | expect " + label(expected);
                cells.add(DynamicTest.dynamicTest(cell, () -> assertToolCell(expected, callTool(who, sample), cell)));
            }
        }
        return cells.stream();
    }

    private static CallToolResult callTool(Who who, McpSample sample) {
        Map<String, Object> args = new HashMap<>(sample.args());
        if (!sample.action().isEmpty()) {
            args.put("action", sample.action());
        }
        McpToolExecutor executor = new McpToolExecutor((mcpRequest, call) -> dispatch(who, call));
        return executor.call(new MockHttpServletRequest("POST", "/api/mcp"), tool(sample.tool()), args);
    }

    private static ApiReply dispatch(Who who, ApiCall call) {
        StringBuilder query = new StringBuilder();
        call.query().forEach((name, values) -> values.forEach(value -> query.append(query.isEmpty() ? '?' : '&')
                .append(UriUtils.encode(name, StandardCharsets.UTF_8)).append('=')
                .append(UriUtils.encode(value, StandardCharsets.UTF_8))));
        try {
            MvcResult result = send(who, call.method(), call.path(), query.toString(), call.jsonBody(),
                    MediaType.APPLICATION_JSON_VALUE);
            return new ApiReply(result.getResponse().getStatus(), result.getResponse().getContentType(),
                    result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void assertToolCell(int expected, CallToolResult result, String cell) {
        String text = ((TextContent) result.content().get(0)).text();
        if (expected == REACHED) {
            assertFalse(result.isError(), cell + ": " + text);
            assertEquals(REACHED_BODY, text, cell);
            return;
        }
        assertTrue(result.isError(), cell + ": " + text);
        assertEquals(expected, JSON.readTree(text).path("status").asInt(), cell + ": " + text);
    }

    /**
     * The endpoint itself admits tokens only: no credential and a password are
     * the chain's 401 (the password one saying where a password is accepted).
     * A token passes the chain and the real {@link McpEndpointServlet}'s own
     * token-only check behind it, and reaches the transport (a stand-in that
     * answers {@value #REACHED}), as the container serves the endpoint.
     * {@code McpEndpointServletTest} pins the servlet's refusal of a non-token
     * caller, which the chain never lets through.
     */
    @TestFactory
    Stream<DynamicTest> theMcpEndpointAdmitsTokensOnly() {
        return CALLERS.stream().map(who -> {
            int expected = who.kind() == Kind.TOKEN ? REACHED : 401;
            String cell = "POST /api/mcp | " + who + " | expect " + label(expected);
            return DynamicTest.dynamicTest(cell, () -> {
                MvcResult result = send(who, "POST", "/mcp", "", "{}", MediaType.APPLICATION_JSON_VALUE);
                String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
                assertEquals(label(expected), label(result.getResponse().getStatus()), cell + ": " + body);
                if (expected == REACHED) {
                    assertEquals(REACHED_BODY, body, cell);
                }
                if (who.kind() == Kind.PASSWORD) {
                    assertEquals(ApiAuthenticationEntryPoint.PASSWORD_REFUSED_DETAIL,
                            JSON.readTree(body).path("detail").asString(), cell);
                }
            });
        });
    }
}
