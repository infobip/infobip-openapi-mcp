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
import org.springframework.web.util.ContentCachingResponseWrapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Upgrades a buffered tool-call response carrying an {@link AuthChallengeMeta} marker to a real
 * {@code 401}/{@code 403} HTTP challenge when the effective plane for the request is
 * {@link ChallengePlane#HTTP} — possible because buffering keeps the real response uncommitted.
 * Everything else passes through byte-for-byte; the marker itself never needs rewriting.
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
        // GET SSE streams are long-lived and must never be buffered; in-band-only requests have nothing to upgrade
        if (!"POST".equalsIgnoreCase(request.getMethod()) || effectivePlane(request) != ChallengePlane.HTTP) {
            filterChain.doFilter(request, response);
            return;
        }

        var buffered = new ContentCachingResponseWrapper(response);
        filterChain.doFilter(request, buffered);
        if (response.isCommitted()) {
            return;
        }

        var challenge = findChallenge(buffered);
        if (challenge.isPresent()) {
            response.reset();
            writeChallenge(request, response, challenge.get());
            return;
        }

        buffered.copyBodyToResponse();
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

    private Optional<Challenge> findChallenge(ContentCachingResponseWrapper buffered) {
        var body = buffered.getContentAsByteArray();
        if (body.length == 0) {
            return Optional.empty();
        }
        var text = new String(body, StandardCharsets.UTF_8);
        if (isSse(buffered)) {
            return parseSseEvents(text);
        }
        return parseChallenge(text);
    }

    private Optional<Challenge> parseSseEvents(String text) {
        for (var line : text.split("\n")) {
            if (line.startsWith(DATA_PREFIX)) {
                var challenge =
                        parseChallenge(line.substring(DATA_PREFIX.length()).strip());
                if (challenge.isPresent()) {
                    return challenge;
                }
            }
        }
        return Optional.empty();
    }

    /** Structural marker check: recognizes only challenges composed by this server. */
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
        return AuthChallengeMeta.statusOfComposedChallenge(wwwAuthenticate.getFirst())
                .map(status -> new Challenge(status.value(), List.copyOf(wwwAuthenticate)));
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

    private boolean isSse(HttpServletResponse buffered) {
        var contentType = buffered.getContentType();
        return contentType != null && contentType.contains(MediaType.TEXT_EVENT_STREAM_VALUE);
    }

    private record Challenge(int status, List<String> wwwAuthenticate) {}
}
