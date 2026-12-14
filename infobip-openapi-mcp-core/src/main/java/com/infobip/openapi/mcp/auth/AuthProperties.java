package com.infobip.openapi.mcp.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;
import org.springframework.validation.annotation.Validated;

/**
 * Authentication configuration properties for OpenAPI MCP Server. Authorization is decided either by the
 * framework against {@code auth-url} (the default), or — with {@code partial.enabled: true} — by the backing
 * HTTP API itself, in which case {@code partial.challenge-plane} picks how its authorization failures reach
 * the client. Options that only the partial model understands live under {@code partial}, so configuring
 * them without it is a startup error rather than a silent no-op.
 *
 * @param enabled                  Enable API authentication. Default is false.
 * @param authUrl                  The API endpoint URL to validate credentials against. Required unless
 *                                 {@code partial.enabled} is true.
 * @param connectTimeout           Connection timeout for the validation API call. Default is 5 seconds.
 * @param readTimeout              Read timeout for the validation API call. Default is 5 seconds.
 * @param overrideExternalResponse Whether to override the external response with the internal one.
 *                                 This is useful for cases where you want to control the response format or content returned to the client. If set to true, the response will be overridden by the model provided by {@link com.infobip.openapi.mcp.error.ErrorModelProvider}.
 *                                 Default is false.
 * @param partial                  Partial-authentication model: the backing HTTP API decides authorization
 *                                 per call. See {@link Partial}.
 */
