package com.infobip.openapi.mcp.auth.web;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.BDDAssertions.then;

import java.util.List;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.http.*;
import org.springframework.test.context.ActiveProfiles;

/** End-to-end contract of {@code challenge-plane: in-meta} partial authentication on the stateless transport. */
@ActiveProfiles("test-partial-auth-openai")
class PartialAuthOpenAiAuthenticationTest extends AuthenticationTestBase {

    private static final String TOOLS_LIST_REQUEST = """
            {"jsonrpc": "2.0", "method": "tools/list", "id": 1}""";

    private static final String TOOL_CALL_REQUEST = """
            {"jsonrpc": "2.0", "method": "tools/call", "id": 2, "params": {"name": "get_users", "arguments": {}}}""";

    private static final String ERROR_DESCRIPTION = "You need to provide valid credentials to continue";

    @Test
    void shouldServeToolsListWithSecuritySchemesWithoutCredentials() throws JSONException {
        // given
        var entity = jsonRpcEntity(TOOLS_LIST_REQUEST, null);

        // when
        var response = restTemplate.exchange(mcpUrl(), HttpMethod.POST, entity, String.class);

        // then
        then(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JSONAssert.assertEquals("""
                {
                    "id": 1,
                    "result": {"tools": [
                        {"name": "get_users", "_meta": {"securitySchemes": [{"type": "noauth"}]}},
                        {"name": "create_user"},
                        {"name": "get_user_by_id"}
                    ]}
                }""", response.getBody(), JSONCompareMode.LENIENT);
        verifyNoAuthUrlCalls();
    }

    @Test
    void shouldAnnotateApiUnauthorizedResultInBandWithoutHttpChallenge() throws JSONException {
        // given
        getStaticWireMockServer()
                .stubFor(get(urlEqualTo("/users"))
                        .willReturn(aResponse()
                                .withStatus(401)
                                .withHeader("Content-Type", "application/json")
                                .withBody("{\"apiError\":\"denied\"}")));
        var entity = jsonRpcEntity(TOOL_CALL_REQUEST, null);

        // when
        var response = restTemplate.exchange(mcpUrl(), HttpMethod.POST, entity, String.class);

        // then
        then(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        then(response.getHeaders().get(HttpHeaders.WWW_AUTHENTICATE)).isNull();
        JSONAssert.assertEquals(
                annotatedChallengeBody("denied", "invalid_token"), response.getBody(), JSONCompareMode.STRICT);
        verifyNoAuthUrlCalls();
    }

    @Test
    void shouldAnnotateApiForbiddenInBandWithScopeErrorChallenge() throws JSONException {
        // given
        getStaticWireMockServer()
                .stubFor(get(urlEqualTo("/users"))
                        .willReturn(aResponse()
                                .withStatus(403)
                                .withHeader("Content-Type", "application/json")
                                .withBody("{\"apiError\":\"insufficient\"}")));
        var entity = jsonRpcEntity(TOOL_CALL_REQUEST, null);

        // when
        var response = restTemplate.exchange(mcpUrl(), HttpMethod.POST, entity, String.class);

        // then — same in-band shape, the error parameter reflecting this status
        then(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        then(response.getHeaders().get(HttpHeaders.WWW_AUTHENTICATE)).isNull();
        JSONAssert.assertEquals(
                annotatedChallengeBody("insufficient", "insufficient_scope"),
                response.getBody(),
                JSONCompareMode.STRICT);
        verifyNoAuthUrlCalls();
    }

    @Test
    void shouldNotAnnotateSuccessfulToolCall() throws JSONException {
        // given
        getStaticWireMockServer()
                .stubFor(get(urlEqualTo("/users"))
                        .willReturn(aResponse()
                                .withStatus(200)
                                .withHeader("Content-Type", "application/json")
                                .withBody("{\"data\":\"public\"}")));
        var entity = jsonRpcEntity(TOOL_CALL_REQUEST, null);

        // when
        var response = restTemplate.exchange(mcpUrl(), HttpMethod.POST, entity, String.class);

        // then
        then(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JSONAssert.assertEquals(
                toolCallBody("{\"data\":\"public\"}", false), response.getBody(), JSONCompareMode.NON_EXTENSIBLE);
        then(response.getBody()).doesNotContain("mcp/www_authenticate");
        verifyNoAuthUrlCalls();
    }

    @Test
    void shouldNotAnnotateNonAuthorizationApiError() throws JSONException {
        // given
        getStaticWireMockServer()
                .stubFor(get(urlEqualTo("/users"))
                        .willReturn(aResponse()
                                .withStatus(500)
                                .withHeader("Content-Type", "application/json")
                                .withBody("{\"apiError\":\"boom\"}")));
        var entity = jsonRpcEntity(TOOL_CALL_REQUEST, null);

        // when
        var response = restTemplate.exchange(mcpUrl(), HttpMethod.POST, entity, String.class);

        // then
        then(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JSONAssert.assertEquals(
                toolCallBody("{\"apiError\":\"boom\"}", true), response.getBody(), JSONCompareMode.NON_EXTENSIBLE);
        then(response.getBody()).doesNotContain("mcp/www_authenticate");
        then(response.getHeaders().get(HttpHeaders.WWW_AUTHENTICATE)).isNull();
        verifyNoAuthUrlCalls();
    }

    private String toolCallBody(String apiResponseBody, boolean isError) {
        return """
                {
                    "jsonrpc": "2.0",
                    "id": 2,
                    "result": {
                        "isError": %s,
                        "content": [{"type": "text", "text": "%s"}]
                    }
                }
                """.formatted(isError, apiResponseBody.replace("\"", "\\\""));
    }

    private String annotatedChallengeBody(String apiError, String error) {
        return """
                {
                    "jsonrpc": "2.0",
                    "id": 2,
                    "result": {
                        "content": [{"type": "text", "text": "{\\\"apiError\\\":\\\"%s\\\"}"}],
                        "isError": true,
                        "_meta": {
                            "mcp/www_authenticate": ["Bearer resource_metadata=\\\"%s/.well-known/oauth-protected-resource\\\", error=\\\"%s\\\", error_description=\\\"%s\\\""]
                        }
                    }
                }
                """.formatted(apiError, getStaticWireMockServer().baseUrl(), error, ERROR_DESCRIPTION);
    }

    private String mcpUrl() {
        return "http://localhost:" + port + "/mcp";
    }

    private HttpEntity<String> jsonRpcEntity(String body, String authorizationHeaderValue) {
        var headers = new HttpHeaders();
        headers.setAccept(List.of(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM));
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (authorizationHeaderValue != null) {
            headers.set(HttpHeaders.AUTHORIZATION, authorizationHeaderValue);
        }
        return new HttpEntity<>(body, headers);
    }

    private void verifyNoAuthUrlCalls() {
        getStaticWireMockServer().verify(0, getRequestedFor(urlEqualTo("/auth/validate")));
    }
}
