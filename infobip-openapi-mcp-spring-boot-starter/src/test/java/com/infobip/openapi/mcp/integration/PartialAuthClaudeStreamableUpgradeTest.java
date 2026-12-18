package com.infobip.openapi.mcp.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.BDDAssertions.thenThrownBy;

import com.infobip.openapi.mcp.integration.base.PartialAuthIntegrationTestBase;
import io.modelcontextprotocol.client.transport.McpHttpClientTransportAuthorizationException;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** With {@code challenge-plane: http} on streamable, the filter upgrades the tool result to a transport {@code 401}. */
@ActiveProfiles({"integration", "integration-security"})
@TestPropertySource(
        properties = {
            "infobip.openapi.mcp.security.auth.partial.enabled=true",
            "infobip.openapi.mcp.security.auth.partial.challenge-plane=http",
            "infobip.openapi.mcp.security.auth.oauth.www-authenticate.url-source=api_base_url",
            "spring.ai.mcp.server.protocol = streamable"
        })
class PartialAuthClaudeStreamableUpgradeTest extends PartialAuthIntegrationTestBase {

    @Test
    void shouldUpgradeApiAuthErrorToHttpChallengeOnStreamableProtocol() {
        // Given
        givenOpenAPISpecification("/openapi/base.json");
        getStaticWireMockServer()
                .stubFor(get(urlEqualTo("/test"))
                        .willReturn(aResponse()
                                .withStatus(401)
                                .withHeader("Content-Type", "application/json")
                                .withBody("{\"apiError\":\"denied\"}")));

        try (var givenMcpClient = givenMcpClientWithAuthHeader("")) {
            // When
            givenMcpClient.initialize();

            // Then
            thenThrownBy(() -> givenMcpClient.callTool(McpSchema.CallToolRequest.builder()
                            .name("get_test")
                            .arguments(Map.of())
                            .build()))
                    .isInstanceOf(McpHttpClientTransportAuthorizationException.class);
        }
    }
}
