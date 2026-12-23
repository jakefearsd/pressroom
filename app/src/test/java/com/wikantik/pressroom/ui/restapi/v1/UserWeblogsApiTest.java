package com.wikantik.pressroom.ui.restapi.v1;

import java.util.List;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.pojos.RuntimeConfigProperty;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPermission;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The session-only membership writes from a person's or agent's page and the Users screen (SA-18), judged by the rules
 * in {@code Memberships}: a weblog keeps one admin, nothing new is granted while group blogging is off, a reader is
 * never granted, the site space is never offered. Who may call them is the interceptors' and is swept elsewhere.
 */
class UserWeblogsApiTest {

    private static final String URL = "/v1/admin/users/carol/weblogs";

    private SessionOnlyApiSupport support;
    private UserManager users;
    private Weblog blog;
    private User carol;

    @BeforeEach
    void setUp() throws Exception {
        support = new SessionOnlyApiSupport(new UserWeblogsApi());
        users = support.tier.userManager();
        blog = new Weblog();
        blog.setId("b1");
        blog.setHandle("myblog");
        blog.setName("My blog");
        when(support.tier.weblogManager().getWeblogByHandle("myblog", null)).thenReturn(blog);
        carol = new User();
        carol.setUserName("carol");
        carol.setKind(User.Kind.PERSON);
        when(users.getUserByUserName("carol", null)).thenReturn(carol);
        when(users.checkPermission(any(), any())).thenReturn(true);
        when(support.tier.propertiesManager().getProperty("groupblogging.enabled"))
                .thenReturn(new RuntimeConfigProperty("groupblogging.enabled", "true"));
    }

    @AfterEach
    void tearDown() {
        support.detach();
    }

    private WeblogPermission holds(String userName, String... actions) {
        WeblogPermission permission = new WeblogPermission(blog, List.of(actions));
        permission.setUserName(userName);
        return permission;
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b,
            String body) throws Exception {
        return support.send(b, body);
    }

    private static void refused(ResultActions r, int status, String code) throws Exception {
        SessionOnlyApiSupport.refused(r, status, code);
    }

    // ------------------------------------------------------------------ several weblogs at once

    private Weblog another(String handle) throws Exception {
        Weblog weblog = new Weblog();
        weblog.setId(handle + "-id");
        weblog.setHandle(handle);
        weblog.setName(handle);
        when(support.tier.weblogManager().getWeblogByHandle(handle, null)).thenReturn(weblog);
        return weblog;
    }

    private static WeblogPermission on(Weblog weblog, String userName, String... actions) {
        WeblogPermission permission = new WeblogPermission(weblog, List.of(actions));
        permission.setUserName(userName);
        return permission;
    }

    private User person(String userName) throws Exception {
        User user = new User();
        user.setUserName(userName);
        user.setKind(User.Kind.PERSON);
        user.setEnabled(Boolean.TRUE);
        when(users.getUserByUserName(userName, null)).thenReturn(user);
        return user;
    }

    @Test
    void severalLevelsAreSavedTogether() throws Exception {
        Weblog second = another("second");
        Weblog third = another("third");
        Weblog fourth = another("fourth");
        when(users.getWeblogPermission(second, carol)).thenReturn(on(second, "carol", "post"));
        when(users.getWeblogPermission(third, carol)).thenReturn(on(third, "carol", "post"));
        when(users.getWeblogPermission(fourth, carol)).thenReturn(on(fourth, "carol", "admin"));

        ResultActions result = send(patch(URL), """
                {"changes":[{"handle":"myblog","permission":"ADMIN"},{"handle":"second","permission":"EDIT_DRAFT"},
                 {"handle":"third","permission":"NONE"},{"handle":"fourth","permission":"ADMIN"}]}""");

        assertEquals(200, SessionOnlyApiSupport.status(result));
        verify(users).grantWeblogPermission(blog, carol, List.of("admin"));
        verify(users).revokeWeblogPermission(second, carol, WeblogPermission.ALL_ACTIONS);
        verify(users).grantWeblogPermission(second, carol, List.of("edit_draft"));
        verify(users).revokeWeblogPermission(third, carol, WeblogPermission.ALL_ACTIONS);
        verify(users, never()).revokeWeblogPermission(eq(fourth), any(), any());
        verify(users, never()).grantWeblogPermission(eq(fourth), any(), any());
        verify(support.tier.weblogger()).flush();
    }

