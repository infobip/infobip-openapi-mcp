package com.infobip.openapi.mcp.modern;

import com.infobip.openapi.mcp.McpRequestContextFactory;
import com.infobip.openapi.mcp.resource.OrderingResourceCallFilterChainFactory;
import com.infobip.openapi.mcp.resource.RegisteredResource;
import com.infobip.openapi.mcp.resource.ResourceCallFilter;
import io.modelcontextprotocol.modern.McpSchema.ReadResourceOutcome;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncResource;
import java.util.List;
import java.util.Objects;
import org.springframework.ai.mcp.modern.McpSchemaConverter;
import org.springframework.ai.mcp.modern.SyncResourceRegistration;
import org.springframework.ai.mcp.modern.SyncResourceTemplateRegistration;

/**
 * Builds the resources and resource templates of an MCP 2026-07-28 server from
 * {@link RegisteredResource} instances. Each read runs through the same {@link ResourceCallFilter}
 * chain as on the other protocols.
 */
public class ModernResourceSpecBuilder {

    private final List<ResourceCallFilter> filters;
    private final McpRequestContextFactory contextFactory;

    public ModernResourceSpecBuilder(List<ResourceCallFilter> filters, McpRequestContextFactory contextFactory) {
        this.filters = filters;
        this.contextFactory = contextFactory;
    }

    public SyncResourceRegistration buildSyncResource(RegisteredResource registeredResource) {
        var resource = Objects.requireNonNull(registeredResource.resource(), "not a static resource");
        return SyncResourceRegistration.of(McpSchemaConverter.toModern(resource), buildHandler(registeredResource));
    }

    public SyncResourceTemplateRegistration buildSyncResourceTemplate(RegisteredResource registeredResource) {
        var resourceTemplate = Objects.requireNonNull(registeredResource.resourceTemplate(), "not a resource template");
        return SyncResourceTemplateRegistration.of(
                McpSchemaConverter.toModern(resourceTemplate), buildHandler(registeredResource));
    }

    private McpSyncResource.Handler buildHandler(RegisteredResource registeredResource) {
        var chainFactory = new OrderingResourceCallFilterChainFactory(registeredResource, filters);
        return (ctx, request) -> {
            var legacyRequest = McpSchemaConverter.toLegacy(request);
            var context = contextFactory.forModernTransport(ModernRequests.requestInfo(ctx, null));
            var result =
                    ModernRequests.translatingErrors(() -> chainFactory.get().doFilter(context, legacyRequest));
            return McpSyncResponse.<ReadResourceOutcome>result(McpSchemaConverter.toModern(result));
        };
    }
}
