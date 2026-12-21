package com.infobip.openapi.mcp.modern;

import com.infobip.openapi.mcp.McpRequestContextFactory;
import com.infobip.openapi.mcp.openapi.tool.OrderingToolCallFilterChainFactory;
import com.infobip.openapi.mcp.openapi.tool.RegisteredTool;
import com.infobip.openapi.mcp.openapi.tool.ToolCallFilter;
import io.modelcontextprotocol.modern.McpSchema.CallToolOutcome;
import io.modelcontextprotocol.modern.McpSchema.CallToolRequest;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpSyncNotifier;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.mcp.modern.McpSchemaConverter;

/**
 * Builds the tools of an MCP 2026-07-28 server from {@link RegisteredTool} instances.
 * <p>
 * Each call runs through the same {@link ToolCallFilter} chain as on the other protocols. A call
 * whose request carries a progress token is answered with a response stream, on which the
 * framework sends progress notifications while the API call is in flight, when progress
 * notifications are enabled. Any other call is answered with a single result.
 */
public class ModernToolSpecBuilder {

    private final List<ToolCallFilter> filters;
    private final McpRequestContextFactory contextFactory;
    private final boolean progressNotificationsEnabled;

    public ModernToolSpecBuilder(
            List<ToolCallFilter> filters,
            McpRequestContextFactory contextFactory,
            boolean progressNotificationsEnabled) {
        this.filters = filters;
        this.contextFactory = contextFactory;
        this.progressNotificationsEnabled = progressNotificationsEnabled;
    }

    public McpSyncTool buildSyncTool(RegisteredTool registeredTool) {
        var chainFactory = new OrderingToolCallFilterChainFactory(registeredTool, filters);
        return McpSyncTool.of(McpSchemaConverter.toModern(registeredTool.tool()), (ctx, request) -> {
            if (progressNotificationsEnabled && ctx.progressToken() != null) {
                return McpSyncResponse.<CallToolOutcome>streaming(
                        notifier -> call(chainFactory, registeredTool, ctx, request, notifier));
            }
            return McpSyncResponse.<CallToolOutcome>result(call(chainFactory, registeredTool, ctx, request, null));
        });
    }

    private CallToolOutcome call(
            OrderingToolCallFilterChainFactory chainFactory,
            RegisteredTool registeredTool,
            McpRequestContext ctx,
            CallToolRequest request,
            @Nullable McpSyncNotifier notifier) {
        var legacyRequest = McpSchemaConverter.toLegacy(request);
        var context = contextFactory.forModernTransport(
                ModernRequests.requestInfo(ctx, notifier), legacyRequest, registeredTool.fullOperation());
        return McpSchemaConverter.toModern(
                ModernRequests.translatingErrors(() -> chainFactory.get().doFilter(context, legacyRequest)));
    }
}
