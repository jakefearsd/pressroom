package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.related.RelatedPostsManager;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.ui.restapi.mcp.ApiRouteTables;
import com.wikantik.pressroom.ui.restapi.mcp.McpToolCatalog;
import com.wikantik.pressroom.ui.restapi.mcp.ResolvedAction;
import com.wikantik.pressroom.ui.restapi.mcp.ResolvedTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

/**
 * {@code GET /v1/weblogs/{handle}/related-blogs/candidates}: the blogs a weblog's owner may name as related,
 * what the settings form offers (spec 2026-12-17-related-blogs, "Declaring related blogs"), against the real
 * tier. The list is held to the settings save itself: a blog is offered exactly when the save would accept
 * it, so the form never offers a refusal and the list never names a hidden or unlisted blog. Who may ask is
 * the settings' permission, pinned by the authorization matrix and the declaration snapshot.
 */
class RelatedBlogsApiTest {

    private static final String PREFIX = "rbcand";

    private User user;
    private Weblog main;
    private final List<String> blogIds = new ArrayList<>();
    private boolean createdSiteSpace;
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("rbcuser");
        main = blog(PREFIX + "main", "Main blog");
        TestUtils.endSession(true);
        Weblogger tier = mock(Weblogger.class, delegatesTo(TestUtils.weblogger()));
        // a save that changes the list asks for a match: not this class's subject
        doReturn(mock(RelatedPostsManager.class)).when(tier).getRelatedPostsManager();
        RelatedBlogsApi candidates = new RelatedBlogsApi();
        candidates.weblogger = tier;
        WeblogSettingsApi settings = new WeblogSettingsApi();
        settings.weblogger = tier;
        mvc = MockMvcBuilders.standaloneSetup(candidates, settings).setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        WeblogManager weblogs = TestUtils.weblogger().getWeblogManager();
        if (createdSiteSpace && weblogs.getSiteSpace() != null) {
            weblogs.removeWeblog(weblogs.getSiteSpace());
            TestUtils.endSession(true);
        }
        for (String id : blogIds) {
            if (weblogs.getWeblog(id) != null) {
                TestUtils.teardownWeblog(id);
            }
        }
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void theOtherPublicListedBlogsByNameIgnoringCaseWithTheirHandles() throws Exception {
        blog(PREFIX + "zeta", "Zeta notes");
        blog(PREFIX + "alpha", "alpha field guide");
        blog(PREFIX + "amp", "A & \"B\"");
        TestUtils.endSession(true);

        List<JsonNode> all = candidates();

        Map<String, String> mine = mine(all);
        assertEquals(List.of(PREFIX + "amp", PREFIX + "alpha", PREFIX + "zeta"), List.copyOf(mine.keySet()),
                "by name, ignoring case");
        assertEquals("A & \"B\"", mine.get(PREFIX + "amp"), "the name as stored: the screen escapes it");
        assertEquals("Zeta notes", mine.get(PREFIX + "zeta"));
        assertFalse(mine.containsKey(main.getHandle()), "never the blog itself");
        for (int i = 1; i < all.size(); i++) {
            String before = all.get(i - 1).path("name").asString();
            String after = all.get(i).path("name").asString();
            assertTrue(String.CASE_INSENSITIVE_ORDER.compare(before, after) <= 0, before + " before " + after);
        }
        all.forEach(c -> assertEquals(Set.of("handle", "name"), fieldNames(c), c.toString()));
    }

