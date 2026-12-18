package com.infobip.openapi.mcp.auth.web;

import static org.assertj.core.api.BDDAssertions.then;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;

/**
 * Verifies that {@code jwt-verification.scope-check-enabled=false} skips the scopes check of verified tokens, without
 * affecting scope discovery or the scopes that are advertised to MCP clients.
 */
@TestPropertySource(properties = "infobip.openapi.mcp.security.auth.oauth.jwt-verification.scope-check-enabled=false")
class JwtVerificationScopeCheckDisabledTest extends JwtVerificationTestBase {

    @Test
    void shouldAcceptVerifiedTokenWithoutAnyScopeClaim() throws Exception {
        // Given: like the access tokens of authorization servers that use the "scp" claim
        var givenToken = token(builder -> builder.claim("scope", null).claim("scp", "mcp.access"));

        // When
        var response = callMcp(givenToken);

        // Then
        then(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void shouldStillRejectTokensThatFailVerification() throws Exception {
        // Given
        var givenToken = token(builder -> builder.issuer("https://evil.example.com"));

        // When
        var response = callMcp(givenToken);

        // Then
        then(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void shouldStillAdvertiseDiscoveredScopesInTheChallenge() {
        // When
        var response = callMcp(null);

        // Then
        then(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        then(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).contains("required_scope");
    }

    @Test
    void shouldStillAdvertiseDiscoveredScopesInProtectedResourceMetadata() {
        // When
        var response = restTemplate.getForEntity(
                "http://localhost:" + port + "/.well-known/oauth-protected-resource", String.class);

        // Then
        then(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        then(response.getBody()).contains("scopes_supported").contains("required_scope");
    }
}
