package com.infobip.openapi.mcp.auth;

import static com.infobip.openapi.mcp.auth.AuthProperties.ChallengePlanePreference.AUTO;
import static com.infobip.openapi.mcp.auth.AuthProperties.ChallengePlanePreference.HTTP;
import static com.infobip.openapi.mcp.auth.AuthProperties.ChallengePlanePreference.IN_META;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.BDDAssertions.then;

import com.infobip.openapi.mcp.auth.AuthProperties.ChallengePlanePreference;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class AuthPropertiesTest {

    @Test
    void shouldApplyDefaultsForOptionalValues() {
        var properties = properties(true, URI.create("http://api/validate"), false, null, null, null);

        then(properties.partial().enabled()).isFalse();
        then(properties.partial().challengePlane()).isNull();
        then(properties.planeOrDefault()).isEqualTo(AUTO);
        then(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
        then(properties.readTimeout()).isEqualTo(Duration.ofSeconds(5));
        then(properties.partial().clientHints()).isEmpty();
        then(properties.partial().defaultChallengePlane()).isEqualTo(ChallengePlane.IN_META);
    }

    @Test
    void shouldRequireAuthUrlOnlyWhenPartialAuthIsOff() {
        var partialWithoutUrl = properties(true, null, true, null, null, null);
        var fullAuthWithoutUrl = properties(true, null, false, null, null, null);
        var fullAuthWithUrl = properties(true, URI.create("http://api/validate"), false, null, null, null);

        then(partialWithoutUrl.isAuthUrlPresentUnlessPartialAuthenticationEnabled())
                .isTrue();
        then(fullAuthWithoutUrl.isAuthUrlPresentUnlessPartialAuthenticationEnabled())
                .isFalse();
        then(fullAuthWithUrl.isAuthUrlPresentUnlessPartialAuthenticationEnabled())
                .isTrue();
    }

    @Test
    void shouldRejectPartialAuthWithoutEnabledAuth() {
        then(properties(false, null, true, null, null, null).isPartialConsistentWithEnabled())
                .isFalse();
        then(properties(true, null, true, null, null, null).isPartialConsistentWithEnabled())
                .isTrue();
        then(properties(false, URI.create("http://api/validate"), false, null, null, null)
                        .isPartialConsistentWithEnabled())
                .isTrue();
    }

    @Test
    void shouldRejectChallengePlaneWithoutPartialAuth() {
        then(properties(true, null, false, HTTP, null, null).isChallengePlaneConsistentWithPartial())
                .isFalse();
        then(properties(true, null, true, HTTP, null, null).isChallengePlaneConsistentWithPartial())
                .isTrue();
        then(properties(true, URI.create("http://api/validate"), false, null, null, null)
                        .isChallengePlaneConsistentWithPartial())
                .isTrue();
    }

    @Test
    void shouldAllowClientHintsOnlyOnAutoPlaneOfPartialAuth() {
        var hints = List.of(new AuthProperties.ChallengeHint("claude-code", ChallengePlane.HTTP));

        var auto = properties(true, null, true, AUTO, hints, ChallengePlane.HTTP);
        var autoDefaulted = properties(true, null, true, null, hints, null);
        var fixedPlaneWithHints = properties(true, null, true, IN_META, hints, null);
        var notPartialWithHints = properties(true, URI.create("http://api/validate"), false, null, hints, null);

        then(auto.isClientHintsConsistentWithPlane()).isTrue();
        then(auto.partial().defaultChallengePlane()).isEqualTo(ChallengePlane.HTTP);
        then(autoDefaulted.isClientHintsConsistentWithPlane()).isTrue();
        then(fixedPlaneWithHints.isClientHintsConsistentWithPlane()).isFalse();
        then(notPartialWithHints.isClientHintsConsistentWithPlane()).isFalse();
    }

    @Test
    void shouldCompileChallengeHintPatternsAtBindingTime() {
        var hints = List.of(new AuthProperties.ChallengeHint("claude([", ChallengePlane.HTTP));

        assertThatExceptionOfType(IllegalArgumentException.class)
                .isThrownBy(() -> properties(true, null, true, AUTO, hints, null))
                .withMessageContaining("infobip.openapi.mcp.security.auth.partial.client-hints[0].user-agent-pattern")
                .withMessageContaining("claude([");
    }

    @Test
    void shouldDerivePlaneCapabilitiesFromPartialAndPlane() {
        var notPartial = properties(true, URI.create("http://api/validate"), false, null, null, null);
        var httpPlane = properties(true, null, true, HTTP, null, null);
        var inMetaPlane = properties(true, null, true, IN_META, null, null);
        var autoPlane = properties(true, null, true, null, null, null);

        then(notPartial.isHttpChallengeCapable()).isFalse();
        then(notPartial.advertisesSecuritySchemes()).isFalse();
        then(notPartial.isAutoChallengePlane()).isFalse();

        then(httpPlane.isHttpChallengeCapable()).isTrue();
        then(httpPlane.advertisesSecuritySchemes()).isFalse();
        then(httpPlane.isAutoChallengePlane()).isFalse();

        then(inMetaPlane.isHttpChallengeCapable()).isFalse();
        then(inMetaPlane.advertisesSecuritySchemes()).isTrue();
        then(inMetaPlane.isAutoChallengePlane()).isFalse();

        then(autoPlane.isHttpChallengeCapable()).isTrue();
        then(autoPlane.advertisesSecuritySchemes()).isTrue();
        then(autoPlane.isAutoChallengePlane()).isTrue();
    }

    private static AuthProperties properties(
            boolean enabled,
            @Nullable URI authUrl,
            boolean partial,
            @Nullable ChallengePlanePreference challengePlane,
            List<AuthProperties.ChallengeHint> clientHints,
            @Nullable ChallengePlane defaultChallengePlane) {
        return new AuthProperties(
                enabled,
                authUrl,
                null,
                null,
                false,
                null,
                new AuthProperties.Partial(partial, challengePlane, defaultChallengePlane, clientHints));
    }
}
