package com.infobip.openapi.mcp.infrastructure.metrics;

import static org.assertj.core.api.BDDAssertions.then;

import com.infobip.openapi.mcp.openapi.tool.naming.NamingStrategy;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class MicrometerMetricServiceTest {

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final MicrometerMetricService metricService =
            new MicrometerMetricService(meterRegistry, Mockito.mock(NamingStrategy.class));

    @Test
    void shouldCountJwtVerificationsByOutcomeAndReason() {
        // Given / When
        metricService.recordJwtVerification("invalid", "EXPIRED");
        metricService.recordJwtVerification("invalid", "EXPIRED");
        metricService.recordJwtVerification("valid", "none");

        // Then
        var expired = meterRegistry
                .get("com.infobip.openapi.auth.jwt.verification")
                .tag("outcome", "invalid")
                .tag("reason", "EXPIRED")
                .counter();
        var valid = meterRegistry
                .get("com.infobip.openapi.auth.jwt.verification")
                .tag("outcome", "valid")
                .tag("reason", "none")
                .counter();
        then(expired.count()).isEqualTo(2.0);
        then(valid.count()).isEqualTo(1.0);
    }

    @Test
    void shouldCountScopeChecksByOutcomeAndReason() {
        // Given / When
        metricService.recordScopeCheck("insufficient", "NO_SCOPES");
        metricService.recordScopeCheck("insufficient", "NO_SCOPES");
        metricService.recordScopeCheck("sufficient", "none");

        // Then
        var insufficient = meterRegistry
                .get("com.infobip.openapi.auth.scope.check")
                .tag("outcome", "insufficient")
                .tag("reason", "NO_SCOPES")
                .counter();
        var sufficient = meterRegistry
                .get("com.infobip.openapi.auth.scope.check")
                .tag("outcome", "sufficient")
                .tag("reason", "none")
                .counter();
        then(insufficient.count()).isEqualTo(2.0);
        then(sufficient.count()).isEqualTo(1.0);
    }
}
