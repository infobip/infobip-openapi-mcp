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
 *   <li>{@link #CLIENT_KEY} — {@code WWW-Authenticate} header values, consumed by in-band clients
 *       and by the partial-authentication delivery filter when it upgrades the response to an HTTP
 *       challenge.
 *   <li>{@link #STATUS_KEY} — the status of the failed backing-API call ({@code {"status": n}}) as
 *       server-namespaced metadata, per the {@code _meta} key grammar of the MCP specification. It
 *       tells the delivery filter which transport status to write - the challenge string itself is
 *       identical for {@code 401} and {@code 403} - and is otherwise ignorable client metadata.
 * </ul>
 *
 * <p>The marker is server-composed: API error bodies land in {@code content[].text} and clients
 * cannot influence result {@code _meta}, so presence of these keys is authoritative — unlike
 * heuristic inspection of error text.
 */
public final class AuthChallengeMeta {

    public static final String CLIENT_KEY = "mcp/www_authenticate";
    public static final String STATUS_KEY = "com.infobip/auth-failure";

    private AuthChallengeMeta() {}

    /** The {@code _meta} map for an annotated tool result: challenge plus status entry. */
    public static Map<String, Object> of(HttpStatusCode status, List<String> wwwAuthenticate) {
        var meta = new LinkedHashMap<String, Object>();
        meta.put(CLIENT_KEY, List.copyOf(wwwAuthenticate));
        meta.put(STATUS_KEY, Map.of("status", status.value()));
        return Map.copyOf(meta);
    }

    /** Whether {@code status} is an authorization failure ({@code 401} or {@code 403}). */
    public static boolean isAuthorizationFailure(@Nullable HttpStatusCode status) {
        return status != null
                && (status.value() == HttpStatus.UNAUTHORIZED.value()
                        || status.value() == HttpStatus.FORBIDDEN.value());
    }
}
