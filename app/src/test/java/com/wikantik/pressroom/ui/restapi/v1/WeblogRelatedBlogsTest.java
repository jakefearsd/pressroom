package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.related.RelatedPostsManager;
import com.wikantik.pressroom.pojos.ApiToken;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.ui.restapi.auth.ApiPrincipal;
import com.wikantik.pressroom.ui.restapi.dto.AdminDtos;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.wikantik.pressroom.ui.restapi.v1.ProblemAsserts.oneField;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

/**
 * A blog's related blogs over {@code PATCH}/{@code GET /v1/weblogs/{handle}} against the real tier
 * (spec 2026-12-17-related-blogs, "Declaring related blogs", Done 8): handles in and out, the
 * refusals, a listed blog that became ineligible or was deleted since, the settings version, the
 * background match a changed list asks for, and who may read the field. Each request resolves its
 * weblog by handle, as the interceptor does, so a cached weblog is what the save sees.
 */
class WeblogRelatedBlogsTest {

    private User user;
    private Weblog main;
    private final List<String> blogIds = new ArrayList<>();
    private boolean createdSiteSpace;
    private Weblogger tier;
    private RelatedPostsManager related;
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("wrbuser");
        main = blog("wrbmain");
        TestUtils.endSession(true);
        tier = mock(Weblogger.class, delegatesTo(TestUtils.weblogger()));
        related = mock(RelatedPostsManager.class);
        doReturn(related).when(tier).getRelatedPostsManager();
        WeblogSettingsApi settings = new WeblogSettingsApi();
        settings.weblogger = tier;
        WeblogReadApi read = new WeblogReadApi();
        read.weblogger = tier;
        mvc = MockMvcBuilders.standaloneSetup(settings, read).setControllerAdvice(new ApiExceptionHandler()).build();
    }

    @AfterEach
    void tearDown() throws Exception {
        SecurityContextHolder.clearContext();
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

    // ------------------------------------------------------------ stored and read back

    @Test
    void handlesAreSavedAndReadBackInHandleOrder() throws Exception {
        Weblog two = blog("wrbtwo");
        Weblog one = blog("wrbone");
        TestUtils.endSession(true);

        JsonNode saved = save(200, "{\"relatedBlogs\":[\"wrbtwo\",\"wrbone\"]}");

        assertEquals(List.of("wrbone", "wrbtwo"), handles(saved));
        assertEquals(List.of("wrbone", "wrbtwo"), handles(read()));
        assertEquals(Set.of(one.getId(), two.getId()), storedIds());
    }

    @Test
    void absentLeavesThemAndAnEmptyListClearsThem() throws Exception {
        blog("wrbone");
        TestUtils.endSession(true);
        save(200, "{\"relatedBlogs\":[\"wrbone\"]}");

        assertEquals(List.of("wrbone"), handles(save(200, "{\"tagline\":\"Elsewhere\"}")));
        assertEquals(List.of(), handles(save(200, "{\"relatedBlogs\":[]}")));
        assertEquals(Set.of(), storedIds());
    }

    @Test
    void aDuplicateAndTheSameHandleInAnotherCaseAreStoredOnce() throws Exception {
        Weblog one = blog("wrbone");
        TestUtils.endSession(true);

        JsonNode saved = save(200, "{\"relatedBlogs\":[\"wrbone\",\" WRBONE \",\"wrbone\"]}");

        assertEquals(List.of("wrbone"), handles(saved));
        assertEquals(Set.of(one.getId()), storedIds());
    }

    // ------------------------------------------------------------ refused

    @Test
    void elevenBlogsAreRefusedAndTenAreNot() throws Exception {
        List<String> handles = new ArrayList<>();
        for (int i = 1; i <= 11; i++) {
            handles.add(blog("wrbmany" + i).getHandle());
        }
        TestUtils.endSession(true);

        oneField(save(400, "{\"relatedBlogs\":" + json(handles) + "}"), "relatedBlogs",
                "relatedBlogs.tooMany", "relatedBlogs may name at most 10 blogs.");
        assertEquals(Set.of(), storedIds());

        assertEquals(10, handles(save(200, "{\"relatedBlogs\":" + json(handles.subList(0, 10)) + "}")).size());
    }

    @Test
    void theBlogItselfIsRefused() throws Exception {
        oneField(save(400, "{\"relatedBlogs\":[\"wrbmain\"]}"), "relatedBlogs",
                "relatedBlogs.self", "A blog cannot name itself as related.");
    }

    @Test
    void theSiteSpaceAnUnknownAHiddenAndAnUnlistedBlogReadTheSame() throws Exception {
        WeblogManager weblogs = TestUtils.weblogger().getWeblogManager();
        if (weblogs.getSiteSpace() == null) {
            weblogs.getOrCreateSiteSpace(TestUtils.getManagedUser(user));
            TestUtils.endSession(true);
            createdSiteSpace = true;
        }
        Weblog hidden = blog("wrbhidden");
        hidden.setVisible(Boolean.FALSE);
        Weblog unlisted = blog("wrbunlisted");
        unlisted.setActive(Boolean.FALSE);
        weblogs.saveWeblog(hidden);
        weblogs.saveWeblog(unlisted);
        TestUtils.endSession(true);

        for (String handle : List.of(Weblog.SITE_SPACE_HANDLE, "wrbnosuchblog", "wrbhidden", "wrbunlisted",
                "no/such")) {
            oneField(save(400, "{\"relatedBlogs\":[\"" + handle + "\"]}"), "relatedBlogs",
                    "relatedBlogs.unknown", handle + " is not a blog of this site that can be named as related.");
        }
        assertEquals(Set.of(), storedIds());
    }

    // ------------------------------------------------------------ a listed blog that changed since

    @Test
    void aBlogListedEarlierAndHiddenSinceCanBeSentBackUnchanged() throws Exception {
        Weblog one = blog("wrbone");
        blog("wrbtwo");
        TestUtils.endSession(true);
        save(200, "{\"relatedBlogs\":[\"wrbone\"]}");
        Weblog managed = TestUtils.getManagedWebsite(one);
        managed.setVisible(Boolean.FALSE);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.endSession(true);

        assertEquals(List.of("wrbone"), handles(read()), "a listed blog that is hidden stays listed");
        assertEquals(List.of("wrbone"), handles(save(200, "{\"relatedBlogs\":[\"wrbone\"],\"tagline\":\"x\"}")));
        assertEquals(List.of("wrbone", "wrbtwo"), handles(save(200, "{\"relatedBlogs\":[\"wrbone\",\"wrbtwo\"]}")));
        assertEquals(List.of(), handles(save(200, "{\"relatedBlogs\":[]}")));
        oneField(save(400, "{\"relatedBlogs\":[\"wrbone\"]}"), "relatedBlogs", "relatedBlogs.unknown",
                "wrbone is not a blog of this site that can be named as related.");
    }

    @Test
    void aDeletedBlogIsSimplyGoneAndAnUnrelatedSaveStillSucceeds() throws Exception {
        Weblog one = blog("wrbone");
        Weblog gone = blog("wrbgone");
        TestUtils.endSession(true);
        JsonNode listed = save(200, "{\"relatedBlogs\":[\"wrbone\",\"wrbgone\"]}");
        String versionBefore = listed.path("version").asString();
        clearInvocations(related);

        TestUtils.teardownWeblog(gone.getId());
        TestUtils.endSession(true);

        JsonNode read = read();
        assertEquals(List.of("wrbone"), handles(read));
        assertNotEquals(versionBefore, read.path("version").asString(), "the view shows one blog fewer");
        // the version the owner read after the delete is the one the save checks: no false conflict
        JsonNode saved = save(200, "{\"tagline\":\"Still saving\",\"expectedVersion\":\""
                + read.path("version").asString() + "\"}");
        assertEquals(List.of("wrbone"), handles(saved));
        assertEquals(Set.of(one.getId()), storedIds(), "the cached weblog no longer holds the deleted id");
        verify(related, never()).requestMatch();

        blog("wrbthree");
        TestUtils.endSession(true);
        assertEquals(List.of("wrbone", "wrbthree"),
                handles(save(200, "{\"relatedBlogs\":[\"wrbone\",\"wrbthree\"]}")));
    }

    // ------------------------------------------------------------ version and the background match

    @Test
    void aChangedListMovesTheVersionAndAsksForAMatchAfterTheFlush() throws Exception {
        blog("wrbone");
        TestUtils.endSession(true);
        String before = read().path("version").asString();

        JsonNode saved = save(200, "{\"relatedBlogs\":[\"wrbone\"]}");

        assertNotEquals(before, saved.path("version").asString());
        assertEquals(saved.path("version").asString(), read().path("version").asString());
        InOrder order = inOrder(tier, related);
        order.verify(tier).flush();
        order.verify(related).requestMatch();
    }

    @Test
    void aSaveThatLeavesTheListAsItWasAsksForNoMatch() throws Exception {
        blog("wrbone");
        TestUtils.endSession(true);
        save(200, "{\"relatedBlogs\":[\"wrbone\"]}");
        verify(related).requestMatch();

        save(200, "{\"tagline\":\"Other\"}");
        save(200, "{\"relatedBlogs\":[\"WRBONE\"]}");

        verify(related).requestMatch();
    }

    /**
     * The list has effect only while the blog may show other blogs ("more from
     * the site" on, no custom domain), so a save that changes that changes what
     * the match reads: it asks for one, after the flush, as a changed list
     * does. A save that leaves it as it was does not.
     */
    @Test
    void aSaveThatChangesWhetherTheBlogMayShowOtherBlogsAsksForAMatch() throws Exception {
        save(200, "{\"showMoreFromSite\":false}");
        verify(related, times(1)).requestMatch();
        save(200, "{\"showMoreFromSite\":true}");
        verify(related, times(2)).requestMatch();
        InOrder order = inOrder(tier, related);
        order.verify(tier).flush();
        order.verify(related).requestMatch();

        save(200, "{\"customDomain\":\"wrbmain.example.org\"}");
        verify(related, times(3)).requestMatch();
        // while it has a domain of its own it shows no other blogs either way
        save(200, "{\"showMoreFromSite\":false}");
        save(200, "{\"showMoreFromSite\":true}");
        verify(related, times(3)).requestMatch();
        save(200, "{\"clear\":[\"customDomain\"]}");
        verify(related, times(4)).requestMatch();

        save(200, "{\"tagline\":\"Unrelated\"}");
        verify(related, times(4)).requestMatch();
    }

    // ------------------------------------------------------------ who reads it

    @Test
    void aReadRoleTokenDoesNotSeeTheField() throws Exception {
        blog("wrbone");
        TestUtils.endSession(true);
        save(200, "{\"relatedBlogs\":[\"wrbone\"]}");

        assertEquals(List.of("wrbone"), readDirect(null).relatedBlogs(), "the owner's session sees it");
        assertNull(readDirect(ApiToken.Role.READ).relatedBlogs());
        assertNull(readDirect(ApiToken.Role.POST).relatedBlogs());
    }

    // ------------------------------------------------------------ helpers

    private Weblog blog(String handle) throws Exception {
        Weblog weblog = TestUtils.setupWeblog(handle, user);
        blogIds.add(weblog.getId());
        return weblog;
    }

    private Weblog actionWeblog() throws Exception {
        return TestUtils.weblogger().getWeblogManager().getWeblogByHandle(main.getHandle(), null);
    }

    private JsonNode save(int status, String json) throws Exception {
        try {
            String body = mvc.perform(patch("/v1/weblogs/" + main.getHandle()).requestAttr("actionWeblog", actionWeblog())
                            .contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(r -> assertEquals(status, r.getResponse().getStatus(), r.getResponse().getContentAsString()))
                    .andReturn().getResponse().getContentAsString();
            return new ObjectMapper().readTree(body);
        } finally {
            TestUtils.endSession(false);
        }
    }

    private JsonNode read() throws Exception {
        try {
            return new ObjectMapper().readTree(mvc.perform(get("/v1/weblogs/" + main.getHandle())
                            .requestAttr("actionWeblog", actionWeblog())
                            .requestAttr("authenticatedUser", TestUtils.getManagedUser(user)))
                    .andReturn().getResponse().getContentAsString());
        } finally {
            TestUtils.endSession(false);
        }
    }

    /** The read as a session (null) or a token of {@code role}, held by the blog's owner. */
    private AdminDtos.WeblogView readDirect(ApiToken.Role role) throws Exception {
        SecurityContextHolder.clearContext();
        if (role != null) {
            UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(user.getUserName(),
                    null, List.of());
            auth.setDetails(new ApiPrincipal(user.getUserName(), null, role, "t1"));
            SecurityContextHolder.getContext().setAuthentication(auth);
        }
        WeblogReadApi api = new WeblogReadApi();
        api.weblogger = tier;
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("actionWeblog")).thenReturn(actionWeblog());
        when(request.getAttribute("authenticatedUser")).thenReturn(TestUtils.getManagedUser(user));
        try {
            return api.get(request);
        } finally {
            TestUtils.endSession(false);
        }
    }

    private Set<String> storedIds() throws Exception {
        try {
            return new HashSet<>(TestUtils.weblogger().getWeblogManager().getWeblog(main.getId())
                    .getRelatedWeblogIds());
        } finally {
            TestUtils.endSession(false);
        }
    }

    private static List<String> handles(JsonNode view) {
        List<String> handles = new ArrayList<>();
        view.path("relatedBlogs").forEach(h -> handles.add(h.asString()));
        return handles;
    }

    private static String json(List<String> handles) {
        return "[\"" + String.join("\",\"", handles) + "\"]";
    }
}
