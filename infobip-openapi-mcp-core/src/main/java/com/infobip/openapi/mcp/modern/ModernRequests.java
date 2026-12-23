package com.infobip.openapi.mcp.modern;

import com.infobip.openapi.mcp.McpRequestContext.ModernRequestInfo;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpSyncNotifier;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.mcp.modern.McpSchemaConverter;

/**
 * Conversions shared by the builders that serve tools, prompts and resources over the MCP
 * 2026-07-28 protocol.
 */
final class ModernRequests {

    private ModernRequests() {}

    /**
     * Builds the request information the framework's request context carries for a request served
     * over the MCP 2026-07-28 protocol.
     *
     * @param ctx      the modern server's context of the request
     * @param notifier the notifier of the request's response stream, or {@code null} when the
     *                 request is answered with a single result and cannot send progress notifications
     */
    static ModernRequestInfo requestInfo(McpRequestContext ctx, @Nullable McpSyncNotifier notifier) {
        var clientInfo = ctx.clientInfo() != null
                ? McpSchemaConverter.convert(ctx.clientInfo(), McpSchema.Implementation.class)
                : null;
        return new ModernRequestInfo(ctx.protocolVersion(), clientInfo, progressConsumer(notifier));
    }

    private static @Nullable Consumer<McpSchema.ProgressNotification> progressConsumer(
            @Nullable McpSyncNotifier notifier) {
        if (notifier == null) {
            return null;
        }
        // The modern server reads the progress token from the request itself, so the token of the
        // notification is not forwarded.
        return notification -> notifier.progress(notification.progress(), notification.total(), notification.message());
    }

    /**
     * Runs a handler that follows the conventions of the earlier protocol revisions, translating the
     * protocol errors it throws into the errors of the modern server, so they are answered with the
     * same JSON-RPC error code, message and data.
     */
    static <T> T translatingErrors(Supplier<T> handler) {
        try {
            return handler.get();
        } catch (McpError error) {
            throw McpSchemaConverter.toModern(error);
        }
    }
}
