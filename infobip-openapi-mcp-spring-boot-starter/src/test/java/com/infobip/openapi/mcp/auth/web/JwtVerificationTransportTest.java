package com.infobip.openapi.mcp.auth.web;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.BDDAssertions.then;

import com.infobip.openapi.mcp.auth.scope.ScopeDiscoveryService;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Verifies the behaviour of the authentication filter when JWT tokens are verified locally, instead of being
 * validated through the {@code auth-url} endpoint.
 */
@ActiveProfiles("test-http")
// Discovered OpenID Connect configuration (and failures) are cached by the verifier, so every test needs its own
class JwtVerificationTransportTest extends AuthenticationTestBase {

    private static final String ISSUER = "https://issuer.example.com/realm";
    private static final String AUDIENCE = "https://mcp.example.com";
    private static final String KEY_ID = "integration-key";

    private static RSAKey signingKey;

    @Autowired
    private ScopeDiscoveryService scopeDiscoveryService;

    @BeforeAll
    static void generateKey() throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID(KEY_ID).generate();
    }

    @DynamicPropertySource
    static void configureJwtVerification(DynamicPropertyRegistry registry) {
        registry.add("infobip.openapi.mcp.security.auth.oauth.url", () -> {
            // The OpenID Connect configuration is fetched while the application starts, so it must exist by then
            stubOpenIdConfiguration();
            return getStaticWireMockServer().baseUrl() + "/realm";
        });
        registry.add("infobip.openapi.mcp.security.auth.oauth.jwt-verification.enabled", () -> "true");
        registry.add("infobip.openapi.mcp.security.auth.oauth.jwt-verification.audience[0]", () -> AUDIENCE);
        registry.add(
                "infobip.openapi.mcp.security.auth.oauth.scope-discovery.mandatory-scopes", () -> "required_scope");
    }

    @BeforeEach
    void givenAuthorizationServer() {
        stubOpenIdConfiguration();
        stubJwks();
    }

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

    private String requiredScopes() {
        return String.join(" ", scopeDiscoveryService.getDiscoveredScopes());
    }

    private static void stubOpenIdConfiguration() {
        var jwksUri = getStaticWireMockServer().baseUrl() + "/realm/jwks";
        getStaticWireMockServer()
                .stubFor(get(urlEqualTo("/realm/.well-known/openid-configuration"))
                        .willReturn(aResponse()
                                .withStatus(200)
                                .withHeader("Content-Type", "application/json")
                                .withBody("{\"issuer\":\"" + ISSUER + "\",\"jwks_uri\":\"" + jwksUri + "\"}")));
    }

    private static void stubJwks() {
        getStaticWireMockServer()
                .stubFor(get(urlEqualTo("/realm/jwks"))
                        .willReturn(aResponse()
                                .withStatus(200)
                                .withHeader("Content-Type", "application/json")
                                .withBody(new JWKSet(signingKey.toPublicJWK()).toString())));
    }

    private String token(java.util.function.UnaryOperator<JWTClaimsSet.Builder> change) throws Exception {
        var builder = new JWTClaimsSet.Builder()
                .jwtID(UUID.randomUUID().toString())
                .issuer(ISSUER)
                .subject("user-1")
                .audience(AUDIENCE)
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("scope", requiredScopes());
        var jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID).build(),
                change.apply(builder).build());
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private String signedWith(RSAKey key) throws Exception {
        var claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience(AUDIENCE)
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("scope", requiredScopes())
                .build();
        var jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID).build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private ResponseEntity<String> callMcp(String token) {
        return callMcpWithAuthorization(token == null ? null : "Bearer " + token);
    }

    private ResponseEntity<String> callMcpWithAuthorization(String authorization) {
        var headers = new HttpHeaders();
        if (authorization != null) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        headers.setAccept(List.of(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM));
        headers.setContentType(MediaType.APPLICATION_JSON);
        var entity = new HttpEntity<>("""
                {
                    "jsonrpc": "2.0",
                    "method": "tools/list",
                    "id": 1
                }
                """, headers);
        return restTemplate.exchange("http://localhost:" + port + "/mcp", HttpMethod.POST, entity, String.class);
    }
}
