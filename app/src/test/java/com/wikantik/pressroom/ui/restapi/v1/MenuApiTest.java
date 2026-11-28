package com.wikantik.pressroom.ui.restapi.v1;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.wikantik.pressroom.pojos.ApiToken;
import com.wikantik.pressroom.pojos.MenuKind;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * A weblog's menu over the API (spec 2026-11-28-sites-from-pages-design,
 * Phase 1, AC 5 to 7): {@code GET} and {@code PUT /v1/weblogs/{handle}/menu}
 * round-trip a menu, a refused item is a 400 on its index, and the routes
 * take the Weblog Settings page's permission (the weblog's {@code ADMIN},
 * with an {@code ADMIN} token), so another blog's menu is a 404. Dispatched
 * behind the production interceptors ({@link MenuApiDispatch}).
 */
class MenuApiTest {

    private static final String OWN = "/v1/weblogs/own/menu";
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String FULL_MENU = """
            {"items": [
              {"label": "About us", "kind": "PAGE", "page": "about"},
              {"kind": "POSTS"},
              {"kind": "CATEGORY", "category": "travel"},
              {"label": "Shop", "kind": "URL", "url": "https://shop.example.com/"}
            ]}""";

    private static MenuApiDispatch site;

    @BeforeAll
    static void setUpSite() {
        site = new MenuApiDispatch();
    }

    @AfterAll
    static void tearDownSite() {
        site.close();
    }

    @BeforeEach
    void resetSite() throws Exception {
        site.reset();
    }

