package com.infobip.openapi.mcp.auth;

import static org.assertj.core.api.BDDAssertions.then;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

class AuthChallengeMetaTest {

    private static final List<String> CHALLENGE = List.of("Bearer resource_metadata=\"https://api.example.com/x\"");

    private static final String INVALID_TOKEN_CHALLENGE =
            "Bearer resource_metadata=\"https://auth.example.com/realms/io/.well-known/oauth-protected-resource\","
                    + " scope=\"profile openid\", error=\"invalid_token\","
                    + " error_description=\"You need to provide valid credentials to continue\"";

    private static final String INSUFFICIENT_SCOPE_CHALLENGE =
            "Bearer resource_metadata=\"https://auth.example.com/realms/io/.well-known/oauth-protected-resource\","
                    + " scope=\"profile openid\", error=\"insufficient_scope\","
                    + " error_description=\"You need to provide valid credentials to continue\"";

    @Test
    void shouldBuildChallengeOnlyMeta() {
        then(AuthChallengeMeta.of(CHALLENGE)).isEqualTo(Map.of("mcp/www_authenticate", CHALLENGE));
    }

    @Test
    void shouldMapStatusesToChallengeErrors() {
        then(AuthChallengeMeta.challengeErrorFor(HttpStatusCode.valueOf(401))).isEqualTo("invalid_token");
        then(AuthChallengeMeta.challengeErrorFor(HttpStatusCode.valueOf(403))).isEqualTo("insufficient_scope");
    }

    @Test
    void shouldRecoverStatusFromComposedChallenges() {
        then(AuthChallengeMeta.statusOfComposedChallenge(INVALID_TOKEN_CHALLENGE))
                .contains(HttpStatus.UNAUTHORIZED);
        then(AuthChallengeMeta.statusOfComposedChallenge(INSUFFICIENT_SCOPE_CHALLENGE))
                .contains(HttpStatus.FORBIDDEN);
    }

    @Test
    void shouldNotRecoverStatusFromAnythingElse() {
        // no error parameter at all
        then(AuthChallengeMeta.statusOfComposedChallenge(CHALLENGE.getFirst())).isEmpty();
        // unknown error value
        then(AuthChallengeMeta.statusOfComposedChallenge(
                        "Bearer error=\"login_required\", error_description=\"you lose\""))
                .isEmpty();
        // our tokens mentioned in free text, but not as the composed parameter fragment
        then(AuthChallengeMeta.statusOfComposedChallenge(
                        "Bearer error_description=\"invalid_token, insufficient_scope are not parameters here\", error=\"server_error\""))
                .isEmpty();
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
