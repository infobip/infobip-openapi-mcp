package com.infobip.openapi.mcp.auth.web;

import static org.assertj.core.api.BDDAssertions.then;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

import com.infobip.openapi.mcp.auth.AuthProperties.ChallengeHint;
import com.infobip.openapi.mcp.auth.AuthProperties.ChallengePlanePreference;
import com.infobip.openapi.mcp.auth.ChallengePlane;
import com.infobip.openapi.mcp.auth.ChallengePlaneResolver;
import com.infobip.openapi.mcp.error.ErrorModelWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class PartialAuthChallengeFilterTest {

    private static final String CHALLENGE =
            "Bearer resource_metadata=\"https://api.example.com/.well-known/oauth-protected-resource\"";

    private static final String SCOPE_ERROR_CHALLENGE =
            "Bearer resource_metadata=\"https://api.example.com/.well-known/oauth-protected-resource\", "
                    + "error=\"insufficient_scope\", error_description=\"login required\"";

    private static final String ERROR_MODEL = "{\"error\":\"Unauthorized\"}";

    @Mock
    private ErrorModelWriter errorModelWriter;

    @Test
    void shouldUpgradeMarkedResponseToHttpChallenge() throws Exception {
        // Given
        var request = post();
        var response = new MockHttpServletResponse();
        given(errorModelWriter.writeErrorModelAsJson(HttpStatus.UNAUTHORIZED, request, null))
                .willReturn(ERROR_MODEL);

        // When
        claudeFilter().doFilter(request, response, chainWriting(jsonResult(401, CHALLENGE), "application/json"));

        // Then
        then(response.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        then(response.getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(CHALLENGE);
        then(response.getContentAsString()).isEqualTo(ERROR_MODEL);
    }

    @Test
    void shouldUpgradeForbiddenToScopeErrorChallenge() throws Exception {
        // Given
        var request = post();
        var response = new MockHttpServletResponse();
        given(errorModelWriter.writeErrorModelAsJson(HttpStatus.FORBIDDEN, request, null))
                .willReturn(ERROR_MODEL);

        // When
        claudeFilter()
                .doFilter(request, response, chainWriting(jsonResult(403, SCOPE_ERROR_CHALLENGE), "application/json"));

        // Then
        then(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        then(response.getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(SCOPE_ERROR_CHALLENGE);
    }

    @Test
    void shouldUpgradeOnlyForHttpPlaneClientInAutodetectMode() throws Exception {
        // Given
        var request = post();
        request.addHeader("User-Agent", "claude-code/2.0.0");
        var response = new MockHttpServletResponse();
        given(errorModelWriter.writeErrorModelAsJson(HttpStatus.UNAUTHORIZED, request, null))
                .willReturn(ERROR_MODEL);

        // When
        autodetectFilter(List.of(), ChallengePlane.IN_META)
                .doFilter(request, response, chainWriting(jsonResult(401, CHALLENGE), "application/json"));

        // Then
        then(response.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        then(response.getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(CHALLENGE);
    }

    @Test
    void shouldPassMarkerThroughUntouchedForInMetaPlane() throws Exception {
        // Given
        var request = post();
        var response = new MockHttpServletResponse();

        // When
        autodetectFilter(List.of(), ChallengePlane.IN_META)
                .doFilter(request, response, chainWriting(jsonResult(401, CHALLENGE), "application/json"));

        // Then
        then(response.getStatus()).isEqualTo(HttpStatus.OK.value());
        then(response.getContentAsString()).contains("mcp/www_authenticate").contains("com.infobip/auth-failure");
        verifyNoInteractions(errorModelWriter);
    }

    @Test
    void shouldUpgradeSseFramedResponseWhileUncommitted() throws Exception {
        // Given
        var request = post();
        var response = new MockHttpServletResponse();
        given(errorModelWriter.writeErrorModelAsJson(HttpStatus.UNAUTHORIZED, request, null))
                .willReturn(ERROR_MODEL);

        // When
        claudeFilter()
                .doFilter(
                        request,
                        response,
                        chainWriting(
                                "event: message\ndata: " + jsonResult(401, CHALLENGE) + "\n\n", "text/event-stream"));

        // Then
        then(response.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        then(response.getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(CHALLENGE);
        then(response.getContentAsString()).isEqualTo(ERROR_MODEL);
    }

    @Test
    void shouldPassMarkerThroughUntouchedOnSseFramedResponseInMetaPlane() throws Exception {
        // Given
        var request = post();
        var response = new MockHttpServletResponse();
        var sse = "event: message\ndata: " + jsonResult(401, CHALLENGE) + "\n\n";

        // When
        autodetectFilter(List.of(), ChallengePlane.IN_META)
                .doFilter(request, response, chainWriting(sse, "text/event-stream"));

        // Then
        then(response.getStatus()).isEqualTo(HttpStatus.OK.value());
        then(response.getContentAsString())
                .startsWith("event: message\ndata: {")
                .contains("mcp/www_authenticate")
                .contains("com.infobip/auth-failure");
    }

    @Test
    void shouldEmitUnmarkedResponseUnchanged() throws Exception {
        // Given
        var request = post();
        var response = new MockHttpServletResponse();
        var body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[],\"isError\":true}}";

        // When
        claudeFilter().doFilter(request, response, chainWriting(body, "application/json"));

        // Then
        then(response.getStatus()).isEqualTo(HttpStatus.OK.value());
        then(response.getContentAsString()).isEqualTo(body);
        verifyNoInteractions(errorModelWriter);
    }

    @Test
    void shouldNotUpgradeWhenMarkerKeyOnlyAppearsInContentText() throws Exception {
        // Given
        var request = post();
        var response = new MockHttpServletResponse();
        var body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[{\"type\":\"text\",\"text\":"
                + "\"com.infobip/auth-failure looks like this: {\\\"status\\\":401}\"}],\"isError\":true}}";

        // When
        claudeFilter().doFilter(request, response, chainWriting(body, "application/json"));

        // Then
        then(response.getStatus()).isEqualTo(HttpStatus.OK.value());
        then(response.getContentAsString()).isEqualTo(body);
        verifyNoInteractions(errorModelWriter);
    }

    @Test
    void shouldNotUpgradeBatchResponse() throws Exception {
        // Given
        var request = post();
        var response = new MockHttpServletResponse();
        var body = "[" + jsonResult(401, CHALLENGE) + "]";

        // When
        claudeFilter().doFilter(request, response, chainWriting(body, "application/json"));

        // Then
        then(response.getStatus()).isEqualTo(HttpStatus.OK.value());
        then(response.getContentAsString()).isEqualTo(body);
    }

    @Test
    void shouldPassThroughNonPostRequestsWithoutBuffering() throws Exception {
        // Given
        var request = new MockHttpServletRequest("GET", "/mcp");
        var response = new MockHttpServletResponse();
        var responseSeenByChain = new AtomicReference<HttpServletResponse>();

        // When
        claudeFilter().doFilter(request, response, (req, res) -> responseSeenByChain.set((HttpServletResponse) res));

        // Then
        then(responseSeenByChain.get()).isSameAs(response);
    }

    @Test
    void shouldStaySilentWhenChainDelegatedViaSendError() throws Exception {
        // Given
        var request = post();
        var response = new MockHttpServletResponse();

        // When
        claudeFilter().doFilter(request, response, (req, res) -> ((HttpServletResponse) res).sendError(500));

        // Then
        then(response.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
        verifyNoInteractions(errorModelWriter);
    }

    private MockHttpServletRequest post() {
        return new MockHttpServletRequest("POST", "/mcp");
    }

    private String jsonResult(int status, String challenge) {
        var escapedChallenge = challenge.replace("\\", "\\\\").replace("\"", "\\\"");
        return ("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[{\"type\":\"text\",\"text\":"
                        + "\"{\\\"apiError\\\":\\\"denied\\\"}\"}],\"isError\":true,\"_meta\":{"
                        + "\"mcp/www_authenticate\":[\"%s\"],\"com.infobip/auth-failure\":{\"status\":%d}}}}")
                .formatted(escapedChallenge, status);
    }

    private FilterChain chainWriting(String body, String contentType) {
        return (req, res) -> {
            var response = (HttpServletResponse) res;
            response.setContentType(contentType);
            response.getWriter().write(body);
        };
    }

    private PartialAuthChallengeFilter claudeFilter() {
        return new PartialAuthChallengeFilter(
                ChallengePlanePreference.HTTP, Optional.empty(), errorModelWriter, new ObjectMapper());
    }

    private PartialAuthChallengeFilter autodetectFilter(List<ChallengeHint> hints, ChallengePlane defaultPlane) {
        var resolver = new ChallengePlaneResolver(hints, defaultPlane);
        return new PartialAuthChallengeFilter(
                ChallengePlanePreference.AUTO, Optional.of(resolver), errorModelWriter, new ObjectMapper());
    }
}
