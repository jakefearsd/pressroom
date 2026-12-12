package com.wikantik.pressroom.ui.restapi.mcp;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse.JSONRPCError;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The guard's own branches; McpServerConfigTest drives it through the real SDK. */
class McpRequestGuardTest {

    private final McpStatelessServerTransport transport = mock(McpStatelessServerTransport.class);
    private final McpStatelessServerHandler sdk = mock(McpStatelessServerHandler.class);
    private final McpTransportContext context = McpTransportContext.create(Map.of());
    private McpStatelessServerHandler guarded;

    @BeforeEach
    void installTheGuardedHandler() {
        AtomicReference<McpStatelessServerHandler> installed = new AtomicReference<>();
        McpStatelessServerTransport capturing = new McpStatelessServerTransport() {
            @Override
            public void setMcpHandler(McpStatelessServerHandler handler) {
                installed.set(handler);
            }

            @Override
            public Mono<Void> closeGracefully() {
                return Mono.empty();
            }
        };
        new McpRequestGuard(capturing).setMcpHandler(sdk);
        guarded = installed.get();
    }

    @Test
    void aToolCallNamingAToolReachesTheSdk() {
        JSONRPCResponse ok = JSONRPCResponse.result(1, Map.of());
        McpSchema.JSONRPCRequest call = request(McpSchema.METHOD_TOOLS_CALL, Map.of("name", "whoami"));
        when(sdk.handleRequest(context, call)).thenReturn(Mono.just(ok));

        assertSame(ok, guarded.handleRequest(context, call).block());
    }

    @Test
    void aToolCallWithoutANameNeverReachesTheSdk() {
        JSONRPCResponse answer = guarded.handleRequest(context, request(McpSchema.METHOD_TOOLS_CALL, null)).block();

        assertEquals(McpSchema.ErrorCodes.INVALID_PARAMS, answer.error().code());
        assertEquals(McpRequestGuard.TOOL_CALL_NEEDS_A_NAME, answer.error().message());
        verify(sdk, never()).handleRequest(any(), any());
    }

    @Test
    void otherMethodsAreNotChecked() {
        assertNull(McpRequestGuard.paramsProblem(request(McpSchema.METHOD_TOOLS_LIST, null)));
        assertNull(McpRequestGuard.paramsProblem(request(McpSchema.METHOD_INITIALIZE, Map.of())));
    }

    @Test
    void aHandlerThatThrowsIsAPlainInternalError() {
        McpSchema.JSONRPCRequest list = request(McpSchema.METHOD_TOOLS_LIST, null);
        when(sdk.handleRequest(context, list)).thenThrow(new IllegalStateException("com.example.Secret broke"));

        JSONRPCError error = guarded.handleRequest(context, list).block().error();

        assertEquals(McpSchema.ErrorCodes.INTERNAL_ERROR, error.code());
        assertEquals(McpRequestGuard.INTERNAL_ERROR, error.message());
    }

    @Test
    void aHandlerThatFailsLaterIsAPlainInternalErrorToo() {
        McpSchema.JSONRPCRequest list = request(McpSchema.METHOD_TOOLS_LIST, null);
        when(sdk.handleRequest(context, list)).thenReturn(Mono.error(new NullPointerException("McpSchema$X")));

        assertEquals(McpRequestGuard.INTERNAL_ERROR, guarded.handleRequest(context, list).block().error().message());
    }

    /** The SDK's own errors (an unknown tool, an unknown method) are written for callers: they pass. */
    @Test
    void anMcpErrorIsLeftToTheSdk() {
        McpSchema.JSONRPCRequest list = request(McpSchema.METHOD_TOOLS_LIST, null);
        McpError sdkError = McpError.builder(McpSchema.ErrorCodes.METHOD_NOT_FOUND).message("no such method").build();
        when(sdk.handleRequest(context, list)).thenReturn(Mono.error(sdkError));

        assertSame(sdkError, assertThrows(McpError.class, () -> guarded.handleRequest(context, list).block()));
    }

    @Test
    void anInternalErrorAnswerLosesItsExceptionText() {
        McpSchema.JSONRPCRequest list = request(McpSchema.METHOD_TOOLS_LIST, null);
        when(sdk.handleRequest(context, list)).thenReturn(Mono.just(JSONRPCResponse.error(1,
                new JSONRPCError(McpSchema.ErrorCodes.INTERNAL_ERROR, "Cannot invoke \"McpSchema$Thing.x()\""))));

        JSONRPCResponse answer = guarded.handleRequest(context, list).block();

        assertEquals(1, answer.id());
        assertEquals(McpSchema.ErrorCodes.INTERNAL_ERROR, answer.error().code());
        assertEquals(McpRequestGuard.INTERNAL_ERROR, answer.error().message());
    }

    @Test
    void otherErrorAnswersAndPlainInternalErrorsPassUnchanged() {
        McpSchema.JSONRPCRequest list = request(McpSchema.METHOD_TOOLS_LIST, null);
        for (JSONRPCError error : List.of(new JSONRPCError(McpSchema.ErrorCodes.INVALID_PARAMS, "Unknown tool: x"),
                new JSONRPCError(McpSchema.ErrorCodes.INTERNAL_ERROR, McpRequestGuard.INTERNAL_ERROR))) {
            JSONRPCResponse sent = JSONRPCResponse.error(1, error);
            when(sdk.handleRequest(context, list)).thenReturn(Mono.just(sent));

            assertSame(sent, guarded.handleRequest(context, list).block());
        }
    }

    @Test
    void notificationsAndTheTransportsLifecycleAreDelegated() {
        McpSchema.JSONRPCNotification note = new McpSchema.JSONRPCNotification("2.0", "notifications/x", null);
        when(sdk.handleNotification(context, note)).thenReturn(Mono.empty());
        guarded.handleNotification(context, note).block();
        verify(sdk).handleNotification(context, note);

        McpRequestGuard guard = new McpRequestGuard(transport);
        when(transport.closeGracefully()).thenReturn(Mono.empty());
        when(transport.protocolVersions()).thenReturn(List.of("2025-06-18"));
        guard.close();
        guard.closeGracefully().block();
        assertEquals(List.of("2025-06-18"), guard.protocolVersions());
        verify(transport).close();
        verify(transport).closeGracefully();
    }

    private static McpSchema.JSONRPCRequest request(String method, Object params) {
        return new McpSchema.JSONRPCRequest("2.0", method, 1, params);
    }
}
