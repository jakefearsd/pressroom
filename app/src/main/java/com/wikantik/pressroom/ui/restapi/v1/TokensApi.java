package com.wikantik.pressroom.ui.restapi.v1;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.ApiTokenManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.ApiToken;
import com.wikantik.pressroom.pojos.GlobalPermission;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.ui.controllers.AdminLog;
import com.wikantik.pressroom.ui.controllers.TokenPins;
import com.wikantik.pressroom.ui.restapi.ApiException;
import com.wikantik.pressroom.ui.restapi.ColumnLimits;
import com.wikantik.pressroom.ui.restapi.ProblemCode;
import com.wikantik.pressroom.ui.restapi.auth.Caller;
import com.wikantik.pressroom.ui.restapi.dto.TokenDtos;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Issues and manages the automation API's own long-lived credentials.
 *
 * <p>Minting is Basic-auth-only. HTTP Basic authenticates only this resource
 * ({@code SecurityConfig.apiTokenResourceSecurityFilterChain}); a Bearer
 * caller still authenticates on that chain and is refused here, where the
 * mechanism can be read -- see {@code
 * TokensApiTest#aBearerAuthenticatedCallerCannotMintAToken} for the test that
 * would catch a regression.
 *
 * <p>{@code weblogger} is injected {@code @Lazy}, the same discipline every
 * other business-bean dependency in this codebase follows (see
 * {@code WebloggerBeanConfig} and {@code BaseApiController}): the manager
 * chain behind {@link Weblogger} is only safe to construct after {@code
 * WebloggerStartup.prepare()} has run, which happens on first request, not
 * during Spring context refresh. An eager constructor parameter here once
 * forced {@code DatabaseProvider} to instantiate during bean-graph wiring --
 * before {@code prepare()} had ever run -- which failed the whole
 * application context and meant the WAR never started at all;
 * {@code ApiIT} (a real-servlet-container test, the only layer that boots
 * the packaged WAR at all) is what caught it, since a MockMvc unit test
 * builds this controller with {@code new TokensApi(...)} and never goes
 * through Spring's bean graph in the first place.
 *
 * <p>{@link #issue} and {@link #revoke} each call {@code weblogger.flush()}
 * after their write, the same as every other write endpoint in {@code
 * ui.restapi.v1} ({@code CategoriesApi}, {@code PagesApi}, {@code
 * EntriesWriteApi}, {@code MediaApi}, {@code AdminApi}, {@code WeblogsApi}).
 * A JPA write here only begins a transaction ({@code
 * JPAPersistenceStrategy}'s {@code beginTransactionIfNeeded}); nothing
 * commits it automatically, and {@code PersistenceSessionFilter}'s
 * end-of-request {@code release()} rolls back whatever is still open rather
 * than committing it. Both methods here were missing the call: a token
 * mint returned 201 with a real-looking secret that had already been rolled
 * back by the time the response reached the caller, and a revoke answered
 * 204 while leaving the token fully usable. {@code ApiIT
 * .aTokenMintedThroughTheApiWorksOnASubsequentCall} is the end-to-end test
 * that caught the mint half -- a token minted through Basic auth immediately
 * failed to authenticate as a Bearer token on the very next request, which a
 * MockMvc test cannot see because it never runs a real transaction boundary
 * at all.
 */
@Tag(name = "Tokens", description = "Minting, listing and revoking the caller's own API tokens, with a password (HTTP "
        + "Basic).")
@RestController
@RequestMapping("/v1/tokens")
public class TokensApi {

    private final Weblogger weblogger;

    public TokensApi(@Lazy Weblogger weblogger) {
        this.weblogger = weblogger;
    }

    @Operation(operationId = "tokensIssue")
    @ApiResponse(responseCode = "201", description = "Created.")
    @PostMapping("")
    public ResponseEntity<TokenDtos.IssuedToken> issue(@RequestBody TokenDtos.IssueRequest request)
            throws WebloggerException {
        // A token cannot be used to mint another token: that would turn any
        // leaked token into a permanent one, with a scope the thief picks.
        requireCredentialCaller(ProblemCode.TOKEN_MINT_REFUSED);

        ApiToken.Role role = parseRole(request.role());
        // pressroom_api_token.label is VARCHAR(255) NOT NULL (V026) and
        // issueToken copies it straight through -- parseRole above already
        // degrades a missing role to a 400; label never got the equivalent,
        // so a mint with no label reached the manager and died on the
        // constraint, an opaque 500 on the bootstrap endpoint (how every
        // token, including the very first one, comes into existence).
        requireLabel(request.label());
        ColumnLimits.requireMaxLength("label", request.label(), ColumnLimits.TOKEN_LABEL);
        ColumnLimits.requireMaxLength("weblog", request.weblog(), ColumnLimits.TOKEN_WEBLOG);
        User user = requireUser();
        requirePinnable(user, request.weblog());
        Timestamp expiresAt = requireFuture(request.expiresAt());

        ApiTokenManager.Issued issued = weblogger.getApiTokenManager()
                .issueToken(user, request.label(), request.weblog(), role, expiresAt);
        weblogger.flush();
        AdminLog.record("token.minted", user, AdminLog.tokenDetails(issued.token()));

        TokenDtos.TokenView view = TokenDtos.toView(issued.token());
        return ResponseEntity.status(HttpStatus.CREATED).body(new TokenDtos.IssuedToken(issued.rawToken(), view));
    }

    @Operation(operationId = "tokensList")
    @GetMapping("")
    public List<TokenDtos.TokenView> list() throws WebloggerException {
        // The whole /v1/tokens resource is Basic-only, the same as issue():
        // a leaked, merely-POST-scoped token must not be able to enumerate
        // every token its owner holds.
        requireCredentialCaller(ProblemCode.TOKEN_MANAGEMENT_NEEDS_PASSWORD);
        User user = requireUser();
        return weblogger.getApiTokenManager().getTokens(user).stream()
                .map(TokenDtos::toView)
                .toList();
    }

    @Operation(operationId = "tokensRevoke")
    @ApiResponse(responseCode = "204", description = "Done; no body.")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> revoke(@PathVariable("id") String id) throws WebloggerException {
        // Same as list(): a leaked token must not be able to revoke any of
        // its owner's other tokens, including an ADMIN one.
        requireCredentialCaller(ProblemCode.TOKEN_MANAGEMENT_NEEDS_PASSWORD);
        User user = requireUser();
        // Read first: the log line names the token as the UI's does. A token that is
        // not the caller's is refused below and never logged.
        ApiToken described = weblogger.getApiTokenManager().getToken(id);
        boolean revoked = weblogger.getApiTokenManager().revoke(user, id);
        if (!revoked) {
            // Not 403: that would confirm the id exists and let one user
            // enumerate another's tokens.
            throw ApiException.problem(ProblemCode.TOKEN_NOT_FOUND);
        }
        weblogger.flush();
        AdminLog.record("token.revoked", user, described == null ? "id=" + id : AdminLog.tokenDetails(described));
        return ResponseEntity.noContent().build();
    }

    /**
     * Spec 2026-10-13, section 3: a pin names a weblog the caller is a member
     * of, or any existing weblog for a site admin -- the rule the token form
     * applies, from {@link TokenPins}.
     */
    private void requirePinnable(User user, String weblog) throws WebloggerException {
        if (!TokenPins.allows(weblogger, user, weblog)) {
            throw ApiException.problemOnField("weblog", ProblemCode.TOKEN_WEBLOG_NOT_MEMBER, weblog);
        }
    }

    /** Null for a token that never expires; a 400 on expiresAt when it is not in the future. */
    private static Timestamp requireFuture(Instant expiresAt) {
        if (expiresAt == null) {
            return null;
        }
        ProblemCode refusal = expiryRefusalCode(expiresAt);
        if (refusal != null) {
            throw ApiException.problemOnField("expiresAt", refusal);
        }
        return Timestamp.from(expiresAt);
    }

    /**
     * Why {@code expiresAt} is refused, or null: it must be in the future, and in a year the database and
     * {@link Timestamp} can hold (the ISO parser reads years of nine digits, which overflowed as a 500).
     */
    static ProblemCode expiryRefusalCode(Instant expiresAt) {
        if (!expiresAt.isAfter(Instant.now())) {
            return ProblemCode.TOKEN_EXPIRY_NOT_IN_FUTURE;
        }
        if (expiresAt.isAfter(LATEST_EXPIRY)) {
            return ProblemCode.TOKEN_EXPIRY_TOO_FAR;
        }
        return null;
    }

    /** The last instant of the year 9999. */
    private static final Instant LATEST_EXPIRY = Instant.parse("9999-12-31T23:59:59Z");

    private static void requireLabel(String label) {
        if (label == null || label.isBlank()) {
            throw ApiException.problemOnField("label", ProblemCode.FIELD_REQUIRED, "label");
        }
    }

    private static ApiToken.Role parseRole(String role) {
        try {
            return ApiToken.Role.valueOf(role.toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            throw ApiException.problemOnField("role", ProblemCode.TOKEN_ROLE_UNKNOWN, e, String.valueOf(role));
        }
    }

    private User requireUser() throws WebloggerException {
        User user = currentUser();
        if (user == null) {
            throw ApiException.authenticationRequired();
        }
        // A reader (SSO sign-in) holds no global login action: it may not use
        // the API, and so may not mint, list or revoke tokens.
        if (!weblogger.getUserManager().checkPermission(
                new GlobalPermission(List.of(GlobalPermission.LOGIN)), user)) {
            throw ApiException.problem(ProblemCode.AUTH_API_NOT_ALLOWED);
        }
        return user;
    }

    private User currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return null;
        }
        Object principal = auth.getPrincipal();
        String userName = null;
        if (principal instanceof UserDetails userDetails) {
            userName = userDetails.getUsername();
        } else if (principal instanceof String s && !"anonymousUser".equals(s)) {
            userName = s;
        }
        if (userName == null) {
            return null;
        }
        try {
            return weblogger.getUserManager().getUserByUserName(userName);
        } catch (WebloggerException e) {
            return null;
        }
    }

    /**
     * No token may manage tokens: a TOKEN caller is refused with {@code
     * tokenRefusal}. A PASSWORD caller (Basic) and a SESSION caller (the admin
     * UI's login, which cannot reach /api today) are allowed. Fail closed: a
     * caller nobody authenticated, or one authenticated by a mechanism
     * {@link Caller} does not recognise, is a 401 and never reaches the user
     * lookup.
     */
    private static void requireCredentialCaller(ProblemCode tokenRefusal) {
        switch (Caller.current().kind()) {
            case TOKEN -> throw ApiException.problem(tokenRefusal);
            case ANONYMOUS, UNRECOGNISED -> throw ApiException.authenticationRequired();
            case PASSWORD, SESSION -> { }
        }
    }
}