    /**
     * Exactly the blogs the save accepts: each of these blogs is offered if and only if naming it alone is
     * saved. The site space, a hidden blog, an unlisted one and the blog itself are neither; a blog listed
     * earlier and hidden since may be sent back, but it is no longer offered (the screen shows it apart).
     */
    @Test
    void aBlogIsOfferedExactlyWhenTheSaveWouldAcceptItAndNeverWhenHiddenOrUnlisted() throws Exception {
        WeblogManager weblogs = TestUtils.weblogger().getWeblogManager();
        if (weblogs.getSiteSpace() == null) {
            weblogs.getOrCreateSiteSpace(TestUtils.getManagedUser(user));
            TestUtils.endSession(true);
            createdSiteSpace = true;
        }
        blog(PREFIX + "open", "Open blog");
        Weblog hidden = blog(PREFIX + "hidden", "Hidden blog");
        hidden.setVisible(Boolean.FALSE);
        Weblog unlisted = blog(PREFIX + "unlisted", "Unlisted blog");
        unlisted.setActive(Boolean.FALSE);
        weblogs.saveWeblog(hidden);
        weblogs.saveWeblog(unlisted);
        TestUtils.endSession(true);

        Set<String> offered = handles(candidates());
        assertTrue(offered.contains(PREFIX + "open"), offered.toString());
        for (String handle : List.of(PREFIX + "open", PREFIX + "hidden", PREFIX + "unlisted", main.getHandle(),
                Weblog.SITE_SPACE_HANDLE)) {
            int status = save("{\"relatedBlogs\":[\"" + handle + "\"]}");
            assertEquals(offered.contains(handle) ? 200 : 400, status, handle);
            save("{\"relatedBlogs\":[]}");
        }

        assertEquals(200, save("{\"relatedBlogs\":[\"" + PREFIX + "open\"]}"));
        Weblog open = weblogs.getWeblogByHandle(PREFIX + "open", null);
        open.setVisible(Boolean.FALSE);
        weblogs.saveWeblog(open);
        TestUtils.endSession(true);
        assertFalse(handles(candidates()).contains(PREFIX + "open"), "hidden since it was listed");
        assertEquals(200, save("{\"relatedBlogs\":[\"" + PREFIX + "open\"]}"), "yet it may be sent back");
    }

    @Test
    void theRouteIsAnMcpActionOfTheWeblogsTool() {
        ResolvedTool weblogs = McpToolCatalog.resolve(ApiRouteTables.real()).stream()
                .filter(t -> t.name().equals("weblogs")).findFirst().orElseThrow();
        ResolvedAction action = weblogs.actions().get("list_related_blog_candidates");
        assertEquals("GET /v1/weblogs/{handle}/related-blogs/candidates", action.variants().get(0).route().key());
        assertEquals(Set.of("weblog"), action.argumentNames());
    }

    // ------------------------------------------------------------ helpers

    private Weblog blog(String handle, String name) throws Exception {
        Weblog weblog = TestUtils.setupWeblog(handle, user);
        weblog.setName(name);
        TestUtils.weblogger().getWeblogManager().saveWeblog(weblog);
        TestUtils.weblogger().flush();
        blogIds.add(weblog.getId());
        return weblog;
    }

    private Weblog actionWeblog() throws Exception {
        return TestUtils.weblogger().getWeblogManager().getWeblogByHandle(main.getHandle(), null);
    }

    private List<JsonNode> candidates() throws Exception {
        try {
            String body = mvc.perform(get("/v1/weblogs/" + main.getHandle() + "/related-blogs/candidates")
                            .requestAttr("actionWeblog", actionWeblog()))
                    .andExpect(r -> assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString()))
                    .andReturn().getResponse().getContentAsString();
            JsonNode json = new ObjectMapper().readTree(body);
            assertTrue(json.isArray(), body);
            List<JsonNode> items = new ArrayList<>();
            json.forEach(items::add);
            return items;
        } finally {
            TestUtils.endSession(false);
        }
    }

    private int save(String json) throws Exception {
        try {
            return mvc.perform(patch("/v1/weblogs/" + main.getHandle()).requestAttr("actionWeblog", actionWeblog())
                            .contentType(MediaType.APPLICATION_JSON).content(json))
                    .andReturn().getResponse().getStatus();
        } finally {
            TestUtils.endSession(true);
        }
    }

    /** This class's blogs among the candidates, handle to name, in the order offered. */
    private static Map<String, String> mine(List<JsonNode> all) {
        Map<String, String> mine = new LinkedHashMap<>();
        for (JsonNode c : all) {
            if (c.path("handle").asString().startsWith(PREFIX)) {
                mine.put(c.path("handle").asString(), c.path("name").asString());
            }
        }
        return mine;
    }

    private static Set<String> handles(List<JsonNode> all) {
        Set<String> handles = new java.util.HashSet<>();
        all.forEach(c -> handles.add(c.path("handle").asString()));
        return handles;
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new java.util.HashSet<>();
        node.propertyNames().forEach(names::add);
        return names;
    }
}
