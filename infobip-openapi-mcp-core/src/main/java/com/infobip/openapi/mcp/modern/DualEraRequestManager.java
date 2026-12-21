package com.infobip.openapi.mcp.modern;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCNotification;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCRequest;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCResponse;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCResponse.JSONRPCError;
import io.modelcontextprotocol.modern.McpSchema.ErrorCodes;
import io.modelcontextprotocol.modern.McpSchema.UnsupportedProtocolVersionData;
import io.modelcontextprotocol.modern.server.McpRequestManager;
import io.modelcontextprotocol.modern.server.McpTransportResponse;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import reactor.core.publisher.Mono;

/**
 * Serves the requests of the MCP 2026-07-28 server of an endpoint that also serves the earlier, {@code
 * initialize}-based revisions, so that its {@code UnsupportedProtocolVersion} errors name every revision the endpoint
 * supports.
 * <p>
 * The 2026-07-28 server names only the revisions it accepts itself. A client that cannot speak any of them, but
 * speaks one of the earlier revisions, would otherwise learn nothing that tells it to fall back to the {@code
 * initialize} handshake. The earlier revisions are appended to the {@code supported} list of the error data, after
 * the revisions of the 2026-07-28 server, so a client that picks the first revision it supports still prefers the
 * newest one.
 */
public final class DualEraRequestManager implements McpRequestManager {

    private final McpRequestManager delegate;
    private final McpJsonMapper jsonMapper;
    private final List<String> legacyProtocolVersions;

    /**
     * @param delegate               the MCP 2026-07-28 server
     * @param jsonMapper             the mapper the server serializes its messages with
     * @param legacyProtocolVersions the earlier revisions the endpoint serves, newest first
     */
    public DualEraRequestManager(
            McpRequestManager delegate, McpJsonMapper jsonMapper, List<String> legacyProtocolVersions) {
        this.delegate = delegate;
        this.jsonMapper = jsonMapper;
        this.legacyProtocolVersions = List.copyOf(legacyProtocolVersions);
    }

    @Override
    public Mono<McpTransportResponse> handle(McpTransportContext transportContext, JSONRPCRequest request) {
        return delegate.handle(transportContext, request).map(this::withLegacyVersions);
    }

    @Override
    public Mono<McpTransportResponse> handleBlocking(McpTransportContext transportContext, JSONRPCRequest request) {
        return delegate.handleBlocking(transportContext, request).map(this::withLegacyVersions);
    }

    @Override
    public Mono<Void> handleNotification(McpTransportContext transportContext, JSONRPCNotification notification) {
        return delegate.handleNotification(transportContext, notification);
    }

    private McpTransportResponse withLegacyVersions(McpTransportResponse response) {
        if (!(response instanceof McpTransportResponse.Error error)) {
            return response;
        }
        var jsonRpcError = error.response().error();
        if (jsonRpcError == null || jsonRpcError.code() != ErrorCodes.UNSUPPORTED_PROTOCOL_VERSION) {
            return response;
        }
        var data = unsupportedProtocolVersionData(jsonRpcError.data());
        if (data == null) {
            return response;
        }
        var supported = new ArrayList<>(data.supported() != null ? data.supported() : List.of());
        legacyProtocolVersions.stream()
                .filter(version -> !supported.contains(version))
                .forEach(supported::add);
        var widenedError = new JSONRPCError(
                jsonRpcError.code(),
                jsonRpcError.message(),
                new UnsupportedProtocolVersionData(supported, data.requested()));
        return McpTransportResponse.error(JSONRPCResponse.error(error.response().id(), widenedError));
    }

    private @Nullable UnsupportedProtocolVersionData unsupportedProtocolVersionData(@Nullable Object data) {
        if (data == null) {
            return null;
        }
        try {
            return jsonMapper.convertValue(data, UnsupportedProtocolVersionData.class);
        } catch (RuntimeException exception) {
            return null;
        }
    }
}
