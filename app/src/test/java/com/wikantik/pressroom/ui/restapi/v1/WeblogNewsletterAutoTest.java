package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.newsletter.EntryMailer;
import com.wikantik.pressroom.pojos.ApiToken;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.ui.restapi.auth.ApiPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.util.List;

import static com.wikantik.pressroom.ui.restapi.v1.ProblemAsserts.oneField;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

/**
 * "Email new posts automatically" over {@code PATCH /v1/weblogs/{handle}}: who may change it and what it needs
 * (spec 2026-12-23-automatic-newsletter-design.md, items 4, 10 and 11).
 */
class WeblogNewsletterAutoTest {

    private static final String LIST = "2f0f1b0c-1111-2222-3333-444455556666";
    private static final String OTHER_LIST = "3f0f1b0c-1111-2222-3333-444455556666";
    private static final String ON = "{\"newsletterAuto\":true}";
    private static final String OFF = "{\"newsletterAuto\":false}";

    private final EntryMailer mailer = mock(EntryMailer.class);
    private User user;
    private Weblog blog;
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("autouser" + System.nanoTime());
        blog = TestUtils.setupWeblog("auto" + System.nanoTime(), user);
        TestUtils.endSession(true);
        TestUtils.setRuntimeProperty(EntryMailer.POSTAL_ADDRESS, "1 Main St");
        when(mailer.isConfigured()).thenReturn(true);
        Weblogger tier = mock(Weblogger.class, delegatesTo(TestUtils.weblogger()));
        doReturn(mailer).when(tier).getEntryMailer();
        WeblogSettingsApi settings = new WeblogSettingsApi();
        settings.weblogger = tier;
        mvc = MockMvcBuilders.standaloneSetup(settings).setControllerAdvice(new ApiExceptionHandler()).build();
        signedIn();
        save(200, "{\"newsletterListUuid\":\"" + LIST + "\"}");
    }

    @AfterEach
    void tearDown() throws Exception {
        SecurityContextHolder.clearContext();
        TestUtils.endSession(false);
        TestUtils.setRuntimeProperty(EntryMailer.POSTAL_ADDRESS, "");
        TestUtils.teardownWeblog(blog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void turningItOnKeepsTheMomentAndTurningItOffForgetsIt() throws Exception {
        Timestamp before = new Timestamp(System.currentTimeMillis());

        JsonNode on = save(200, ON);

        assertTrue(on.get("newsletterAuto").asBoolean());
        Timestamp since = since();
        assertNotNull(since);
        assertEquals(since.toInstant().toString(), on.get("newsletterAutoSince").asString());
        assertFalse(since.before(before), since + " before " + before);

        assertEquals(on.get("version"), save(200, ON).get("version"));
        assertEquals(since, since(), "on again changes nothing");

        JsonNode off = save(200, OFF);
        assertFalse(off.get("newsletterAuto").asBoolean());
        assertNull(off.get("newsletterAutoSince"));
        assertNotEquals(on.get("version"), off.get("version"));
        assertNull(since());
    }

    @Test
    void aTokenChangesNeitherTheSettingNorTheListItMailsTo() throws Exception {
        token();
        assertEquals("auth.sessionOnly", save(403, ON).get("code").asString());
        assertNull(since());
        assertFalse(save(200, OFF).get("newsletterAuto").asBoolean(), "the value it has is no change");
        save(200, "{\"newsletterListUuid\":\"" + OTHER_LIST + "\"}");

        signedIn();
        save(200, ON);
        token();
        assertEquals("auth.sessionOnly", save(403, OFF).get("code").asString());
        assertEquals("auth.sessionOnly", save(403, "{\"newsletterListUuid\":\"" + LIST + "\"}").get("code").asString());
        assertEquals("auth.sessionOnly", save(403, "{\"clear\":[\"newsletterListUuid\"]}").get("code").asString());
        assertNotNull(since());
        save(200, "{\"newsletterAuto\":true,\"newsletterListUuid\":\"" + OTHER_LIST + "\",\"tagline\":\"New\"}");
    }

    @Test
    void itNeedsAListBothWhenTurnedOnAndWhileItIsOn() throws Exception {
        String refusal = "newsletterAuto needs a newsletter list: set newsletterListUuid first, or in the same "
                + "request.";
        save(200, ON);
        oneField(save(400, "{\"clear\":[\"newsletterListUuid\"]}"), "newsletterListUuid", "newsletterAuto.noList",
                refusal);

        save(200, "{\"newsletterAuto\":false,\"clear\":[\"newsletterListUuid\"]}");
        oneField(save(400, ON), "newsletterListUuid", "newsletterAuto.noList", refusal);
        save(200, "{\"newsletterAuto\":true,\"newsletterListUuid\":\"" + LIST + "\"}");
    }

    @Test
    void itNeedsASiteThatCanSendAndSayWhereItIs() throws Exception {
        when(mailer.isConfigured()).thenReturn(false);
        oneField(save(400, ON), "newsletterAuto", "newsletterAuto.notConfigured",
                "newsletterAuto needs the site's Listmonk API credentials, which are not configured.");

        when(mailer.isConfigured()).thenReturn(true);
        TestUtils.setRuntimeProperty(EntryMailer.POSTAL_ADDRESS, " ");
        oneField(save(400, ON), "newsletterAuto", "newsletterAuto.noPostalAddress",
                "newsletterAuto needs the site setting newsletter.postalAddress, which is empty.");
        assertNull(since());
    }

    /** What the site lost since must not keep the blog's owner from saving, least of all from turning it off. */
    @Test
    void aBlogThatHasItOnIsNotJudgedAgain() throws Exception {
        save(200, ON);
        when(mailer.isConfigured()).thenReturn(false);
        TestUtils.setRuntimeProperty(EntryMailer.POSTAL_ADDRESS, "");

        save(200, "{\"newsletterAuto\":true,\"newsletterListUuid\":\"" + OTHER_LIST + "\"}");
        save(200, OFF);
    }

    /** 14. One entry says when it goes out; a list, which would need a query per row, does not. */
    @Test
    void aPublishedEntrySaysWhenItIsMailedAndAListDoesNot() throws Exception {
        save(200, ON);
        WeblogEntry entry = TestUtils.setupWeblogEntry("waits", TestUtils.getManagedWebsite(blog),
                TestUtils.getManagedUser(user), WeblogEntry.PubStatus.PUBLISHED);
        TestUtils.endSession(true);
        EntriesApi entries = new EntriesApi();
        entries.weblogger = TestUtils.weblogger();
        MockMvc reads = MockMvcBuilders.standaloneSetup(entries).setControllerAdvice(new ApiExceptionHandler()).build();
        String base = "/v1/weblogs/" + blog.getHandle() + "/entries";

        JsonNode one = read(reads, base + "/" + entry.getId());
        JsonNode list = read(reads, base);

        assertEquals("WAITING", one.get("newsletterAuto").get("state").asString());
        assertNotNull(one.get("newsletterAuto").get("at"));
        assertEquals(entry.getId(), list.get("items").get(0).get("id").asString());
        assertNull(list.get("items").get(0).get("newsletterAuto"));
    }

    private JsonNode read(MockMvc reads, String path) throws Exception {
        try {
            return new ObjectMapper().readTree(reads.perform(get(path)
                            .requestAttr("actionWeblog", TestUtils.weblogger().getWeblogManager().getWeblog(blog.getId())))
                    .andReturn().getResponse().getContentAsString());
        } finally {
            TestUtils.endSession(false);
        }
    }

    private void signedIn() {
        authenticate(new WebAuthenticationDetails(new MockHttpServletRequest()));
    }

    private void token() {
        authenticate(new ApiPrincipal(user.getUserName(), null, ApiToken.Role.ADMIN, "t1"));
    }

    private void authenticate(Object details) {
        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(user.getUserName(), null, List.of());
        auth.setDetails(details);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private JsonNode save(int status, String json) throws Exception {
        try {
            String body = mvc.perform(patch("/v1/weblogs/" + blog.getHandle())
                            .requestAttr("actionWeblog", TestUtils.weblogger().getWeblogManager().getWeblog(blog.getId()))
                            .contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(r -> assertEquals(status, r.getResponse().getStatus(), r.getResponse().getContentAsString()))
                    .andReturn().getResponse().getContentAsString();
            return new ObjectMapper().readTree(body);
        } finally {
            TestUtils.endSession(false);
        }
    }

    private Timestamp since() throws Exception {
        try {
            return TestUtils.weblogger().getWeblogManager().getWeblog(blog.getId()).getNewsletterAutoSince();
        } finally {
            TestUtils.endSession(false);
        }
    }
}
