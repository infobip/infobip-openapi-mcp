package com.infobip.openapi.mcp.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.BDDAssertions.then;

import com.infobip.openapi.mcp.integration.base.PartialAuthIntegrationTestBase;
import java.util.List;
import java.util.Map;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** {@code challenge-plane: auto} on the stateless transport: client hints route each host to its plane. */
@ActiveProfiles({"integration", "integration-security"})
@TestPropertySource(
        properties = {
            "infobip.openapi.mcp.security.auth.partial.enabled=true",
            "infobip.openapi.mcp.security.auth.partial.challenge-plane=auto",
            "infobip.openapi.mcp.security.auth.partial.client-hints[0].user-agent-pattern=claude",
            "infobip.openapi.mcp.security.auth.partial.client-hints[0].plane=HTTP",
            "infobip.openapi.mcp.security.auth.partial.client-hints[1].user-agent-pattern=openai-mcp",
            "infobip.openapi.mcp.security.auth.partial.client-hints[1].plane=IN_META",
            "infobip.openapi.mcp.security.auth.partial.client-hints[2].user-agent-pattern=codex-mcp-client",
            "infobip.openapi.mcp.security.auth.partial.client-hints[2].plane=IN_META",
            "infobip.openapi.mcp.security.auth.oauth.www-authenticate.url-source=api_base_url",
            "infobip.openapi.mcp.security.auth.oauth.www-authenticate.include-mcp-endpoint=false",
            "spring.ai.mcp.server.protocol = stateless"
        })
class PartialAuthAutodetectIntegrationTest extends PartialAuthIntegrationTestBase {

    @Test
    void shouldRemapHttpChallengeForClaudeStyledClient() {
        given401ReturningTool();

        var response = postJsonRpcAs("claude-code/2.1.311 (cli)", toolsCallBody("get_test"));

        then(response.statusCode()).isEqualTo(401);
        then(response.headers().firstValue("WWW-Authenticate").orElseThrow())
                .startsWith("Bearer resource_metadata=\"")
                .contains("scope=\"required_scope\"");
    }

    @Test
    void shouldCarryInMetaChallengeForOpenAiStyledClient() throws JSONException {
        given401ReturningTool();

        var response = postJsonRpcAs("openai-mcp/1.0.0 (Responses API)", toolsCallBody("get_test"));

        then(response.statusCode()).isEqualTo(200);
        JSONAssert.assertEquals(inBandChallengeBody(), response.body(), JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void shouldCarryInMetaChallengeForCodexStyledClient() throws JSONException {
        given401ReturningTool();

        var response = postJsonRpcAs("codex-mcp-client/0.171.0-alpha.13", toolsCallBody("get_test"));

        then(response.statusCode()).isEqualTo(200);
        JSONAssert.assertEquals(inBandChallengeBody(), response.body(), JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void shouldDefaultUnmatchedClientToInMetaChallenge() throws JSONException {
        given401ReturningTool();

        var response = postJsonRpcAs("Cursor/1.0.0", toolsCallBody("get_test"));

        then(response.statusCode()).isEqualTo(200);
        JSONAssert.assertEquals(inBandChallengeBody(), response.body(), JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void shouldAdvertiseSecuritySchemesOnEveryTool() {
        givenOpenAPISpecification("/openapi/base.json");

        try (var givenMcpClient = givenMcpClientWithAuthHeader("")) {
            givenMcpClient.initialize();
            var tools = givenMcpClient.listTools().tools();

            then(tools).isNotEmpty();
            @SuppressWarnings("unchecked")
            var securitySchemes =
                    (List<Map<String, Object>>) tools.getFirst().meta().get("securitySchemes");
            then(securitySchemes.getFirst()).containsEntry("type", "noauth");
            then(securitySchemes.get(1))
                    .containsEntry("type", "oauth2")
                    .containsEntry("scopes", List.of("required_scope"));
        }
    }

    private void given401ReturningTool() {
        givenOpenAPISpecification("/openapi/base.json");
        getStaticWireMockServer()
                .stubFor(get(urlEqualTo("/test"))
                        .willReturn(aResponse()
                                .withStatus(401)
                                .withHeader("Content-Type", "application/json")
                                .withBody("{\"apiError\":\"denied\"}")));
    }
}
