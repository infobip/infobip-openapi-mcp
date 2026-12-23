package com.infobip.openapi.mcp.autoconfiguration;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches when the MCP server serves one of the protocol revisions that start with an
 * {@code initialize} handshake, that is, any protocol except the one {@link ModernProtocolCondition}
 * matches.
 */
class NotModernProtocolCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return !ModernProtocolCondition.isModern(context);
    }
}
