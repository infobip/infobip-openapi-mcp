package com.infobip.openapi.mcp.auth.web;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.BDDAssertions.then;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Verifies the response when JWT verification is enabled, the application started, but the signing keys cannot be
 * downloaded. It is a separate class from {@link JwtVerificationTransportTest}, because that one serves the keys in
 * every test.
 */
@ActiveProfiles("test-http")
class JwtVerificationUnavailableKeysTest extends AuthenticationTestBase {

    @DynamicPropertySource
    static void configureJwtVerification(DynamicPropertyRegistry registry) {
        registry.add("infobip.openapi.mcp.security.auth.oauth.url", () -> {
            // The OpenID Connect configuration is fetched while the application starts, so it must exist by then
            getStaticWireMockServer()
                    .stubFor(get(urlEqualTo("/realm/.well-known/openid-configuration"))
                            .willReturn(aResponse()
                                    .withStatus(200)
                                    .withHeader("Content-Type", "application/json")
                                    .withBody("{\"issuer\":\"https://issuer.example.com\",\"jwks_uri\":\""
                                            + getStaticWireMockServer().baseUrl() + "/realm/jwks\"}")));
            return getStaticWireMockServer().baseUrl() + "/realm";
        });
        registry.add("infobip.openapi.mcp.security.auth.oauth.jwt-verification.enabled", () -> "true");
        registry.add(
                "infobip.openapi.mcp.security.auth.oauth.jwt-verification.audience[0]",
                () -> "https://mcp.example.com");
    }

    @Test
    void shouldRespondBadGatewayWhenSigningKeysAreUnavailable() throws Exception {
        // Given
        getStaticWireMockServer()
                .stubFor(get(urlEqualTo("/realm/jwks")).willReturn(aResponse().withStatus(503)));
        var givenKey = new RSAKeyGenerator(2048).keyID("key").generate();
        var givenJwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("key").build(),
                new JWTClaimsSet.Builder()
                        .issuer("https://issuer.example.com")
                        .audience("https://mcp.example.com")
                        .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                        .build());
        givenJwt.sign(new RSASSASigner(givenKey));

        var headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + givenJwt.serialize());
        headers.setAccept(List.of(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM));
        headers.setContentType(MediaType.APPLICATION_JSON);
        var entity = new HttpEntity<>("""
                {
                    "jsonrpc": "2.0",
                    "method": "tools/list",
                    "id": 1
                }
                """, headers);

        // When
        var response =
                restTemplate.exchange("http://localhost:" + port + "/mcp", HttpMethod.POST, entity, String.class);

        // Then
        then(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        then(response.getHeaders().getContentType().toString()).isEqualTo("application/json;charset=UTF-8");
    }
}
