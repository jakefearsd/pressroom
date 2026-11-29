package com.wikantik.pressroom.ui.restapi.v1;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.fetch.FetchedFiles;
import com.wikantik.pressroom.business.fetch.RemoteImageFetcher;
import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.restapi.ApiExceptionHandler;
import com.wikantik.pressroom.ui.restapi.mcp.ApiReply;
import com.wikantik.pressroom.ui.restapi.mcp.ApiRouteTables;
import com.wikantik.pressroom.ui.restapi.mcp.McpToolCatalog;
import com.wikantik.pressroom.ui.restapi.mcp.McpToolExecutor;
import com.wikantik.pressroom.ui.restapi.mcp.ResolvedTool;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The {@code media} tool's {@code import} action takes a document by URL
 * (acceptance 5): the tool call becomes {@code POST /media/imports}, which
 * stores the fetched PDF, and the reply is the new media view. The route runs
 * the real {@link MediaApi} on a mocked tier (as {@code MediaApiTest} does);
 * the interceptors that scope an agent token to a weblog it can edit are
 * covered by the dispatch tests of the other tools, not repeated here.
 */
class McpMediaImportTest {

    private static final List<ResolvedTool> TOOLS = McpToolCatalog.resolve(ApiRouteTables.real());

    @Test
    void mcpMediaImportOfAPdfStoresIt() throws Exception {
        Weblogger weblogger = mock(Weblogger.class);
        MediaFileManager mfm = mock(MediaFileManager.class);
        URLStrategy urls = mock(URLStrategy.class);
        when(weblogger.getMediaFileManager()).thenReturn(mfm);
        when(weblogger.getUrlStrategy()).thenReturn(urls);
        when(urls.getMediaFileURL(any(), any(), org.mockito.ArgumentMatchers.anyBoolean()))
                .thenAnswer(inv -> "https://example.invalid/media/" + inv.getArgument(1));
        Weblog weblog = new Weblog();
        weblog.setId("b-id");
        weblog.setHandle("b");
        when(mfm.getDefaultMediaFileDirectory(weblog)).thenReturn(new MediaFileDirectory(weblog, "default", null));
        byte[] pdf = "%PDF-1.7 guide".getBytes(StandardCharsets.US_ASCII);
        RemoteImageFetcher fetcher = mock(RemoteImageFetcher.class);
        when(fetcher.fetchMedia(any(), org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(), any()))
                .thenAnswer(FetchedFiles.serving("guide.pdf", "application/pdf", pdf));
        MediaApi api = new MediaApi();
        api.weblogger = weblogger;
        api.imageFetcher = fetcher;
        MockMvc mvc = MockMvcBuilders.standaloneSetup(api).setControllerAdvice(new ApiExceptionHandler()).build();
        McpToolExecutor executor = new McpToolExecutor((request, call) -> {
            try {
                assertEquals("POST", call.method());
                MvcResult result = mvc.perform(post(call.path()).requestAttr("actionWeblog", weblog)
                        .contentType(MediaType.APPLICATION_JSON).content(call.jsonBody())).andReturn();
                return new ApiReply(result.getResponse().getStatus(), result.getResponse().getContentType(),
                        result.getResponse().getContentAsString(StandardCharsets.UTF_8));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        ResolvedTool media = TOOLS.stream().filter(t -> t.name().equals("media")).findFirst().orElseThrow();

        CallToolResult result;
        try (MockedStatic<WebloggerRuntimeConfig> runtime = mockStatic(WebloggerRuntimeConfig.class)) {
            runtime.when(() -> WebloggerRuntimeConfig.getBooleanProperty("uploads.enabled")).thenReturn(true);
            runtime.when(() -> WebloggerRuntimeConfig.getProperty("uploads.file.maxsize")).thenReturn("25.00");
            result = executor.call(new MockHttpServletRequest("POST", "/api/mcp"), media,
                    Map.of("action", "import", "weblog", "b", "url", "https://files.example.com/guide.pdf"));
        }

        String text = ((TextContent) result.content().get(0)).text();
        assertFalse(result.isError(), text);
        JsonNode view = new ObjectMapper().readTree(text);
        assertEquals("guide.pdf", view.get("name").asString());
        assertEquals("application/pdf", view.get("contentType").asString());
        ArgumentCaptor<MediaFile> created = ArgumentCaptor.forClass(MediaFile.class);
        verify(mfm).createMediaFile(org.mockito.ArgumentMatchers.eq(weblog), created.capture(), any());
        assertEquals("application/pdf", created.getValue().getContentType());
        assertTrue(created.getValue().getLength() == pdf.length);
        verify(fetcher).fetchMedia("https://files.example.com/guide.pdf", 25L * 1024 * 1024, 90L * 1024 * 1024, null);
    }
}
