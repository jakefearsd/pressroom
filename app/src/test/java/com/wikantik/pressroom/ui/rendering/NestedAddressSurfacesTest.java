package com.wikantik.pressroom.ui.rendering;

import java.lang.reflect.Field;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.Colophon;
import com.wikantik.pressroom.business.MultiWeblogURLStrategy;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.wrapper.WeblogPageWrapper;
import com.wikantik.pressroom.ui.controllers.core.SeoController;
import com.wikantik.pressroom.ui.rendering.model.PageHit;
import com.wikantik.pressroom.ui.rendering.model.PageModel;
import com.wikantik.pressroom.ui.rendering.model.SearchResultsModel;
import com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.ui.restapi.v1.PagesApi;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Every surface that links a page shows a child's nested address (spec
 * 2026-11-28-sites-phase6-page-hierarchy, "Sitemaps, canonicals, search"; criterion 15):
 * the blog and site-page sitemaps, the canonical link, a search result, a strand's bar and
 * "All parts" step, the privacy link and the API's {@code absoluteUrl} (which the editor's
 * view link shows). None of them changed code: each goes through the URL strategy's page
 * form. A strand page with a parent keeps its parts and its posts' Part N of M.
 * Context {@code /pressroom}.
 */
class NestedAddressSurfacesTest {

    private static final String ABSOLUTE = "http://localhost:8080/pressroom";

    private String handle;
    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        handle = "nestedsurf" + Long.toString(System.nanoTime(), 36);
        user = TestUtils.setupUser(handle + "user");
        TestUtils.weblogger().getUserManager().grantRole("admin", user);
        weblog = TestUtils.setupWeblog(handle, user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        Weblog site = weblogs().getSiteSpace();
        if (site != null) {
            weblogs().removeWeblog(site);
            TestUtils.endSession(true);
        }
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }

    private static WeblogManager weblogs() {
        return TestUtils.weblogger().getWeblogManager();
    }

    private static WeblogPageManager pages() {
        return TestUtils.weblogger().getWeblogPageManager();
    }

