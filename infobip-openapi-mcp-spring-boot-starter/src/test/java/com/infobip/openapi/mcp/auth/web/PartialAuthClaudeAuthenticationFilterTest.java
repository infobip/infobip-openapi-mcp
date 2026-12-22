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

/** End-to-end contract of {@code challenge-plane: http} partial authentication on the stateless transport. */
@ActiveProfiles("test-partial-auth-claude")
class PartialAuthClaudeAuthenticationFilterTest extends AuthenticationTestBase {

    private static final String TOOLS_LIST_REQUEST = """
            {"jsonrpc": "2.0", "method": "tools/list", "id": 1}""";

    private static final String TOOL_CALL_REQUEST = """
            {"jsonrpc": "2.0", "method": "tools/call", "id": 2, "params": {"name": "get_users", "arguments": {}}}""";

    private static final String UNAUTHORIZED_ERROR_MODEL_BODY =
            "{\"error\":\"Unauthorized\",\"description\":\"Authentication required. Please provide valid credentials.\"}";

    private static final String FORBIDDEN_ERROR_MODEL_BODY =
            "{\"error\":\"Forbidden\",\"description\":\"Access denied. You don't have permission to access this resource.\"}";

    @Test
    void shouldServeToolsListWithoutCredentials() throws JSONException {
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
                        {"name": "get_users"},
                        {"name": "create_user"},
                        {"name": "get_user_by_id"}
                    ]}
                }""", response.getBody(), JSONCompareMode.LENIENT);
        verifyNoAuthUrlCalls();
    }

    @Test
    void shouldCallApiWithoutCredentialsWhenApiAllowsIt() throws JSONException {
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
        verifyNoAuthUrlCalls();
    }

    @Test
    void shouldRemapApiUnauthorizedIntoHttpChallenge() throws JSONException {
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
        then(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        then(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE))
                .startsWith("Bearer resource_metadata=")
                .contains("error=\"invalid_token\"");
        then(response.getHeaders().getContentType().toString()).contains("application/json");
        JSONAssert.assertEquals(UNAUTHORIZED_ERROR_MODEL_BODY, response.getBody(), JSONCompareMode.NON_EXTENSIBLE);
        verifyNoAuthUrlCalls();
    }

    @Test
    void shouldRemapApiForbiddenIntoScopeErrorChallenge() throws JSONException {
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

        // then
        then(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        then(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).contains("error=\"insufficient_scope\"");
        JSONAssert.assertEquals(FORBIDDEN_ERROR_MODEL_BODY, response.getBody(), JSONCompareMode.NON_EXTENSIBLE);
        verifyNoAuthUrlCalls();
    }

    @Test
    void shouldForwardAuthorizationHeaderToApiWithoutValidatingIt() throws JSONException {
        // given
        getStaticWireMockServer()
                .stubFor(get(urlEqualTo("/users"))
                        .withHeader("Authorization", equalTo("Bearer api-native-token"))
                        .willReturn(aResponse()
                                .withStatus(200)
                                .withHeader("Content-Type", "application/json")
                                .withBody("{\"data\":\"authorized\"}")));
        var entity = jsonRpcEntity(TOOL_CALL_REQUEST, "Bearer api-native-token");

        // when
        var response = restTemplate.exchange(mcpUrl(), HttpMethod.POST, entity, String.class);

        // then
        then(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JSONAssert.assertEquals(
                toolCallBody("{\"data\":\"authorized\"}", false), response.getBody(), JSONCompareMode.NON_EXTENSIBLE);
        getStaticWireMockServer()
                .verify(getRequestedFor(urlEqualTo("/users"))
                        .withHeader("Authorization", equalTo("Bearer api-native-token")));
        verifyNoAuthUrlCalls();
    }

    @Test
    void shouldLeaveNonAuthorizationApiErrorsAsMcpLevelErrors() throws JSONException {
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
