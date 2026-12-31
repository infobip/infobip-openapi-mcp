package com.infobip.openapi.mcp.autoconfiguration;

import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches when the MCP server serves the MCP 2026-07-28 protocol, which Spring AI enables with
 * {@code spring.ai.mcp.server.protocol=MODERN}, over HTTP or stdio.
 */
class ModernProtocolCondition implements Condition {

    static boolean isModern(ConditionContext context) {
        var protocol = context.getEnvironment().getProperty(McpServerProperties.CONFIG_PREFIX + ".protocol");
        return McpServerProperties.ServerProtocol.MODERN.name().equalsIgnoreCase(protocol);
    }

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return isModern(context);
    }
}
