package com.infobip.openapi.mcp.autoconfiguration;

import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches when authentication validates every request against {@code auth-url}, i.e. partial
 * authentication is off. The credential gate then must not swallow authenticated tool traffic that
 * the backing API is allowed to authorize itself.
 */
class AllOrNothingAuthCondition extends AuthConditionBase {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return !isPartialAuth(context);
    }
}
