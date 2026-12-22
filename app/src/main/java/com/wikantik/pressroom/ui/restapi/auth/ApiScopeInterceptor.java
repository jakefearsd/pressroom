package com.wikantik.pressroom.ui.restapi.auth;

import com.wikantik.pressroom.ui.controllers.ActionRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import com.wikantik.pressroom.pojos.ApiToken;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.restapi.ApiException;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.ui.restapi.ApiProblemWriter;
import com.wikantik.pressroom.ui.restapi.ProblemCode;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import tools.jackson.databind.ObjectMapper;

/**
 * Applies the token's ceiling on top of the permission checks
 * PressroomHandlerInterceptor already performs.
 *
 * <p>This narrows; it never grants. A request that passes here still has to
 * satisfy the caller's real GlobalPermission/WeblogPermission.
 *
 * <p><b>Must be registered (see {@code WebMvcConfig}) AFTER
 * PressroomHandlerInterceptor.</b> The weblog-scope check below reads
 * {@code request.getAttribute("actionWeblog")} -- the SAME weblog
 * PressroomHandlerInterceptor resolved and will enforce permissions against --
 * rather than re-deriving its own answer from the {@code {handle}} URI
 * template variable. Comparing against the path directly would let a
 * request whose {@code weblog} query parameter names a DIFFERENT weblog
 * than its path segment pass the ceiling check while the permission check
 * (and the business logic behind it) acts on the query-parameter weblog
 * instead: the ceiling and the enforcement would be looking at two
 * different targets, and a token scoped to weblog B could act on weblog A
 * by naming B in the path and A in {@code ?weblog=}.
 * {@code ApiScopeInterceptorDispatchTest} dispatches real requests through
 * the real {@code WebMvcConfig} registration and pins both the ordering and
 * this exact scenario.
 *
 * <p>For an API handler PressroomHandlerInterceptor resolves that weblog from
 * the {@code {handle}} path variable only, never from {@code ?weblog=}: a
 * route with no {@code {handle}} has no action weblog, so a limited token
 * meets the default 404 below however the query string is dressed
 * ({@code WeblogParameterDispatchTest}).
 */
public class ApiScopeInterceptor implements HandlerInterceptor {

    /** The package {@code ApiExceptionHandler} advises: a refusal of its handlers is thrown to it. */
    private static final String ADVISED_PACKAGE = ApiExceptionHandler.class.getPackageName();

    /** Writes a refusal of any other handler; the problem is a plain record, so any mapper writes it alike. */
    private static final ApiProblemWriter PROBLEMS = new ApiProblemWriter(new ObjectMapper());

    /**
     * A refusal of one of Pressroom's API handlers is thrown, for {@code
     * ApiExceptionHandler} to answer. A library's handler under the API mount
     * (springdoc's OpenAPI document) is outside that advice's package, so a
     * thrown refusal escaped the dispatcher as the container's 500 HTML page;
     * it is written here instead, the same problem+json.
     */
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response,
                             Object handler) throws IOException {
        try {
            check(request, handler);
            return true;
        } catch (ApiException refused) {
            if (isAdvised(handler)) {
                throw refused;
            }
            PROBLEMS.write(request, response, refused);
            return false;
        }
    }

    private static boolean isAdvised(Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return false;
        }
        String pkg = handlerMethod.getBeanType().getPackageName();
        return pkg.equals(ADVISED_PACKAGE) || pkg.startsWith(ADVISED_PACKAGE + ".");
    }

    private static void check(HttpServletRequest request, Object handler) {
        Caller caller = Caller.current();
        ApiPrincipal principal = caller.principal();
        if (principal != null && principal.scopeWeblog() != null) {
            checkWeblogScope(request, handler, principal.scopeWeblog());
        }
        // After the pin (an unseen weblog is 404 first) and for every caller kind, not only tokens: a
        // session-only route fails closed for anything that is not a session (SA-18 rule 1).
        SessionOnlyGuard.check(caller, handler);
        if (principal == null) {
            return;
        }

        ApiToken.Role role = principal.scopeRole();
        if (isAdminScoped(handler) && role != ApiToken.Role.ADMIN) {
            throw ApiException.problem(ProblemCode.TOKEN_NOT_ADMIN_SCOPED);
        }
        if (isWrite(request) && !mayWrite(role)) {
            throw ApiException.problem(ProblemCode.TOKEN_READ_ONLY);
        }
    }

    /**
     * A scoped token is a ceiling, so a route this check cannot evaluate
     * must not silently become unlimited. If PressroomHandlerInterceptor
     * resolved a weblog, the token's scope must match it (404, not 403 -- a
     * 403 would confirm the weblog exists). If it resolved none at all --
     * the route names its resource some other way, as {@code /v1/tokens}
     * does -- the default is deny, with an explicit, narrow exception for
     * the handful of routes that must work for every token regardless of
     * scope (see {@link WeblogScopeExempt}).
     */
    private static void checkWeblogScope(HttpServletRequest request, Object handler, String scopeWeblog) {
        Weblog weblog = ActionRequest.weblogOf(request);
        if (weblog != null) {
            if (!scopeWeblog.equals(weblog.getHandle())) {
                throw ApiException.weblogNotFound();
            }
            return;
        }
        if (!isWeblogScopeExempt(handler)) {
            // A {handle} the resolver could not find keeps the answer an
            // existing weblog outside the pin gets, or the wording would tell
            // which handles exist. Only a route with no {handle} at all, decided
            // by its shape rather than by stored data, may say why.
            throw namesAWeblog(request)
                    ? ApiException.weblogNotFound()
                    : ApiException.problem(ProblemCode.TOKEN_WEBLOG_SCOPED_ROUTE, scopeWeblog);
        }
    }

    private static boolean namesAWeblog(HttpServletRequest request) {
        return request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> vars
                && vars.containsKey("handle");
    }

    /**
     * Decided from the resolved handler, never the request URI.
     * {@code getRequestURI()} is undecoded per the servlet spec while Spring
     * routes on decoded, semicolon-stripped segments, so a string match
     * (e.g. {@code startsWith("/v1/admin/")}) can be defeated by
     * {@code /v1/%61dmin/users} or {@code /v1/admin;x=1/users} while the
     * request still reaches a controller mapped at {@code /v1/admin/users}.
     */
    private static boolean isAdminScoped(Object handler) {
        return handler instanceof HandlerMethod handlerMethod
                && handlerMethod.getBeanType().isAnnotationPresent(AdminScoped.class);
    }

    private static boolean isWeblogScopeExempt(Object handler) {
        return handler instanceof HandlerMethod handlerMethod
                && handlerMethod.getMethod().isAnnotationPresent(WeblogScopeExempt.class);
    }

    /**
     * Allowlist, not denylist: only a role affirmatively known to write is
     * treated as permitted to. A denylist keyed on {@code role == READ}
     * defaults an unexpected {@code null} or a future enum value to
     * write-permitted; this defaults it to read-only instead.
     */
    private static boolean mayWrite(ApiToken.Role role) {
        return role == ApiToken.Role.POST || role == ApiToken.Role.ADMIN;
    }

    private static boolean isWrite(HttpServletRequest request) {
        String method = request.getMethod();
        // Exactly GET or HEAD: methods are case-sensitive (RFC 9110), as Spring's dispatch is.
        return !("GET".equals(method) || "HEAD".equals(method));
    }
}
