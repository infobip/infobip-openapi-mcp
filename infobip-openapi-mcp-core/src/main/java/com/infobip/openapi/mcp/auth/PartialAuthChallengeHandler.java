package com.infobip.openapi.mcp.auth;

import com.infobip.openapi.mcp.McpRequestContext;
import com.infobip.openapi.mcp.auth.scope.WwwAuthenticateProvider;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;

/**
 * Turns a downstream API authorization failure into a tool result that carries the authentication
 * challenge in-band, via {@link AuthChallengeMeta}. Delivery of that challenge — in-band as
 * {@code _meta}, or upgraded to a transport {@code 401}/{@code 403} by the delivery filter — is not
 * this class's concern; it always attaches, and the filter decides.
 */
public class PartialAuthChallengeHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(PartialAuthChallengeHandler.class);

    private final boolean includeStatusKey;
    private final Optional<WwwAuthenticateProvider> wwwAuthenticateProvider;

    public PartialAuthChallengeHandler(
            boolean includeStatusKey, Optional<WwwAuthenticateProvider> wwwAuthenticateProvider) {
        this.includeStatusKey = includeStatusKey;
        this.wwwAuthenticateProvider = wwwAuthenticateProvider;
        if (wwwAuthenticateProvider.isEmpty()) {
            LOGGER.warn("Partial authentication is enabled but no WwwAuthenticateProvider is available;"
                    + " tool results will not carry the authentication challenge."
                    + " Check the security.auth.oauth configuration.");
        }
    }

    /**
     * Handles an API authorization failure by annotating the tool result with the challenge built
     * for {@code context}'s request; returns {@code plainError} applied to the API error body for
     * non-authorization statuses, synthetic failures without a request, or a missing provider.
     */
    public McpSchema.CallToolResult handle(
            McpRequestContext context,
            HttpStatusCode statusCode,
            String apiErrorBody,
            Function<String, McpSchema.CallToolResult> plainError) {
        var servletRequest = context.httpServletRequest();
        if (servletRequest == null || !AuthChallengeMeta.isAuthorizationFailure(statusCode)) {
            return plainError.apply(apiErrorBody);
        }
        return wwwAuthenticateProvider
                .map(provider -> annotatedResult(servletRequest, statusCode, apiErrorBody, provider))
                .orElseGet(() -> plainError.apply(apiErrorBody));
    }

    private McpSchema.CallToolResult annotatedResult(
            HttpServletRequest servletRequest,
            HttpStatusCode statusCode,
            String apiErrorBody,
            WwwAuthenticateProvider provider) {
        return McpSchema.CallToolResult.builder()
                .content(List.of(new McpSchema.TextContent(apiErrorBody)))
                .isError(true)
                .meta(AuthChallengeMeta.of(
                        statusCode, List.of(provider.buildWwwAuthenticateChallenge(servletRequest)), includeStatusKey))
                .build();
    }
}
