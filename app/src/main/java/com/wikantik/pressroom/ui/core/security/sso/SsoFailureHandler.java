package com.wikantik.pressroom.ui.core.security.sso;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import com.wikantik.pressroom.business.WebloggerProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;

/**
 * Sends a failed or refused sign-in to the login page with {@code ?sso=<code>}.
 *
 * <p>{@link ReaderOidcUserService#REFUSED} becomes {@code refused}, or {@code no_google_id} where a
 * second try can help. The provider has signed the browser in all the same, so the session keeps the ID
 * token for signing out, and the next attempt asks the provider who is there. Everything
 * else -- a forged or missing {@code state}, a failed code exchange, an
 * invalid ID token, the provider's own error answer, the account store
 * failing -- becomes {@code failed} (spec, Errors).
 *
 * <p>Logs one WARN line with that code and the reason (spec, Logging). The
 * reason is Pressroom's own refusal reason when the cause chain holds a
 * {@link ReaderSignInRefused} -- a fixed phrase that never carries an email --
 * and otherwise the OAuth2 error code, or the exception's class, followed by
 * its causes' class names ({@code AuthenticationServiceException<-IllegalStateException}),
 * so an account store failing mid-sign-in still shows up. Never an exception
 * message or the OAuth2 description: a message can carry an email (an SQL
 * error echoing a row), and whoever holds a valid {@code state} can set the
 * description through {@code error_description}. The error code itself
 * arrives on a URL anyone can type, so it is cut down to a short run of safe
 * characters. No throwable is passed to the logger.
 *
 * <p>Answers the request inside the security chain, so it releases the
 * persistence session; see {@link PersistenceSession}.
 */
public class SsoFailureHandler implements AuthenticationFailureHandler {

    private static final Logger log = LoggerFactory.getLogger("pressroom.sso");
    private static final int MAX_LOGGED_CODE = 64;
    /** Spring's word for a callback whose request the session does not hold. */
    private static final String NO_REQUEST = "authorization_request_not_found";
    /** Session attribute: the sign-in under way has been started over already. */
    static final String STARTED_OVER = "pressroom.sso.startedOver";

    private final WebloggerProvider webloggerProvider;

    /** @param webloggerProvider answers "is the tier up?" for the release on the way out */
    public SsoFailureHandler(WebloggerProvider webloggerProvider) {
        this.webloggerProvider = webloggerProvider;
    }

    @Override
    @SuppressFBWarnings(
            value = "UNVALIDATED_REDIRECT",
            justification = "The target is SsoPaths.loginError with one of three fixed codes, under the "
                    + "container's own context path.")
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException exception) throws IOException {
        try {
            if (exception instanceof RefusedAtHome refused) {
                HttpSession session = request.getSession();
                SsoSignOut.keep(session, SsoSettings.PUBLIC_ID, refused.idToken());
                session.setAttribute(PressroomAuthorizationRequestResolver.ASK_WHO, true);
            }
            String again = startOver(request, exception);
            if (again != null) {
                log.info("Reader sign-in overtaken by another; sent on ({})", reason(exception));
                response.sendRedirect(again);
                return;
            }
            String code = code(exception);
            log.warn("Reader sign-in refused or failed: {} ({})", code, reason(exception));
            response.sendRedirect(SsoPaths.loginError(request.getContextPath(), code));
        } finally {
            PersistenceSession.release(webloggerProvider);
        }
    }

    /**
     * What becomes of an answer to a request the session no longer holds: a second tab has made one since, or the
     * person has gone back to it. Nothing is wrong with them, so whoever is signed in goes on as they are, and anybody
     * else is asked for at the provider again, who mostly knows them by now. Never twice in a row, or two
     * tabs could overtake each other for ever; and only with a session, where that can be remembered.
     *
     * @return where to go, or null when the sign-in has failed
     */
    private static String startOver(HttpServletRequest request, AuthenticationException exception) {
        HttpSession session = request.getSession(false);
        if (session == null || request.getParameter(OAuth2ParameterNames.CODE) == null
                || !NO_REQUEST.equals(oauthErrorCode(exception))) {
            return null;
        }
        String contextPath = request.getContextPath();
        if (StoredSignIn.of(session) != null) {
            return contextPath + "/";
        }
        if (session.getAttribute(STARTED_OVER) != null) {
            // The login page is where it stops, so the next one is the person's own and a first time again.
            session.removeAttribute(STARTED_OVER);
            return null;
        }
        session.setAttribute(STARTED_OVER, true);
        return SsoPaths.publicStart(contextPath, ReturnPaths.sanitize(
                session.getAttribute(ReturnPaths.SESSION_ATTRIBUTE) instanceof String path ? path : null, contextPath));
    }

    private static String code(AuthenticationException exception) {
        if (!ReaderOidcUserService.REFUSED.equals(oauthErrorCode(exception))) {
            return SsoPaths.ERROR_FAILED;
        }
        return exception.getCause() instanceof ReaderSignInRefused refused
                && ReaderAccounts.NO_GOOGLE_ID.equals(refused.reason())
                ? SsoPaths.ERROR_NO_GOOGLE_ID : SsoPaths.ERROR_REFUSED;
    }

    /**
     * @return Pressroom's refusal reason if the cause chain carries one, otherwise the
     *         OAuth2 error code (or the exception's class) and its causes' class names
     */
    static String reason(Exception exception) {
        String oauthErrorCode = oauthErrorCode(exception);
        String head = oauthErrorCode != null ? oauthErrorCode : exception.getClass().getSimpleName();
        for (Throwable cause : CauseChain.below(exception)) {
            if (cause instanceof ReaderSignInRefused refused) {
                return head + ": " + plain(refused.reason());
            }
        }
        return head + CauseChain.causeNames(exception);
    }

    /** @return the OAuth2 error code, cut down to what a log line may hold, or null when it is no OAuth2 error */
    static String oauthErrorCode(Exception exception) {
        return exception instanceof OAuth2AuthenticationException oauth
                ? loggable(oauth.getError().getErrorCode()) : null;
    }

    /** A Pressroom refusal reason is a fixed phrase; control characters are dropped all the same. */
    private static String plain(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder plain = new StringBuilder();
        text.codePoints().filter(c -> !Character.isISOControl(c)).limit(MAX_LOGGED_CODE)
                .forEach(plain::appendCodePoint);
        return plain.toString();
    }

    /** RFC 6749 error codes are short and plain; anything else is cut down to that shape. */
    private static String loggable(String errorCode) {
        String safe = errorCode.replaceAll("[^A-Za-z0-9_.-]", "_");
        return safe.length() > MAX_LOGGED_CODE ? safe.substring(0, MAX_LOGGED_CODE) : safe;
    }
}
