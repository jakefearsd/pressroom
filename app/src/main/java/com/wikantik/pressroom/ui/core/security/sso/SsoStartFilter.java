package com.wikantik.pressroom.ui.core.security.sso;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.Locale;
import java.util.function.Supplier;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import com.wikantik.pressroom.business.WebloggerProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * {@code GET /pressroom-ui/sso/start?return=<path>}: the first step of reader sign-in.
 *
 * <p>A security-chain filter rather than a controller: {@code DispatcherServlet}
 * maps {@code *.rol} only, so it would never see this path. Spring's own
 * authorization endpoint, which this redirects to, is a filter for the same
 * reason.
 *
 * <p>It checks that sign-in can complete before anything else happens. With
 * no Absolute URL there is no callback the provider would accept, and with no
 * client registration there is no provider; either answers
 * {@code ?sso=unavailable} and redirects to no provider. Only then does it
 * store the sanitised return path in the session and hand over to
 * {@link SsoPaths#AUTHORIZE_BASE}.
 *
 * <p><b>A sign-in starts on the Absolute URL's host.</b> The return path and
 * Spring's authorization request live in the session of the host the browser
 * used, and the provider always sends the browser back to the Absolute URL's
 * host. Started on any other ({@code http://blog-host.lan:8080} for
 * {@code https://blog.wikantik.com}), the callback would find a session holding
 * neither, and the sign-in could never complete. So when the request's scheme,
 * host or port is not the Absolute URL's (a default port is the same as none),
 * this redirects to {@code <Absolute URL>/pressroom-ui/sso/start?return=<the
 * sanitised return>} before touching the session, and the start runs again
 * there. The request's scheme, host and port are what the trusted proxy
 * reported ({@code server.forward-headers-strategy=native}: Tomcat's
 * RemoteIpValve reads {@code X-Forwarded-Proto}, the host is the passed-through
 * {@code Host}); behind a proxy
 * that does not send {@code X-Forwarded-Proto}, the public host looks like
 * another host to itself. An Absolute URL with no scheme or host cannot be
 * compared, and answers unavailable.
 *
 * <p>{@code via=staff} goes to the staff realm instead, and leaves an {@link SsoCeremony} in the
 * session for {@link SsoCeremonyFilter}: an unlock for a session limited to a reader's rights
 * ({@link SessionRights}), otherwise a staff sign-in. A session with nothing to gain there goes straight
 * to its return path. It moves to the Absolute URL's host first, as above.
 *
 * <p>Every request this filter answers ends inside the security chain, so it
 * releases the persistence session itself; see {@link PersistenceSession}.
 */
public class SsoStartFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger("pressroom.sso");

    private final Supplier<String> absoluteUrl;
    private final ClientRegistrationRepository registrations;
    private final WebloggerProvider webloggerProvider;
    private final SessionRights rights;
    private final boolean staffOn;

    /** The public sign-in alone. */
    public SsoStartFilter(Supplier<String> absoluteUrl, ClientRegistrationRepository registrations,
            WebloggerProvider webloggerProvider) {
        this(absoluteUrl, registrations, webloggerProvider,
                new SessionRights(webloggerProvider, Clock.systemUTC()), false);
    }

    /**
     * @param absoluteUrl       the configured Absolute URL, read per sign-in (never the request's host)
     * @param registrations     the providers' registrations; resolving one may fetch discovery
     * @param webloggerProvider answers "is the tier up?" for the release on the way out
     * @param rights            tells an unlock from a staff sign-in: this runs before {@link SessionRightsFilter}
     * @param staffOn           whether {@code via=staff} is answered; off, it is passed on (a 404)
     */
    public SsoStartFilter(Supplier<String> absoluteUrl, ClientRegistrationRepository registrations,
            WebloggerProvider webloggerProvider, SessionRights rights, boolean staffOn) {
        this.absoluteUrl = absoluteUrl;
        this.registrations = registrations;
        this.webloggerProvider = webloggerProvider;
        this.rights = rights;
        this.staffOn = staffOn;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"GET".equals(request.getMethod())
                || !SsoPaths.START.equals(SsoPaths.pathWithinApplication(request));
    }

    @Override
    @SuppressFBWarnings(
            value = "UNVALIDATED_REDIRECT",
            justification = "Each target is the authorization path under the context path, the return path that "
                    + "ReturnPaths.sanitize has confined to a path under the context, or "
                    + "(notHere) the login page, the locked page or the configured Absolute URL's own start path, carrying "
                    + "a return path that ReturnPaths.sanitize has confined and URLEncoder has encoded.")
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean staff = SsoPaths.VIA_STAFF.equals(request.getParameter(SsoPaths.VIA));
        if (staff && !staffOn) {
            chain.doFilter(request, response);
            return;
        }
        String contextPath = request.getContextPath();
        try {
            String returnPath = ReturnPaths.sanitize(request.getParameter("return"), contextPath);
            SsoCeremony ceremony = staff ? staffCeremony(request, returnPath) : null;
            if (staff && ceremony == null) {
                response.sendRedirect(returnPath);
                return;
            }
            String elsewhere = notHere(request, returnPath, ceremony);
            if (elsewhere != null) {
                response.sendRedirect(elsewhere);
                return;
            }
            HttpSession session = request.getSession();
            if (staff) {
                session.setAttribute(SsoCeremony.SESSION_ATTRIBUTE, ceremony);
            } else {
                // An abandoned ceremony must not claim the public callback that follows.
                session.removeAttribute(SsoCeremony.SESSION_ATTRIBUTE);
                session.setAttribute(ReturnPaths.SESSION_ATTRIBUTE, returnPath);
            }
            response.sendRedirect(contextPath + SsoPaths.AUTHORIZE_BASE + "/" + registrationId(ceremony));
        } finally {
            PersistenceSession.release(webloggerProvider);
        }
    }

    /**
     * An unlock for a session limited to a reader's rights; a sign-in of its own when nobody is signed in,
     * or a reader who asked for it. Null for a session the staff realm has nothing to add to, one unlocked
     * already or signed in by password: a sign-in there would replace the session's own, and with it the
     * CSRF token its other tabs hold.
     */
    private SsoCeremony staffCeremony(HttpServletRequest request, String returnPath) {
        HttpSession session = request.getSession(false);
        Authentication now = rights.effectiveUnreleased(
                SecurityContextHolder.getContext().getAuthentication(), session);
        if (SessionRights.isLimited(now)) {
            return new SsoCeremony(SsoCeremony.Kind.UNLOCK, now.getName(), returnPath);
        }
        boolean nothingToGain = now != null
                && (!(now instanceof OAuth2AuthenticationToken) || rights.isUnlocked(now.getName(), session));
        return nothingToGain ? null : new SsoCeremony(SsoCeremony.Kind.STAFF_SIGN_IN, null, returnPath);
    }

    private static String registrationId(SsoCeremony ceremony) {
        return ceremony == null ? SsoSettings.PUBLIC_ID : SsoSettings.STAFF_ID;
    }

    /**
     * @param ceremony what the start is for; null for an ordinary public sign-in
     * @return where to send the browser instead of the provider -- the login page
     *         (for an unlock, the page that explains) when sign-in cannot complete, or this start on the Absolute URL's
     *         host -- or null to go ahead. A check that throws has not passed: it
     *         answers unavailable too.
     */
    private String notHere(HttpServletRequest request, String returnPath, SsoCeremony ceremony) {
        String contextPath = request.getContextPath();
        try {
            String absolute = absoluteUrl.get();
            if (absolute == null || absolute.isBlank()) {
                return unavailable(contextPath, ceremony, "absolute_url_unset");
            }
            URI canonical = URI.create(absolute.trim());
            if (canonical.getScheme() == null || canonical.getHost() == null) {
                return unavailable(contextPath, ceremony, "absolute_url_invalid");
            }
            if (!isSameOrigin(request, canonical)) {
                return SsoPaths.onAbsoluteUrl(absolute, SsoPaths.START)
                        + "?return=" + SsoPaths.encoded(returnPath)
                        + (ceremony == null ? "" : "&" + SsoPaths.VIA + "=" + SsoPaths.VIA_STAFF);
            }
            if (registrations.findByRegistrationId(registrationId(ceremony)) == null) {
                return unavailable(contextPath, ceremony, "registration_unresolved");
            }
            return null;
        } catch (RuntimeException ex) {
            // The class name only: the message could carry configuration or provider text.
            return unavailable(contextPath, ceremony, ex.getClass().getSimpleName());
        }
    }

    private static String unavailable(String contextPath, SsoCeremony ceremony, String reason) {
        log.warn("{} sign-in refused or failed: {} ({})", ceremony == null ? "Reader" : "Staff",
                SsoPaths.ERROR_UNAVAILABLE, reason);
        if (ceremony != null && ceremony.kind() == SsoCeremony.Kind.UNLOCK) {
            return SsoPaths.locked(contextPath, SsoPaths.ERROR_UNAVAILABLE, ceremony.returnPath());
        }
        return SsoPaths.loginError(contextPath, SsoPaths.ERROR_UNAVAILABLE);
    }

    /** @return true when the request's scheme, host and port are the Absolute URL's */
    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Compares the request's scheme and host with the configured Absolute URL, "
                    + "whose host java.net.URI parses only when ASCII. The request's values come through "
                    + "Tomcat, which decodes headers as ISO-8859-1, and no character in U+0080 to U+00FF "
                    + "equalsIgnoreCase-matches an ASCII one (checked over the whole range on 2026-10-12).")
    private static boolean isSameOrigin(HttpServletRequest request, URI canonical) {
        String scheme = canonical.getScheme().toLowerCase(Locale.ROOT);
        return scheme.equalsIgnoreCase(request.getScheme())
                && canonical.getHost().equalsIgnoreCase(request.getServerName())
                && portOrDefault(scheme, canonical.getPort()) == portOrDefault(scheme, request.getServerPort());
    }

    /** @return {@code port}, or the scheme's default when there is none (80 for http, 443 for https) */
    private static int portOrDefault(String scheme, int port) {
        if (port > 0) {
            return port;
        }
        return "https".equals(scheme) ? 443 : 80;
    }
}
