package com.infobip.openapi.mcp.auth;

import jakarta.validation.constraints.AssertTrue;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Local JWT verification properties for OpenAPI MCP Server.
 *
 * @param enabled   Enable local verification of JWT access tokens. When enabled, the framework verifies the token
 *                  itself (signature, expiry, issuer and audience) using keys discovered from the OpenID Connect
 *                  configuration of the authorization server, instead of calling the {@code auth-url} endpoint.
 *                  Requires OAuth to be enabled. Default is false.
 * @param audience  Accepted values of the {@code aud} claim. A token is accepted when it contains at least one of
 *                  them. Required when verification is enabled.
 * @param clockSkew Allowed clock skew when checking the {@code exp} and {@code nbf} claims. Must be a whole number of seconds.
 *                  Default is 60 seconds.
 * @param scopeCheckEnabled Whether a verified token must carry all the scopes discovered from the API in its
 *                  {@code scope} claim. Turning it off only skips this check: scope discovery, and the scopes
 *                  advertised to MCP clients, are not affected. Default is true.
 */
@Validated
@ConfigurationProperties(prefix = JwtVerificationProperties.PREFIX)
public record JwtVerificationProperties(
        boolean enabled, List<String> audience, Duration clockSkew, Boolean scopeCheckEnabled) {

    public static final String PREFIX = OAuthProperties.PREFIX + ".jwt-verification";

    private static final Duration DEFAULT_CLOCK_SKEW = Duration.ofSeconds(60);

    /**
     * Constructor with defaults for optional properties.
     */
    public JwtVerificationProperties {
        audience = audience == null ? List.of() : List.copyOf(audience);
        if (clockSkew == null) {
            clockSkew = DEFAULT_CLOCK_SKEW;
        }
        if (scopeCheckEnabled == null) {
            scopeCheckEnabled = true;
        }
    }

    @AssertTrue(message = "At least one audience must be configured when JWT verification is enabled")
    public boolean isAudienceConfigured() {
        return !enabled || audience.stream().anyMatch(value -> !value.isBlank());
    }

    @AssertTrue(message = "Clock skew must not be negative")
    public boolean isClockSkewValid() {
        return !clockSkew.isNegative();
    }

    @AssertTrue(message = "Clock skew must be a whole number of seconds")
    public boolean isClockSkewPrecisionValid() {
        return clockSkew.getNano() == 0;
    }
}
