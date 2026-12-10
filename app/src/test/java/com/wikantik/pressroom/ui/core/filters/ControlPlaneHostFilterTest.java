package com.wikantik.pressroom.ui.core.filters;

import java.util.List;

import com.wikantik.pressroom.config.RuntimeConfigAttachment;
import com.wikantik.pressroom.config.StaticConfigOverride;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.PropertiesManager;
import com.wikantik.pressroom.business.VirtualHostRegistry;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.pojos.RuntimeConfigProperty;
import com.wikantik.pressroom.pojos.Weblog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Which paths leave a custom domain for the site host.
 *
 * <p>The exempt list is the security-relevant half. ContactController is mapped
 * at /pressroom-ui/rendering/contact.rol and NewsletterController at
 * /newsletter/subscribe; both are posted by fetch from the rendered blog page,
 * and every bundled theme's CSP is connect-src 'self'. Redirecting either makes
 * it cross-origin -- blocked by CSP, and a 301 on a POST carries no body anyway
 * -- so every [contact] and [subscribe] shortcode on every vhost weblog would
 * silently stop working, visible only in a browser console.
 */
class ControlPlaneHostFilterTest {

    @Test
    void adminPathsBelongToTheSiteHost() {
        assertTrue(ControlPlaneHostFilter.belongsToSiteHost("/pressroom-ui/menu.rol"));
        assertTrue(ControlPlaneHostFilter.belongsToSiteHost("/pressroom-ui/authoring/entries.rol"));
        assertTrue(ControlPlaneHostFilter.belongsToSiteHost("/pressroom-ui/admin/globalConfig.rol"));
        assertTrue(ControlPlaneHostFilter.belongsToSiteHost("/api/v1/ping"));
    }

    @Test
    void thePublicRenderingNamespaceStays() {
        assertFalse(ControlPlaneHostFilter.belongsToSiteHost("/pressroom-ui/rendering/contact.rol"));
        assertFalse(ControlPlaneHostFilter.belongsToSiteHost(
                "/pressroom-ui/rendering/media-resources/blog/photo.jpg"));
        assertFalse(ControlPlaneHostFilter.belongsToSiteHost("/pressroom-ui/rendering/page/blog"));
    }

    /**
     * The reader's content bundle (code highlighting, copy buttons, heading
     * anchors) is a public asset that happens to live under /pressroom-ui/scripts,
     * beside the editor's -- the webapp root is the one static location this
     * deployment serves. Every theme's CSP is script-src 'self', so a 301 to
     * the site host would make it cross-origin and the browser would refuse
     * it: every code block on every vhost weblog would lose its toolbar and
     * colours, with one console line to say so. Only that one file stays; the
     * editor bundle, like the rest of /pressroom-ui, is control plane.
     */
    @Test
    void theReadersContentBundleStaysButTheEditorsDoesNot() {
        assertFalse(ControlPlaneHostFilter.belongsToSiteHost("/pressroom-ui/scripts/pressroom-content.js"));
        assertTrue(ControlPlaneHostFilter.belongsToSiteHost("/pressroom-ui/scripts/pressroom-editor.js"));
        assertTrue(ControlPlaneHostFilter.belongsToSiteHost("/pressroom-ui/scripts/pressroom-content.js.map"),
                "the exemption is the one file, not a prefix");
        assertTrue(ControlPlaneHostFilter.belongsToSiteHost("/pressroom-ui/scripts/"));
    }

    /**
     * The public maps' script and stylesheet sit beside the editor's bundle
     * for the same reason as the content bundle (every theme's CSP is
     * script-src 'self' and the page's own host must serve them); exact
     * files, not the directory.
     */
    @Test
    void theReadersMapAssetsStayButNeighboursDoNot() {
        assertFalse(ControlPlaneHostFilter.belongsToSiteHost("/pressroom-ui/scripts/pressroom-map.js"));
        assertFalse(ControlPlaneHostFilter.belongsToSiteHost("/pressroom-ui/scripts/pressroom-map.css"));
        assertTrue(ControlPlaneHostFilter.belongsToSiteHost("/pressroom-ui/scripts/pressroom-map.js.map"));
        assertTrue(ControlPlaneHostFilter.belongsToSiteHost("/pressroom-ui/scripts/pressroom-map.json"));
    }

