package com.infobip.openapi.mcp.modern;

import static org.assertj.core.api.BDDAssertions.then;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ModernProtocolRequestMatcherTest {

    @ParameterizedTest
    @ValueSource(strings = {"2026-07-28", "2027-01-01", "1900-01-01", " 2026-07-28 "})
    void shouldRouteRequestWithModernOrUnknownRevisionToModernServer(String givenHeader) {
        // When
        var actual = ModernProtocolRequestMatcher.isModernRequest(List.of(givenHeader));

        // Then
        then(actual).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25", " 2025-11-25", "", "  "})
    void shouldRouteRequestWithLegacyOrBlankRevisionToLegacyServer(String givenHeader) {
        // When
        var actual = ModernProtocolRequestMatcher.isModernRequest(List.of(givenHeader));

        // Then
        then(actual).isFalse();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void shouldRouteRequestWithoutExactlyOneHeaderToLegacyServer(int givenHeaderCount) {
        // Given
        var givenHeaders = givenHeaderCount == 0 ? List.<String>of() : List.of("2026-07-28", "2026-07-28");

        // When
        var actual = ModernProtocolRequestMatcher.isModernRequest(givenHeaders);

        // Then
        then(actual).isFalse();
    }
}
