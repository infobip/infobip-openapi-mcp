package com.infobip.openapi.mcp.autoconfiguration;

import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Matches when authentication validates every request against {@code auth-url}, i.e. partial authentication is off. */
class FullAuthCondition extends AuthConditionBase {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return !isPartialAuth(context);
    }
}
