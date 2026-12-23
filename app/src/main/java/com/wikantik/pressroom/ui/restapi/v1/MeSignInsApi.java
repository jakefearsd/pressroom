package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.ui.controllers.ActionRequest;
import com.wikantik.pressroom.ui.core.security.sso.ReaderSignInRefused;
import com.wikantik.pressroom.ui.core.security.sso.SsoConnections;
import com.wikantik.pressroom.ui.core.security.sso.SsoConnections.Kind;
import com.wikantik.pressroom.ui.restapi.ApiException;
import com.wikantik.pressroom.ui.restapi.ProblemCode;
import com.wikantik.pressroom.ui.restapi.auth.SessionOnly;
import com.wikantik.pressroom.ui.restapi.dto.MetaDtos;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.wikantik.pressroom.ui.restapi.FieldErrors;
import java.util.Optional;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The provider sign-in a password account may use besides its password, for the Profile screen. Connecting
 * goes on at {@code /pressroom-ui/sso/start?connect=1}, since it leaves for the provider.
 *
 * <p>Each method asks for itself that this session signed in with the password ({@link SsoConnections#isPasswordSession}):
 * {@link SessionOnly} lets a remembered session and a provider's through as well.
 */
@Tag(name = "Connected sign-ins", description = "The provider sign-in the caller may use besides their password "
        + "(session only: the admin app, never a token).")
@RestController
@RequestMapping("/v1/me/sign-ins")
@SessionOnly
public class MeSignInsApi {

    private final SsoConnections connections;

    /** @param connections what may be connected, and how it is disconnected */
    public MeSignInsApi(SsoConnections connections) {
        this.connections = connections;
    }

    /** Any other session is told there is nothing to connect, rather than refused: its Profile loads as well. */
    @Operation(operationId = "meSignInsGet", summary = "The sign-in the caller may connect to their account "
            + "(session only).")
    @GetMapping
    public MetaDtos.SignInsView get(HttpServletRequest request) throws WebloggerException {
        User user = requireUser(request);
        Optional<Kind> offered = signedInWithPassword() ? connections.offer(user) : Optional.empty();
        if (offered.isEmpty()) {
            return new MetaDtos.SignInsView(null, null, false, false, false);
        }
        Kind kind = offered.get();
        return new MetaDtos.SignInsView(kind.wireName(), connections.label(kind), connections.isConnected(user, kind),
                connections.disconnectsStaff(user, kind), connections.disconnectsPublic(user, kind));
    }

    /**
     * What Profile's button calls before it goes to the start, which does nothing without this. A POST, so the
     * CSRF token proves that Profile asked. Nothing that identifies it is returned: it is this session's.
     */
    @Operation(operationId = "meSignInsConnect", summary = "Allow this session to start connecting the offered "
            + "sign-in, once and within minutes (session only).")
    @ApiResponse(responseCode = "204", description = "Done; no body. Go to /pressroom-ui/sso/start?connect=1 next.")
    @PostMapping
    public ResponseEntity<Void> connect(HttpServletRequest request,
            @RequestBody(required = false) MetaDtos.SignInConnect body) throws WebloggerException {
        User user = requireUser(request);
        if (!signedInWithPassword()) {
            throw ApiException.problem(ProblemCode.SIGN_IN_PASSWORD_REQUIRED);
        }
        // Connecting outlasts this session and every change of the password, so the session alone is not enough.
        if (!CurrentPassword.matches(request, user, body == null ? null : body.currentPassword())) {
            FieldErrors errors = new FieldErrors();
            errors.add("currentPassword", ProblemCode.PROFILE_CURRENT_PASSWORD_WRONG);
            errors.throwIfAny();
        }
        if (!connections.permit(user, request.getSession(false))) {
            throw ApiException.problem(ProblemCode.SIGN_IN_NOT_FOUND);
        }
        return ResponseEntity.noContent().build();
    }

    /** Disconnecting one the account does not have changes nothing and is a 204 as well. */
    @Operation(operationId = "meSignInsDelete", summary = "Disconnect a sign-in from the caller's account "
            + "(session only).")
    @ApiResponse(responseCode = "204", description = "Done; no body.")
    @DeleteMapping("/{kind}")
    public ResponseEntity<Void> delete(HttpServletRequest request, @PathVariable("kind") String kind)
            throws WebloggerException {
        User user = requireUser(request);
        if (!signedInWithPassword()) {
            throw ApiException.problem(ProblemCode.SIGN_IN_PASSWORD_REQUIRED);
        }
        Kind named = Kind.named(kind).filter(connections::isConfigured)
                .orElseThrow(() -> ApiException.problem(ProblemCode.SIGN_IN_NOT_FOUND));
        try {
            connections.disconnect(user, named);
        } catch (ReaderSignInRefused e) {
            throw ApiException.problem(ProblemCode.SIGN_IN_PASSWORD_REQUIRED, e);
        }
        return ResponseEntity.noContent().build();
    }

    private static boolean signedInWithPassword() {
        return SsoConnections.isPasswordSession(SecurityContextHolder.getContext().getAuthentication());
    }

    private static User requireUser(HttpServletRequest request) {
        User user = ActionRequest.userOf(request);
        if (user == null) {
            throw ApiException.authenticationRequired();
        }
        return user;
    }
}
