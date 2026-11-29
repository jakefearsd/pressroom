package com.wikantik.pressroom.ui.restapi.v1;

import java.nio.charset.StandardCharsets;
import java.util.List;

import com.wikantik.pressroom.pojos.ApiToken;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.ui.controllers.MenuRules;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * A menu PAGE item may show its children (spec 2026-11-28-sites-phase6-page-hierarchy, "REST API
 * and MCP"; criteria 12 and 19): {@code children} round-trips on a PAGE item, an omitted one is
 * false so an existing agent's PUT keeps its menu exactly, and {@code true} on any other kind is a
 * 400 on that item's {@code children}. Dispatched behind the production interceptors
 * ({@link MenuApiDispatch}).
 */
class MenuApiChildrenTest {

    private static final String OWN = "/v1/weblogs/own/menu";
    private static final ObjectMapper JSON = new ObjectMapper();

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
        site.signIn("owen", null, ApiToken.Role.ADMIN);
    }

    private static JsonNode body(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void childrenTrueOnPageRoundTrips() throws Exception {
        MvcResult put = site.send("PUT", OWN, """
                {"items": [{"kind": "PAGE", "page": "about", "children": true}, {"kind": "POSTS"}]}""");

        assertEquals(200, put.getResponse().getStatus(), put.getResponse().getContentAsString());
        JsonNode items = body(site.send("GET", OWN, null)).get("items");
        assertTrue(items.get(0).get("children").asBoolean());
        assertFalse(items.get(1).get("children").asBoolean());
        assertEquals(body(put), body(site.send("GET", OWN, null)), "the PUT answers the menu it stored");
        List<WeblogMenuItem> stored = site.tier.weblogMenuManager().getMenu(site.weblog("own"));
        assertTrue(stored.get(0).isShowChildren());
        assertFalse(stored.get(1).isShowChildren());
    }

    @Test
    void childrenTrueOnNonPageIs400OnItemsIChildren() throws Exception {
        MvcResult result = site.send("PUT", OWN, """
                {"items": [
                  {"kind": "PAGE", "page": "about", "children": true},
                  {"kind": "POSTS", "children": true},
                  {"kind": "CATEGORY", "category": "travel", "children": true},
                  {"label": "Shop", "kind": "URL", "url": "https://shop.example.com/", "children": true}
                ]}""");

        assertEquals(400, result.getResponse().getStatus(), result.getResponse().getContentAsString());
        JsonNode errors = body(result).get("errors");
        assertEquals(3, errors.size(), errors.toString());
        List<String> fields = List.of(errors.get(0).get("field").asString(), errors.get(1).get("field").asString(),
                errors.get(2).get("field").asString());
        assertEquals(List.of("items[1].children", "items[2].children", "items[3].children"), fields);
        assertEquals("menuItem.childrenNotPage", errors.get(0).get("code").asString());
        verify(site.tier.weblogMenuManager(), never()).replaceMenu(any(), any());
    }

    @Test
    void childrenFalseOnAnyKindIsAccepted() throws Exception {
        MvcResult result = site.send("PUT", OWN, """
                {"items": [{"kind": "POSTS", "children": false}, {"kind": "PAGE", "page": "about", "children": false}]}""");

        assertEquals(200, result.getResponse().getStatus(), result.getResponse().getContentAsString());
    }

    @Test
    void anOmittedChildrenRoundTripsAsFalseAndAnExistingAgentsPutKeepsItsMenu() throws Exception {
        String legacy = """
                {"items": [
                  {"label": "About us", "kind": "PAGE", "page": "about"},
                  {"kind": "POSTS"},
                  {"kind": "CATEGORY", "category": "travel"}
                ]}""";
        assertEquals(200, site.send("PUT", OWN, legacy).getResponse().getStatus());

        JsonNode items = body(site.send("GET", OWN, null)).get("items");
        for (JsonNode item : items) {
            assertFalse(item.get("children").asBoolean(), item.toString());
        }
        // The agent writes back exactly what it read.
        MvcResult again = site.send("PUT", OWN, JSON.writeValueAsString(body(site.send("GET", OWN, null))));
        assertEquals(200, again.getResponse().getStatus(), again.getResponse().getContentAsString());
        assertEquals(items, body(site.send("GET", OWN, null)).get("items"));
    }

    @Test
    void maxItemsIsUnchanged() {
        assertEquals(50, MenuRules.MAX_ITEMS);
    }
}
