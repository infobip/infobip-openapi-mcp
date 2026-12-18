package com.infobip.openapi.mcp.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;
import org.springframework.validation.annotation.Validated;

/**
 * Authentication configuration properties for OpenAPI MCP Server.
 *
 * @param enabled                  Enable API authentication. Default is false.
 * @param authUrl                  The API endpoint URL to validate credentials against. Required unless local JWT
 *                                 verification is enabled, in which case it is not used.
 * @param connectTimeout           Connection timeout for the validation API call. Default is 5 seconds.
 * @param readTimeout              Read timeout for the validation API call. Default is 5 seconds.
 * @param overrideExternalResponse Whether to override the external response with the internal one.
 *                                 This is useful for cases where you want to control the response format
 *                                 or content returned to the client. If set to true, the response will
 *                                 be overridden by the model provided by {@link com.infobip.openapi.mcp.error.ErrorModelProvider}.
 *                                 Default is false.
 */
@Validated
@ConfigurationProperties(prefix = AuthProperties.PREFIX)
public record AuthProperties(
        boolean enabled,
        URI authUrl,
        Duration connectTimeout,
        Duration readTimeout,
        boolean overrideExternalResponse,
        @NestedConfigurationProperty @Valid OAuthProperties oauth) {

    public static final String PREFIX = "infobip.openapi.mcp.security.auth";

    /**
     * Constructor with defaults for optional properties.
     */
    public AuthProperties {
        if (connectTimeout == null) {
            connectTimeout = Duration.ofSeconds(5);
        }
        if (readTimeout == null) {
            readTimeout = Duration.ofSeconds(5);
        }
    }

    @AssertTrue(message = "auth-url must be configured unless JWT verification is enabled")
    public boolean isAuthUrlConfigured() {
        return authUrl != null || isJwtVerificationEnabled();
    }

    @AssertTrue(message = "JWT verification requires OAuth to be enabled")
    public boolean isJwtVerificationConsistentWithOAuth() {
        return !isJwtVerificationEnabled() || oauth.enabled();
    }

    private boolean isJwtVerificationEnabled() {
        return oauth != null && oauth.jwtVerification().enabled();
    }
}
