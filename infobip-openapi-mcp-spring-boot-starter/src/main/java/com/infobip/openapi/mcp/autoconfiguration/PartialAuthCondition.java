package com.infobip.openapi.mcp.autoconfiguration;

import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches when the backing HTTP API decides authorization per call
 * ({@code infobip.openapi.mcp.security.auth.partial.enabled}).
 */
class PartialAuthCondition extends AuthConditionBase {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return isPartialAuth(context);
    }
}
