package com.infobip.openapi.mcp.auth;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * Wire contract of the partial-authentication body carrier: the challenge a tool result travels
 * with, as the {@code mcp/www_authenticate} {@code _meta} entry of an {@code isError}
 * {@link io.modelcontextprotocol.spec.McpSchema.CallToolResult}.
 *
 * <p>The challenge is status-faithful in RFC 6750 terms: {@code error="invalid_token"} marks a
 * {@code 401} from the backing API, {@code error="insufficient_scope"} a {@code 403}. That mapping
 * is the contract between its two readers — the composing {@link com.infobip.openapi.mcp.auth.scope.WwwAuthenticateProvider}
 * and the {@link com.infobip.openapi.mcp.auth.web.PartialAuthChallengeFilter}, which recovers the
 * transport status from the composed challenge when it upgrades a buffered response to an HTTP
 * challenge. Recovery recognizes only the exact parameter fragments this class composes — there is
 * no general challenge parser.
 *
 * <p>The entry is server-composed: API error bodies land in {@code content[].text} and clients
 * cannot influence result {@code _meta}, so its presence is authoritative — unlike heuristic
 * inspection of error text.
 */
public final class AuthChallengeMeta {

    public static final String CLIENT_KEY = "mcp/www_authenticate";

    public static final String ERROR_INVALID_TOKEN = "invalid_token";
    public static final String ERROR_INSUFFICIENT_SCOPE = "insufficient_scope";

    private AuthChallengeMeta() {}

    /** The {@code _meta} map for an annotated tool result: the challenge entry, nothing else. */
    public static Map<String, Object> of(List<String> wwwAuthenticate) {
        return Map.of(CLIENT_KEY, List.copyOf(wwwAuthenticate));
    }

    /** Whether {@code status} is an authorization failure ({@code 401} or {@code 403}). */
    public static boolean isAuthorizationFailure(@Nullable HttpStatusCode status) {
        return status != null
                && (status.value() == HttpStatus.UNAUTHORIZED.value()
                        || status.value() == HttpStatus.FORBIDDEN.value());
    }

    /** The {@code error} parameter our composed challenge carries for an authorization {@code status}. */
    public static String challengeErrorFor(HttpStatusCode status) {
        return status.value() == HttpStatus.UNAUTHORIZED.value() ? ERROR_INVALID_TOKEN : ERROR_INSUFFICIENT_SCOPE;
    }

    private static final String INVALID_TOKEN_PARAMETER = "error=\"" + ERROR_INVALID_TOKEN + "\"";
    private static final String INSUFFICIENT_SCOPE_PARAMETER = "error=\"" + ERROR_INSUFFICIENT_SCOPE + "\"";

    /**
     * The transport status a challenge string composed by this server denotes, if it carries one of
     * the two {@code error} parameter fragments its composition ever produces; anything else is not ours.
     */
    public static Optional<HttpStatus> statusOfComposedChallenge(String challenge) {
        if (challenge.contains(INVALID_TOKEN_PARAMETER)) {
            return Optional.of(HttpStatus.UNAUTHORIZED);
        }
        if (challenge.contains(INSUFFICIENT_SCOPE_PARAMETER)) {
            return Optional.of(HttpStatus.FORBIDDEN);
        }
        return Optional.empty();
    }
}
