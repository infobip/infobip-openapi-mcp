package com.infobip.openapi.mcp.autoconfiguration;

import com.infobip.openapi.mcp.config.ModernProtocolProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches when the MCP server serves both protocol eras on one HTTP endpoint: the server is enabled, does not use
 * stdio, serves the earlier revisions with the {@code STREAMABLE} or {@code STATELESS} protocol, and
 * {@code infobip.openapi.mcp.modern-protocol.enabled} is not turned off.
 */
class DualEraProtocolCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        var environment = context.getEnvironment();
        var prefix = McpServerProperties.CONFIG_PREFIX;
        if (!environment.getProperty(prefix + ".enabled", Boolean.class, true)
                || environment.getProperty(prefix + ".stdio", Boolean.class, false)) {
            return false;
        }
        var protocol =
                environment.getProperty(prefix + ".protocol", McpServerProperties.ServerProtocol.STREAMABLE.name());
        var servesLegacyOverStreamableHttp =
                McpServerProperties.ServerProtocol.STREAMABLE.name().equalsIgnoreCase(protocol)
                        || McpServerProperties.ServerProtocol.STATELESS.name().equalsIgnoreCase(protocol);
        return servesLegacyOverStreamableHttp
                && environment.getProperty(
                        ModernProtocolProperties.PREFIX + ".enabled",
                        Boolean.class,
                        ModernProtocolProperties.DEFAULT_ENABLED);
    }
}
