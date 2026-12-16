package com.infobip.openapi.mcp.autoconfiguration;

public class Qualifiers {

    public static final String OAUTH_REST_CLIENT_QUALIFIER =
            "com.infobip.openapi.mcp.autoconfiguration.OAuthConfiguration.oauthRestClient";

    public static final String AUTHORIZATION_REST_CLIENT_QUALIFIER =
            "com.infobip.openapi.mcp.autoconfiguration.AuthConfiguration.authorizationRestClient";

    public static final String TOOL_HANDLER_REST_CLIENT_QUALIFIER =
            "com.infobip.openapi.mcp.autoconfiguration.OpenApiMcpConfiguration.toolHandlerRestClient";

    public static final String JWT_VERIFICATION_OPENID_CONFIGURATION_QUALIFIER =
            "com.infobip.openapi.mcp.autoconfiguration.JwtVerificationConfiguration.openIdConfiguration";

    public static final String JWT_VERIFICATION_JWK_SOURCE_QUALIFIER =
            "com.infobip.openapi.mcp.autoconfiguration.JwtVerificationConfiguration.jwkSource";
}
