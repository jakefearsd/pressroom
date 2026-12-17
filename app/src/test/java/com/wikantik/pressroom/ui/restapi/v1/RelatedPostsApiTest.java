package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.jpa.JPAPersistenceStrategy;
import com.wikantik.pressroom.business.related.JPARelatedPostsManagerImpl;
import com.wikantik.pressroom.business.related.PostText;
import com.wikantik.pressroom.business.related.RelatedPostsManager;
import com.wikantik.pressroom.business.related.RelatedRun;
import com.wikantik.pressroom.business.related.ScorerUnavailableException;
import com.wikantik.pressroom.business.related.Similarities;
import com.wikantik.pressroom.business.related.SimilarityScorer;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.pojos.ApiToken;
import com.wikantik.pressroom.pojos.GlobalPermission;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.ui.restapi.auth.ApiPrincipal;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPermission;
import com.wikantik.pressroom.business.WebloggerProvider;
import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.ui.controllers.PressroomHandlerInterceptor;
import com.wikantik.pressroom.ui.restapi.ApiException;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.ui.restapi.mcp.ApiRouteTables;
import com.wikantik.pressroom.ui.restapi.mcp.McpToolCatalog;
import com.wikantik.pressroom.ui.restapi.mcp.ResolvedAction;
import com.wikantik.pressroom.ui.restapi.mcp.ResolvedTool;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.Field;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * {@code GET /v1/weblogs/{handle}/related-posts} (spec 2026-12-17-related-blogs, "API and MCP"): the
 * stored picks of this weblog's posts, newest post first then by position, paged, with the last run;
 * against the real tier with a stub scorer, so the picks are the ones a real match stores. Who may call
 * it is decided by the real interceptor, and the route is an MCP action.
 */
class RelatedPostsApiTest {

