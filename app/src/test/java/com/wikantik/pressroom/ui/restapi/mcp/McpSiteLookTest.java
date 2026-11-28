package com.wikantik.pressroom.ui.restapi.mcp;

import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The weblogs tool's input schema carries the six site-look settings, each described with its values. */
class McpSiteLookTest {

    @Test
    @SuppressWarnings("unchecked")
    void weblogsUpdateCarriesTheSixSiteFields() {
        ResolvedTool weblogs = McpToolCatalog.resolve(ApiRouteTables.real()).stream()
                .filter(t -> t.name().equals("weblogs")).findFirst().orElseThrow();
        Map<String, Object> props = (Map<String, Object>) ToolSchemas.inputSchema(weblogs).get("properties");
        Map<String, String> expect = Map.of("sitePalette", "CHALK", "siteTypePair", "SYSTEM",
                "siteHeader", "INLINE", "siteDensity", "COMFORTABLE", "siteImages", "ROUNDED", "siteLogo", "clear");
        for (Map.Entry<String, String> e : expect.entrySet()) {
            Map<String, Object> prop = (Map<String, Object>) props.get(e.getKey());
            assertNotNull(prop, e.getKey());
            String description = (String) prop.get("description");
            assertNotNull(description, e.getKey());
            assertTrue(description.contains(e.getValue()), e.getKey() + ": " + description);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void mcpToolSchemaDescribesFavicon() {
        ResolvedTool weblogs = McpToolCatalog.resolve(ApiRouteTables.real()).stream()
                .filter(t -> t.name().equals("weblogs")).findFirst().orElseThrow();
        Map<String, Object> props = (Map<String, Object>) ToolSchemas.inputSchema(weblogs).get("properties");
        Map<String, Object> prop = (Map<String, Object>) props.get("favicon");
        assertNotNull(prop);
        String description = (String) prop.get("description");
        assertTrue(description.contains("browser tab") && description.contains("clear"), description);
    }
}
