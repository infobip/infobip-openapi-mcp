package com.infobip.openapi.mcp;

import com.infobip.openapi.mcp.enricher.ApiRequestEnricher;
import com.infobip.openapi.mcp.openapi.tool.FullOperation;
import io.modelcontextprotocol.server.McpAsyncServerExchange;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.servlet.http.HttpServletRequest;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Context object that encapsulates request-level information for MCP operations.
 * <p>
 * This record provides access to the HTTP servlet request, the MCP tool request, the MCP
 * server exchange (for stateful transports), and the OpenAPI operation that backs the tool.
 * It is created at the transport layer using {@link McpRequestContextFactory} and passed
 * explicitly through the call chain to enrichers and handlers.
 * <p>
 * Requests served over the MCP 2026-07-28 protocol (the "modern" protocol revisions, which
 * declare the protocol version and client information on every request instead of in an
 * {@code initialize} handshake) have no server exchange. For them the client information and
 * the progress notification consumer come from {@link ModernRequestInfo}.
 *
 * @param httpServletRequest  the HTTP servlet request, or null if not available
 * @param callToolRequest     the MCP tool invocation request, or null outside tool invocation context
 * @param asyncServerExchange the async MCP server exchange for async transports, or null
 * @param syncServerExchange  the sync MCP server exchange for sync transports, or null
 * @param openApiOperation    the set of information from OpenAPI specification that
 *                            defines the API endpoint backing this tool
 * @param modernRequestInfo   the request information of a request served over the MCP 2026-07-28
 *                            protocol, or null for requests on the other protocols
 * @see ApiRequestEnricher
 * @see McpRequestContextFactory
 */
@NullMarked
public record McpRequestContext(
        @Nullable HttpServletRequest httpServletRequest,
        McpSchema.@Nullable CallToolRequest callToolRequest,
        @Nullable McpAsyncServerExchange asyncServerExchange,
        @Nullable McpSyncServerExchange syncServerExchange,
        @Nullable FullOperation openApiOperation,
        @Nullable ModernRequestInfo modernRequestInfo) {

    /**
     * Request information that a server exchange provides on session-based transports, carried
     * instead by every request served over the MCP 2026-07-28 protocol.
     *
     * @param protocolVersion      the protocol version the client declared on the request
     * @param clientInfo           the client information the client declared on the request, or null
     * @param progressNotification the consumer that sends progress notifications on the response
     *                             stream of the request, or null when the client asked for none
     */
    public record ModernRequestInfo(
            String protocolVersion,
            McpSchema.@Nullable Implementation clientInfo,
            @Nullable Consumer<McpSchema.ProgressNotification> progressNotification) {}

    public McpRequestContext(
            @Nullable HttpServletRequest httpServletRequest,
            McpSchema.@Nullable CallToolRequest callToolRequest,
            @Nullable McpAsyncServerExchange asyncServerExchange,
            @Nullable McpSyncServerExchange syncServerExchange,
            @Nullable FullOperation openApiOperation) {
        this(httpServletRequest, callToolRequest, asyncServerExchange, syncServerExchange, openApiOperation, null);
    }

    public McpRequestContext() {
        this(null, null, null, null, null, null);
    }

    public McpRequestContext(HttpServletRequest httpServletRequest) {
        this(httpServletRequest, null, null, null, null, null);
    }

    public @Nullable String sessionId() {
        return asyncServerExchange != null
                ? asyncServerExchange.sessionId()
                : syncServerExchange != null ? syncServerExchange.sessionId() : null;
    }

    public McpSchema.@Nullable Implementation clientInfo() {
        if (asyncServerExchange != null) {
            return asyncServerExchange.getClientInfo();
        }
        if (syncServerExchange != null) {
            return syncServerExchange.getClientInfo();
        }
        return modernRequestInfo != null ? modernRequestInfo.clientInfo() : null;
    }

    public @Nullable String toolName() {
        return callToolRequest != null ? callToolRequest.name() : null;
    }

    public @Nullable Consumer<McpSchema.ProgressNotification> progressNotification() {
        if (asyncServerExchange != null) {
            return asyncServerExchange::progressNotification;
        }
        if (syncServerExchange != null) {
            return syncServerExchange::progressNotification;
        }
        return modernRequestInfo != null ? modernRequestInfo.progressNotification() : null;
    }

    /**
     * Returns the MCP protocol version the client declared on a request served over the MCP
     * 2026-07-28 protocol, or {@code null} for requests on the other protocols, which negotiate
     * the version once per session.
     */
    public @Nullable String protocolVersion() {
        return modernRequestInfo != null ? modernRequestInfo.protocolVersion() : null;
    }
}
