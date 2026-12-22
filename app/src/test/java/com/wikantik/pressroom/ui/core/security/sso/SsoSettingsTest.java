package com.wikantik.pressroom.ui.core.security.sso;

import org.mockito.MockedStatic;
import com.wikantik.pressroom.config.WebloggerConfig;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SsoSettingsTest {

    @ParameterizedTest
    @CsvSource(value = {"id,secret,true", "'',secret,false", "id,'',false", "'  ',secret,false", "id,'  ',false"})
    void enabledNeedsBothIdAndSecret(String id, String secret, boolean expected) {
        assertEquals(expected, new SsoSettings(id, secret, SsoSettings.GOOGLE_DISCOVERY, "Google").enabled());
    }

    @Test
    void toStringNeverCarriesTheSecret() {
        String s = new SsoSettings("id", "s3cr3t-value", SsoSettings.GOOGLE_DISCOVERY, "Google").toString();
        assertFalse(s.contains("s3cr3t-value"));
        assertTrue(s.contains("clientSecret=<set>"));
        assertTrue(new SsoSettings("id", "", SsoSettings.GOOGLE_DISCOVERY, "Google")
                .toString().contains("clientSecret=<unset>"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "https://accounts.google.com/.well-known/openid-configuration",
        "https://accounts.google.com/",
        "https://accounts.google.com"})
    void issuerOrDiscoveryUriBothWork(String configured) {
        assertEquals("https://accounts.google.com",
                new SsoSettings("id", "s", configured, "Google").issuer());
    }

    @Test
    void defaultsApplyWhenUnset() {
        SsoSettings s = SsoSettings.fromConfig();
        assertEquals(SsoSettings.GOOGLE_DISCOVERY, s.discoveryUri());
        assertEquals("Google", s.providerLabel());
        assertFalse(s.enabled());
    }

    @Test
    void nullsBecomeEmptyAndValuesAreTrimmed() {
        SsoSettings s = new SsoSettings(null, null, null, null);
        assertEquals("", s.clientId());
        assertEquals("", s.clientSecret());
        assertEquals(SsoSettings.GOOGLE_DISCOVERY, s.discoveryUri());
        assertEquals("Google", s.providerLabel());
        assertEquals("id", new SsoSettings(" id ", "s", " https://x.example/ ", " L ").clientId());
        assertEquals("https://x.example", new SsoSettings("i", "s", " https://x.example/ ", "L").issuer());
    }

    /**
     * The G mark and the word "Google" belong only to Google: the provider is
     * told by its issuer, never by the label an operator types.
     */
    @ParameterizedTest
    @CsvSource(value = {
        "https://accounts.google.com/.well-known/openid-configuration,Google,true",
        "https://accounts.google.com,Sign-in,true",
        "https://accounts.google.com/,Google,true",
        "http://localhost:8180/realms/pressroom-it,Keycloak,false",
        "http://localhost:8180/realms/pressroom-it,Google,false",
        "https://accounts.google.com.evil.example,Google,false"})
    void googleIsToldByTheIssuerNotTheLabel(String discovery, String label, boolean google) {
        assertEquals(google, new SsoSettings("id", "s", discovery, label).isGoogle());
    }

    @Test
    void theDefaultProviderIsGoogle() {
        assertTrue(new SsoSettings("id", "s", "", "").isGoogle());
    }

    private static MockedStatic<WebloggerConfig> staff(String id, String secret, String uri) {
        MockedStatic<WebloggerConfig> config = mockStatic(WebloggerConfig.class, CALLS_REAL_METHODS);
        config.when(() -> WebloggerConfig.getProperty("sso.internal.oidc.client.id")).thenReturn(id);
        config.when(() -> WebloggerConfig.getProperty("sso.internal.oidc.client.secret")).thenReturn(secret);
        config.when(() -> WebloggerConfig.getProperty("sso.internal.oidc.discovery.uri")).thenReturn(uri);
        return config;
    }

    /** Above all a blank discovery value: the public sign-in's default would make Google the staff realm. */
    @ParameterizedTest
    @CsvSource(value = {"id,s,http://k.test/realms/internal,true", "'',s,http://k.test/realms/internal,false",
        "id,' ',http://k.test/realms/internal,false", "id,s,' ',false", ",,,false"})
    void staffSettingsNeedAllThree(String id, String secret, String uri, boolean on) {
        try (MockedStatic<WebloggerConfig> _ = staff(id, secret, uri)) {
            assertEquals(on, SsoSettings.staffFromConfig().enabled());
        }
    }

    @Test
    void theStaffSignInIsOffByDefaultAndAlwaysHintsAtGoogle() {
        assertFalse(SsoSettings.staffFromConfig().enabled());
        try (MockedStatic<WebloggerConfig> _ = staff("id", "s", "http://k.test/realms/internal/")) {
            assertEquals("google", SsoSettings.staffFromConfig().idpHint());
            assertEquals("http://k.test/realms/internal", SsoSettings.staffFromConfig().issuer());
        }
    }

    @Test
    void theHintIsBlankByDefaultAndReadFromItsProperty() {
        assertEquals("", SsoSettings.fromConfig().idpHint());
        try (MockedStatic<WebloggerConfig> config = mockStatic(WebloggerConfig.class, CALLS_REAL_METHODS)) {
            config.when(() -> WebloggerConfig.getProperty("sso.oidc.idp.hint")).thenReturn(" google ");
            assertEquals("google", SsoSettings.fromConfig().idpHint());
        }
    }

    /** Behind Keycloak the button still leads to Google when the hint says so. */
    @Test
    void theGoogleHintMakesItGoogle() {
        String realm = "http://k.test/realms/accounts";
        assertTrue(new SsoSettings("id", "s", realm, "Google", "google").isGoogle());
        assertFalse(new SsoSettings("id", "s", realm, "Google", "github").isGoogle());
        assertFalse(new SsoSettings("id", "s", realm, "Google", "").isGoogle());
    }

    /** Otherwise the public realm, or anyone's Google account, would vouch for an administrator. */
    @ParameterizedTest
    @CsvSource({
        "http://k.test/realms/accounts, http://k.test/realms/accounts",
        "http://k.test/realms/accounts, http://k.test/realms/accounts/",
        "http://k.test/realms/accounts/, http://k.test/realms/accounts/.well-known/openid-configuration",
        "http://k.test/realms/accounts, HTTP://K.Test/realms/accounts",
        "https://k.test/realms/accounts, https://k.test:443/realms/accounts",
        "http://k.test/realms/accounts, https://accounts.google.com",
        "http://k.test/realms/accounts, https://Accounts.Google.com/.well-known/openid-configuration",
        "'', https://accounts.google.com/",
        "not a uri, Not a URI"})
    void aStaffRealmThatIsThePublicOneOrGoogleIsOff(String open, String staff) {
        try (MockedStatic<WebloggerConfig> config = staff("id", "s", staff)) {
            config.when(() -> WebloggerConfig.getProperty("sso.oidc.discovery.uri")).thenReturn(open);
            assertTrue(SsoSettings.staffIssuerIsPublic());
            assertFalse(SsoSettings.staffFromConfig().enabled());
        }
    }

    @ParameterizedTest
    @CsvSource({
        "http://k.test/realms/accounts, http://k.test/realms/internal",
        "http://k.test/realms/accounts, http://k.test/realms/Accounts",
        "http://k.test/realms/accounts, http://k.test:8080/realms/accounts"})
    void aStaffRealmOfItsOwnIsOn(String open, String staff) {
        try (MockedStatic<WebloggerConfig> config = staff("id", "s", staff)) {
            config.when(() -> WebloggerConfig.getProperty("sso.oidc.discovery.uri")).thenReturn(open);
            assertFalse(SsoSettings.staffIssuerIsPublic());
            assertTrue(SsoSettings.staffFromConfig().enabled());
        }
    }

    @Test
    void aBlankStaffRealmIsMerelyOff() {
        try (MockedStatic<WebloggerConfig> _ = staff("id", "s", " ")) {
            assertFalse(SsoSettings.staffIssuerIsPublic(), "nothing to complain about");
        }
    }
}