    /** Nothing is written when any one of the changes is refused, and the refusal names each weblog it is about. */
    @Test
    void severalChangesAreAllOrNothingAndTheRefusalNamesTheWeblogs() throws Exception {
        Weblog second = another("second");
        WeblogPermission only = on(second, "carol", "admin");
        when(users.getWeblogPermission(second, carol)).thenReturn(only);
        when(users.getWeblogPermissions(second)).thenReturn(List.of(only));

        ResultActions result = send(patch(URL), """
                {"changes":[{"handle":"myblog","permission":"POST"},{"handle":"second","permission":"NONE"}]}""");

        refused(result, 409, "member.lastAdminOf");
        assertTrue(SessionOnlyApiSupport.body(result).path("detail").asString().contains("second"));
        verify(users, never()).grantWeblogPermission(any(), any(), any());
        verify(users, never()).revokeWeblogPermission(any(), any(), any());
    }

    @Test
    void severalChangesRefuseWhatNoMembershipMayBe() throws Exception {
        refused(send(patch(URL), "{}"), 400, "field.required");
        refused(send(patch(URL), "{\"changes\":[]}"), 400, "field.required");
        refused(send(patch(URL), "{\"changes\":[null]}"), 400, "userWeblogs.weblogUnknown");
        refused(send(patch(URL), "{\"changes\":[{\"handle\":\"nope\",\"permission\":\"POST\"}]}"), 400,
                "userWeblogs.weblogUnknown");
        Weblog site = another("site");
        site.setSiteSpace(true);
        refused(send(patch(URL), "{\"changes\":[{\"handle\":\"site\",\"permission\":\"POST\"}]}"), 400,
                "userWeblogs.weblogUnknown");
        refused(send(patch(URL), "{\"changes\":[{\"handle\":\"myblog\",\"permission\":\"OWNER\"}]}"), 400,
                "member.levelInvalid");
        when(support.tier.propertiesManager().getProperty("groupblogging.enabled"))
                .thenReturn(new RuntimeConfigProperty("groupblogging.enabled", "false"));
        refused(send(patch(URL), "{\"changes\":[{\"handle\":\"myblog\",\"permission\":\"POST\"}]}"), 409,
                "member.groupBloggingOff");
        when(users.checkPermission(any(), any())).thenReturn(false);
        refused(send(patch(URL), "{\"changes\":[{\"handle\":\"myblog\",\"permission\":\"POST\"}]}"), 400,
                "member.readerAccount");
        verify(users, never()).grantWeblogPermission(any(), any(), any());
    }

    /** With group blogging off an operator can still lower or remove what is there. */
    @Test
    void severalChangesToMembershipsHeldGoThroughWithGroupBloggingOff() throws Exception {
        when(support.tier.propertiesManager().getProperty("groupblogging.enabled"))
                .thenReturn(new RuntimeConfigProperty("groupblogging.enabled", "false"));
        when(users.getWeblogPermission(blog, carol)).thenReturn(holds("carol", "post"));

        assertEquals(200, SessionOnlyApiSupport.status(
                send(patch(URL), "{\"changes\":[{\"handle\":\"myblog\",\"permission\":\"NONE\"}]}")));
        verify(users).revokeWeblogPermission(blog, carol, WeblogPermission.ALL_ACTIONS);
    }

    @Test
    void anUnknownAccountIs404() throws Exception {
        refused(send(patch("/v1/admin/users/ghost/weblogs"),
                "{\"changes\":[{\"handle\":\"myblog\",\"permission\":\"POST\"}]}"), 404, "user.notFound");
    }

    /** The Members page forbids changing one's own role; here only the last-administrator rule holds. */
    @Test
    void anAdminMayDemoteThemselvesHere() throws Exception {
        WeblogPermission mine = holds("carol", "admin");
        when(users.getWeblogPermission(blog, carol)).thenReturn(mine);
        when(users.getWeblogPermissions(blog)).thenReturn(List.of(mine, holds("owen", "admin")));
        support.admin.setUserName("carol");

        assertEquals(200, SessionOnlyApiSupport.status(
                send(patch(URL), "{\"changes\":[{\"handle\":\"myblog\",\"permission\":\"POST\"}]}")));
        verify(users).grantWeblogPermission(blog, carol, List.of("post"));
    }

    // ------------------------------------------------------------------ taking weblogs over

    private static final String TAKE_OVER = URL + "/take-over";

