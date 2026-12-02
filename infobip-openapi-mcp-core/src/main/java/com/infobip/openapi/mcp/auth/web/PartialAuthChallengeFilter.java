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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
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
import tools.jackson.databind.node.ObjectNode;

/**
 * Delivers the partial-authentication challenge that {@link com.infobip.openapi.mcp.auth.PartialAuthChallengeHandler}
 * attaches to tool results: when the buffered response carries an {@link AuthChallengeMeta} marker
 * and the effective plane for this request is {@link ChallengePlane#HTTP}, the body is discarded and an
 * HTTP {@code 401}/{@code 403} authentication challenge is written instead — possible because the buffered
 * real response is still uncommitted. In every other case the response is emitted as produced, with the
 * server-internal status key stripped so only the client-facing challenge keys reach the client.
 *
 * <p>Only {@code POST} exchanges are inspected: GET SSE streams are long-lived and must never be buffered.
 * Detection is structural (the server-composed result {@code _meta} marker), never heuristic matching of
 * error text; the byte-level check for the marker key only gates parsing, it never triggers on its own.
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

        var emittedBody = challenge.isPresent() ? stripStatusKey(body, sse) : body;
        emit(buffered, response, emittedBody, emittedBody != body);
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

    private void emit(BufferingMcpResponse buffered, HttpServletResponse response, byte[] body, boolean bodyReplaced)
            throws IOException {
        response.setStatus(buffered.getStatus());
        var contentType = buffered.getContentType();
        if (contentType != null) {
            response.setContentType(contentType);
        }
        if (buffered.isEncodingExplicitlySet()) {
            response.setCharacterEncoding(buffered.getCharacterEncoding());
        }
        buffered.getHeadersSnapshot().forEach((name, values) -> {
            if (HttpHeaders.CONTENT_TYPE.equalsIgnoreCase(name)
                    || (bodyReplaced && HttpHeaders.CONTENT_LENGTH.equalsIgnoreCase(name))) {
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
        if (!text.contains(AuthChallengeMeta.STATUS_KEY)) {
            return Optional.empty();
        }
        if (!sse) {
            return parseChallenge(text);
        }
        for (var line : text.split("\n")) {
            if (line.startsWith(DATA_PREFIX) && line.contains(AuthChallengeMeta.STATUS_KEY)) {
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
     * carries the server-internal status entry; anything that fails to parse or is not an object is not ours.
     */
    private Optional<Challenge> parseChallenge(String json) {
        var meta = parseMeta(json);
        if (meta == null
                || !meta.path(AuthChallengeMeta.STATUS_KEY).path("status").isNumber()) {
            return Optional.empty();
        }
        var status = meta.path(AuthChallengeMeta.STATUS_KEY).path("status").asInt();
        var wwwAuthenticate = new ArrayList<String>();
        meta.path(AuthChallengeMeta.CLIENT_KEY).forEach(value -> wwwAuthenticate.add(value.asString()));
        return Optional.of(new Challenge(status, List.copyOf(wwwAuthenticate)));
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

    private byte[] stripStatusKey(byte[] body, boolean sse) {
        var text = new String(body, StandardCharsets.UTF_8);
        if (!sse) {
            return stripFromLine(text).getBytes(StandardCharsets.UTF_8);
        }
        var lines = Arrays.stream(text.split("\n", -1))
                .map(line -> line.contains(AuthChallengeMeta.STATUS_KEY) ? stripFromLine(line) : line)
                .toList();
        return String.join("\n", lines).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Removes the internal status entry from a JSON-RPC result line, preserving the line's framing
     * (JSON-RPC envelope or {@code data:} prefix); returns the line unchanged when it is not ours.
     */
    private String stripFromLine(String line) {
        var index = line.indexOf('{');
        if (index < 0) {
            return line;
        }
        var prefix = line.substring(0, index);
        var payload = line.substring(index).strip();
        try {
            var root = objectMapper.readTree(payload);
            if (!root.isObject()) {
                return line;
            }
            if (!(root.path(RESULT).path(META) instanceof ObjectNode meta)
                    || meta.remove(AuthChallengeMeta.STATUS_KEY) == null) {
                return line;
            }
            return prefix + new String(writeJson(root), StandardCharsets.UTF_8);
        } catch (RuntimeException exception) {
            LOGGER.debug(
                    "Failed to strip auth marker from response line, emitting original: {}", exception.getMessage());
            return line;
        }
    }

    private byte[] writeJson(Object value) {
        var out = new ByteArrayOutputStream();
        objectMapper.writeValue(out, value);
        return out.toByteArray();
    }

    private record Challenge(int status, List<String> wwwAuthenticate) {}
}