    private static JsonNode body(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static int status(MvcResult result) {
        return result.getResponse().getStatus();
    }

    private void assertNothingReplaced() throws Exception {
        verify(site.tier.weblogMenuManager(), never()).replaceMenu(any(), any());
    }

    /** AC 7: what a PUT stores, a GET reads back, item for item. */
    @Test
    void getPutRoundTrip() throws Exception {
        site.signIn("owen", null, ApiToken.Role.ADMIN);
        assertEquals(0, body(site.send("GET", OWN, null)).get("items").size(), "no menu yet");

        MvcResult put = site.send("PUT", OWN, FULL_MENU);
        assertEquals(200, status(put), put.getResponse().getContentAsString());

        JsonNode items = body(site.send("GET", OWN, null)).get("items");
        assertEquals(body(put), body(site.send("GET", OWN, null)), "the PUT answers the menu it stored");
        assertEquals(4, items.size());
        assertEquals("About us", items.get(0).get("label").asString());
        assertEquals("PAGE", items.get(0).get("kind").asString());
        assertEquals("about", items.get(0).get("page").asString());
        assertEquals("POSTS", items.get(1).get("kind").asString());
        assertFalse(items.get(1).hasNonNull("label"), items.toString());
        assertEquals("travel", items.get(2).get("category").asString());
        assertEquals("https://shop.example.com/", items.get(3).get("url").asString());

        List<WeblogMenuItem> stored = site.tier.weblogMenuManager().getMenu(site.weblog("own"));
        assertEquals(List.of(MenuKind.PAGE, MenuKind.POSTS, MenuKind.CATEGORY, MenuKind.URL),
                stored.stream().map(WeblogMenuItem::getKind).toList());

        MvcResult cleared = site.send("PUT", OWN, "{\"items\": []}");
        assertEquals(200, status(cleared));
        assertEquals(0, body(site.send("GET", OWN, null)).get("items").size(), "an empty list removes the menu");
    }

    /** AC 5: an outside address that is not http(s) or mailto is refused on its item's index. */
    @Test
    void putRefusesBadSchemeWith400OnTheItemsIndex() throws Exception {
        site.signIn("owen", null, ApiToken.Role.ADMIN);

        MvcResult result = site.send("PUT", OWN, """
                {"items": [{"kind": "POSTS"}, {"label": "Click", "kind": "URL", "url": "javascript:alert(1)"}]}""");

        assertEquals(400, status(result), result.getResponse().getContentAsString());
        JsonNode problem = body(result);
        assertEquals("menuItem.urlInvalid", problem.get("code").asString());
        assertEquals("items[1].url", problem.get("errors").get(0).get("field").asString());
        assertEquals("menuItem.urlInvalid", problem.get("errors").get(0).get("code").asString());
        assertNothingReplaced();
    }

    @Test
    void putReportsEveryItemErrorByIndex() throws Exception {
        site.signIn("owen", null, ApiToken.Role.ADMIN);

        MvcResult result = site.send("PUT", OWN, """
                {"items": [
                  {"kind": "PAGE", "page": "theirs"},
                  {"kind": "POSTS"},
                  {"kind": "URL", "url": "//evil.example"},
                  {"kind": "CATEGORY", "category": "travel", "url": "https://example.com/"},
                  {"kind": "SHOP"}
                ]}""");

        assertEquals(400, status(result), result.getResponse().getContentAsString());
        JsonNode problem = body(result);
        assertEquals("request.invalidFields", problem.get("code").asString());
        List<String> fields = new ArrayList<>();
        List<String> codes = new ArrayList<>();
        problem.get("errors").forEach(e -> {
            fields.add(e.get("field").asString());
            codes.add(e.get("code").asString());
        });
        assertEquals(List.of("items[0].page", "items[2].label", "items[2].url", "items[3].url", "items[4].kind"),
                fields);
        assertEquals(List.of("menuItem.pageUnknown", "field.required", "menuItem.urlInvalid",
                "menuItem.fieldNotForKind", "menuItem.kindUnknown"), codes);
        assertNothingReplaced();
    }

    @Test
    void putWithoutItemsOrWithTooManyIsRefused() throws Exception {
        site.signIn("owen", null, ApiToken.Role.ADMIN);

        MvcResult missing = site.send("PUT", OWN, "{}");
        assertEquals(400, status(missing));
        assertEquals("field.required", body(missing).get("code").asString());
        assertEquals("items", body(missing).get("errors").get(0).get("field").asString());

        StringBuilder many = new StringBuilder("{\"items\": [");
        for (int i = 0; i < 51; i++) {
            many.append(i == 0 ? "" : ",").append("{\"kind\": \"POSTS\"}");
        }
        MvcResult tooMany = site.send("PUT", OWN, many.append("]}").toString());
        assertEquals(400, status(tooMany));
        assertEquals("menu.tooMany", body(tooMany).get("code").asString());
        assertNothingReplaced();
    }

    /** AC 7: a blog the caller holds no role on, or one its token is not pinned to, is a 404 both ways. */
    @Test
    void anotherBlogsMenuIs404OnGetAndPut() throws Exception {
        site.signIn("owen", null, ApiToken.Role.ADMIN);
        assertEquals(404, status(site.send("GET", "/v1/weblogs/foreign/menu", null)));
        assertEquals(404, status(site.send("PUT", "/v1/weblogs/foreign/menu", FULL_MENU)));

        site.signIn("owen", "own", ApiToken.Role.ADMIN);
        MvcResult pinnedElsewhere = site.send("GET", "/v1/weblogs/other/menu", null);
        assertEquals(404, status(pinnedElsewhere));
        assertEquals(404, status(site.send("PUT", "/v1/weblogs/other/menu", FULL_MENU)));
        assertEquals(200, status(site.send("GET", OWN, null)), "the blog it is pinned to answers");

        verify(site.tier.weblogMenuManager(), never()).getMenu(site.weblog("foreign"));
        verify(site.tier.weblogMenuManager(), never()).getMenu(site.weblog("other"));
        assertNothingReplaced();
    }

    /** AC 6: a saved menu goes through the manager's replace, which moves lastModified, and is committed. */
    @Test
    void putMovesLastModified() throws Exception {
        site.signIn("owen", null, ApiToken.Role.ADMIN);
        int flushesBefore = site.tier.flushCount();

        assertEquals(200, status(site.send("PUT", OWN, FULL_MENU)));

        InOrder order = inOrder(site.tier.weblogMenuManager(), site.tier.weblogger());
        order.verify(site.tier.weblogMenuManager()).replaceMenu(any(), any());
        order.verify(site.tier.weblogger()).flush();
        verify(site.tier.weblogMenuManager()).replaceMenu(org.mockito.ArgumentMatchers.same(site.weblog("own")),
                any());
        assertEquals(flushesBefore + 1, site.tier.flushCount(), "committed once");
    }

    /** The settings page's permission: an ADMIN token, and the weblog's ADMIN. */
    @Test
    void nonAdminTokenRefused() throws Exception {
        for (ApiToken.Role role : List.of(ApiToken.Role.READ, ApiToken.Role.POST)) {
            site.signIn("owen", null, role);
            MvcResult get = site.send("GET", OWN, null);
            assertEquals(403, status(get), role + " GET");
            assertEquals("token.notAdminScoped", body(get).get("code").asString());
            assertEquals(403, status(site.send("PUT", OWN, FULL_MENU)), role + " PUT");
        }

        // A member below the weblog's ADMIN, with an ADMIN token.
        site.signIn("owen", null, ApiToken.Role.ADMIN);
        MvcResult member = site.send("PUT", "/v1/weblogs/member/menu", FULL_MENU);
        assertEquals(403, status(member));
        assertEquals("auth.noPermission", body(member).get("code").asString());
        assertEquals(403, status(site.send("GET", "/v1/weblogs/member/menu", null)));
        assertNothingReplaced();
    }

    /** The site space is never a blog with a menu over the API, site admin or not. */
    @Test
    void siteSpaceHandleIs404() throws Exception {
        site.signIn("root", null, ApiToken.Role.ADMIN);

        assertEquals(404, status(site.send("GET", "/v1/weblogs/site/menu", null)));
        assertEquals(404, status(site.send("PUT", "/v1/weblogs/site/menu", "{\"items\": [{\"kind\": \"POSTS\"}]}")));
        assertEquals(200, status(site.send("GET", "/v1/weblogs/foreign/menu", null)),
                "a site admin reaches any blog's menu");
        assertNothingReplaced();
    }
}
