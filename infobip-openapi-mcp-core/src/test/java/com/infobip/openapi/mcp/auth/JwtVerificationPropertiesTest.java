package com.infobip.openapi.mcp.auth;

import static org.assertj.core.api.BDDAssertions.then;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class JwtVerificationPropertiesTest {

    @Test
    void shouldCheckScopesByDefault() {
        // When
        var actual = new JwtVerificationProperties(true, List.of("aud"), null, null);

        // Then
        then(actual.scopeCheckEnabled()).isTrue();
    }

    @Test
    void shouldKeepScopeCheckDisabledWhenConfigured() {
        // When
        var actual = new JwtVerificationProperties(true, List.of("aud"), Duration.ofSeconds(5), false);

        // Then
        then(actual.scopeCheckEnabled()).isFalse();
    }
}