    @Test
    void aNullPathBelongsNowhere() {
        assertFalse(ControlPlaneHostFilter.belongsToSiteHost(null));
    }

    @Test
    void publicReaderEndpointsAndAssetsStay() {
        assertFalse(ControlPlaneHostFilter.belongsToSiteHost("/newsletter/subscribe"));
        assertFalse(ControlPlaneHostFilter.belongsToSiteHost("/themes/journal/style.css"));
        assertFalse(ControlPlaneHostFilter.belongsToSiteHost("/robots.txt"));
        assertFalse(ControlPlaneHostFilter.belongsToSiteHost("/sitemap.xml"));
        assertFalse(ControlPlaneHostFilter.belongsToSiteHost("/blog/entry/x"));
    }

    // --------------------------------------------------------------- doFilter
    //
    // belongsToSiteHost above is the routing rule in isolation, straight from
    // the brief. These drive the actual filter -- an unbriefed but necessary
    // companion, the same shape Task 5's implementer added for URLModelTest --
    // so the redirect, the query-string/context-path handling and, above all,
    // the redirect-loop guard are exercised by something other than a manual
    // trace: this class was otherwise going to ship with its two largest
    // methods (doFilter, siteHostUrl) completely uncovered by the diff-coverage
    // gate. The registry resolves against an in-memory weblog rather than the
    // database, and site.absoluteurl is controlled directly through a mocked
    // PropertiesManager attached to WebloggerRuntimeConfig rather than a real
    // save/restore round trip.

    private static final String VHOST = "vhost.example.com";
    private static final String SITE_URL = "https://control.example.com";

    private RuntimeConfigAttachment runtimeConfig;
    private PropertiesManager properties;
    private WebloggerProvider provider;
    private ControlPlaneHostFilter filter;

    @BeforeEach
    void setUpFilter() throws WebloggerException {
        // The facade the filter is CONSTRUCTED with carries the registry (DI
        // wave, plan Task 6b).
        Weblogger injected = mock(Weblogger.class);
        WeblogManager weblogManager = mock(WeblogManager.class);
        Weblog vhostBlog = new Weblog("vhostblog", "creator", "VHost Blog", "desc",
                "blog@example.com", "journal", "en_US", "UTC");
        vhostBlog.setCustomDomain(VHOST);
        when(weblogManager.getWeblogs(null, null, null, null, 0, -1))
                .thenReturn(List.of(vhostBlog));
        when(injected.getWeblogManager()).thenReturn(weblogManager);
        when(injected.getVirtualHostRegistry()).thenReturn(new VirtualHostRegistry(weblogManager));
        provider = mock(WebloggerProvider.class);
        when(provider.isBootstrapped()).thenReturn(true);
        filter = new ControlPlaneHostFilter(provider, injected);

        // siteHostUrl() reads site.absoluteurl through WebloggerRuntimeConfig,
        // which reads the properties manager attached to it (plan Task 19).
        // Only the manager is attached -- no registry, no weblog manager -- so
        // a filter that regressed to locating the registry statically would
        // see no custom domain and every redirect test below would fail.
        properties = mock(PropertiesManager.class);
        runtimeConfig = RuntimeConfigAttachment.of(properties);
    }

    @AfterEach
    void tearDownRuntimeConfig() {
        runtimeConfig.close();
    }

    private void givenSiteAbsoluteUrl(String value) throws WebloggerException {
        RuntimeConfigProperty prop = value == null ? null
                : new RuntimeConfigProperty("site.absoluteurl", value);
        when(properties.getProperty("site.absoluteurl")).thenReturn(prop);
    }

    private static MockHttpServletRequest vhostRequest(String method, String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.addHeader("Host", VHOST);
        return request;
    }

    @Test
    void anAdminPathOnTheCustomDomainRedirectsToTheSiteHost() throws Exception {
        givenSiteAbsoluteUrl(SITE_URL);
        MockHttpServletRequest request = vhostRequest("GET", "/pressroom-ui/menu.rol");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(301, response.getStatus());
        assertEquals("https://control.example.com/pressroom-ui/menu.rol", response.getHeader("Location"));
        assertNull(chain.getRequest(), "a redirected request must not reach the rest of the chain");
    }

