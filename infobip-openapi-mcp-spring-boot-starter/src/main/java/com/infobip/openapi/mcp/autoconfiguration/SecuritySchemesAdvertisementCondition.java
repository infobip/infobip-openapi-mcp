package com.infobip.openapi.mcp.autoconfiguration;

import com.infobip.openapi.mcp.auth.AuthProperties.ChallengePlanePreference;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches when tools are listed with the {@code _meta.securitySchemes} advertisement, i.e. partial
 * authentication is on and the configured challenge plane is {@code IN_META} or {@code AUTO}.
 */
class SecuritySchemesAdvertisementCondition extends AuthConditionBase {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return isPartialAuth(context) && boundChallengePlane(context) != ChallengePlanePreference.HTTP;
    }
}
