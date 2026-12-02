package com.infobip.openapi.mcp.auth.web;

import static org.assertj.core.api.BDDAssertions.then;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.infobip.openapi.mcp.McpRequestContext;
import com.infobip.openapi.mcp.McpRequestContextFactory;
import com.infobip.openapi.mcp.auth.AuthProperties;
import com.infobip.openapi.mcp.auth.CredentialProvider;
import com.infobip.openapi.mcp.auth.scope.WwwAuthenticateProvider;
import com.infobip.openapi.mcp.enricher.ApiRequestEnricherChain;
import com.infobip.openapi.mcp.error.ErrorModelWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.client.RestClient;

@ExtendWith(MockitoExtension.class)
class InitialAuthenticationFilterTest {

    @Mock
    private RestClient restClient;

    @Mock
    private AuthProperties authProperties;

    @Mock
    private ErrorModelWriter errorModelWriter;

    @Mock
    private McpRequestContextFactory contextFactory;

    @Mock
    private FilterChain filterChain;

    @Mock
    private WwwAuthenticateProvider wwwAuthenticateProvider;

    @Test
    void shouldReturn401WhenCredentialProviderThrows() throws Exception {
        // Given
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        var context = new McpRequestContext(request);

        given(authProperties.partial()).willReturn(false);
        given(contextFactory.forServletFilter(request)).willReturn(context);
        given(errorModelWriter.writeErrorModelAsJson(HttpStatus.UNAUTHORIZED, request, null))
                .willReturn("{\"requestError\":{\"serviceException\":{\"messageId\":\"UNAUTHORIZED\"}}}");

        var filter = new InitialAuthenticationFilter(
                restClient,
                authProperties,
                errorModelWriter,
                new ApiRequestEnricherChain(List.of()),
                contextFactory,
                Optional.empty(),
                Optional.empty(),
                credentialProviderThatThrows());

        // When
        filter.doFilter(request, response, filterChain);

        // Then
        then(response.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        verify(filterChain, never()).doFilter(request, response);
    }

    private CredentialProvider credentialProviderThatThrows() {
        return context -> {
            throw new RuntimeException("credential source unavailable");
        };
    }

    @Nested
    class PartialAuthClaudeMode {

        @Test
        void shouldLetRequestReachChainWithoutCredentialOrAuthUrlCheck() throws Exception {
            var request = new MockHttpServletRequest();
            var response = new MockHttpServletResponse();
            given(authProperties.partial()).willReturn(true);
            var requestSeenByChain = new AtomicReference<ServletRequest>();
            FilterChain chain = (req, res) -> requestSeenByChain.set(req);

            apiDrivenFilter().doFilter(request, response, chain);

            then(requestSeenByChain.get()).isSameAs(request);
            then(response.getStatus()).isEqualTo(HttpStatus.OK.value());
            verifyNoInteractions(restClient, errorModelWriter);
        }

        @Test
        void shouldPassThroughResponseUnchanged() throws Exception {
            var request = new MockHttpServletRequest();
            var response = new MockHttpServletResponse();
            given(authProperties.partial()).willReturn(true);
            var payload = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[],\"isError\":false}}";
            FilterChain chain = (req, res) -> {
                var httpResponse = (HttpServletResponse) res;
                httpResponse.setStatus(HttpStatus.OK.value());
                httpResponse.setContentType("application/json");
                httpResponse.setHeader("X-Mcp-Custom", "abc");
                httpResponse.getWriter().write(payload);
            };

            apiDrivenFilter().doFilter(request, response, chain);

            then(response.getStatus()).isEqualTo(HttpStatus.OK.value());
            then(response.getContentType()).isEqualTo("application/json");
            then(response.getHeader("X-Mcp-Custom")).isEqualTo("abc");
            then(response.getHeader("WWW-Authenticate")).isNull();
            then(response.getContentAsString()).isEqualTo(payload);
            verifyNoInteractions(errorModelWriter);
        }

        @Test
        void shouldPassThroughNonJsonResponsesUnchanged() throws Exception {
            var request = new MockHttpServletRequest();
            var textResponse = new MockHttpServletResponse();
            given(authProperties.partial()).willReturn(true);
            FilterChain textChain = (req, res) -> {
                var httpResponse = (HttpServletResponse) res;
                httpResponse.setStatus(HttpStatus.OK.value());
                httpResponse.setContentType("text/plain");
                httpResponse.getWriter().write("plain text");
            };

            apiDrivenFilter().doFilter(request, textResponse, textChain);

            then(textResponse.getStatus()).isEqualTo(HttpStatus.OK.value());
            then(textResponse.getContentAsString()).isEqualTo("plain text");
            verifyNoInteractions(errorModelWriter);
        }

        private InitialAuthenticationFilter apiDrivenFilter() {
            return new InitialAuthenticationFilter(
                    restClient,
                    authProperties,
                    errorModelWriter,
                    new ApiRequestEnricherChain(List.of()),
                    contextFactory,
                    Optional.of(wwwAuthenticateProvider),
                    Optional.empty(),
                    context -> Optional.empty());
        }
    }

    @Nested
    class PartialAuthOpenAiMode {

        @Test
        void shouldLetRequestReachChainWithoutCredentialOrAuthUrlCheck() throws Exception {
            var request = new MockHttpServletRequest();
            var response = new MockHttpServletResponse();
            given(authProperties.partial()).willReturn(true);
            var requestSeenByChain = new AtomicReference<ServletRequest>();
            FilterChain chain = (req, res) -> requestSeenByChain.set(req);

            metaFilter().doFilter(request, response, chain);

            then(requestSeenByChain.get()).isSameAs(request);
            then(response.getStatus()).isEqualTo(HttpStatus.OK.value());
            verifyNoInteractions(restClient, errorModelWriter);
        }

        @Test
        void shouldStayFullyTransparentBecauseChallengesTravelInBand() throws Exception {
            var request = new MockHttpServletRequest();
            var response = new MockHttpServletResponse();
            given(authProperties.partial()).willReturn(true);
            FilterChain chain =
                    (req, res) -> ((HttpServletResponse) res).getWriter().write("direct");

            metaFilter().doFilter(request, response, chain);

            then(response.getContentAsString()).isEqualTo("direct");
            then(response.getStatus()).isEqualTo(HttpStatus.OK.value());
            then(response.getHeader("WWW-Authenticate")).isNull();
            verifyNoInteractions(wwwAuthenticateProvider);
        }

        private InitialAuthenticationFilter metaFilter() {
            return new InitialAuthenticationFilter(
                    restClient,
                    authProperties,
                    errorModelWriter,
                    new ApiRequestEnricherChain(List.of()),
                    contextFactory,
                    Optional.of(wwwAuthenticateProvider),
                    Optional.empty(),
                    context -> Optional.empty());
        }
    }
}
