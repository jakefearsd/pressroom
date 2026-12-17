package com.wikantik.pressroom.ui.restapi.mcp;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class McpToolCatalogTest {

    private static final List<ResolvedTool> TOOLS = McpToolCatalog.resolve(ApiRouteTables.real());

    private static ResolvedTool tool(String name) {
        return TOOLS.stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void exactlyTheFifteenToolsWithTheirActions() {
        Map<String, List<String>> actual = TOOLS.stream().collect(Collectors.toMap(ResolvedTool::name,
                t -> List.copyOf(t.actions().keySet())));
        assertEquals(Map.ofEntries(
                Map.entry("whoami", List.of("")),
                Map.entry("site_info", List.of("")),
                Map.entry("weblogs", List.of("list", "get", "create", "update", "list_members", "list_businesses",
                        "list_related_posts", "list_related_blog_candidates",
                        "get_menu", "set_menu")),
                Map.entry("entries", List.of("list", "get", "create", "update", "trash", "restore",
                        "delete_forever", "preview", "revisions", "revision", "restore_revision",
                        "keep_revision", "unkeep_revision")),
                Map.entry("categories", List.of("list", "create", "update", "delete", "list_tags")),
                Map.entry("media", List.of("list", "get", "import", "update", "crop", "delete", "list_directories",
                        "create_directory", "delete_directory", "update_directory")),
                Map.entry("pages", List.of("list", "get", "create", "update", "preview", "delete", "restore",
                        "delete_forever", "revisions", "revision", "restore_revision", "keep_revision",
                        "unkeep_revision", "set_parts")),
                Map.entry("redirects", List.of("list", "create", "delete")),
                Map.entry("comments", List.of("list", "get", "update", "delete", "reply")),
                Map.entry("audits", List.of("seo", "seo_entry", "media")),
                Map.entry("traffic", List.of("get", "site")),
                Map.entry("users", List.of("list", "get", "create", "update", "weblogs")),
                Map.entry("businesses", List.of("list", "get", "create", "update", "delete")),
                Map.entry("site_settings", List.of("get", "update")),
                Map.entry("maintenance", List.of("flush_cache", "rebuild_index", "regenerate_renditions"))),
                actual);
    }

    @Test
    void onlyWhoamiSiteInfoAuditsAndTrafficAreReadOnly() {
        assertEquals(List.of("audits", "site_info", "traffic", "whoami"),
                TOOLS.stream().filter(ResolvedTool::readOnly).map(ResolvedTool::name).sorted().toList());
    }

    @Test
    void getPicksTheByAnchorVariantWhenGivenOnlyAnAnchor() {
        ResolvedAction get = tool("entries").actions().get("get");
        assertEquals("GET /v1/weblogs/{handle}/entries/{id}",
                get.select(Map.of("weblog", "b", "id", "e1")).route().key());
        assertEquals("GET /v1/weblogs/{handle}/entries/by-anchor/{anchor}",
                get.select(Map.of("weblog", "b", "anchor", "hello")).route().key());
        assertEquals("GET /v1/weblogs/{handle}/entries/{id}",
                get.select(Map.of("weblog", "b", "id", "e1", "anchor", "hello")).route().key());
    }

    @Test
    void previewPicksTheSavedEntryVariantWhenGivenAnId() {
        ResolvedAction preview = tool("entries").actions().get("preview");
        assertEquals("POST /v1/weblogs/{handle}/entries/{id}/preview",
                preview.select(Map.of("weblog", "b", "id", "e1", "text", "x")).route().key());
        assertEquals("POST /v1/weblogs/{handle}/entries/preview",
                preview.select(Map.of("weblog", "b", "text", "x")).route().key());
    }

    @Test
    void anActionNamingNoRouteStopsStartup() {
        ApiRouteTable empty = ApiRouteTable.from(
                new org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping());
        assertThrows(IllegalStateException.class, () -> McpToolCatalog.resolve(empty));
    }

    /** Media import takes any allowed file by URL (documents too); uploading stays REST-only. */
    @Test
    void mediaImportSaysFilesNotImagesOnlyAndUploadsStayRestOnly() {
        McpToolCatalog.ToolDecl media = McpToolCatalog.TOOLS.stream().filter(t -> t.name().equals("media"))
                .findFirst().orElseThrow();
        assertTrue(media.description().contains("Add a file with import (a public URL)"), media.description());
        assertTrue(media.description().contains("uploading files is REST-only"), media.description());
        String action = media.actions().stream().filter(a -> a.name().equals("import")).findFirst().orElseThrow()
                .description();
        assertTrue(action.startsWith("Import an image, document, video, audio or captions"), action);
        assertFalse(action.contains("Import an image from"), action);
        for (McpToolCatalog.Exclusion excluded : McpToolCatalog.EXCLUDED) {
            if (excluded.route().contains("/media")) {
                assertFalse(excluded.reason().contains("image by URL"), "a file, not only an image: " + excluded);
            }
        }
    }

    /** The import action names the video, audio and caption types it takes, so an agent knows to try them. */
    @Test
    void mcpMediaImportDescriptionListsTheTypes() {
        McpToolCatalog.ToolDecl media = McpToolCatalog.TOOLS.stream().filter(t -> t.name().equals("media"))
                .findFirst().orElseThrow();
        String action = media.actions().stream().filter(a -> a.name().equals("import")).findFirst().orElseThrow()
                .description();
        for (String type : new String[] {"mp4", "webm", "mp3", "m4a", "ogg", "vtt"}) {
            assertTrue(action.contains(type), type + " in: " + action);
        }
        assertTrue(action.contains("featuredImageId"), action);
    }
}
