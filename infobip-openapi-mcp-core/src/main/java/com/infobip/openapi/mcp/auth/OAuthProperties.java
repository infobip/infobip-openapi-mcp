package com.infobip.openapi.mcp.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;
import org.springframework.validation.annotation.Validated;

/**
 * OAuth configuration properties for OpenAPI MCP Server.
 *
 * @param enabled        Enable OAuth authentication. Default is false.
 * @param url            OAuth server URL to check for well-known configuration.
 * @param connectTimeout Connection timeout for the validation API call. Default is 5 seconds.
 * @param readTimeout    Read timeout for the validation API call. Default is 5 seconds.
 * @param scopeDiscovery Configuration properties for OAuth scopes.
 * @param jwtVerification Configuration properties for local JWT verification.
 */
@Validated
@ConfigurationProperties(prefix = OAuthProperties.PREFIX)
public record OAuthProperties(
        boolean enabled,
        @NotNull URI url,
        Duration connectTimeout,
        Duration readTimeout,
        @NestedConfigurationProperty @Valid WwwAuthenticateProperties wwwAuthenticate,
        @NestedConfigurationProperty @Valid ScopeProperties scopeDiscovery,
        @NestedConfigurationProperty @Valid JwtVerificationProperties jwtVerification) {

    public static final String PREFIX = AuthProperties.PREFIX + ".oauth";
    public static final String WELL_KNOWN_PATH = "/.well-known/oauth-protected-resource";
    public static final String OPENID_CONFIGURATION_WELL_KNOWN_PATH = "/.well-known/openid-configuration";
    public static final String OAUTH_AUTHORIZATION_SERVER_WELL_KNOWN_PATH = "/.well-known/oauth-authorization-server";

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);

    /**
     * Constructor with defaults for optional properties.
     */
    public OAuthProperties {
        if (connectTimeout == null) {
            connectTimeout = DEFAULT_TIMEOUT;
        }
        if (readTimeout == null) {
            readTimeout = DEFAULT_TIMEOUT;
        }
        if (jwtVerification == null) {
            jwtVerification = new JwtVerificationProperties(false, null, null, null);
        }
    }

    /**
     * WWW-Authenticate header URL properties.
     *
     * @param urlSource          Value for the WWW-Authenticate header to be used in responses. In case of
     *                           X_FORWARDED_HOST, the header will be constructed based on the incoming request's
     *                           X-Forwarded-Host header. If the header is missing, Host header will be used instead,
     *                           and if that is also missing, the API base URL from configuration will be used.
     *                           Default is API_BASE_URL.
     * @param includeMcpEndpoint Whether to include the MCP endpoint in the WWW-Authenticate header URL. Default is false.
     */
    public record WwwAuthenticateProperties(UrlSource urlSource, boolean includeMcpEndpoint) {

        public static final UrlSource DEFAULT_WWW_AUTHENTICATE_URL_SOURCE = UrlSource.API_BASE_URL;

        public WwwAuthenticateProperties {
            if (urlSource == null) {
                urlSource = DEFAULT_WWW_AUTHENTICATE_URL_SOURCE;
            }
        }

        public enum UrlSource {
            API_BASE_URL,
            X_FORWARDED_HOST
        }
    }
}
