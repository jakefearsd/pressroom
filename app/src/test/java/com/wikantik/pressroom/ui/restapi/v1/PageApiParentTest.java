package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * A page's {@code parent} and {@code path} over the API (spec
 * 2026-11-28-sites-phase6-page-hierarchy, "REST API and MCP"; criteria 7 and 19), on the real
 * tier behind the page controller: set, change and {@code clear} round-trip; {@code path} is the
 * weblog-relative address; every parent the page may not sit under is one 400 body on
 * {@code parent} (an id of another blog, a trashed page, an unknown id and the page itself tell
 * a token nothing); a page of another blog addressed by route is a 404, never a 403.
 */
class PageApiParentTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private User user;
    private Weblog mine;
    private Weblog theirs;
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("apipageparent");
        mine = TestUtils.setupWeblog("apipageparentmine", user);
        theirs = TestUtils.setupWeblog("apipageparenttheirs", user);
        TestUtils.endSession(true);
        PagesApi controller = new PagesApi();
        controller.weblogger = TestUtils.weblogger();
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new ApiExceptionHandler()).build();
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        TestUtils.teardownWeblog(mine.getId());
        TestUtils.teardownWeblog(theirs.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private static Weblogger tier() {
        return TestUtils.weblogger();
    }

    private MockHttpServletRequestBuilder on(MockHttpServletRequestBuilder request, Weblog weblog) throws Exception {
        return request.requestAttr("actionWeblog", TestUtils.getManagedWebsite(weblog))
                .requestAttr("authenticatedUser", TestUtils.getManagedUser(user))
                .contentType(MediaType.APPLICATION_JSON);
    }

    private MvcResult create(Weblog weblog, String json) throws Exception {
        return mvc.perform(on(post("/v1/weblogs/{h}/pages", weblog.getHandle()), weblog).content(json)).andReturn();
    }

    private MvcResult update(Weblog weblog, String id, String json) throws Exception {
        return mvc.perform(on(patch("/v1/weblogs/{h}/pages/{id}", weblog.getHandle(), id), weblog).content(json))
                .andReturn();
    }

    private static JsonNode body(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString());
    }

    private String page(Weblog weblog, String slug) throws Exception {
        MvcResult made = create(weblog, "{\"title\": \"Title " + slug + "\", \"slug\": \"" + slug + "\"}");
        assertEquals(201, made.getResponse().getStatus(), made.getResponse().getContentAsString());
        return body(made).get("id").asString();
    }

    private String child(Weblog weblog, String slug, String parentId) throws Exception {
        MvcResult made = create(weblog, "{\"title\": \"Title " + slug + "\", \"slug\": \"" + slug
                + "\", \"parent\": \"" + parentId + "\"}");
        assertEquals(201, made.getResponse().getStatus(), made.getResponse().getContentAsString());
        return body(made).get("id").asString();
    }

    /** The problem body but for {@code instance}, which is the request's own address and says nothing of the parent. */
    private static String withoutInstance(MvcResult result) throws Exception {
        tools.jackson.databind.node.ObjectNode problem = (tools.jackson.databind.node.ObjectNode) body(result);
        problem.remove("instance");
        return problem.toString();
    }

    private static void refusedOnParent(MvcResult result, String code) throws Exception {
        assertEquals(400, result.getResponse().getStatus(), result.getResponse().getContentAsString());
        JsonNode problem = body(result);
        assertEquals(code, problem.get("code").asString(), result.getResponse().getContentAsString());
        assertEquals("parent", problem.get("errors").get(0).get("field").asString());
        assertEquals(1, problem.get("errors").size());
    }

    @Test
    void parentIsSetChangedAndClearedAndPathFollows() throws Exception {
        String services = page(mine, "services");
        String work = page(mine, "work");

        MvcResult made = create(mine, "{\"title\": \"Photography\", \"slug\": \"photography\", \"parent\": \""
                + services + "\"}");
        assertEquals(201, made.getResponse().getStatus(), made.getResponse().getContentAsString());
        JsonNode view = body(made);
        String id = view.get("id").asString();
        assertEquals(services, view.get("parent").asString());
        assertEquals("services/photography", view.get("path").asString());

        JsonNode moved = body(update(mine, id, "{\"parent\": \"" + work + "\"}"));
        assertEquals(work, moved.get("parent").asString());
        assertEquals("work/photography", moved.get("path").asString());

        JsonNode untouched = body(update(mine, id, "{\"title\": \"Photos\"}"));
        assertEquals(work, untouched.get("parent").asString(), "a PATCH without parent leaves it alone");

        MvcResult cleared = update(mine, id, "{\"clear\": [\"parent\"]}");
        assertEquals(200, cleared.getResponse().getStatus(), cleared.getResponse().getContentAsString());
        assertFalse(body(cleared).has("parent"), "clearing moves the page to the top level");
        assertEquals("photography", body(cleared).get("path").asString());

        MvcResult read = mvc.perform(on(get("/v1/weblogs/{h}/pages/{id}", mine.getHandle(), id), mine)).andReturn();
        assertFalse(body(read).has("parent"));
    }

    @Test
    void aTopLevelPageHasItsSlugForAPathAndTheListCarriesBoth() throws Exception {
        String services = page(mine, "services");
        String photography = child(mine, "photography", services);

        MvcResult list = mvc.perform(on(get("/v1/weblogs/{h}/pages", mine.getHandle()), mine)).andReturn();
        JsonNode pages = body(list);
        for (JsonNode p : pages) {
            if (p.get("id").asString().equals(services)) {
                assertEquals("services", p.get("path").asString());
                assertFalse(p.has("parent"));
            } else if (p.get("id").asString().equals(photography)) {
                assertEquals("services/photography", p.get("path").asString());
                assertEquals(services, p.get("parent").asString());
            }
        }
        assertEquals(2, pages.size());
    }

    @Test
    void nullIsNotAValue() throws Exception {
        String services = page(mine, "services");
        String id = child(mine, "photography", services);

        MvcResult result = update(mine, id, "{\"parent\": null, \"title\": \"Photos\"}");

        assertEquals(200, result.getResponse().getStatus());
        assertEquals(services, body(result).get("parent").asString(), "null is absent, never a way to clear");
    }

    @Test
    void parentAndClearParentTogetherAreRefused() throws Exception {
        String services = page(mine, "services");
        String id = page(mine, "photography");

        MvcResult result = update(mine, id, "{\"parent\": \"" + services + "\", \"clear\": [\"parent\"]}");

        assertEquals(400, result.getResponse().getStatus(), result.getResponse().getContentAsString());
    }

    @Test
    void everyUnusableParentIsOneIdenticalBody() throws Exception {
        String photography = page(mine, "photography");
        String trashed = page(mine, "oldnews");
        assertEquals(204, mvc.perform(on(delete("/v1/weblogs/{h}/pages/{id}", mine.getHandle(), trashed), mine))
                .andReturn().getResponse().getStatus());
        String foreign = page(theirs, "services");

        String[] unusable = {foreign, trashed, "no-such-page", photography, ""};
        String first = null;
        for (String parent : unusable) {
            MvcResult result = update(mine, photography, "{\"parent\": \"" + parent + "\"}");
            refusedOnParent(result, "parent.invalid");
            String text = withoutInstance(result);
            if (first == null) {
                first = text;
            }
            assertEquals(first, text, "parent '" + parent + "' answers a different body");
            assertFalse(!parent.isEmpty() && text.contains(parent), "the id is not echoed: " + text);
            if (parent.equals(photography)) {
                continue; // only on update is it the page itself; on create it is just a page
            }
            // And the same through create.
            MvcResult onCreate = create(mine, "{\"title\": \"X\", \"slug\": \"newpage" + Math.abs(parent.hashCode())
                    + "\", \"parent\": \"" + parent + "\"}");
            refusedOnParent(onCreate, "parent.invalid");
            assertEquals(first, withoutInstance(onCreate));
        }
        assertFalse(body(mvc.perform(on(get("/v1/weblogs/{h}/pages/{id}", mine.getHandle(), photography), mine))
                .andReturn()).has("parent"), "a refused write changed nothing");
    }

    @Test
    void aCycleIsRefusedAsInvalid() throws Exception {
        String services = page(mine, "services");
        String photography = child(mine, "photography", services);

        refusedOnParent(update(mine, services, "{\"parent\": \"" + photography + "\"}"), "parent.invalid");
    }

    @Test
    void depthIsRefusedBothWaysIncludingATrashedChild() throws Exception {
        String services = page(mine, "services");
        String photography = child(mine, "photography", services);
        String lone = page(mine, "lone");

        // The parent has a parent.
        refusedOnParent(create(mine, "{\"title\": \"Deep\", \"slug\": \"deep\", \"parent\": \"" + photography + "\"}"),
                "parent.tooDeep");
        refusedOnParent(update(mine, lone, "{\"parent\": \"" + photography + "\"}"), "parent.tooDeep");
        // The page has a child.
        refusedOnParent(update(mine, services, "{\"parent\": \"" + lone + "\"}"), "parent.tooDeep");

        // A trashed child still counts.
        assertEquals(204, mvc.perform(on(delete("/v1/weblogs/{h}/pages/{id}", mine.getHandle(), photography), mine))
                .andReturn().getResponse().getStatus());
        refusedOnParent(update(mine, services, "{\"parent\": \"" + lone + "\"}"), "parent.tooDeep");
    }

    @Test
    void aPageOfAnotherBlogAddressedByRouteIs404NeverForbidden() throws Exception {
        String foreign = page(theirs, "services");

        MvcResult result = update(mine, foreign, "{\"parent\": \"" + page(mine, "mine") + "\"}");

        assertEquals(404, result.getResponse().getStatus());
        assertEquals(404, mvc.perform(on(get("/v1/weblogs/{h}/pages/{id}", mine.getHandle(), foreign), mine))
                .andReturn().getResponse().getStatus());
        assertTrue(tier().getWeblogPageManager().getPage(foreign).getParent() == null);
    }
}
