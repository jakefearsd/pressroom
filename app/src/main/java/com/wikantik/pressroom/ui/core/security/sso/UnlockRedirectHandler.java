package com.wikantik.pressroom.ui.core.security.sso;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.WebloggerProvider;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;

/**
 * Turns the refusal of a limited session into the unlock: a browser opening an admin page goes to the
 * staff sign-in and comes back to that page. Asked by the UI chain, as its access-denied handler, and by
 * {@code PressroomHandlerInterceptor}. Every other refusal (a reader's, a form post, a script's request)
 * is answered as it always was.
 *
 * <p>An unlock that cannot succeed is not started: with the staff sign-in off, no staff identity on the
 * account, or a store that cannot say, the browser goes to the page that explains
 * ({@link SsoPaths#LOCKED}). That page stays where it is, so no failure can become a loop. While another page
 * of the same browser is unlocking, this one waits there instead, and looks again ({@link UnlockTurn}).
 */
public class UnlockRedirectHandler implements AccessDeniedHandler {

    private static final Logger log = LoggerFactory.getLogger("pressroom.sso");

    private final AccessDeniedHandler otherwise = new AccessDeniedHandlerImpl();
    private final StaffSignIns staff;
    private final WebloggerProvider webloggerProvider;
    private final Clock clock;

    /**
     * @param staff             whether the account can unlock
     * @param webloggerProvider answers "is the tier up?" for the release on the way out
     */
    public UnlockRedirectHandler(StaffSignIns staff, WebloggerProvider webloggerProvider) {
        this(staff, webloggerProvider, Clock.systemUTC());
    }

    /** @param clock dates an unlock's turn ({@link UnlockTurn}) */
    UnlockRedirectHandler(StaffSignIns staff, WebloggerProvider webloggerProvider, Clock clock) {
        this.staff = staff;
        this.webloggerProvider = webloggerProvider;
        this.clock = clock;
    }

    /** The UI chain's refusal. A redirect ends the request inside the chain, so it releases. */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException refusal)
            throws IOException, ServletException {
        Authentication limited = limitedVisitor(request);
        if (limited == null) {
            otherwise.handle(request, response, refusal);
            return;
        }
        try {
            send(limited, request, response);
        } finally {
            PersistenceSession.release(webloggerProvider);
        }
    }

    /**
     * A refusal inside Spring MVC, where {@code PersistenceSessionFilter} still releases.
     *
     * @return whether it was answered; false leaves the refusal to the caller
     */
    public boolean redirect(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Authentication limited = limitedVisitor(request);
        if (limited == null) {
            return false;
        }
        send(limited, request, response);
        return true;
    }

    /** The limited session's sign-in when a browser asked for a page with it, else null. */
    private static Authentication limitedVisitor(HttpServletRequest request) {
        Authentication now = SecurityContextHolder.getContext().getAuthentication();
        String accept = request.getHeader(HttpHeaders.ACCEPT);
        return SessionRights.isLimited(now) && "GET".equals(request.getMethod())
                && accept != null && accept.contains(MediaType.TEXT_HTML_VALUE) ? now : null;
    }

    @SuppressFBWarnings(
            value = "UNVALIDATED_REDIRECT",
            justification = "The target is one of two fixed paths under the context path; the requested page "
                    + "travels only as a parameter, sanitised and encoded.")
    private void send(Authentication limited, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        String contextPath = request.getContextPath();
        String query = request.getQueryString();
        String returnPath = ReturnPaths.sanitize(
                request.getRequestURI() + (query == null ? "" : "?" + query), contextPath);
        String obstacle = obstacle(limited.getName());
        HttpSession session = request.getSession(false);
        if (obstacle == null && session != null && !UnlockTurn.take(session, clock.instant(), returnPath)) {
            obstacle = SsoPaths.LOCKED_WAITING;
        }
        response.sendRedirect(obstacle == null ? SsoPaths.staffStart(contextPath, returnPath)
                : SsoPaths.locked(contextPath, obstacle, returnPath));
    }

    /** Why no unlock can succeed, as a {@link SsoPaths#LOCKED} reason, or null when one may. */
    private String obstacle(String userName) {
        if (!staff.enabled()) {
            return SsoPaths.ERROR_UNAVAILABLE;
        }
        try {
            return staff.isConnected(userName) ? null : SsoPaths.LOCKED_NOT_CONNECTED;
        } catch (WebloggerException | RuntimeException ex) {
            // Class names only, as every pressroom.sso line.
            log.warn("Could not check whether {} may unlock the admin area ({})", userName,
                    ex.getClass().getSimpleName() + CauseChain.causeNames(ex));
            return SsoPaths.ERROR_UNAVAILABLE;
        }
    }
}
