package com.infobip.openapi.mcp.auth.web;

import com.infobip.openapi.mcp.auth.AuthChallengeMeta;
import com.infobip.openapi.mcp.auth.AuthProperties.ChallengePlanePreference;
import com.infobip.openapi.mcp.auth.ChallengePlane;
import com.infobip.openapi.mcp.auth.ChallengePlaneResolver;
import com.infobip.openapi.mcp.error.ErrorModelWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Delivers the partial-authentication challenge that {@link com.infobip.openapi.mcp.auth.PartialAuthChallengeHandler}
 * attaches to tool results: when the buffered response carries an {@link AuthChallengeMeta} marker
 * and the effective plane for this request is {@link ChallengePlane#HTTP}, the body is discarded and an
 * HTTP {@code 401}/{@code 403} authentication challenge is written instead — possible because the buffered
 * real response is still uncommitted. In every other case the response passes through byte-for-byte as
 * produced; the marker needs no rewriting on any path.
 *
 * <p>Only {@code POST} exchanges are inspected: GET SSE streams are long-lived and must never be buffered.
 * Detection is structural (the server-composed result {@code _meta} marker), never heuristic matching of
 * error text; the byte-level check for the marker key only gates parsing, it never triggers on its own.
 * The upgraded response's status is recovered from the {@code error} parameter of the challenge value —
 * a parse of text this server composed at the catch site, confined to that by the structural marker check.
 */
public class PartialAuthChallengeFilter extends OncePerRequestFilter {

    private static final Logger LOGGER = LoggerFactory.getLogger(PartialAuthChallengeFilter.class);

    private static final String RESULT = "result";

    private static final String META = "_meta";

    private static final String DATA_PREFIX = "data:";

    private final ChallengePlanePreference challengePlane;
    private final Optional<ChallengePlaneResolver> challengePlaneResolver;
    private final ErrorModelWriter errorModelWriter;
    private final ObjectMapper objectMapper;

    public PartialAuthChallengeFilter(
            ChallengePlanePreference challengePlane,
            Optional<ChallengePlaneResolver> challengePlaneResolver,
            ErrorModelWriter errorModelWriter,
            ObjectMapper objectMapper) {
        this.challengePlane = challengePlane;
        this.challengePlaneResolver = challengePlaneResolver;
        this.errorModelWriter = errorModelWriter;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        // only POST exchanges carry tool results, and only they may be buffered: a long-lived GET SSE
        // stream wrapped by BufferingMcpResponse would never reach the client, since flushes are swallowed
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        var buffered = new BufferingMcpResponse(response);
        filterChain.doFilter(request, buffered);
        if (buffered.isDelegated()) {
            return;
        }

        var body = buffered.getBody();
        var sse = isSse(buffered);
        var challenge = findChallenge(body, sse);
        if (challenge.isPresent() && effectivePlane(request) == ChallengePlane.HTTP) {
            writeChallenge(request, response, challenge.get());
            return;
        }

        emit(buffered, response, body);
    }

    private ChallengePlane effectivePlane(HttpServletRequest request) {
        if (challengePlane == ChallengePlanePreference.HTTP) {
            return ChallengePlane.HTTP;
        }
        return challengePlaneResolver.map(resolver -> resolver.resolve(request)).orElse(ChallengePlane.IN_META);
    }

    private void writeChallenge(HttpServletRequest request, HttpServletResponse response, Challenge challenge)
            throws IOException {
        response.setStatus(challenge.status());
        challenge.wwwAuthenticate().forEach(value -> response.addHeader(HttpHeaders.WWW_AUTHENTICATE, value));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter()
                .write( // NOSONAR safe content, XSS not possible
                        errorModelWriter.writeErrorModelAsJson(HttpStatus.valueOf(challenge.status()), request, null));
    }

    private void emit(BufferingMcpResponse buffered, HttpServletResponse response, byte[] body) throws IOException {
        response.setStatus(buffered.getStatus());
        var contentType = buffered.getContentType();
        if (contentType != null) {
            response.setContentType(contentType);
        }
        if (buffered.isEncodingExplicitlySet()) {
            response.setCharacterEncoding(buffered.getCharacterEncoding());
        }
        buffered.getHeadersSnapshot().forEach((name, values) -> {
            if (HttpHeaders.CONTENT_TYPE.equalsIgnoreCase(name)) {
                return;
            }
            response.setHeader(name, values.getFirst());
            values.stream().skip(1).forEach(value -> response.addHeader(name, value));
        });
        if (body.length > 0) {
            response.getOutputStream().write(body);
        }
    }

    /**
     * Locates the server-composed marker in a buffered response. The byte-level key check is a cheap
     * pre-gate so ordinary responses are never parsed; it never acts on its own — the marker is only
     * ever recognized structurally, by {@link #parseChallenge}.
     */
    private Optional<Challenge> findChallenge(byte[] body, boolean sse) {
        if (body.length == 0) {
            return Optional.empty();
        }
        var text = new String(body, StandardCharsets.UTF_8);
        if (!text.contains(AuthChallengeMeta.CLIENT_KEY)) {
            return Optional.empty();
        }
        if (!sse) {
            return parseChallenge(text);
        }
        for (var line : text.split("\n")) {
            if (line.startsWith(DATA_PREFIX) && line.contains(AuthChallengeMeta.CLIENT_KEY)) {
                var challenge =
                        parseChallenge(line.substring(DATA_PREFIX.length()).strip());
                if (challenge.isPresent()) {
                    return challenge;
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Structural marker check on one JSON document: a JSON-RPC response object whose {@code result._meta}
     * carries a {@value AuthChallengeMeta#CLIENT_KEY} array with at least one string value whose
     * {@code error} parameter is one this server composes; anything else is not ours.
     */
    private Optional<Challenge> parseChallenge(String json) {
        var meta = parseMeta(json);
        if (meta == null || !meta.path(AuthChallengeMeta.CLIENT_KEY).isArray()) {
            return Optional.empty();
        }
        var wwwAuthenticate = new ArrayList<String>();
        meta.path(AuthChallengeMeta.CLIENT_KEY).forEach(value -> {
            if (value.isString()) {
                wwwAuthenticate.add(value.asString());
            }
        });
        if (wwwAuthenticate.isEmpty()) {
            return Optional.empty();
        }
        return AuthChallengeMeta.statusForChallengeError(errorParameter(wwwAuthenticate.getFirst()))
                .map(status -> new Challenge(status.value(), List.copyOf(wwwAuthenticate)));
    }

    /**
     * Reads one RFC 7235 {@code key="value"} parameter out of a composed {@code Bearer} challenge,
     * honoring quoted strings (with backslash escapes) so commas inside {@code error_description}
     * cannot split parameters. Input is always a value this server composed itself.
     */
    private static @Nullable String errorParameter(String challenge) {
        var schemeEnd = challenge.indexOf(' ');
        if (schemeEnd < 0) {
            return null;
        }
        var parameters = challenge.substring(schemeEnd + 1);
        var inQuotes = false;
        var escaped = false;
        var from = 0;
        for (var i = 0; i <= parameters.length(); i++) {
            var atEnd = i == parameters.length();
            var delimiter = atEnd || (parameters.charAt(i) == ',' && !inQuotes);
            if (delimiter) {
                var parameter = parameters.substring(from, i);
                var separator = parameter.indexOf('=');
                if (separator >= 0
                        && "error"
                                .equalsIgnoreCase(
                                        parameter.substring(0, separator).strip())) {
                    return unquote(parameter.substring(separator + 1).strip());
                }
                from = i + 1;
            } else {
                var character = parameters.charAt(i);
                if (escaped) {
                    escaped = false;
                } else if (inQuotes && character == '\\') {
                    escaped = true;
                } else if (character == '"') {
                    inQuotes = !inQuotes;
                }
            }
        }
        return null;
    }

    private static String unquote(String raw) {
        if (raw.length() >= 2 && raw.charAt(0) == '"' && raw.charAt(raw.length() - 1) == '"') {
            return raw.substring(1, raw.length() - 1).replace("\\\"", "\"");
        }
        return raw;
    }

    private @Nullable JsonNode parseMeta(String json) {
        try {
            var root = objectMapper.readTree(json);
            return root.isObject() ? root.path(RESULT).path(META) : null;
        } catch (RuntimeException exception) {
            LOGGER.trace("Response body is not a parseable JSON-RPC result: {}", exception.getMessage());
            return null;
        }
    }

    private boolean isSse(BufferingMcpResponse buffered) {
        var contentType = buffered.getContentType();
        return contentType != null && contentType.contains(MediaType.TEXT_EVENT_STREAM_VALUE);
    }

    private record Challenge(int status, List<String> wwwAuthenticate) {}
}
