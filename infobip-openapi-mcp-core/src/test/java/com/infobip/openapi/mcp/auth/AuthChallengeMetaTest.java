package com.infobip.openapi.mcp.auth;

import static org.assertj.core.api.BDDAssertions.then;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

class AuthChallengeMetaTest {

    private static final List<String> CHALLENGE = List.of("Bearer resource_metadata=\"https://api.example.com/x\"");

    @Test
    void shouldBuildChallengeOnlyMeta() {
        then(AuthChallengeMeta.of(CHALLENGE)).isEqualTo(Map.of("mcp/www_authenticate", CHALLENGE));
    }

    @Test
    void shouldMapStatusesToChallengeErrorsAndBack() {
        then(AuthChallengeMeta.challengeErrorFor(HttpStatusCode.valueOf(401))).isEqualTo("invalid_token");
        then(AuthChallengeMeta.challengeErrorFor(HttpStatusCode.valueOf(403))).isEqualTo("insufficient_scope");

        then(AuthChallengeMeta.statusForChallengeError("invalid_token")).contains(HttpStatus.UNAUTHORIZED);
        then(AuthChallengeMeta.statusForChallengeError("insufficient_scope")).contains(HttpStatus.FORBIDDEN);
        then(AuthChallengeMeta.statusForChallengeError("login_required")).isEmpty();
        then(AuthChallengeMeta.statusForChallengeError(null)).isEmpty();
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
