package com.infobip.openapi.mcp.modern;

import com.infobip.openapi.mcp.McpRequestContextFactory;
import com.infobip.openapi.mcp.prompt.OrderingPromptCallFilterChainFactory;
import com.infobip.openapi.mcp.prompt.PromptCallFilter;
import com.infobip.openapi.mcp.prompt.RegisteredPrompt;
import io.modelcontextprotocol.modern.McpSchema.GetPromptOutcome;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncPrompt;
import java.util.List;
import org.springframework.ai.mcp.modern.McpSchemaConverter;

/**
 * Builds the prompts of an MCP 2026-07-28 server from {@link RegisteredPrompt} instances. Each
 * request runs through the same {@link PromptCallFilter} chain as on the other protocols.
 */
public class ModernPromptSpecBuilder {

    private final List<PromptCallFilter> filters;
    private final McpRequestContextFactory contextFactory;

    public ModernPromptSpecBuilder(List<PromptCallFilter> filters, McpRequestContextFactory contextFactory) {
        this.filters = filters;
        this.contextFactory = contextFactory;
    }

    public McpSyncPrompt buildSyncPrompt(RegisteredPrompt registeredPrompt) {
        var chainFactory = new OrderingPromptCallFilterChainFactory(registeredPrompt, filters);
        return McpSyncPrompt.of(McpSchemaConverter.toModern(registeredPrompt.prompt()), (ctx, request) -> {
            var legacyRequest = McpSchemaConverter.toLegacy(request);
            var context = contextFactory.forModernTransport(ModernRequests.requestInfo(ctx, null));
            var result =
                    ModernRequests.translatingErrors(() -> chainFactory.get().doFilter(context, legacyRequest));
            return McpSyncResponse.<GetPromptOutcome>result(McpSchemaConverter.toModern(result));
        });
    }
}
