package com.infobip.openapi.mcp.auth;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * The {@code mcp/www_authenticate} {@code _meta} entry an {@code isError} tool result travels with. The
 * challenge is status-faithful in RFC 6750 terms: {@code error="invalid_token"} marks a {@code 401} from
 * the backing API, {@code error="insufficient_scope"} a {@code 403}; it is server-composed, so clients
 * cannot influence it.
 */
public final class AuthChallengeMeta {

    public static final String CLIENT_KEY = "mcp/www_authenticate";

    public static final String ERROR_INVALID_TOKEN = "invalid_token";
    public static final String ERROR_INSUFFICIENT_SCOPE = "insufficient_scope";

    private AuthChallengeMeta() {}

    public static Map<String, Object> of(List<String> wwwAuthenticate) {
        return Map.of(CLIENT_KEY, List.copyOf(wwwAuthenticate));
    }

    public static boolean isAuthorizationFailure(@Nullable HttpStatusCode status) {
        return status != null
                && (status.value() == HttpStatus.UNAUTHORIZED.value()
                        || status.value() == HttpStatus.FORBIDDEN.value());
    }

    public static String challengeErrorFor(HttpStatusCode status) {
        return status.value() == HttpStatus.UNAUTHORIZED.value() ? ERROR_INVALID_TOKEN : ERROR_INSUFFICIENT_SCOPE;
    }

    private static final String INVALID_TOKEN_PARAMETER = "error=\"" + ERROR_INVALID_TOKEN + "\"";
    private static final String INSUFFICIENT_SCOPE_PARAMETER = "error=\"" + ERROR_INSUFFICIENT_SCOPE + "\"";

    /** The status a challenge composed by this server denotes; anything without its exact fragments is not ours. */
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
