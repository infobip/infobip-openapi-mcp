package com.infobip.openapi.mcp.auth;

import static org.assertj.core.api.BDDAssertions.then;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class OAuthPropertiesTest {

    @Test
    void shouldDefaultOptionalPropertiesWhenNotConfigured() {
        // When
        var actualProperties =
                new OAuthProperties(true, URI.create("https://auth.example.com"), null, null, null, null);

        // Then
        var expectedProperties = new OAuthProperties(
                true,
                URI.create("https://auth.example.com"),
                Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                new OAuthProperties.WwwAuthenticateProperties(
                        OAuthProperties.WwwAuthenticateProperties.UrlSource.API_BASE_URL, false),
                null);
        then(actualProperties).usingRecursiveComparison().isEqualTo(expectedProperties);
    }
}
