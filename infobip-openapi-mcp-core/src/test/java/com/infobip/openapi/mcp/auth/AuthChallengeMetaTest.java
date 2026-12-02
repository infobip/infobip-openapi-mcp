package com.infobip.openapi.mcp.auth;

import static org.assertj.core.api.BDDAssertions.then;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatusCode;

class AuthChallengeMetaTest {

    private static final List<String> CHALLENGE = List.of("Bearer resource_metadata=\"https://api.example.com/x\"");

    @Test
    void shouldBuildClientFacingMetaWithoutStatusKey() {
        then(AuthChallengeMeta.of(HttpStatusCode.valueOf(401), CHALLENGE, false))
                .isEqualTo(Map.of("mcp/www_authenticate", CHALLENGE));
    }

    @Test
    void shouldIncludeInternalStatusKeyWhenRequested() {
        then(AuthChallengeMeta.of(HttpStatusCode.valueOf(401), CHALLENGE, true))
                .isEqualTo(Map.of("mcp/www_authenticate", CHALLENGE, "x-infobip/auth-failure", Map.of("status", 401)));

        then(AuthChallengeMeta.of(HttpStatusCode.valueOf(403), CHALLENGE, true))
                .isEqualTo(Map.of("mcp/www_authenticate", CHALLENGE, "x-infobip/auth-failure", Map.of("status", 403)));
    }

    @Test
    void shouldRecognizeAuthorizationFailures() {
        then(AuthChallengeMeta.isAuthorizationFailure(HttpStatusCode.valueOf(401)))
                .isTrue();
        then(AuthChallengeMeta.isAuthorizationFailure(HttpStatusCode.valueOf(403)))
                .isTrue();
    }

    @Test
    void shouldIgnoreNonAuthorizationStatuses() {
        then(AuthChallengeMeta.isAuthorizationFailure(HttpStatusCode.valueOf(500)))
                .isFalse();
        then(AuthChallengeMeta.isAuthorizationFailure(HttpStatusCode.valueOf(200)))
                .isFalse();
        then(AuthChallengeMeta.isAuthorizationFailure(null)).isFalse();
    }
}
