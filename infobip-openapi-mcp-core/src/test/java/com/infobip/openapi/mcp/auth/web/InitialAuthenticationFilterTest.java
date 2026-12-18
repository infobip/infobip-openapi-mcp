package com.infobip.openapi.mcp.auth.web;

import static org.assertj.core.api.BDDAssertions.then;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.infobip.openapi.mcp.McpRequestContext;
import com.infobip.openapi.mcp.McpRequestContextFactory;
import com.infobip.openapi.mcp.auth.AuthProperties;
import com.infobip.openapi.mcp.auth.CredentialProvider;
import com.infobip.openapi.mcp.auth.jwt.JwtVerificationResult;
import com.infobip.openapi.mcp.auth.jwt.JwtVerificationResult.Invalid;
import com.infobip.openapi.mcp.auth.jwt.JwtVerificationResult.Invalid.Reason;
import com.infobip.openapi.mcp.auth.jwt.JwtVerificationResult.Unavailable;
import com.infobip.openapi.mcp.auth.jwt.JwtVerificationResult.Valid;
import com.infobip.openapi.mcp.auth.jwt.JwtVerifier;
import com.infobip.openapi.mcp.auth.scope.JwtScopeService;
import com.infobip.openapi.mcp.auth.scope.WwwAuthenticateProvider;
import com.infobip.openapi.mcp.enricher.ApiRequestEnricherChain;
import com.infobip.openapi.mcp.error.ErrorModelWriter;
import com.nimbusds.jwt.JWTClaimsSet;
import jakarta.servlet.FilterChain;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.client.RestClient;

@ExtendWith(MockitoExtension.class)
class InitialAuthenticationFilterTest {

    private static final String BEARER_CREDENTIAL = "Bearer header.payload.signature";
    private static final JWTClaimsSet CLAIMS =
            new JWTClaimsSet.Builder().subject("user-1").build();
    private static final String UNAUTHORIZED_BODY =
            "{\"requestError\":{\"serviceException\":{\"messageId\":\"UNAUTHORIZED\"}}}";
    private static final String FORBIDDEN_BODY =
            "{\"requestError\":{\"serviceException\":{\"messageId\":\"FORBIDDEN\"}}}";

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
    private JwtVerifier jwtVerifier;

    @Mock
    private JwtScopeService jwtScopeService;

    @Mock
    private WwwAuthenticateProvider wwwAuthenticateProvider;

