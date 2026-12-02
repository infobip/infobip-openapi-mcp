package com.infobip.openapi.mcp.autoconfiguration;

import com.infobip.openapi.mcp.auth.AuthProperties.ChallengePlanePreference;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches when partial-authentication challenges may reach the HTTP plane, i.e. partial is on and the
 * configured challenge plane is {@code HTTP} or {@code AUTO}.
 */
class HttpChallengeCapableAuthCondition extends AuthConditionBase {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return isPartialAuth(context) && boundChallengePlane(context) != ChallengePlanePreference.IN_META;
    }
}
