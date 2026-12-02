package com.infobip.openapi.mcp.autoconfiguration;

import com.infobip.openapi.mcp.auth.AuthProperties.ChallengePlanePreference;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches when challenge planes are routed per request, i.e. partial authentication runs on the
 * {@code AUTO} plane (explicitly configured or defaulted). Fixed planes need no resolver.
 */
class AutoChallengePlaneCondition extends AuthConditionBase {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return isPartialAuth(context) && boundChallengePlane(context) == ChallengePlanePreference.AUTO;
    }
}
