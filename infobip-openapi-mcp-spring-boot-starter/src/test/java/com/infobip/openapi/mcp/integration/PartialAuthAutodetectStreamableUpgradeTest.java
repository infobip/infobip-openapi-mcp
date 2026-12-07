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

/**
 * On the STREAMABLE protocol the tools/call response completes within the filter chain, so the delivery
 * filter can still discard the buffered in-band result and answer with a real HTTP challenge: a hint
 * routing this client to the HTTP plane (here: the JDK {@code User-Agent} the test client sends) gets a
 * transport {@code 401}, which is what triggers the login flow.
 */
@ActiveProfiles({"integration", "integration-security"})
@TestPropertySource(
        properties = {
            "infobip.openapi.mcp.security.auth.partial.enabled=true",
            "infobip.openapi.mcp.security.auth.partial.challenge-plane=auto",
            "infobip.openapi.mcp.security.auth.partial.client-hints[0].user-agent-pattern=^java",
            "infobip.openapi.mcp.security.auth.partial.client-hints[0].plane=HTTP",
            "infobip.openapi.mcp.security.auth.oauth.www-authenticate.url-source=api_base_url",
            "infobip.openapi.mcp.security.auth.oauth.www-authenticate.include-mcp-endpoint=false",
            "spring.ai.mcp.server.protocol = streamable"
        })
class PartialAuthAutodetectStreamableUpgradeTest extends PartialAuthIntegrationTestBase {

    @Test
    void shouldUpgradeHttpPlaneRequestToHttpChallengeOnStreamableProtocol() {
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

            // Then — HTTP plane requested by the hint, transport 401 answered
            thenThrownBy(() -> givenMcpClient.callTool(McpSchema.CallToolRequest.builder()
                            .name("get_test")
                            .arguments(Map.of())
                            .build()))
                    .isInstanceOf(McpHttpClientTransportAuthorizationException.class);
        }
    }
}