@Validated
@ConfigurationProperties(prefix = AuthProperties.PREFIX)
public record AuthProperties(
        boolean enabled,
        @Nullable URI authUrl,
        Duration connectTimeout,
        Duration readTimeout,
        boolean overrideExternalResponse,
        @NestedConfigurationProperty @Valid OAuthProperties oauth,
        @NestedConfigurationProperty @Valid Partial partial) {

    public static final String PREFIX = "infobip.openapi.mcp.security.auth";

    /**
     * Constructor with defaults for optional properties.
     */
    public AuthProperties {
        if (connectTimeout == null) {
            connectTimeout = Duration.ofSeconds(5);
        }
        if (readTimeout == null) {
            readTimeout = Duration.ofSeconds(5);
        }
        if (partial == null) {
            partial = new Partial(false, null, null, null);
        }
    }

    /**
     * The configured plane, defaulting to {@link ChallengePlanePreference#AUTO} when unset; meaningful
     * only when {@link Partial#enabled()} is true.
     */
    public ChallengePlanePreference planeOrDefault() {
        return partial.planeOrDefault();
    }

    /**
     * Whether authorization failures may be delivered on the HTTP challenge plane.
     */
    public boolean isHttpChallengeCapable() {
        return partial.isHttpChallengeCapable();
    }

    /**
     * Whether the challenge plane is routed per request from client hints and known-client patterns.
     */
    public boolean isAutoChallengePlane() {
        return partial.isAutoChallengePlane();
    }

    /**
     * Whether tools are listed with the {@code _meta.securitySchemes} advertisement.
     */
    public boolean advertisesSecuritySchemes() {
        return partial.advertisesSecuritySchemes();
    }

    @AssertTrue(
            message =
                    "infobip.openapi.mcp.security.auth.auth-url is required unless infobip.openapi.mcp.security.auth.partial.enabled is true")
    public boolean isAuthUrlPresentUnlessPartialAuthenticationEnabled() {
        return partial.enabled() || authUrl != null;
    }

    @AssertTrue(
            message =
                    "infobip.openapi.mcp.security.auth.partial.enabled requires infobip.openapi.mcp.security.auth.enabled")
    public boolean isPartialConsistentWithEnabled() {
        return !partial.enabled() || enabled;
    }

    @AssertTrue(
            message =
                    "infobip.openapi.mcp.security.auth.partial.challenge-plane requires infobip.openapi.mcp.security.auth.partial.enabled")
    public boolean isChallengePlaneConsistentWithPartial() {
        return partial.challengePlane() == null || partial.enabled();
    }

    @AssertTrue(
            message =
                    "infobip.openapi.mcp.security.auth.partial.client-hints require infobip.openapi.mcp.security.auth.partial.enabled"
                            + " and the AUTO challenge plane")
    public boolean isClientHintsConsistentWithPlane() {
        return partial.clientHints().isEmpty() || partial.isAutoChallengePlane();
    }

    /**
     * How partial-authentication authorization failures reach the MCP client; named by the effect on the
     * wire, hosting-specific behaviors are described in the comments.
     */
    public enum ChallengePlanePreference {

        /**
         * Per request, from {@code client-hints} and built-in known-client patterns, falling back to
         * {@code default-challenge-plane} and to {@link ChallengePlane#IN_META} wherever an HTTP challenge
         * cannot be produced. Default with partial authentication.
         */
        AUTO,

        /**
         * Always the HTTP plane: transport {@code 401}/{@code 403} + {@code WWW-Authenticate}, delivered by
         * the challenge delivery filter while the response is still uncommitted. Hosts such as Claude start
         * their login flow on it.
         */
        HTTP,

        /**
         * Always the in-band plane: {@code isError} result carrying {@code _meta["mcp/www_authenticate"]},
         * tools listed with {@code _meta.securitySchemes}. Hosts such as ChatGPT connectors act on it, on
         * every transport.
         */
        IN_META
    }

    /**
     * The partial-authentication model, active with {@code security.auth.enabled} and
     * {@code partial.enabled: true}: the backing HTTP API decides authorization per call instead of
     * validating every request against {@code auth-url}, which then becomes optional.
     *
     * @param enabled               Let the backing HTTP API decide authorization per call. Requires
     *                              {@code enabled}. Default is false.
     * @param challengePlane        How authorization failures reach the client. Unset means
     *                              {@link ChallengePlanePreference#AUTO}.
     * @param defaultChallengePlane Plane used with {@code AUTO} when no client hint matches. Default is
     *                              {@link ChallengePlane#IN_META}.
     * @param clientHints           Ordered rules assigning a {@link ChallengePlane} per request with
     *                              {@code AUTO}. Default is empty.
     */
    public record Partial(
            boolean enabled,
            @Nullable ChallengePlanePreference challengePlane,
            ChallengePlane defaultChallengePlane,
            @Valid @NestedConfigurationProperty List<ChallengeHint> clientHints) {

        /**
         * Constructor with defaults for optional properties; also validates configured user-agent
         * patterns as early as binding, where a bad regex still names its property path.
         */
        public Partial {
            if (clientHints == null) {
                clientHints = List.of();
            }
            if (defaultChallengePlane == null) {
                defaultChallengePlane = ChallengePlane.IN_META;
            }
            for (var i = 0; i < clientHints.size(); i++) {
                var userAgentPattern = clientHints.get(i).userAgentPattern();
                if (userAgentPattern != null && !userAgentPattern.isBlank()) {
                    ChallengeHint.compileUserAgentPattern(
                            PREFIX + ".partial.client-hints[" + i + "].user-agent-pattern", userAgentPattern);
                }
            }
        }

        /**
         * The configured plane, defaulting to {@link ChallengePlanePreference#AUTO} when unset.
         */
        public ChallengePlanePreference planeOrDefault() {
            return challengePlane == null ? ChallengePlanePreference.AUTO : challengePlane;
        }

        /**
         * Whether authorization failures may be delivered on the HTTP challenge plane.
         */
        public boolean isHttpChallengeCapable() {
            return enabled && planeOrDefault() != ChallengePlanePreference.IN_META;
        }

        /**
         * Whether the challenge plane is routed per request from client hints and known-client patterns.
         */
        public boolean isAutoChallengePlane() {
            return enabled && planeOrDefault() == ChallengePlanePreference.AUTO;
        }

        /**
         * Whether tools are listed with the {@code _meta.securitySchemes} advertisement.
         */
        public boolean advertisesSecuritySchemes() {
            return enabled && planeOrDefault() != ChallengePlanePreference.HTTP;
        }
    }

    /**
     * A rule assigning a {@link ChallengePlane} to matching requests, evaluated in configuration order
     * before the built-in patterns.
     *
     * @param userAgentPattern regex searched case-insensitively in the {@code User-Agent} header, may be {@code null} (inert)
     * @param plane            the plane authorization failures of matching requests take
     */
    public record ChallengeHint(
            @Nullable String userAgentPattern, @NotNull ChallengePlane plane) {

        /**
         * Compiles a configured user-agent regex with the hint's matching semantics, failing with a
         * message naming the configured source, the offending regex and the parse error.
         */
        static Pattern compileUserAgentPattern(String source, String userAgentPattern) {
            try {
                return Pattern.compile(userAgentPattern, Pattern.CASE_INSENSITIVE);
            } catch (PatternSyntaxException exception) {
                throw new IllegalArgumentException(
                        "%s: invalid regular expression '%s' - %s (at index %d)"
                                .formatted(source, userAgentPattern, exception.getDescription(), exception.getIndex()),
                        exception);
            }
        }
    }
}
