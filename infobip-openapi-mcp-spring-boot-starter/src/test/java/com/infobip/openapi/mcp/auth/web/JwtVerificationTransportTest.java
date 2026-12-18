package com.infobip.openapi.mcp.auth.web;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.BDDAssertions.then;

import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

/**
 * Verifies the behaviour of the authentication filter when JWT tokens are verified locally, instead of being
 * validated through the {@code auth-url} endpoint.
 */
class JwtVerificationTransportTest extends JwtVerificationTestBase {

    @Test
    void shouldAcceptValidTokenWithoutCallingAuthUrl() throws Exception {
        // Given
        var givenToken = token(builder -> builder.claim("scope", requiredScopes()));

        // When
        var response = callMcp(givenToken);

        // Then
        then(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        getStaticWireMockServer().verify(0, getRequestedFor(urlEqualTo("/auth/validate")));
    }

    @Test
    void shouldRejectRequestWithoutCredential() {
        // When
        var response = callMcp(null);

        // Then
        then(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        then(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).startsWith("Bearer resource_metadata=");
    }

    @Test
    void shouldAnswerInvalidTokensExactlyLikeMissingCredential() throws Exception {
        // Given
        var givenMissing = callMcp(null);
        var givenInvalidTokens = List.of(
                token(builder -> builder.expirationTime(Date.from(Instant.now().minusSeconds(3600)))),
                token(builder -> builder.issuer("https://evil.example.com")),
                token(builder -> builder.audience("https://other.example.com")),
                signedWith(new RSAKeyGenerator(2048).keyID(KEY_ID).generate()),
                "not-a-jwt");

        for (var givenInvalidToken : givenInvalidTokens) {
            // When
            var actual = callMcp(givenInvalidToken);

            // Then
            then(actual.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            then(actual.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE))
                    .isEqualTo(givenMissing.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE));
            then(actual.getHeaders().getContentType())
                    .isEqualTo(givenMissing.getHeaders().getContentType());
            then(actual.getBody()).isEqualTo(givenMissing.getBody());
        }
        getStaticWireMockServer().verify(0, getRequestedFor(urlEqualTo("/auth/validate")));
    }

    @Test
    void shouldRejectNonBearerCredential() {
        // When
        var response = callMcpWithAuthorization("Basic dXNlcjpwYXNz");

        // Then
        then(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        getStaticWireMockServer().verify(0, getRequestedFor(urlEqualTo("/auth/validate")));
    }

    @Test
    void shouldRespondForbiddenWhenVerifiedTokenLacksRequiredScope() throws Exception {
        // Given
        var givenToken = token(builder -> builder.claim("scope", "some_other_scope"));

        // When
        var response = callMcp(givenToken);

        // Then
        then(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        then(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).contains("error=\"insufficient_scope\"");
    }
}
