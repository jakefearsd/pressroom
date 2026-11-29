package com.wikantik.pressroom.ui.restapi.mcp;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The page hierarchy through MCP (spec 2026-11-28-sites-phase6-page-hierarchy, "REST API and
 * MCP"; criterion 19): {@code pages create} and {@code update} take {@code parent}, {@code clear}
 * takes {@code parent}, {@code weblogs set_menu} items take {@code children}, and the page view
 * the list and get actions answer carries {@code parent} and {@code path}. The tool schemas are
 * derived from the API types, so this holds the derivation to the spec: no {@code McpInstructions}
 * text is involved, and the route count is unchanged ({@code ApiRouteTableTest}).
 */
class McpPageParentTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<ResolvedTool> TOOLS = McpToolCatalog.resolve(ApiRouteTables.real());

    private static ResolvedTool tool(String name) {
        return TOOLS.stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> properties(String tool) {
        return (Map<String, Object>) ToolSchemas.inputSchema(tool(tool)).get("properties");
    }

    /** The one API call a tool call becomes, with the dispatcher answering 200 {@code {}}. */
    private static ApiCall dispatched(String toolName, Map<String, Object> args) {
        List<ApiCall> seen = new ArrayList<>();
        McpToolExecutor executor = new McpToolExecutor((request, call) -> {
            seen.add(call);
            return new ApiReply(200, "application/json", "{}");
        });
        CallToolResult result = executor.call(new MockHttpServletRequest("POST", "/api/mcp"), tool(toolName), args);
        assertFalse(Boolean.TRUE.equals(result.isError()), result.toString());
        assertEquals(1, seen.size());
        return seen.get(0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pagesSchemaCarriesParentWithTheDepthRuleAndClearNamesIt() {
        Map<String, Object> parent = (Map<String, Object>) properties("pages").get("parent");
        assertNotNull(parent);
        assertEquals("string", parent.get("type"));
        String description = (String) parent.get("description");
        assertTrue(description.contains("two levels"), description);
        assertTrue(((String) ((Map<String, Object>) properties("pages").get("clear")).get("description"))
                .contains("parent"));
    }

    @Test
    void createAndUpdateSendParentAndClearInTheBody() throws Exception {
        JsonNode created = JSON.readTree(dispatched("pages", Map.of("action", "create", "weblog", "myblog",
                "title", "Photography", "parent", "p-services")).jsonBody());
        assertEquals("p-services", created.get("parent").asString());

        ApiCall update = dispatched("pages", Map.of("action", "update", "weblog", "myblog", "id", "p-1",
                "parent", "p-work"));
        assertEquals("PATCH", update.method());
        assertEquals("p-work", JSON.readTree(update.jsonBody()).get("parent").asString());

        JsonNode cleared = JSON.readTree(dispatched("pages", Map.of("action", "update", "weblog", "myblog",
                "id", "p-1", "clear", List.of("parent"))).jsonBody());
        assertEquals("parent", cleared.get("clear").get(0).asString());
        assertFalse(cleared.has("parent"));
    }

    @Test
    void listAndGetAnswerTheViewWhichCarriesParentAndPath() {
        List<String> components = java.util.Arrays.stream(
                        com.wikantik.pressroom.ui.restapi.dto.PageDtos.PageView.class.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName).toList();
        assertTrue(components.containsAll(List.of("parent", "path")), components.toString());
        assertEquals("GET", dispatched("pages", Map.of("action", "get", "weblog", "myblog", "id", "p-1")).method());
        assertEquals("GET", dispatched("pages", Map.of("action", "list", "weblog", "myblog")).method());
    }

    @Test
    @SuppressWarnings("unchecked")
    void setMenuItemsTakeChildren() throws Exception {
        Map<String, Object> items = (Map<String, Object>) properties("weblogs").get("items");
        Map<String, Object> itemProps = (Map<String, Object>) ((Map<String, Object>) items.get("items"))
                .get("properties");
        Map<String, Object> children = (Map<String, Object>) itemProps.get("children");
        assertNotNull(children, itemProps.toString());
        assertEquals("boolean", children.get("type"));
        assertTrue(((String) children.get("description")).contains("PAGE"));

        JsonNode body = JSON.readTree(dispatched("weblogs", Map.of("action", "set_menu", "weblog", "myblog",
                "items", List.of(Map.of("kind", "PAGE", "page", "p-1", "children", true)))).jsonBody());
        assertTrue(body.get("items").get(0).get("children").asBoolean());
    }

    @Test
    void mcpInstructionsStayWithinTheirBudget() {
        assertTrue(McpInstructions.TEXT.length() <= 3000, "length " + McpInstructions.TEXT.length());
    }
}
