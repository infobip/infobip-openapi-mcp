package com.infobip.openapi.mcp.auth.jwt;

/**
 * Verifies the credential presented by an MCP client without calling an external validation endpoint.
 *
 * <p>Used by {@link com.infobip.openapi.mcp.auth.web.InitialAuthenticationFilter} when
 * {@code infobip.openapi.mcp.security.auth.oauth.jwt-verification.enabled} is {@code true}. Library consumers can
 * replace the default implementation by declaring their own {@link JwtVerifier} bean.
 *
 * <p><strong>Error handling:</strong> implementations should report problems through
 * {@link JwtVerificationResult} rather than by throwing. An unchecked exception is logged at {@code ERROR} level and
 * handled like {@link JwtVerificationResult.Unavailable}.
 */
public interface JwtVerifier {

    /**
     * Verifies the given credential.
     *
     * @param credential the credential value as provided by
     *                   {@link com.infobip.openapi.mcp.auth.CredentialProvider}, for example {@code "Bearer eyJ..."}
     * @return the outcome of the verification
     */
    JwtVerificationResult verify(String credential);
}
