package com.wikantik.pressroom.ui.core.security.sso;

import com.wikantik.pressroom.config.WebloggerConfig;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * The single-sign-on configuration read from {@code pressroom.properties}.
 *
 * <p>The client secret is held here but {@link #toString()} never prints it.
 *
 * @param clientId     OAuth client id
 * @param clientSecret OAuth client secret
 * @param discoveryUri the issuer URL, or its {@code /.well-known/openid-configuration} URI
 * @param providerLabel the name shown on the sign-in button
 * @param idpHint      the provider Keycloak is to go straight to ({@code kc_idp_hint}); blank for none
 */
public record SsoSettings(String clientId, String clientSecret, String discoveryUri, String providerLabel,
                          String idpHint) {

    /** The registration id of the public sign-in: readers, and administrators until they unlock. */
    public static final String PUBLIC_ID = "oidc";
    /** The registration id of the staff sign-in, the only one that vouches for an administrator. */
    public static final String STAFF_ID = "internal";
    /** Default provider discovery document. */
    public static final String GOOGLE_DISCOVERY = "https://accounts.google.com/.well-known/openid-configuration";

    private static final String WELL_KNOWN = "/.well-known/openid-configuration";
    private static final String DEFAULT_LABEL = "Google";
    /** The hint, and Google's alias in the realms, that leads straight to Google. */
    static final String GOOGLE_HINT = "google";

    /** A sign-in that is not configured. */
    public static final SsoSettings NONE = new SsoSettings("", "", "", "");

    /** Trims every value and applies the defaults for a blank discovery URI or label. */
    public SsoSettings {
        clientId = trim(clientId);
        clientSecret = trim(clientSecret);
        discoveryUri = trim(discoveryUri).isEmpty() ? GOOGLE_DISCOVERY : trim(discoveryUri);
        providerLabel = trim(providerLabel).isEmpty() ? DEFAULT_LABEL : trim(providerLabel);
        idpHint = trim(idpHint);
    }

    /** Settings with no hint: a provider that is not a Keycloak realm, or one that shows its own page. */
    public SsoSettings(String clientId, String clientSecret, String discoveryUri, String providerLabel) {
        this(clientId, clientSecret, discoveryUri, providerLabel, "");
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    /** Reads the public sign-in's properties: {@code sso.oidc.*} and the label. */
    public static SsoSettings fromConfig() {
        return new SsoSettings(
                WebloggerConfig.getProperty("sso.oidc.client.id"),
                WebloggerConfig.getProperty("sso.oidc.client.secret"),
                WebloggerConfig.getProperty("sso.oidc.discovery.uri"),
                WebloggerConfig.getProperty("sso.provider.label"),
                WebloggerConfig.getProperty("sso.oidc.idp.hint"));
    }

    /**
     * Reads the staff sign-in's properties, {@code sso.internal.oidc.*}. It is on only when all
     * three are set: a blank discovery value must turn it off, never fall back to the public
     * sign-in's default, or anyone with a Google account would be staff to Pressroom. For the same
     * reason it is off while {@link #staffIssuerIsPublic()}.
     */
    public static SsoSettings staffFromConfig() {
        String discovery = staffDiscovery();
        boolean off = discovery.isEmpty() || staffIssuerIsPublic();
        return new SsoSettings(
                off ? "" : WebloggerConfig.getProperty("sso.internal.oidc.client.id"),
                WebloggerConfig.getProperty("sso.internal.oidc.client.secret"),
                discovery, STAFF_ID, GOOGLE_HINT);
    }

    /**
     * Whether the staff realm is configured as the public sign-in's provider, or as Google itself. Either
     * vouches for the public, so it can vouch for no administrator.
     */
    public static boolean staffIssuerIsPublic() {
        String discovery = staffDiscovery();
        String issuer = comparable(new SsoSettings("", "", discovery, "").issuer());
        return !discovery.isEmpty()
                && (issuer.equals(comparable(fromConfig().issuer()))
                        || issuer.equals(comparable(ReaderClaims.GOOGLE_ISSUER)));
    }

    /** As configured, blank or not: the constructor would make a blank one Google's. */
    private static String staffDiscovery() {
        return trim(WebloggerConfig.getProperty("sso.internal.oidc.discovery.uri"));
    }

    /** An issuer with its scheme and host in lower case and no default port; without a host, all in lower case. */
    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Compares two configured addresses. java.net.URI gives a scheme and host only when "
                    + "they are ASCII, and folding too much elsewhere can only turn the staff sign-in off.")
    private static String comparable(String issuer) {
        URI uri;
        try {
            uri = new URI(issuer);
        } catch (URISyntaxException ex) {
            return issuer.toLowerCase(Locale.ROOT);
        }
        if (uri.getScheme() == null || uri.getHost() == null) {
            return issuer.toLowerCase(Locale.ROOT);
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort() == ("https".equals(scheme) ? 443 : 80) ? -1 : uri.getPort();
        return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + (port < 0 ? "" : ":" + port)
                + uri.getRawPath();
    }

    /** True when both the client id and the secret are set. */
    public boolean enabled() {
        return !clientId.isBlank() && !clientSecret.isBlank();
    }

    /** The issuer: the discovery value without a {@code /.well-known/...} suffix or trailing slash. */
    public String issuer() {
        String s = discoveryUri;
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.endsWith(WELL_KNOWN)) {
            s = s.substring(0, s.length() - WELL_KNOWN.length());
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    /**
     * True when the button leads to Google, told by the issuer or by the hint that
     * sends Keycloak straight there, and never by the label: only then may a
     * sign-in button carry Google's G mark.
     */
    public boolean isGoogle() {
        return ReaderClaims.GOOGLE_ISSUER.equals(issuer()) || GOOGLE_HINT.equals(idpHint);
    }

    @Override
    public String toString() {
        return "SsoSettings[clientId=" + clientId + ", discoveryUri=" + discoveryUri
                + ", providerLabel=" + providerLabel + ", idpHint=" + idpHint
                + ", clientSecret=" + (clientSecret.isBlank() ? "<unset>" : "<set>") + "]";
    }
}
