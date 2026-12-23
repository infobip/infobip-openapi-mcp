package com.infobip.openapi.mcp.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.BDDAssertions.then;
import static org.assertj.core.api.BDDAssertions.thenThrownBy;

import com.infobip.openapi.mcp.auth.web.AuthenticationTestBase;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpHttpRequestCustomizer;
import io.modelcontextprotocol.modern.client.transport.McpHttpStatusException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * Authenticates requests served over the MCP 2026-07-28 protocol, while the OAuth discovery
 * endpoints stay reachable without credentials.
 */
@ActiveProfiles({"integration", "integration-security"})
@TestPropertySource(properties = "spring.ai.mcp.server.protocol = modern")
class ModernProtocolAuthIntegrationTest extends AuthenticationTestBase {

    @Test
    void shouldServeRequestWithValidCredentials() {
        // Given
        var givenAuthHeaderValue = "Bearer correct-token";
        staticWireMockServer.stubFor(get(urlEqualTo("/auth/validate"))
                .withHeader("Authorization", equalTo(givenAuthHeaderValue))
                .willReturn(aResponse().withStatus(200)));

        // When
        var actualTools = givenClient(givenAuthHeaderValue).tools().list();

        // Then
        then(actualTools.tools()).isNotEmpty();
    }

    @Test
    void shouldRejectRequestWithoutCredentials() {
        // Given
        staticWireMockServer.stubFor(get(urlEqualTo("/auth/validate"))
                .withHeader("Authorization", absent())
                .willReturn(aResponse().withStatus(401)));

        // When / Then
        thenThrownBy(() -> givenClient(null).tools().list())
                .isInstanceOf(McpHttpStatusException.class)
                .satisfies(thrown -> then(((McpHttpStatusException) thrown).statusCode())
                        .isEqualTo(HttpStatus.UNAUTHORIZED.value()));
    }

    @Test
    void shouldServeProtectedResourceMetadataWithoutCredentials() {
        // When
        var actualResponse = restTemplate.exchange(
                "http://localhost:" + port + "/.well-known/oauth-protected-resource",
                HttpMethod.GET,
                null,
                String.class);

        // Then
        then(actualResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        then(actualResponse.getBody()).contains("\"resource\":\"http://localhost:" + port + "/mcp\"");
    }

    private McpSyncClient givenClient(String authHeaderValue) {
        var transport = HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp");
        if (authHeaderValue != null) {
            transport.requestCustomizer(McpHttpRequestCustomizer.fromSync(
                    (request, headers, context) -> headers.set("Authorization", authHeaderValue)));
        }
        return McpClient.sync(transport.build())
                .callTimeout(Duration.ofSeconds(5))
                .build();
    }
}
