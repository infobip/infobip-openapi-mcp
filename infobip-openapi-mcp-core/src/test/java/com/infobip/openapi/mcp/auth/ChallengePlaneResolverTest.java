package com.infobip.openapi.mcp.auth;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.BDDAssertions.then;

import com.infobip.openapi.mcp.auth.AuthProperties.ChallengeHint;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ChallengePlaneResolverTest {

    private static final ChallengePlaneResolver DEFAULT_IN_META =
            new ChallengePlaneResolver(List.of(), ChallengePlane.IN_META);

    private static final ChallengePlaneResolver KNOWN_HOSTS = new ChallengePlaneResolver(
            List.of(
                    new ChallengeHint("claude", ChallengePlane.HTTP),
                    new ChallengeHint("openai-mcp", ChallengePlane.IN_META),
                    new ChallengeHint("codex-mcp-client", ChallengePlane.IN_META)),
            ChallengePlane.IN_META);

    @Test
    void shouldRouteClientsByConfiguredHints() {
        then(resolve(KNOWN_HOSTS, "claude-code/2.1.311 (cli)")).isEqualTo(ChallengePlane.HTTP);
        then(resolve(KNOWN_HOSTS, "Claude-User")).isEqualTo(ChallengePlane.HTTP);
        then(resolve(KNOWN_HOSTS, "CLAUDE-Code/1.0")).isEqualTo(ChallengePlane.HTTP);
        then(resolve(KNOWN_HOSTS, "openai-mcp/1.0.0 (Responses API)")).isEqualTo(ChallengePlane.IN_META);
        then(resolve(KNOWN_HOSTS, "codex-mcp-client/0.171.0-alpha.13")).isEqualTo(ChallengePlane.IN_META);
    }

    @Test
    void shouldNotRouteAnyClientWithoutConfiguredHints() {
        then(resolve(DEFAULT_IN_META, "claude-code/2.1.311 (cli)")).isEqualTo(ChallengePlane.IN_META);
        then(resolve(DEFAULT_IN_META, "openai-mcp/1.0.0 (Responses API)")).isEqualTo(ChallengePlane.IN_META);
        then(resolve(DEFAULT_IN_META, "codex-mcp-client/0.171.0-alpha.13")).isEqualTo(ChallengePlane.IN_META);
    }

    @Test
    void shouldApplyConfiguredDefaultPlaneWhenNothingMatches() {
        then(resolve(DEFAULT_IN_META, "Cursor/1.0.0")).isEqualTo(ChallengePlane.IN_META);
        then(resolve(DEFAULT_IN_META, null)).isEqualTo(ChallengePlane.IN_META);
        then(resolve(new ChallengePlaneResolver(List.of(), ChallengePlane.HTTP), "SomeEnterpriseGateway/2.0"))
                .isEqualTo(ChallengePlane.HTTP);
    }

    @Test
    void shouldApplyConfiguredHintsInOrder() {
        var resolver = new ChallengePlaneResolver(
                List.of(
                        new ChallengeHint("gateway", ChallengePlane.IN_META),
                        new ChallengeHint("claude", ChallengePlane.HTTP)),
                ChallengePlane.IN_META);

        then(resolve(resolver, "claude-mcp-gateway/3.0")).isEqualTo(ChallengePlane.IN_META);
    }

    @Test
    void shouldNotMatchUserAgentHintWithoutUserAgentHeader() {
        var resolver = new ChallengePlaneResolver(
                List.of(new ChallengeHint("claude", ChallengePlane.IN_META)), ChallengePlane.HTTP);

        then(resolve(resolver, null)).isEqualTo(ChallengePlane.HTTP);
    }

    @Test
    void shouldKeepHintWithoutPatternInert() {
        var resolver = new ChallengePlaneResolver(
                List.of(new ChallengeHint(null, ChallengePlane.IN_META)), ChallengePlane.HTTP);

        then(resolve(resolver, "claude-code/1.0")).isEqualTo(ChallengePlane.HTTP);
    }

    @Test
    void shouldResolveDefaultPlaneWithoutServletRequest() {
        var request = new MockHttpServletRequest();
        request.addHeader("User-Agent", "claude-code/1.0");

        // no servlet request at all (stdio): client identity is unavailable, so the default plane rules
        then(KNOWN_HOSTS.resolve(null)).isEqualTo(ChallengePlane.IN_META);
        then(KNOWN_HOSTS.resolve(request)).isEqualTo(ChallengePlane.HTTP);
    }

    @Test
    void shouldRejectInvalidUserAgentPatternAtStartup() {
        assertThatExceptionOfType(IllegalArgumentException.class)
                .isThrownBy(() -> new ChallengePlaneResolver(
                        List.of(new ChallengeHint("claude([", ChallengePlane.HTTP)), ChallengePlane.IN_META))
                .withMessageContaining("user-agent-pattern")
                .withMessageContaining("claude([");
    }

    private ChallengePlane resolve(ChallengePlaneResolver resolver, @Nullable String userAgent) {
        var request = new MockHttpServletRequest();
        if (userAgent != null) {
            request.addHeader("User-Agent", userAgent);
        }
        return resolver.resolve(request);
    }
}