    /**
     * Characterisation: {@code PRESSROOM_SITE_ABSOLUTEURL} (the static config,
     * not the blank database row) also engages the control-plane boundary.
     * The filter read both layers by hand before it was routed through
     * {@code WebloggerRuntimeConfig.getPropertyWithConfigFallback}; this
     * passes before and after that change.
     */
    @Test
    void anEnvironmentSiteUrlWithABlankRowAlsoRedirectsToTheSiteHost() throws Exception {
        givenSiteAbsoluteUrl("");
        MockHttpServletRequest request = vhostRequest("GET", "/pressroom-ui/menu.rol");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        try (StaticConfigOverride _ = StaticConfigOverride.set("site.absoluteurl", SITE_URL + "/")) {
            filter.doFilter(request, response, chain);
        }

        assertEquals(301, response.getStatus());
        assertEquals("https://control.example.com/pressroom-ui/menu.rol", response.getHeader("Location"));
        assertNull(chain.getRequest());
    }

    @Test
    void theContentBundleIsServedOnTheCustomDomain() throws Exception {
        givenSiteAbsoluteUrl(SITE_URL);
        MockHttpServletRequest request = vhostRequest("GET", "/pressroom-ui/scripts/pressroom-content.js");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        assertNull(response.getHeader("Location"));
        assertNotNull(chain.getRequest(), "the bundle must reach the container's static handler");
    }

    @Test
    void anApiPathOnTheCustomDomainRedirectsToTheSiteHost() throws Exception {
        givenSiteAbsoluteUrl(SITE_URL);
        MockHttpServletRequest request = vhostRequest("GET", "/api/v1/ping");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(301, response.getStatus());
        assertEquals("https://control.example.com/api/v1/ping", response.getHeader("Location"));
        assertNull(chain.getRequest());
    }

    @Test
    void theQueryStringSurvivesTheRedirect() throws Exception {
        givenSiteAbsoluteUrl(SITE_URL);
        MockHttpServletRequest request = vhostRequest("GET", "/pressroom-ui/authoring/entries.rol");
        request.setQueryString("weblog=vhostblog");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals("https://control.example.com/pressroom-ui/authoring/entries.rol?weblog=vhostblog",
                response.getHeader("Location"));
    }

    @Test
    void aTrailingSlashOnSiteAbsoluteUrlIsNotDoubled() throws Exception {
        givenSiteAbsoluteUrl(SITE_URL + "/");
        MockHttpServletRequest request = vhostRequest("GET", "/pressroom-ui/menu.rol");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals("https://control.example.com/pressroom-ui/menu.rol", response.getHeader("Location"));
    }

    /**
     * site.absoluteurl is configured to already include the deployment's
     * context path -- the same convention getAbsoluteContextURL() follows --
     * so the filter strips the context path from the incoming request only to
     * append it right back via the configured site url, rather than dropping
     * it from the redirect target.
     */
    @Test
    void aContextPathIsStrippedFromThePathAndReappliedViaSiteAbsoluteUrl() throws Exception {
        givenSiteAbsoluteUrl(SITE_URL + "/pressroom");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom/pressroom-ui/menu.rol");
        request.setContextPath("/pressroom");
        request.addHeader("Host", VHOST);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals("https://control.example.com/pressroom/pressroom-ui/menu.rol",
                response.getHeader("Location"));
    }

