package com.wikantik.pressroom.ui.restapi.mcp;

import java.util.List;
import java.util.Map;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse.JSONRPCError;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * Stands between the SDK's transport and its request handler. The SDK reads a
 * request's params as a record without checking they were sent: a
 * {@code tools/call} with no params (or no tool name) and an
 * {@code initialize} with none threw a NullPointerException, answered 500 (or
 * -32603) with a message naming the SDK's own record class. Those are the
 * caller's mistake, so they are answered here as JSON-RPC invalid params
 * (-32602), in words that name no Java type, before the SDK sees them.
 *
 * <p>Anything else the handler fails on is still an internal error (-32603),
 * but its message is the generic "Internal error": the detail, an exception's
 * text, goes to the log, not to the caller.
 */
public final class McpRequestGuard implements McpStatelessServerTransport {

    private static final Logger log = LoggerFactory.getLogger(McpRequestGuard.class);

    static final String TOOL_CALL_NEEDS_A_NAME =
            "tools/call needs params naming the tool: {\"name\": \"<tool>\", \"arguments\": {...}}.";

    static final String INITIALIZE_NEEDS_PARAMS =
            "initialize needs params: {\"protocolVersion\": ..., \"capabilities\": {...}, \"clientInfo\": {...}}.";

    static final String INTERNAL_ERROR = "Internal error";

    private final McpStatelessServerTransport transport;

    public McpRequestGuard(McpStatelessServerTransport transport) {
        this.transport = transport;
    }

    @Override
    public void setMcpHandler(McpStatelessServerHandler handler) {
        transport.setMcpHandler(new Guarded(handler));
    }

    @Override
    public void close() {
        transport.close();
    }

    @Override
    public Mono<Void> closeGracefully() {
        return transport.closeGracefully();
    }

    @Override
    public List<String> protocolVersions() {
        return transport.protocolVersions();
    }

    /** The refusal for a request whose params the SDK would fail on; null when they will do. */
    static String paramsProblem(McpSchema.JSONRPCRequest request) {
        Object params = request.params();
        if (McpSchema.METHOD_TOOLS_CALL.equals(request.method())) {
            boolean named = params instanceof Map<?, ?> map
                    && map.get("name") instanceof String name && !name.isBlank();
            return named ? null : TOOL_CALL_NEEDS_A_NAME;
        }
        if (McpSchema.METHOD_INITIALIZE.equals(request.method()) && !(params instanceof Map<?, ?>)) {
            return INITIALIZE_NEEDS_PARAMS;
        }
        return null;
    }

    private record Guarded(McpStatelessServerHandler handler) implements McpStatelessServerHandler {

        @Override
        public Mono<JSONRPCResponse> handleRequest(McpTransportContext context, McpSchema.JSONRPCRequest request) {
            String problem = paramsProblem(request);
            if (problem != null) {
                return Mono.just(JSONRPCResponse.error(request.id(),
                        new JSONRPCError(McpSchema.ErrorCodes.INVALID_PARAMS, problem)));
            }
            return Mono.defer(() -> handler.handleRequest(context, request))
                    .map(response -> withoutInternals(request, response))
                    .onErrorResume(e -> !(e instanceof McpError), e -> {
                        log.warn("MCP {} failed", request.method(), e);
                        return Mono.just(JSONRPCResponse.error(request.id(),
                                new JSONRPCError(McpSchema.ErrorCodes.INTERNAL_ERROR, INTERNAL_ERROR)));
                    });
        }

        @Override
        public Mono<Void> handleNotification(McpTransportContext context,
                McpSchema.JSONRPCNotification notification) {
            return handler.handleNotification(context, notification);
        }

        /** An internal error the SDK built from an exception keeps its code; its text goes to the log. */
        private static JSONRPCResponse withoutInternals(McpSchema.JSONRPCRequest request, JSONRPCResponse response) {
            JSONRPCError error = response.error();
            if (error == null || error.code() != McpSchema.ErrorCodes.INTERNAL_ERROR
                    || INTERNAL_ERROR.equals(error.message())) {
                return response;
            }
            log.warn("MCP {} failed: {}", request.method(), error.message());
            return JSONRPCResponse.error(response.id(), new JSONRPCError(error.code(), INTERNAL_ERROR));
        }
    }
}