    @Test
    void shouldReturn401WhenCredentialProviderThrows() throws Exception {
        // Given
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        var context = new McpRequestContext(request);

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

    @Test
    void shouldContinueFilterChainWithoutCallingAuthUrlWhenTokenIsValid() throws Exception {
        // Given
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        givenContext(request);
        given(jwtVerifier.verify(BEARER_CREDENTIAL)).willReturn(new Valid(CLAIMS));
        var filter = filterWithVerifier(Optional.empty());

        // When
        filter.doFilter(request, response, filterChain);

        // Then
        verify(filterChain).doFilter(request, response);
        verifyNoInteractions(restClient);
    }

    @Test
    void shouldContinueFilterChainWhenTokenIsValidAndScopesArePresent() throws Exception {
        // Given
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        givenContext(request);
        given(jwtVerifier.verify(BEARER_CREDENTIAL)).willReturn(new Valid(CLAIMS));
        given(jwtScopeService.verifyScopes(CLAIMS)).willReturn(true);
        var filter = filterWithVerifier(Optional.of(jwtScopeService));

        // When
        filter.doFilter(request, response, filterChain);

        // Then
        verify(filterChain).doFilter(request, response);
        verifyNoInteractions(restClient);
    }

    @Test
    void shouldReturn403WhenTokenIsValidButScopesAreMissing() throws Exception {
        // Given
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        givenContext(request);
        given(jwtVerifier.verify(BEARER_CREDENTIAL)).willReturn(new Valid(CLAIMS));
        given(jwtScopeService.verifyScopes(CLAIMS)).willReturn(false);
        given(errorModelWriter.writeErrorModelAsJson(HttpStatus.FORBIDDEN, request, null))
                .willReturn(FORBIDDEN_BODY);
        var filter = filterWithVerifier(Optional.of(jwtScopeService));

        // When
        filter.doFilter(request, response, filterChain);

        // Then
        then(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        then(response.getContentAsString()).isEqualTo(FORBIDDEN_BODY);
        verify(filterChain, never()).doFilter(request, response);
        verifyNoInteractions(restClient);
    }

    @Test
    void shouldAnswerRejectedTokenExactlyLikeMissingCredential() throws Exception {
        // Given
        var wwwAuthenticate =
                "Bearer resource_metadata=\"https://mcp.example.com/.well-known/oauth-protected-resource\"";
        var rejectedRequest = new MockHttpServletRequest();
        var rejectedResponse = new MockHttpServletResponse();
        var missingRequest = new MockHttpServletRequest();
        var missingResponse = new MockHttpServletResponse();
        given(contextFactory.forServletFilter(rejectedRequest)).willReturn(new McpRequestContext(rejectedRequest));
        given(contextFactory.forServletFilter(missingRequest)).willReturn(new McpRequestContext(missingRequest));
        given(jwtVerifier.verify(BEARER_CREDENTIAL))
                .willReturn(new Invalid(Reason.SIGNATURE_INVALID, "Token signature is invalid"));
        given(wwwAuthenticateProvider.buildWwwAuthenticateHeader(any())).willReturn(wwwAuthenticate);
        given(errorModelWriter.writeErrorModelAsJson(eq(HttpStatus.UNAUTHORIZED), any(), eq(null)))
                .willReturn(UNAUTHORIZED_BODY);
        var verifyingFilter = filterWithVerifier(Optional.empty(), Optional.of(wwwAuthenticateProvider));
        var legacyFilter = new InitialAuthenticationFilter(
                restClient,
                authProperties,
                errorModelWriter,
                new ApiRequestEnricherChain(List.of()),
                contextFactory,
                Optional.of(wwwAuthenticateProvider),
                Optional.empty(),
                context -> Optional.empty());

        // When
        verifyingFilter.doFilter(rejectedRequest, rejectedResponse, filterChain);
        legacyFilter.doFilter(missingRequest, missingResponse, filterChain);

        // Then
        then(rejectedResponse.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        then(rejectedResponse.getStatus()).isEqualTo(missingResponse.getStatus());
        then(rejectedResponse.getHeader("WWW-Authenticate")).isEqualTo(wwwAuthenticate);
        then(rejectedResponse.getHeader("WWW-Authenticate")).isEqualTo(missingResponse.getHeader("WWW-Authenticate"));
        then(rejectedResponse.getContentType()).isEqualTo(missingResponse.getContentType());
        then(rejectedResponse.getContentAsString()).isEqualTo(UNAUTHORIZED_BODY);
        then(rejectedResponse.getContentAsString()).isEqualTo(missingResponse.getContentAsString());
        verify(filterChain, never()).doFilter(any(), any());
        verifyNoInteractions(restClient);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("failedVerifications")
    void shouldNotContinueWhenVerificationFails(
            String name, JwtVerificationResult givenResult, RuntimeException givenFailure, HttpStatus expectedStatus)
            throws Exception {
        // Given
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        givenContext(request);
        if (givenFailure != null) {
            given(jwtVerifier.verify(BEARER_CREDENTIAL)).willThrow(givenFailure);
        } else {
            given(jwtVerifier.verify(BEARER_CREDENTIAL)).willReturn(givenResult);
        }
        var expectedBody = "{\"status\":" + expectedStatus.value() + "}";
        given(errorModelWriter.writeErrorModelAsJson(any(HttpStatus.class), eq(request), any()))
                .willReturn(expectedBody);
        var filter = filterWithVerifier(Optional.empty());

        // When
        filter.doFilter(request, response, filterChain);

        // Then
        then(response.getStatus()).isEqualTo(expectedStatus.value());
        then(response.getContentAsString()).isEqualTo(expectedBody);
        verify(filterChain, never()).doFilter(request, response);
        verifyNoInteractions(restClient);
    }

    static Stream<Arguments> failedVerifications() {
        return Stream.of(
                Arguments.of(
                        "rejected token",
                        new Invalid(Reason.EXPIRED, "Token has expired"),
                        null,
                        HttpStatus.UNAUTHORIZED),
                Arguments.of(
                        "verification unavailable",
                        new Unavailable("authorization server is down", new IllegalStateException("down")),
                        null,
                        HttpStatus.BAD_GATEWAY),
                Arguments.of(
                        "verification unavailable without cause",
                        new Unavailable("authorization server is down", null),
                        null,
                        HttpStatus.BAD_GATEWAY),
                Arguments.of("verifier throws", null, new RuntimeException("boom"), HttpStatus.BAD_GATEWAY));
    }

    @Test
    void shouldReturn401WhenCredentialIsMissingAndVerifierIsPresent() throws Exception {
        // Given
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        givenContext(request);
        given(errorModelWriter.writeErrorModelAsJson(HttpStatus.UNAUTHORIZED, request, null))
                .willReturn(UNAUTHORIZED_BODY);
        var filter = new InitialAuthenticationFilter(
                restClient,
                authProperties,
                errorModelWriter,
                new ApiRequestEnricherChain(List.of()),
                contextFactory,
                Optional.empty(),
                Optional.empty(),
                context -> Optional.empty(),
                Optional.of(jwtVerifier));

        // When
        filter.doFilter(request, response, filterChain);

        // Then
        then(response.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        verifyNoInteractions(jwtVerifier);
    }

    private void givenContext(MockHttpServletRequest request) {
        given(contextFactory.forServletFilter(request)).willReturn(new McpRequestContext(request));
    }

    private InitialAuthenticationFilter filterWithVerifier(Optional<JwtScopeService> scopeService) {
        return filterWithVerifier(scopeService, Optional.empty());
    }

    private InitialAuthenticationFilter filterWithVerifier(
            Optional<JwtScopeService> scopeService, Optional<WwwAuthenticateProvider> wwwAuthenticate) {
        return new InitialAuthenticationFilter(
                restClient,
                authProperties,
                errorModelWriter,
                new ApiRequestEnricherChain(List.of()),
                contextFactory,
                wwwAuthenticate,
                scopeService,
                context -> Optional.of(BEARER_CREDENTIAL),
                Optional.of(jwtVerifier));
    }

    private CredentialProvider credentialProviderThatThrows() {
        return context -> {
            throw new RuntimeException("credential source unavailable");
        };
    }
}