    @Test
    void thePublicRenderingNamespaceOnTheCustomDomainIsNotRedirected() throws Exception {
        givenSiteAbsoluteUrl(SITE_URL);
        // POST, deliberately: this is exactly the shape a [contact]/[subscribe]
        // fetch takes, and the whole point is that it must reach the servlet
        // rather than receive a 301 (which would carry no body and, being
        // cross-origin, would be blocked by connect-src 'self' regardless).
        MockHttpServletRequest request = vhostRequest("POST", "/pressroom-ui/rendering/contact.rol");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest(), "the contact endpoint must reach the rest of the chain unredirected");
        assertEquals(200, response.getStatus());
        assertNull(response.getHeader("Location"));
    }

    @Test
    void aRequestOnAHostWithNoCustomDomainIsNotRedirected() throws Exception {
        givenSiteAbsoluteUrl(SITE_URL);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/pressroom-ui/menu.rol");
        request.addHeader("Host", "unclaimed.example.com");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest());
        assertEquals(200, response.getStatus());
        assertNull(response.getHeader("Location"));
    }

    /**
     * The redirect-loop guard. With site.absoluteurl unset there is no
     * host-independent statement of where the control plane lives, so the
     * filter must serve the request rather than redirect it -- redirecting via
     * getAbsoluteContextURL() here would use whatever InitFilter latched from
     * the first request after boot, which under virtual hosts can itself be a
     * custom domain, producing an infinite redirect.
     */
    @Test
    void anUnsetSiteAbsoluteUrlServesTheRequestInsteadOfRedirecting() throws Exception {
        givenSiteAbsoluteUrl(null);
        MockHttpServletRequest request = vhostRequest("GET", "/pressroom-ui/menu.rol");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest(), "a missing site.absoluteurl must degrade to pass-through, never a loop");
        assertEquals(200, response.getStatus());
        assertNull(response.getHeader("Location"));
    }

    @Test
    void aBlankSiteAbsoluteUrlAlsoServesTheRequestInsteadOfRedirecting() throws Exception {
        givenSiteAbsoluteUrl("   ");
        MockHttpServletRequest request = vhostRequest("GET", "/pressroom-ui/menu.rol");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest());
        assertNull(response.getHeader("Location"));
    }

    /**
     * Order 35 is ahead of BootstrapFilter (50): this filter sees requests
     * before the tier is up, and must answer "no custom host" rather than
     * touch a registry that does not exist yet (or build the tier through a
     * lazy proxy). Pre-bootstrap, an admin path on what will later be a
     * custom domain is simply served.
     */
    @Test
    void beforeBootstrapNothingIsRedirected() throws Exception {
        givenSiteAbsoluteUrl(SITE_URL);
        when(provider.isBootstrapped()).thenReturn(false);
        MockHttpServletRequest request = vhostRequest("GET", "/pressroom-ui/menu.rol");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        assertNotNull(chain.getRequest(), "a pre-bootstrap request is served, not redirected");
    }

    // ------------------------------------------------------------ www twins

    private static MockHttpServletRequest twinRequest(String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.addHeader("Host", "www." + VHOST);
        return request;
    }

    @Test
    void aRequestOnTheWwwTwinOfACustomDomainRedirectsToTheDomain() throws Exception {
        givenSiteAbsoluteUrl(SITE_URL);
        MockHttpServletRequest request = twinRequest("/portfolio/wikantik");
        request.setQueryString("utm=x");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(301, response.getStatus());
        assertEquals("https://vhost.example.com/portfolio/wikantik?utm=x", response.getHeader("Location"));
        assertNull(chain.getRequest(), "a redirected request must not reach the rest of the chain");
    }

    @Test
    void theTwinRedirectKeepsTheContextPath() throws Exception {
        givenSiteAbsoluteUrl(SITE_URL + "/pressroom");
        MockHttpServletRequest request = twinRequest("/pressroom/about");
        request.setContextPath("/pressroom");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals("https://vhost.example.com/pressroom/about", response.getHeader("Location"));
    }

    /** The site's own host is never sent away, even when its twin is a weblog's domain. */
    @Test
    void theSiteHostIsNeverSentToItsTwin() throws Exception {
        givenSiteAbsoluteUrl("https://www." + VHOST);
        MockHttpServletRequest request = twinRequest("/");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNull(response.getHeader("Location"));
        assertEquals(request, chain.getRequest());
    }

    /** A site.absoluteurl written without a scheme still names the site host. */
    @Test
    void aSchemelessSiteAbsoluteUrlStillProtectsTheSiteHost() throws Exception {
        givenSiteAbsoluteUrl("www." + VHOST + "/pressroom");
        MockHttpServletRequest request = twinRequest("/");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNull(response.getHeader("Location"));
        assertEquals(request, chain.getRequest());
    }

    /** Without site.absoluteurl the site host is unknown, so no twin is redirected (fail closed). */
    @Test
    void anUnsetSiteAbsoluteUrlServesTheTwinInsteadOfRedirecting() throws Exception {
        givenSiteAbsoluteUrl(null);
        MockHttpServletRequest request = twinRequest("/");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNull(response.getHeader("Location"));
        assertEquals(request, chain.getRequest());
    }

    @Test
    void beforeBootstrapATwinIsNotRedirected() throws Exception {
        givenSiteAbsoluteUrl(SITE_URL);
        when(provider.isBootstrapped()).thenReturn(false);
        MockHttpServletRequest request = twinRequest("/");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNull(response.getHeader("Location"));
        assertEquals(request, chain.getRequest());
    }
}
