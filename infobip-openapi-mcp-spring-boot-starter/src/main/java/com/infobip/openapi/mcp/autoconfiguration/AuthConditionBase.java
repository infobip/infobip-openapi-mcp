package com.infobip.openapi.mcp.autoconfiguration;

import com.infobip.openapi.mcp.auth.AuthProperties;
import com.infobip.openapi.mcp.auth.AuthProperties.ChallengePlanePreference;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;

/**
 * Base for conditions reading authentication properties. Enum-valued properties are bound through a
 * Spring {@link Binder}, so they are interpreted exactly as {@link AuthProperties} binding interprets
 * them; comparing the raw property string would be case- and dash-sensitive.
 */
abstract class AuthConditionBase implements Condition {

    protected boolean isPropertyEnabled(ConditionContext context, String propertyName) {
        var environment = context.getEnvironment();
        return environment.getProperty(propertyName + ".enabled", Boolean.class, false);
    }

    /**
     * Whether {@link AuthProperties.Partial#enabled()} is set; read as a boolean, so no value-spelling
     * concerns.
     */
    protected boolean isPartialAuth(ConditionContext context) {
        return Boolean.TRUE.equals(
                context.getEnvironment().getProperty(AuthProperties.PREFIX + ".partial.enabled", Boolean.class, false));
    }

    /**
     * The configured {@code partial.challenge-plane} with the partial-auth default applied.
     */
    protected ChallengePlanePreference boundChallengePlane(ConditionContext context) {
        return Binder.get(context.getEnvironment())
                .bind(AuthProperties.PREFIX + ".partial.challenge-plane", ChallengePlanePreference.class)
                .orElse(ChallengePlanePreference.AUTO);
    }
}
