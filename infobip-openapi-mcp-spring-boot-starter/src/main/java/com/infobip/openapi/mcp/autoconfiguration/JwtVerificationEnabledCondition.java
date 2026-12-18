package com.infobip.openapi.mcp.autoconfiguration;

import com.infobip.openapi.mcp.auth.JwtVerificationProperties;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

class JwtVerificationEnabledCondition extends OAuthEnabledCondition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return super.matches(context, metadata) && isPropertyEnabled(context, JwtVerificationProperties.PREFIX);
    }
}
