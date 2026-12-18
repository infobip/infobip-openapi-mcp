package com.infobip.openapi.mcp.auth.web;

import static com.github.tomakehurst.wiremock.client.WireMock.*;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Common setup for tests of the authentication filter when JWT tokens are verified locally, instead of being validated
 * through the {@code auth-url} endpoint: an authorization server stub, a signing key, and helpers to build tokens and
 * call the MCP endpoint.
 */
@ActiveProfiles("test-http")
abstract class JwtVerificationTestBase extends AuthenticationTestBase {

    protected static final String ISSUER = "https://issuer.example.com/realm";
    protected static final String AUDIENCE = "https://mcp.example.com";
    protected static final String KEY_ID = "integration-key";

    protected static RSAKey signingKey;

    @Autowired
    protected ScopeDiscoveryService scopeDiscoveryService;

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

    protected String requiredScopes() {
        return String.join(" ", scopeDiscoveryService.getDiscoveredScopes());
    }

    protected static void stubOpenIdConfiguration() {
        var jwksUri = getStaticWireMockServer().baseUrl() + "/realm/jwks";
        getStaticWireMockServer()
                .stubFor(get(urlEqualTo("/realm/.well-known/openid-configuration"))
                        .willReturn(aResponse()
                                .withStatus(200)
                                .withHeader("Content-Type", "application/json")
                                .withBody("{\"issuer\":\"" + ISSUER + "\",\"jwks_uri\":\"" + jwksUri + "\"}")));
    }

    protected static void stubJwks() {
        getStaticWireMockServer()
                .stubFor(get(urlEqualTo("/realm/jwks"))
                        .willReturn(aResponse()
                                .withStatus(200)
                                .withHeader("Content-Type", "application/json")
                                .withBody(new JWKSet(signingKey.toPublicJWK()).toString())));
    }

    protected String token(java.util.function.UnaryOperator<JWTClaimsSet.Builder> change) throws Exception {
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

    protected String signedWith(RSAKey key) throws Exception {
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

    protected ResponseEntity<String> callMcp(String token) {
        return callMcpWithAuthorization(token == null ? null : "Bearer " + token);
    }

    protected ResponseEntity<String> callMcpWithAuthorization(String authorization) {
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
