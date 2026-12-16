/**
 * Local verification of JWT access tokens.
 * <p>
 * {@link com.infobip.openapi.mcp.auth.jwt.JwtVerifier} is the extension point used by
 * {@link com.infobip.openapi.mcp.auth.web.InitialAuthenticationFilter} to decide whether a credential is valid
 * without calling an external validation endpoint. The default implementation verifies the signature using keys
 * discovered from the OpenID Connect configuration of the authorization server, and checks the {@code iss},
 * {@code aud}, {@code exp} and {@code nbf} claims.
 * </p>
 */
@NullMarked
package com.infobip.openapi.mcp.auth.jwt;

import org.jspecify.annotations.NullMarked;