    @Test
    void takingOverMakesTheAccountAdministratorAndRemovesTheOthers() throws Exception {
        carol.setEnabled(Boolean.TRUE);
        Weblog second = another("second");
        User owen = person("owen");
        WeblogPermission owensFirst = holds("owen", "admin");
        WeblogPermission postersFirst = holds("pat", "post");
        WeblogPermission owensSecond = on(second, "owen", "admin");
        WeblogPermission carolsSecond = on(second, "carol", "post");
        when(users.getWeblogPermissions(blog)).thenReturn(List.of(owensFirst, postersFirst));
        when(users.getWeblogPermissions(second)).thenReturn(List.of(owensSecond, carolsSecond));
        when(users.getWeblogPermission(second, carol)).thenReturn(carolsSecond);

        ResultActions result = send(post(TAKE_OVER),
                "{\"handles\":[\"myblog\",\"second\",\"second\"],\"others\":\"REMOVE\"}");

        assertEquals(200, SessionOnlyApiSupport.status(result));
        verify(users).grantWeblogPermission(blog, carol, List.of("admin"));
        verify(users).revokeWeblogPermission(second, carol, WeblogPermission.ALL_ACTIONS);
        verify(users).grantWeblogPermission(second, carol, List.of("admin"));
        verify(users).revokeWeblogPermission(blog, owen, WeblogPermission.ALL_ACTIONS);
        verify(users).revokeWeblogPermission(second, owen, WeblogPermission.ALL_ACTIONS);
        verify(users, never()).grantWeblogPermission(any(), eq(owen), any());
        // pat writes there and is no administrator: not one of "the others".
        verify(users, never()).getUserByUserName("pat", null);
        verify(support.tier.weblogger()).flush();
    }

    @Test
    void takingOverCanLeaveTheOthersAsAuthorsOrAsTheyAre() throws Exception {
        carol.setEnabled(Boolean.TRUE);
        User owen = person("owen");
        when(users.getWeblogPermission(blog, carol)).thenReturn(holds("carol", "admin"));
        when(users.getWeblogPermissions(blog)).thenReturn(List.of(holds("owen", "admin"), holds("carol", "admin")));

        assertEquals(200, SessionOnlyApiSupport.status(
                send(post(TAKE_OVER), "{\"handles\":[\"myblog\"],\"others\":\"KEEP\"}")));
        verify(users, never()).revokeWeblogPermission(any(), any(), any());
        verify(users, never()).grantWeblogPermission(any(), any(), any());

        assertEquals(200, SessionOnlyApiSupport.status(
                send(post(TAKE_OVER), "{\"handles\":[\"myblog\"],\"others\":\"AUTHOR\"}")));
        verify(users).revokeWeblogPermission(blog, owen, WeblogPermission.ALL_ACTIONS);
        verify(users).grantWeblogPermission(blog, owen, List.of("post"));
        verify(users, never()).revokeWeblogPermission(blog, carol, WeblogPermission.ALL_ACTIONS);
    }

    /** A role whose account is gone cannot be revoked through it, and must not stop the rest. */
    @Test
    void takingOverSkipsARoleWhoseAccountIsGone() throws Exception {
        carol.setEnabled(Boolean.TRUE);
        when(users.getWeblogPermissions(blog)).thenReturn(List.of(holds("ghost", "admin")));

        assertEquals(200, SessionOnlyApiSupport.status(
                send(post(TAKE_OVER), "{\"handles\":[\"myblog\"],\"others\":\"REMOVE\"}")));
        verify(users).grantWeblogPermission(blog, carol, List.of("admin"));
        verify(users, never()).revokeWeblogPermission(any(), any(), any());
    }

    @Test
    void takingOverRefusesWhatWouldLeaveAWeblogInNobodysHands() throws Exception {
        String everyone = "{\"handles\":[\"myblog\"],\"others\":\"REMOVE\"}";
        carol.setEnabled(Boolean.FALSE);
        refused(send(post(TAKE_OVER), everyone), 400, "member.userUnknown");
        carol.setEnabled(Boolean.TRUE);
        carol.setKind(User.Kind.AGENT);
        refused(send(post(TAKE_OVER), everyone), 400, "member.agentTakesOver");
        carol.setKind(User.Kind.PERSON);
        refused(send(post(TAKE_OVER), "{\"handles\":[],\"others\":\"REMOVE\"}"), 400, "field.required");
        refused(send(post(TAKE_OVER), "{\"others\":\"REMOVE\"}"), 400, "field.required");
        refused(send(post(TAKE_OVER), "{\"handles\":[\"nope\"],\"others\":\"REMOVE\"}"), 400,
                "userWeblogs.weblogUnknown");
        refused(send(post(TAKE_OVER), "{\"handles\":[\"myblog\"]}"), 400, "parameter.invalidValue");
        refused(send(post(TAKE_OVER), "{\"handles\":[\"myblog\"],\"others\":\"remove\"}"), 400,
                "parameter.invalidValue");
        when(support.tier.propertiesManager().getProperty("groupblogging.enabled"))
                .thenReturn(new RuntimeConfigProperty("groupblogging.enabled", "false"));
        refused(send(post(TAKE_OVER), everyone), 409, "member.groupBloggingOff");
        when(users.checkPermission(any(), any())).thenReturn(false);
        refused(send(post(TAKE_OVER), everyone), 400, "member.readerAccount");
        verify(users, never()).grantWeblogPermission(any(), any(), any());
        verify(users, never()).revokeWeblogPermission(any(), any(), any());
    }
}
