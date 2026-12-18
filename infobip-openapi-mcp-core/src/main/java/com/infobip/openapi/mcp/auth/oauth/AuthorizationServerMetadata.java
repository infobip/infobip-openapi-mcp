package com.infobip.openapi.mcp.auth.oauth;

import java.net.URI;
import org.jspecify.annotations.Nullable;

/**
 * Metadata document published by the authorization server, either as OpenID Connect configuration
 * ({@code /.well-known/openid-configuration}) or as OAuth 2.0 Authorization Server Metadata
 * ({@code /.well-known/oauth-authorization-server}).
 * <p>
 * Parsing is deliberately lenient: only the members needed by the framework are extracted, and they may be absent.
 * The document itself is kept verbatim so that it can be proxied to MCP clients unchanged.
 * </p>
 *
 * @param json    the document exactly as returned by the authorization server
 * @param issuer  the {@code issuer} member, if present
 * @param jwksUri the {@code jwks_uri} member, if present and a valid URI
 */
public record AuthorizationServerMetadata(
        String json, @Nullable String issuer, @Nullable URI jwksUri) {}
