package com.infobip.openapi.mcp.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.BDDAssertions.then;

import com.infobip.openapi.mcp.integration.base.PartialAuthIntegrationTestBase;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * On the {@code auto} challenge plane with the STREAMABLE protocol, a client that no hint routes to the
 * HTTP plane receives the challenge in-band: the response passes through byte-for-byte as produced,
 * with the {@code mcp/www_authenticate} challenge carrying the status-faithful error parameter of the
 * failed call (this test's API answers {@code 401}, so {@code invalid_token}).
 */
@ActiveProfiles({"integration", "integration-security"})
@TestPropertySource(
        properties = {
            "infobip.openapi.mcp.security.auth.partial.enabled=true",
            "infobip.openapi.mcp.security.auth.partial.challenge-plane=auto",
            "infobip.openapi.mcp.security.auth.partial.client-hints[0].user-agent-pattern=^never-matching-client",
            "infobip.openapi.mcp.security.auth.partial.client-hints[0].plane=HTTP",
            "infobip.openapi.mcp.security.auth.partial.default-challenge-plane=IN_META",
            "infobip.openapi.mcp.security.auth.oauth.www-authenticate.url-source=api_base_url",
            "infobip.openapi.mcp.security.auth.oauth.www-authenticate.include-mcp-endpoint=false",
            "spring.ai.mcp.server.protocol = streamable"
        })
class PartialAuthAutodetectStreamableInBandTest extends PartialAuthIntegrationTestBase {

    @Test
    void shouldDeliverChallengeInBandWithChallengeAndStatusEntries() {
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
            var result = givenMcpClient.callTool(McpSchema.CallToolRequest.builder()
                    .name("get_test")
                    .arguments(Map.of())
                    .build());

            // Then
            then(result.isError()).isTrue();
            then(result.meta()).containsOnlyKeys("mcp/www_authenticate");
            var challenge = (String) ((List<?>) result.meta().get("mcp/www_authenticate")).getFirst();
            then(challenge).startsWith("Bearer resource_metadata=\"").contains("error=\"invalid_token\"");
        }
    }
}
