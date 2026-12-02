package com.infobip.openapi.mcp.auth;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * Wire contract of the partial-authentication body carrier: the challenge a tool result travels
 * with, as {@code _meta} entries on an {@code isError} {@link io.modelcontextprotocol.spec.McpSchema.CallToolResult}.
 *
 * <ul>
 *   <li>{@link #CLIENT_KEY} — client-facing {@code WWW-Authenticate} header values, consumed by
 *       in-band clients and by the partial-authentication delivery filter when it upgrades the
 *       response to an HTTP challenge.
 *   <li>{@link #STATUS_KEY} — server-internal authorization status ({@code {"status": n}}), attached
 *       only in HTTP-challenge-capable modes and always stripped before a body reaches a client.
 * </ul>
 *
 * <p>The marker is server-composed: API error bodies land in {@code content[].text} and clients
 * cannot influence result {@code _meta}, so presence of these keys is authoritative — unlike
 * heuristic inspection of error text.
 */
public final class AuthChallengeMeta {

    public static final String CLIENT_KEY = "mcp/www_authenticate";
    public static final String STATUS_KEY = "x-infobip/auth-failure";

    private AuthChallengeMeta() {}

    /**
     * The {@code _meta} map for an annotated tool result; the internal status entry is included
     * only when {@code includeStatusKey} (HTTP-challenge-capable mode).
     */
    public static Map<String, Object> of(
            HttpStatusCode status, List<String> wwwAuthenticate, boolean includeStatusKey) {
        var meta = new LinkedHashMap<String, Object>();
        meta.put(CLIENT_KEY, List.copyOf(wwwAuthenticate));
        if (includeStatusKey) {
            meta.put(STATUS_KEY, Map.of("status", status.value()));
        }
        return Map.copyOf(meta);
    }

    /** Whether {@code status} is an authorization failure ({@code 401} or {@code 403}). */
    public static boolean isAuthorizationFailure(@Nullable HttpStatusCode status) {
        return status != null
                && (status.value() == HttpStatus.UNAUTHORIZED.value()
                        || status.value() == HttpStatus.FORBIDDEN.value());
    }
}
