package com.wikantik.pressroom.ui.core.security.sso;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.function.Supplier;
import com.wikantik.pressroom.business.WebloggerProvider;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Spring's authorization request, with two changes: PKCE although the client is
 * confidential, and a callback built from the configured Absolute URL.
 *
 * <p>The callback is {@code <Absolute URL without trailing slashes>/pressroom-ui/sso/callback},
 * or the staff realm's own ({@link SsoPaths#STAFF_CALLBACK}),
 * never derived from the request (spec criterion 7): a visitor on
 * {@code http://blog-host.lan:8080} would otherwise send the provider a callback it
 * refuses. With no Absolute URL this resolves nothing, so no reader is ever sent
 * to the provider with a callback that cannot work.
 *
 * <p>Spring calls this on every request through the UI chain, so the Absolute
 * URL -- a database read -- is read only on the authorization endpoint itself.
 *
 * <p>The persistence session is released exactly once whichever way that read
 * ends (spec criterion 32; see {@link PersistenceSession}), and only here when
 * this resolver is what ends the request:
 * <ul>
 *   <li>a request is returned: the redirect filter answers it inside the
 *       security chain, so it is released here;</li>
 *   <li>null is returned: the redirect filter continues the chain and
 *       {@code PersistenceSessionFilter} releases;</li>
 *   <li>building the request throws: the redirect filter hands it to
 *       {@link SsoFailureHandler}, which releases.</li>
 * </ul>
 * Releasing on the last two as well would release twice, and a second release
 * is not free: it opens a fresh EntityManager only to close it.
 */
public class PressroomAuthorizationRequestResolver implements OAuth2AuthorizationRequestResolver {

    /** Marks a request made while a sign-in is being connected, which must never sign anybody in. */
    static final String CONNECTING = "pressroom.connecting";

    /** The request parameter that obliges the provider to say when the person signed in ({@code auth_time}). */
    static final String MAX_AGE = "max_age";

    /**
     * Session attribute: the next public sign-in asks the provider who is there, once. A refused one leaves the
     * browser signed in there, and would otherwise be repeated without a question ({@link SsoFailureHandler}).
     */
    static final String ASK_WHO = "pressroom.sso.ask";

    private static final String IDP_HINT = "kc_idp_hint";
    private static final String PROMPT = "prompt";

    private final OAuth2AuthorizationRequestResolver toPublic;
    private final OAuth2AuthorizationRequestResolver toStaff;
    private final boolean staffOn;
    private final RequestMatcher authorizationEndpoint = PathPatternRequestMatcher.withDefaults()
            .matcher(SsoPaths.AUTHORIZE_BASE + "/{registrationId}");
    private final Supplier<String> absoluteUrl;
    private final WebloggerProvider webloggerProvider;

    /** The public sign-in alone, with no hint. */
    public PressroomAuthorizationRequestResolver(ClientRegistrationRepository registrations,
            Supplier<String> absoluteUrl, WebloggerProvider webloggerProvider) {
        this(registrations, absoluteUrl, webloggerProvider, "", false);
    }

    /**
     * @param registrations     the providers' registrations
     * @param absoluteUrl       the configured Absolute URL, read per sign-in
     * @param webloggerProvider answers "is the tier up?" for the release when this ends the request
     * @param publicHint        the public sign-in's {@code kc_idp_hint}; blank sends none
     * @param staffOn           whether the staff sign-in is on; off, its path resolves nothing (a 404)
     */
    public PressroomAuthorizationRequestResolver(ClientRegistrationRepository registrations,
            Supplier<String> absoluteUrl, WebloggerProvider webloggerProvider, String publicHint, boolean staffOn) {
        this.absoluteUrl = absoluteUrl;
        this.webloggerProvider = webloggerProvider;
        this.staffOn = staffOn;
        this.toPublic = delegate(registrations, SsoPaths.CALLBACK, publicHint);
        this.toStaff = delegate(registrations, SsoPaths.STAFF_CALLBACK, SsoSettings.GOOGLE_HINT);
    }

    private OAuth2AuthorizationRequestResolver delegate(ClientRegistrationRepository registrations, String callback,
            String hint) {
        DefaultOAuth2AuthorizationRequestResolver delegate =
                new DefaultOAuth2AuthorizationRequestResolver(registrations, SsoPaths.AUTHORIZE_BASE);
        // Set once, never per request: the delegate is shared by every request
        // thread. The lambda reads the Absolute URL each time it runs.
        delegate.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce()
                .andThen(builder -> {
                    builder.redirectUri(callbackUrl(callback));
                    if (!hint.isBlank()) {
                        builder.additionalParameters(parameters -> parameters.put(IDP_HINT, hint));
                    }
                }));
        return delegate;
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
        RequestMatcher.MatchResult endpoint = authorizationEndpoint.matcher(request);
        return endpoint.isMatch() ? resolve(request, endpoint.getVariables().get("registrationId")) : null;
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String clientRegistrationId) {
        boolean staff = SsoSettings.STAFF_ID.equals(clientRegistrationId);
        if (staff && !staffOn || callbackUrl(SsoPaths.CALLBACK) == null) {
            return null;
        }
        OAuth2AuthorizationRequest sent = (staff ? toStaff : toPublic).resolve(request, clientRegistrationId);
        if (sent == null) {
            return null;
        }
        HttpSession session = request.getSession(false);
        return released(forCeremony(session, clientRegistrationId, staff ? sent : askingWho(session, sent)));
    }

    /** Uses up {@link #ASK_WHO}: one refusal, one question, whatever comes of it. */
    private static OAuth2AuthorizationRequest askingWho(HttpSession session, OAuth2AuthorizationRequest sent) {
        if (session == null || session.getAttribute(ASK_WHO) == null) {
            return sent;
        }
        session.removeAttribute(ASK_WHO);
        return OAuth2AuthorizationRequest.from(sent)
                .additionalParameters(parameters -> parameters.put(PROMPT, askingPrompt(sent)))
                .build();
    }

    private static boolean toGoogleItself(OAuth2AuthorizationRequest sent) {
        return sent.getAuthorizationUri().startsWith(ReaderClaims.GOOGLE_ISSUER + "/");
    }

    /** Google has no {@code prompt=login}; choosing the account is the most it can be asked for. */
    private static String askingPrompt(OAuth2AuthorizationRequest sent) {
        return toGoogleItself(sent) ? "select_account" : "login";
    }

    /**
     * The ceremony this request is made for can be finished by it and by no other ({@link SsoCeremonyFilter}).
     *
     * @return the request to send: while something is being connected, one that asks for a fresh sign-in
     */
    private static OAuth2AuthorizationRequest forCeremony(HttpSession session, String registrationId,
            OAuth2AuthorizationRequest sent) {
        if (session == null || !(session.getAttribute(SsoCeremony.SESSION_ATTRIBUTE) instanceof SsoCeremony held)) {
            return sent;
        }
        session.setAttribute(SsoCeremony.SESSION_ATTRIBUTE, held.tiedTo(registrationId, sent.getState()));
        return held.kind() == SsoCeremony.Kind.CONNECT ? freshSignIn(sent) : sent;
    }

    /**
     * Whoever connects shows who they are now: an open session at the provider may be someone else's.
     */
    private static OAuth2AuthorizationRequest freshSignIn(OAuth2AuthorizationRequest sent) {
        return OAuth2AuthorizationRequest.from(sent)
                .attributes(attributes -> attributes.put(CONNECTING, true))
                .additionalParameters(parameters -> {
                    parameters.put(PROMPT, askingPrompt(sent));
                    if (!toGoogleItself(sent)) {
                        parameters.put(MAX_AGE, "0");
                    }
                })
                .build();
    }

    /** A returned request ends this request in the security chain, so its persistence session goes now. */
    private OAuth2AuthorizationRequest released(OAuth2AuthorizationRequest authorizationRequest) {
        PersistenceSession.release(webloggerProvider);
        return authorizationRequest;
    }

    /** @return {@code callback} on the configured Absolute URL, or null when none is set */
    private String callbackUrl(String callback) {
        String absolute = absoluteUrl.get();
        if (absolute == null || absolute.isBlank()) {
            return null;
        }
        return SsoPaths.onAbsoluteUrl(absolute, callback);
    }
}
