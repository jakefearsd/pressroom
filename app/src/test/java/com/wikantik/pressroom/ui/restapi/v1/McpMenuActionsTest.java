package com.wikantik.pressroom.ui.restapi.v1;

import java.util.List;
import java.util.Map;

import com.wikantik.pressroom.pojos.ApiToken;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The menu through MCP (spec 2026-11-28-sites-from-pages-design, Phase 1,
 * AC 7): the {@code weblogs} tool's {@code get_menu} and {@code set_menu}
 * actions run {@code GET} and {@code PUT /v1/weblogs/{handle}/menu} behind the
 * same interceptors as REST ({@link MenuApiDispatch}), so they round-trip a
 * menu, refuse what the API refuses and answer another blog's menu not found.
 */
class McpMenuActionsTest {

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
    }

    private static String text(CallToolResult result) {
        return ((TextContent) result.content().get(0)).text();
    }

    private static CallToolResult weblogs(String action, String weblog, Map<String, Object> more) {
        Map<String, Object> args = new java.util.HashMap<>(more);
        args.put("action", action);
        args.put("weblog", weblog);
        return site.tool("weblogs", args);
    }

    @Test
    void getMenuAndSetMenuRoundTrip() throws Exception {
        site.signIn("owen", null, ApiToken.Role.ADMIN);
        List<Map<String, Object>> items = List.of(
                Map.of("label", "About us", "kind", "PAGE", "page", "about"),
                Map.of("kind", "POSTS"),
                Map.of("label", "Shop", "kind", "URL", "url", "mailto:shop@example.com"));

        CallToolResult set = weblogs("set_menu", "own", Map.of("items", items));
        assertFalse(set.isError(), text(set));

        CallToolResult got = weblogs("get_menu", "own", Map.of());
        assertFalse(got.isError(), text(got));
        JsonNode menu = JSON.readTree(text(got)).get("items");
        assertEquals(3, menu.size(), text(got));
        assertEquals("about", menu.get(0).get("page").asString());
        assertEquals("POSTS", menu.get(1).get("kind").asString());
        assertEquals("mailto:shop@example.com", menu.get(2).get("url").asString());
        assertEquals(JSON.readTree(text(set)), JSON.readTree(text(got)), "set_menu answers the stored menu");
    }

    @Test
    void setMenuRefusesWhatTheApiRefuses() throws Exception {
        site.signIn("owen", null, ApiToken.Role.ADMIN);

        CallToolResult refused = weblogs("set_menu", "own",
                Map.of("items", List.of(Map.of("label", "x", "kind", "URL", "url", "data:text/html,hi"))));

        assertTrue(refused.isError());
        assertTrue(text(refused).contains("items[0].url"), text(refused));
        assertTrue(text(refused).contains("menuItem.urlInvalid"), text(refused));
        verify(site.tier.weblogMenuManager(), never()).replaceMenu(any(), any());
    }

    @Test
    void anotherBlogsMenuIsNotFound() throws Exception {
        site.signIn("owen", null, ApiToken.Role.ADMIN);

        CallToolResult got = weblogs("get_menu", "foreign", Map.of());

        assertTrue(got.isError());
        assertEquals(404, JSON.readTree(text(got)).path("status").asInt(), text(got));
    }
}
