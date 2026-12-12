package com.wikantik.pressroom.boot;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import com.wikantik.pressroom.pojos.ApiToken;
import com.wikantik.pressroom.ui.restapi.ApiProblemWriter;
import com.wikantik.pressroom.ui.restapi.ColumnLimits;
import com.wikantik.pressroom.ui.restapi.auth.ApiPrincipal;
import com.wikantik.pressroom.ui.restapi.mcp.ApiCall;
import com.wikantik.pressroom.ui.restapi.mcp.ApiDispatcher;
import com.wikantik.pressroom.ui.restapi.mcp.ApiReply;
import com.wikantik.pressroom.ui.restapi.mcp.ApiRouteTable;
import com.wikantik.pressroom.ui.restapi.mcp.ApiRouteTables;
import com.wikantik.pressroom.ui.restapi.mcp.McpEndpointServlet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.boot.web.servlet.ServletContextInitializerBeans;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The MCP endpoint's wiring, driven through the real SDK transport and
 * server with no container: the servlet's mapping, the initialize answer,
 * and a tool call reaching the dispatcher with the MCP request it came in
 * on. Whether the dispatcher's forward then reaches the API is McpIT's.
 */
class McpServerConfigTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private static final ApiRouteTable ROUTES = ApiRouteTables.real();

    private static final ApiProblemWriter PROBLEMS = new ApiProblemWriter(JSON);

    private final McpServerConfig config = new McpServerConfig();

    @BeforeEach
    void authenticateWithAToken() {
        UsernamePasswordAuthenticationToken auth =
                UsernamePasswordAuthenticationToken.authenticated("alice", null, List.of());
        auth.setDetails(new ApiPrincipal("alice", null, ApiToken.Role.ADMIN, "tok-1"));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theEndpointIsMappedAtExactlyApiMcp() {
        HttpServletStatelessServerTransport transport = config.mcpTransport();
        ServletRegistrationBean<McpEndpointServlet> registration = config.mcpEndpointRegistration(
                transport, config.mcpServer(transport, (request, call) -> fail("nothing is dispatched"), ROUTES),
                PROBLEMS);

        assertEquals(List.of("/api/mcp"), List.copyOf(registration.getUrlMappings()));
        assertEquals("/api/mcp", McpServerConfig.ENDPOINT);
        assertEquals("mcp", registration.getServletName());
    }

    /**
     * The transport is an HttpServlet bean, and Boot maps every Servlet bean
     * that no registration claims (at "/" when it is the only one, else at
     * "/beanName/") -- which would serve the SDK transport a second time,
     * outside the API security chain, beside the one McpEndpointServlet wraps.
     */
    @Test
    void onlyTheEndpointServletIsMappedNeverTheBareTransport() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            // a ready singleton: registered as a definition, the context would re-aware it
            context.getBeanFactory().registerSingleton("requestMappingHandlerMapping",
                    ApiRouteTables.realMapping());
            context.getBeanFactory().registerSingleton("apiProblemWriter", PROBLEMS);
            context.register(McpServerConfig.class);
            context.refresh();
            List<String> mapped = new ArrayList<>();
            for (ServletContextInitializer initializer : new ServletContextInitializerBeans(context.getBeanFactory())) {
                if (initializer instanceof ServletRegistrationBean<?> servlet && servlet.isEnabled()) {
                    mapped.add(servlet.getServlet().getClass().getSimpleName() + " " + servlet.getUrlMappings());
                }
            }
            assertEquals(List.of("McpEndpointServlet [/api/mcp]"), mapped);
        }
    }

    @Test
    void initializeAnswersAsPressroomWithTheBuildsVersion() throws Exception {
        JsonNode answer = post(rpc("initialize", Map.of(
                "protocolVersion", "2025-06-18",
                "capabilities", Map.of(),
                "clientInfo", Map.of("name", "McpServerConfigTest", "version", "1"))),
                (request, call) -> fail("initialize dispatches nothing"));

        JsonNode serverInfo = answer.get("result").get("serverInfo");
        assertEquals("pressroom", serverInfo.get("name").asString(), answer.toString());
        assertEquals(builtVersion(), serverInfo.get("version").asString());
        assertTrue(answer.get("result").get("capabilities").has("tools"), answer.toString());
    }

    @Test
    void aToolCallIsDispatchedOnBehalfOfTheMcpRequestItCameIn() throws Exception {
        List<ApiCall> calls = new ArrayList<>();
        List<Object> requests = new ArrayList<>();
        ApiDispatcher dispatcher = (request, call) -> {
            calls.add(call);
            requests.add(request);
            return new ApiReply(200, "application/json", "{\"userName\":\"u\"}");
        };

        MockHttpServletRequest mcpRequest =
                mcpRequest(rpc("tools/call", Map.of("name", "whoami", "arguments", Map.of())));
        JsonNode answer = post(mcpRequest, dispatcher);

        assertEquals(List.of(new ApiCall("GET", "/v1/me", Map.of(), null)), calls);
        assertSame(mcpRequest, requests.get(0), "the tool is handed the request the servlet was");
        JsonNode result = answer.get("result");
        assertEquals("{\"userName\":\"u\"}", result.get("content").get(0).get("text").asString());
        assertFalse(result.path("isError").asBoolean(false), answer.toString());
    }

    @Test
    void anApiRefusalIsAToolErrorCarryingTheApisBody() throws Exception {
        JsonNode answer = post(rpc("tools/call", Map.of("name", "entries",
                        "arguments", Map.of("action", "trash", "weblog", "b", "id", "e1"))),
                (request, call) -> new ApiReply(404, "application/problem+json", "{\"status\":404}"));

        JsonNode result = answer.get("result");
        assertTrue(result.get("isError").asBoolean(), answer.toString());
        assertEquals("{\"status\":404}", result.get("content").get(0).get("text").asString());
    }

    /**
     * The SDK answers a malformed JSON-RPC message by serialising the exception it built, and a
     * default mapper writes a Throwable whole: a 30 KB stack trace of class names, files and line
     * numbers to any caller holding a token (bug hunt ROB-4). The error's code and message stay.
     */
    @Test
    void aMalformedMessageIsAnsweredWithoutTheExceptionsInternals() throws Exception {
        HttpServletStatelessServerTransport transport = config.mcpTransport();
        McpEndpointServlet servlet = config.mcpEndpointRegistration(transport,
                config.mcpServer(transport, (request, call) -> fail("nothing is dispatched"), ROUTES), PROBLEMS)
                .getServlet();
        // a tools/call without params is answered before the SDK sees it: see the test below
        for (String body : new String[] {"{bad", "42"}) {
            MockHttpServletResponse response = new MockHttpServletResponse();

            servlet.service(mcpRequest(body), response);

            String text = response.getContentAsString(StandardCharsets.UTF_8);
            JsonNode answer = JSON.readTree(text);
            assertTrue(answer.has("jsonRpcError"), text);
            assertTrue(answer.get("jsonRpcError").has("code"), text);
            for (String internal : new String[] {"stackTrace", "className", "lineNumber", "cause", "suppressed"}) {
                assertFalse(text.contains("\"" + internal + "\""), internal + " in " + text);
            }
            assertTrue(text.length() < 2000, "a short error, not a trace: " + text.length() + " characters");
        }
    }

    /**
     * A tools/call with no params (or no tool name) is the caller's mistake: the SDK threw on it,
     * and its transport answered 500 with a message naming the SDK's own record class. It is a
     * JSON-RPC invalid-params error (-32602), answered as every JSON-RPC error is, in words that
     * name no Java type.
     */
    @Test
    void aToolCallWithoutAToolNameIsInvalidParamsNotAServerError() throws Exception {
        String noName = rpc("tools/call", Map.of("arguments", Map.of()));
        String blankName = rpc("tools/call", Map.of("name", " "));
        String numberName = rpc("tools/call", Map.of("name", 7));
        for (String body : new String[] {rpc("tools/call", null), rpc("tools/call", Map.of()), noName, blankName,
                numberName, rpc("tools/call", List.of("whoami"))}) {
            JsonNode answer = post(body, (request, call) -> fail("nothing is dispatched"));

            String text = answer.toString();
            assertEquals(-32602, answer.path("error").path("code").asInt(), body + " -> " + text);
            assertFalse(text.contains("io.modelcontextprotocol"), text);
            assertFalse(text.contains("McpSchema"), text);
            assertTrue(answer.path("error").path("message").asString().contains("name"), text);
        }
    }

    /** Arguments are optional: a tool that takes none is called with an empty set. */
    @Test
    void aToolCallWithoutArgumentsIsDispatched() throws Exception {
        JsonNode answer = post(rpc("tools/call", Map.of("name", "whoami")),
                (request, call) -> new ApiReply(200, "application/json", "{\"user\":\"maiia\"}"));

        assertFalse(answer.has("error"), answer.toString());
    }

    @Test
    void initializeWithoutParamsIsInvalidParamsNotAServerError() throws Exception {
        JsonNode answer = post(rpc("initialize", null), (request, call) -> fail("nothing is dispatched"));

        assertEquals(-32602, answer.path("error").path("code").asInt(), answer.toString());
        assertFalse(answer.toString().contains("McpSchema"), answer.toString());
    }

    @Test
    void theTransportLimitIsTheApiBodyLimit() {
        assertEquals(com.wikantik.pressroom.ui.restapi.ApiBodyLimitFilter.MAX_BODY_BYTES,
                McpServerConfig.MAX_REQUEST_BYTES);
    }

    /** The transport's own request limit must carry the longest entry the column cap accepts (3 bytes a character). */
    @Test
    void aToolCallCarryingAMaximumLengthEntryIsNotRefusedForSize() throws Exception {
        List<ApiCall> calls = new ArrayList<>();
        ApiDispatcher dispatcher = (request, call) -> {
            calls.add(call);
            return new ApiReply(200, "application/json", "{}");
        };

        JsonNode answer = post(rpc("tools/call", Map.of("name", "entries", "arguments", Map.of(
                "action", "create", "weblog", "b", "title", "A normal title",
                "text", "\u4e2d".repeat(ColumnLimits.ENTRY_TEXT)))), dispatcher);

        assertEquals(1, calls.size(), answer.toString());
        assertFalse(answer.get("result").path("isError").asBoolean(false), answer.toString());
    }

    /** Criterion 7: only the tools that read and never write say so (traffic: spec 2026-11-08, T7). */
    @Test
    void toolsListMarksExactlyWhoamiSiteInfoAuditsAndTrafficReadOnly() throws Exception {
        JsonNode answer = post(rpc("tools/list", Map.of()), (request, call) -> fail("listing dispatches nothing"));

        java.util.Set<String> readOnly = new java.util.TreeSet<>();
        int tools = 0;
        for (JsonNode tool : answer.get("result").get("tools")) {
            tools++;
            if (tool.path("annotations").path("readOnlyHint").asBoolean(false)) {
                readOnly.add(tool.get("name").asString());
            }
        }
        assertTrue(tools > 2, answer.toString());
        assertEquals(java.util.Set.of("audits", "site_info", "traffic", "whoami"), readOnly);
    }

    /**
     * A body over the limit is refused 413 whether it declares its length or
     * streams in with none (characterisation, 0.16.3: the transport reads at
     * most its limit and answers 413 itself; written to pin that, it passed
     * as first run). /api/v1's streamed case is ApiBodyLimitFilterTest's.
     */
    @Test
    void aBodyOverTheLimitIs413DeclaredOrStreamed() throws Exception {
        String overLimit = rpc("tools/call", Map.of("name", "entries", "arguments", Map.of(
                "action", "create", "weblog", "b", "title", "t",
                "text", "a".repeat(McpServerConfig.MAX_REQUEST_BYTES))));
        MockHttpServletRequest streamed = new MockHttpServletRequest("POST", McpServerConfig.ENDPOINT) {
            @Override
            public int getContentLength() {
                return -1;
            }

            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        streamed.setContentType("application/json");
        streamed.addHeader("Accept", "application/json, text/event-stream");
        streamed.setContent(overLimit.getBytes(StandardCharsets.UTF_8));

        for (MockHttpServletRequest request : List.of(mcpRequest(overLimit), streamed)) {
            HttpServletStatelessServerTransport transport = config.mcpTransport();
            MockHttpServletResponse response = new MockHttpServletResponse();
            config.mcpEndpointRegistration(transport, config.mcpServer(transport,
                    (r, call) -> fail("an oversized body dispatches nothing"), ROUTES), PROBLEMS)
                    .getServlet().service(request, response);
            assertEquals(413, response.getStatus());
        }
    }

    // ---------------------------------------------------------------- helpers

    private JsonNode post(String body, ApiDispatcher dispatcher) throws Exception {
        return post(mcpRequest(body), dispatcher);
    }

    private JsonNode post(MockHttpServletRequest request, ApiDispatcher dispatcher) throws Exception {
        HttpServletStatelessServerTransport transport = config.mcpTransport();
        McpEndpointServlet servlet =
                config.mcpEndpointRegistration(transport, config.mcpServer(transport, dispatcher, ROUTES), PROBLEMS)
                        .getServlet();
        MockHttpServletResponse response = new MockHttpServletResponse();

        servlet.service(request, response);

        assertEquals(200, response.getStatus(), response.getContentAsString());
        return JSON.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private static MockHttpServletRequest mcpRequest(String body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServerConfig.ENDPOINT);
        request.setContentType("application/json");
        request.addHeader("Accept", "application/json, text/event-stream");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private static String rpc(String method, Object params) {
        Map<String, Object> rpc = new LinkedHashMap<>();
        rpc.put("jsonrpc", "2.0");
        rpc.put("id", 1);
        rpc.put("method", method);
        rpc.put("params", params);
        return JSON.writeValueAsString(rpc);
    }

    private static String builtVersion() throws Exception {
        Properties props = new Properties();
        try (InputStream in = McpServerConfigTest.class.getResourceAsStream("/pressroom-version.properties")) {
            assertNotNull(in, "pressroom-version.properties is on the classpath");
            props.load(in);
        }
        return props.getProperty("ro.version");
    }
}