    private User user;
    private final List<String> blogIds = new ArrayList<>();
    private final Map<String, Double> scores = new HashMap<>();
    private Exception failure;
    private RelatedPostsManager manager;
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        // a match another class queued on the tier's manager must not replace this class's picks
        assertTrue(TestUtils.weblogger().getThreadManager().awaitBackgroundIdle(60, TimeUnit.SECONDS));
        user = TestUtils.setupUser("rlpuser");
        TestUtils.endSession(true);
        manager = new JPARelatedPostsManagerImpl(TestUtils.weblogger(), strategy(), new TableScorer());
        mvc = mvcOn(manager);
    }

    @AfterEach
    void tearDown() throws Exception {
        SecurityContextHolder.clearContext();
        TestUtils.endSession(false);
        for (String id : blogIds) {
            TestUtils.teardownWeblog(id);
        }
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    // ------------------------------------------------------------ the picks

    @Test
    void picksOfThisWeblogOnlyNewestPostFirstThenByPositionAndPaged() throws Exception {
        Weblog a = blog("rlpa");
        Weblog b = blog("rlpb");
        Weblog c = blog("rlpc");
        WeblogEntry a1 = entry(a, "rlp-a1", 3);
        WeblogEntry a2 = entry(a, "rlp-a2", 2);
        WeblogEntry b1 = entry(b, "rlp-b1", 1);
        WeblogEntry c1 = entry(c, "rlp-c1", 1);
        relate(a, b, c);
        relate(b, a);
        score(a1, b1, 0.5).score(a1, c1, 0.3).score(a2, b1, 0.4);
        TestUtils.endSession(true);
        assertTrue(manager.match());
        TestUtils.endSession(false);

        JsonNode first = list("rlpa", "?limit=2");
        assertEquals(3, first.path("total").asInt());
        assertEquals(2, first.path("limit").asInt());
        assertEquals(0, first.path("offset").asInt());
        assertTrue(first.path("hasMore").asBoolean());
        assertEquals(2, first.path("items").size());
        JsonNode newest = first.path("items").get(0);
        assertEquals(a2.getId(), newest.path("entryId").asString(), "a2 is the newer post");
        assertEquals("rlp-a2", newest.path("anchor").asString());
        assertEquals("rlp-a2", newest.path("title").asString());
        assertEquals("rlpb", newest.path("relatedWeblog").asString());
        assertEquals(b1.getId(), newest.path("relatedEntryId").asString());
        assertEquals("rlp-b1", newest.path("relatedTitle").asString());
        assertTrue(newest.path("relatedUrl").asString().endsWith("/rlpb/entry/rlp-b1"),
                newest.path("relatedUrl").asString());
        assertEquals(0, newest.path("position").asInt());
        assertEquals(0.4, newest.path("score").asDouble(), 1e-9);
        assertEquals("table-1", newest.path("scorer").asString());
        JsonNode second = first.path("items").get(1);
        assertEquals(List.of(a1.getId(), b1.getId(), "0"), List.of(second.path("entryId").asString(),
                second.path("relatedEntryId").asString(), second.path("position").asString()));

        JsonNode rest = list("rlpa", "?offset=2&limit=2");
        assertFalse(rest.path("hasMore").asBoolean());
        assertEquals(1, rest.path("items").size());
        assertEquals(List.of(a1.getId(), c1.getId(), "1"), List.of(rest.path("items").get(0).path("entryId").asString(),
                rest.path("items").get(0).path("relatedEntryId").asString(),
                rest.path("items").get(0).path("position").asString()));

        JsonNode ofB = list("rlpb", "");
        assertEquals(2, ofB.path("total").asInt(), "B's own picks, never A's");
        ofB.path("items").forEach(item -> assertEquals("rlpa", item.path("relatedWeblog").asString()));

        JsonNode run = first.path("lastRun");
        assertEquals("OK", run.path("state").asString());
        assertEquals("table-1", run.path("scorer").asString());
        assertEquals(5, run.path("links").asInt(), "a1 and a2 to B and C, b1 to a1 and a2");
    }

    @Test
    void aFailedRunIsReportedWithItsReasonAndThePicksBeforeItStand() throws Exception {
        Weblog a = blog("rlpa");
        Weblog b = blog("rlpb");
        WeblogEntry a1 = entry(a, "rlp-a1", 2);
        WeblogEntry b1 = entry(b, "rlp-b1", 1);
        relate(a, b);
        score(a1, b1, 0.5);
        TestUtils.endSession(true);
        assertTrue(manager.match());
        TestUtils.endSession(false);

        failure = new ScorerUnavailableException("model service down", null);
        entry(b, "rlp-b2", 0); // a new post, so the next match scores again
        TestUtils.endSession(true);
        manager.match();
        TestUtils.endSession(false);

        JsonNode page = list("rlpa", "");
        assertEquals(1, page.path("total").asInt());
        assertEquals(b1.getId(), page.path("items").get(0).path("relatedEntryId").asString());
        assertEquals("FAILED", page.path("lastRun").path("state").asString());
        assertTrue(page.path("lastRun").path("error").isMissingNode(), "the reason is the site admin's: "
                + page.path("lastRun"));
        assertTrue(manager.getLastRun().error().contains("model service down"), "recorded, though not shown here");
    }

    /**
     * The failure's text may carry the scorer's or the database's internals, and the run is the site's: only a
     * site admin reads it, and with a token only an ADMIN-role one (the rule the weblog read applies to its
     * settings-only fields). Every other caller sees FAILED alone.
     */
    @Test
    void theFailureReasonIsReadOnlyByASiteAdmin() throws Exception {
        Weblog a = blog("rlpa");
        TestUtils.endSession(true);

        assertEquals("disk full", failedRunAs(a, true, null).path("error").asString());
        assertEquals("disk full", failedRunAs(a, true, ApiToken.Role.ADMIN).path("error").asString());
        assertTrue(failedRunAs(a, true, ApiToken.Role.POST).path("error").isMissingNode());
        JsonNode owner = failedRunAs(a, false, null);
        assertEquals("FAILED", owner.path("state").asString());
        assertTrue(owner.path("error").isMissingNode(), owner.toString());
        assertTrue(failedRunAs(a, false, ApiToken.Role.ADMIN).path("error").isMissingNode());
    }

    // ------------------------------------------------------------ what pages leave out, the list leaves out

    /**
     * Another blog's post that stopped being public after the match (unpublished, or its blog hidden) is left
     * out, and its title never reaches this blog's owner; {@code total} still counts the stored pick.
     */
    @Test
    void aPickWhosePostIsNoLongerPublicIsLeftOutAndItsTitleNeverSent() throws Exception {
        Weblog a = blog("rlpa");
        Weblog b = blog("rlpb");
        WeblogEntry a1 = entry(a, "rlp-a1", 2);
        WeblogEntry b1 = entry(b, "rlp-b1", 1);
        retitle(b1, "Quietly withdrawn draft");
        relate(a, b);
        score(a1, b1, 0.5);
        TestUtils.endSession(true);
        assertTrue(manager.match());
        TestUtils.endSession(false);
        assertTrue(listBody("rlpa").contains("Quietly withdrawn draft"), "shown while public");

        setStatus(b1, PubStatus.DRAFT);
        assertLeftOut("Quietly withdrawn draft");

        setStatus(b1, PubStatus.PUBLISHED);
        Weblog hidden = TestUtils.getManagedWebsite(b);
        hidden.setVisible(Boolean.FALSE);
        TestUtils.weblogger().getWeblogManager().saveWeblog(hidden);
        TestUtils.endSession(true);
        assertLeftOut("Quietly withdrawn draft");
    }

    /** A blog no longer listed, and a blog whose pages may not show other blogs, offer nothing here either. */
    @Test
    void aPickOfABlogNoLongerListedOrOfABlogShowingNoOtherBlogsIsLeftOut() throws Exception {
        Weblog a = blog("rlpa");
        Weblog b = blog("rlpb");
        Weblog c = blog("rlpc");
        WeblogEntry a1 = entry(a, "rlp-a1", 2);
        WeblogEntry b1 = entry(b, "rlp-b1", 1);
        WeblogEntry c1 = entry(c, "rlp-c1", 1);
        relate(a, b, c);
        score(a1, b1, 0.5).score(a1, c1, 0.3);
        TestUtils.endSession(true);
        assertTrue(manager.match());
        TestUtils.endSession(false);
        assertEquals(2, list("rlpa", "").path("items").size());

        relate(a, b);
        TestUtils.endSession(true);
        JsonNode unlisted = list("rlpa", "");
        assertEquals(2, unlisted.path("total").asInt());
        assertEquals(1, unlisted.path("items").size());
        assertEquals(b1.getId(), unlisted.path("items").get(0).path("relatedEntryId").asString());

        Weblog quiet = TestUtils.getManagedWebsite(a);
        quiet.setShowMoreFromSite(Boolean.FALSE);
        TestUtils.weblogger().getWeblogManager().saveWeblog(quiet);
        TestUtils.endSession(true);
        JsonNode off = list("rlpa", "");
        assertEquals(2, off.path("total").asInt());
        assertEquals(0, off.path("items").size());
    }

    @Test
    void beforeAnyMatchTheRunIsNever() throws Exception {
        Weblog a = blog("rlpa");
        TestUtils.endSession(true);
        RelatedPostsManager none = mock(RelatedPostsManager.class);
        when(none.getLastRun()).thenReturn(RelatedRun.NEVER_RUN);

        JsonNode page = new ObjectMapper().readTree(mvcOn(none).perform(get("/v1/weblogs/rlpa/related-posts")
                .requestAttr("actionWeblog", a)).andReturn().getResponse().getContentAsString());

        assertEquals("NEVER", page.path("lastRun").path("state").asString());
        assertEquals(0, page.path("total").asInt());
        assertEquals(0, page.path("items").size());
        assertFalse(page.path("hasMore").asBoolean());
        assertTrue(page.path("lastRun").path("finished").isMissingNode());
    }

    @Test
    void aBadPageIsRefused() throws Exception {
        Weblog a = blog("rlpa");
        TestUtils.endSession(true);
        assertEquals(400, mvc.perform(get("/v1/weblogs/rlpa/related-posts?limit=0").requestAttr("actionWeblog", a))
                .andReturn().getResponse().getStatus());
    }

    // ------------------------------------------------------------ who may call it

    @Test
    void aCallerWithNoRoleAndAnotherBlogsAdminAreToldTheWeblogDoesNotExist() throws Exception {
        MockWeblogger tier = MockWeblogger.attached();
        try {
            Weblog blog = new Weblog();
            blog.setHandle("blog");
            blog.setId("weblog-blog");
            when(tier.weblogManager().getWeblogByHandle("blog")).thenReturn(blog);
            User alice = new User();
            alice.setUserName("alice");
            alice.setId("user-alice");
            when(tier.userManager().getUserByUserName("alice")).thenReturn(alice);
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice",
                    "x", AuthorityUtils.createAuthorityList("ROLE_USER")));

            // alice holds nothing anywhere
            when(tier.userManager().checkPermission(any(WeblogPermission.class), any())).thenReturn(false);
            assertEquals(404, assertThrows(ApiException.class, () -> preHandle(tier)).getStatus());

            // alice is the other blog's admin, nothing here
            when(tier.userManager().checkPermission(any(WeblogPermission.class), any())).thenAnswer(call ->
                    "other".equals(((WeblogPermission) call.getArgument(0)).getObjectId()));
            assertEquals(404, assertThrows(ApiException.class, () -> preHandle(tier)).getStatus());

            // alice is this blog's admin
            when(tier.userManager().checkPermission(any(WeblogPermission.class), any())).thenReturn(true);
            assertTrue(preHandle(tier));
        } finally {
            tier.detach();
        }
    }

    @Test
    void theRouteIsAnMcpActionOfTheWeblogsTool() {
        ResolvedTool weblogs = McpToolCatalog.resolve(ApiRouteTables.real()).stream()
                .filter(t -> t.name().equals("weblogs")).findFirst().orElseThrow();
        ResolvedAction action = weblogs.actions().get("list_related_posts");
        assertEquals("GET /v1/weblogs/{handle}/related-posts", action.variants().get(0).route().key());
        assertEquals(Set.of("weblog", "offset", "limit"), action.argumentNames());
    }

    // ------------------------------------------------------------ helpers

    private boolean preHandle(MockWeblogger tier) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/weblogs/blog/related-posts");
        request.setServletPath("/api");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("handle", "blog"));
        WebloggerProvider provider = mock(WebloggerProvider.class);
        when(provider.isBootstrapped()).thenReturn(true);
        PressroomHandlerInterceptor interceptor = new PressroomHandlerInterceptor(provider, tier.weblogger());
        HandlerMethod handler = new HandlerMethod(new RelatedPostsApi(),
                RelatedPostsApi.class.getMethod("list", HttpServletRequest.class, int.class, int.class));
        return interceptor.preHandle(request, new MockHttpServletResponse(), handler);
    }

    private void assertLeftOut(String title) throws Exception {
        String body = listBody("rlpa");
        JsonNode page = new ObjectMapper().readTree(body);
        assertEquals(1, page.path("total").asInt(), body);
        assertEquals(0, page.path("items").size(), body);
        assertFalse(body.contains(title), body);
    }

    /** The last run, FAILED with a reason, as a site admin or not, with a token of {@code role} or a session. */
    private JsonNode failedRunAs(Weblog weblog, boolean siteAdmin, ApiToken.Role role) throws Exception {
        RelatedPostsManager failed = mock(RelatedPostsManager.class);
        when(failed.getLastRun()).thenReturn(new RelatedRun(RelatedRun.State.FAILED, Instant.now(), "table-1", 3, 0,
                "disk full"));
        UserManager users = mock(UserManager.class);
        when(users.checkPermission(any(GlobalPermission.class), any(User.class))).thenReturn(siteAdmin);
        Weblogger tier = mock(Weblogger.class, delegatesTo(TestUtils.weblogger()));
        doReturn(failed).when(tier).getRelatedPostsManager();
        doReturn(users).when(tier).getUserManager();
        SecurityContextHolder.clearContext();
        if (role != null) {
            UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken("rlpuser", null,
                    List.of());
            auth.setDetails(new ApiPrincipal("rlpuser", null, role, "t1"));
            SecurityContextHolder.getContext().setAuthentication(auth);
        }
        try {
            return new ObjectMapper().readTree(mvcOn(tier).perform(get("/v1/weblogs/rlpa/related-posts")
                            .requestAttr("actionWeblog", weblog).requestAttr("authenticatedUser", user))
                    .andReturn().getResponse().getContentAsString()).path("lastRun");
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String listBody(String handle) throws Exception {
        try {
            Weblog weblog = TestUtils.weblogger().getWeblogManager().getWeblogByHandle(handle, null);
            return mvc.perform(get("/v1/weblogs/" + handle + "/related-posts").requestAttr("actionWeblog", weblog))
                    .andReturn().getResponse().getContentAsString();
        } finally {
            TestUtils.endSession(false);
        }
    }

    private static void retitle(WeblogEntry entry, String title) throws Exception {
        WeblogEntry managed = TestUtils.weblogger().getWeblogEntryManager().getWeblogEntry(entry.getId());
        managed.setTitle(title);
        TestUtils.weblogger().getWeblogEntryManager().saveWeblogEntry(managed);
        TestUtils.weblogger().flush();
    }

    private static void setStatus(WeblogEntry entry, PubStatus status) throws Exception {
        WeblogEntry managed = TestUtils.weblogger().getWeblogEntryManager().getWeblogEntry(entry.getId());
        managed.setStatus(status);
        TestUtils.weblogger().getWeblogEntryManager().saveWeblogEntry(managed);
        TestUtils.endSession(true);
    }

    private static MockMvc mvcOn(RelatedPostsManager manager) {
        Weblogger tier = mock(Weblogger.class, delegatesTo(TestUtils.weblogger()));
        doReturn(manager).when(tier).getRelatedPostsManager();
        return mvcOn(tier);
    }

    private static MockMvc mvcOn(Weblogger tier) {
        RelatedPostsApi api = new RelatedPostsApi();
        api.weblogger = tier;
        return MockMvcBuilders.standaloneSetup(api).setControllerAdvice(new ApiExceptionHandler()).build();
    }

    private JsonNode list(String handle, String query) throws Exception {
        try {
            Weblog weblog = TestUtils.weblogger().getWeblogManager().getWeblogByHandle(handle, null);
            String body = mvc.perform(get("/v1/weblogs/" + handle + "/related-posts" + query)
                            .requestAttr("actionWeblog", weblog))
                    .andExpect(r -> assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString()))
                    .andReturn().getResponse().getContentAsString();
            return new ObjectMapper().readTree(body);
        } finally {
            TestUtils.endSession(false);
        }
    }

    private Weblog blog(String handle) throws Exception {
        Weblog weblog = TestUtils.setupWeblog(handle, user);
        blogIds.add(weblog.getId());
        return weblog;
    }

    /** A published post, {@code daysAgo} days old. */
    private WeblogEntry entry(Weblog blog, String anchor, int daysAgo) throws Exception {
        WeblogEntry created = TestUtils.setupWeblogEntry(anchor, TestUtils.getManagedWebsite(blog), user);
        WeblogEntry managed = TestUtils.weblogger().getWeblogEntryManager().getWeblogEntry(created.getId());
        managed.setPubTime(Timestamp.from(Instant.now().minusSeconds(86_400L * daysAgo + 60)));
        TestUtils.weblogger().getWeblogEntryManager().saveWeblogEntry(managed);
        TestUtils.weblogger().flush();
        return managed;
    }

    private static void relate(Weblog blog, Weblog... related) throws Exception {
        Weblog managed = TestUtils.weblogger().getWeblogManager().getWeblog(blog.getId());
        Set<String> ids = new java.util.HashSet<>();
        for (Weblog r : related) {
            ids.add(r.getId());
        }
        managed.setRelatedWeblogIds(ids);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
    }

    private RelatedPostsApiTest score(WeblogEntry one, WeblogEntry other, double score) {
        scores.put(one.getId() + "|" + other.getId(), score);
        scores.put(other.getId() + "|" + one.getId(), score);
        return this;
    }

    private static JPAPersistenceStrategy strategy() throws Exception {
        Object entries = TestUtils.weblogger().getWeblogEntryManager();
        Field f = entries.getClass().getDeclaredField("strategy");
        f.setAccessible(true);
        return (JPAPersistenceStrategy) f.get(entries);
    }

    /** Scores from this class's table, 0 for everything else; fails while {@code failure} is set. */
    private final class TableScorer implements SimilarityScorer {
        @Override
        public String id() {
            return "table-1";
        }

        @Override
        public double minScore() {
            return 0.1;
        }

        @Override
        public double duplicateScore() {
            return 0.9;
        }

        @Override
        public Similarities score(List<PostText> corpus) throws ScorerUnavailableException {
            if (failure instanceof ScorerUnavailableException unavailable) {
                throw unavailable;
            }
            Map<String, Double> table = Map.copyOf(scores);
            return (x, y) -> table.getOrDefault(x + "|" + y, 0.0);
        }
    }
}