    private WeblogPage save(Weblog target, String slug, WeblogPage parent, boolean strand) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(target));
        page.setSlug(slug);
        page.setTitle("Title " + slug);
        page.setContent("Body of " + slug);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        page.setStrand(strand);
        page.setParent(parent == null ? null : pages().getPage(parent.getId()));
        pages().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        return pages().getPage(page.getId());
    }

    /** services / photography in the blog. */
    private WeblogPage photography() throws Exception {
        WeblogPage services = save(weblog, "services", null, false);
        return save(weblog, "photography", services, false);
    }

    private String nested() {
        return ABSOLUTE + "/" + handle + "/services/photography";
    }

    @Test
    void theBlogSitemapListsTheNestedAddress() throws Exception {
        photography();

        String body = seo().weblogSitemap(handle, new MockHttpServletRequest()).getBody();

        assertTrue(body.contains("<loc>" + nested() + "</loc>"), body);
        assertFalse(body.contains("<loc>" + ABSOLUTE + "/" + handle + "/photography</loc>"), body);
    }

    @Test
    void theSitePagesSitemapListsTheNestedAddress() throws Exception {
        Weblog site = weblogs().getOrCreateSiteSpace(TestUtils.weblogger().getUserManager()
                .getUserByUserName(user.getUserName()));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        WeblogPage guides = save(site, "nestedguides", null, false);
        save(site, "nestedberlin", guides, false);

        String body = seo().siteSitemap(new MockHttpServletRequest()).getBody();

        assertTrue(body.contains("<loc>" + ABSOLUTE + "/nestedguides/nestedberlin</loc>"), body);
    }

    @Test
    void theCanonicalLinkIsTheNestedAddress() throws Exception {
        WeblogPage photography = photography();
        WeblogPageRequest request = new WeblogPageRequest();
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        request.setWeblog(managed);
        request.setWeblogHandle(handle);
        request.setPageSlug("photography");
        request.setWeblogPageContent(photography);
        Map<String, Object> init = new HashMap<>();
        init.put("parsedRequest", request);
        init.put("weblogger", TestUtils.weblogger());
        init.put("urlStrategy", new MultiWeblogURLStrategy());
        PageModel model = new PageModel();
        model.init(init);

        assertEquals(nested(), model.getCanonicalUrl());
    }

    @Test
    void aSearchResultLinksTheNestedAddress() throws Exception {
        WeblogPage photography = photography();
        SearchResultsModel model = new SearchResultsModel();
        MultiWeblogURLStrategy urls = new MultiWeblogURLStrategy();
        set(model, "urlStrategy", urls);

        String url = model.pageUrl(new PageHit(WeblogPageWrapper.wrap(photography, urls, TestUtils.weblogger()), ""));

        assertEquals(nested(), url);
    }

    @Test
    void thePrivacyLinkIsTheNestedAddress() throws Exception {
        WeblogPage photography = photography();
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setPrivacyPageId(photography.getId());
        weblogs().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);

        Colophon colophon = Colophon.of(TestUtils.weblogger(), TestUtils.getManagedWebsite(weblog),
                Clock.systemUTC());

        assertEquals(nested(), colophon.privacyUrl());
    }

    /** The API's absoluteUrl, which the editor's and the Pages screen's view links show. */
    @Test
    void theApisAbsoluteUrlIsTheNestedAddress() throws Exception {
        WeblogPage photography = photography();
        PagesApi controller = new PagesApi();
        set(controller, "weblogger", TestUtils.weblogger());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ApiExceptionHandler()).build();

        String body = mvc.perform(get("/v1/weblogs/{h}/pages/{id}", handle, photography.getId())
                        .requestAttr("actionWeblog", TestUtils.getManagedWebsite(weblog))
                        .requestAttr("authenticatedUser", TestUtils.getManagedUser(user)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertEquals(nested(), new ObjectMapper().readTree(body).get("absoluteUrl").asString());
    }

    /** A strand page may have a parent: the bar and "All parts" follow it, and the parts and Part N of M stay. */
    @Test
    void aStrandPageWithAParentKeepsItsPartsAndItsLinksFollowIt() throws Exception {
        WeblogPage guides = save(weblog, "guides", null, false);
        WeblogPage tale = save(weblog, "tale", guides, true);
        post("one", tale, 2);
        post("two", tale, 1);
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setEditorTheme("journal");
        managed.setLocale("en_US");
        weblogs().saveWeblog(managed);
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();

        assertEquals(List.of("one", "two"), TestUtils.weblogger().getWeblogEntryManager()
                .getStrandParts(pages().getPage(tale.getId()), true).stream().map(WeblogEntry::getAnchor).toList());

        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(),
                RenderingTestSupport.anonymousGet("/pressroom-ui/rendering/page", "/" + handle + "/entry/two"));
        String body = response.getContentAsString();
        assertEquals(200, response.getStatus(), body);
        assertTrue(body.contains("Part 2 of 2 in"), body);
        assertTrue(body.contains("/" + handle + "/guides/tale\""), "the strand is linked at its nested address:\n"
                + body);
        assertFalse(body.contains("/" + handle + "/tale\""), "never at its old top-level address:\n" + body);
    }

    /**
     * Characterisation (passes against the templates before and after they moved from
     * {@code $url.staticPage($navPage.slug)} to the page form): a top-level site page's tab
     * in the frontpage theme and its link in the site footer are byte for byte what they were.
     */
    @Test
    void aTopLevelSitePagesTabAndFooterLinkAreUnchanged() throws Exception {
        Weblog site = weblogs().getOrCreateSiteSpace(TestUtils.weblogger().getUserManager()
                .getUserByUserName(user.getUserName()));
        site.setEditorTheme("frontpage");
        weblogs().saveWeblog(site);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        save(site, "nestedabout", null, false);
        RenderingTestSupport.clearRenderCaches();

        String page = forward("/" + Weblog.SITE_SPACE_HANDLE + "/nestedabout");
        assertTrue(page.contains("<a href=\"/pressroom/nestedabout\" aria-current=\"page\">Title nestedabout</a>"),
                page);
        String discovery = forward("/" + Weblog.SITE_SPACE_HANDLE + "/page/discovery");
        assertTrue(discovery.contains("<li><a href=\"/pressroom/nestedabout\">Title nestedabout</a></li>"), discovery);
    }

    private static String forward(String pathInfo) throws Exception {
        MockHttpServletRequest request = RenderingTestSupport.anonymousGet("/pressroom-ui/rendering/page", pathInfo);
        request.setDispatcherType(jakarta.servlet.DispatcherType.FORWARD);
        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request);
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return response.getContentAsString();
    }

    private void post(String anchor, WeblogPage strand, int daysAgo) throws Exception {
        WeblogEntry entry = TestUtils.setupWeblogEntry(anchor, TestUtils.getManagedWebsite(weblog),
                TestUtils.getManagedUser(user));
        WeblogEntryManager mgr = TestUtils.weblogger().getWeblogEntryManager();
        WeblogEntry managed = mgr.getWeblogEntry(entry.getId());
        managed.setPubTime(new Timestamp(System.currentTimeMillis() - 86_400_000L * daysAgo));
        managed.setStatus(WeblogEntry.PubStatus.PUBLISHED);
        mgr.appendToStrand(managed, pages().getPage(strand.getId()));
        mgr.saveWeblogEntry(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private static SeoController seo() throws Exception {
        SeoController controller = new SeoController();
        set(controller, "weblogger", TestUtils.weblogger());
        return controller;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException e) {
                // try the superclass
            }
        }
        throw new AssertionError("no field " + name);
    }
}
