package com.infobip.openapi.mcp.autoconfiguration;

import static org.assertj.core.api.BDDAssertions.then;
import static org.assertj.core.api.BDDAssertions.thenThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.infobip.openapi.mcp.auth.oauth.AuthorizationServerMetadata;
import com.infobip.openapi.mcp.auth.oauth.OAuthServerClient;
import com.infobip.openapi.mcp.auth.oauth.OAuthServerException;
import java.net.URI;
import org.junit.jupiter.api.Test;

class JwtVerificationConfigurationTest {

    private final JwtVerificationConfiguration configuration = new JwtVerificationConfiguration();
    private final OAuthServerClient client = mock(OAuthServerClient.class);

    @Test
    void shouldReturnOpenIdConfigurationWhenItHasIssuerAndJwksUri() throws Exception {
        // Given
        var givenMetadata = new AuthorizationServerMetadata(
                "{}", "https://issuer.example.com", URI.create("https://issuer.example.com/jwks"));
        given(client.getOpenIdConfiguration()).willReturn(givenMetadata);

        // When
        var actual = configuration.openIdConfiguration(client);

        // Then
        then(actual).isSameAs(givenMetadata);
    }

    @Test
    void shouldFailStartupWhenOpenIdConfigurationCannotBeFetched() throws Exception {
        // Given
        given(client.getOpenIdConfiguration()).willThrow(new OAuthServerException("connection refused"));

        // When / Then
        thenThrownBy(() -> configuration.openIdConfiguration(client))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("could not be fetched")
                .hasMessageContaining("connection refused");
    }

    @Test
    void shouldFailStartupWhenOpenIdConfigurationHasNoIssuer() throws Exception {
        // Given
        given(client.getOpenIdConfiguration())
                .willReturn(new AuthorizationServerMetadata("{}", null, URI.create("https://issuer.example.com/jwks")));

        // When / Then
        thenThrownBy(() -> configuration.openIdConfiguration(client))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'issuer'");
    }

    @Test
    void shouldFailStartupWhenOpenIdConfigurationHasNoJwksUri() throws Exception {
        // Given
        given(client.getOpenIdConfiguration())
                .willReturn(new AuthorizationServerMetadata("{}", "https://issuer.example.com", null));

        // When / Then
        thenThrownBy(() -> configuration.openIdConfiguration(client))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'jwks_uri'");
    }

    @Test
    void shouldFailStartupWhenJwksUriCannotBeUsedToDownloadKeys() {
        // Given
        var givenMetadata = new AuthorizationServerMetadata("{}", "https://issuer.example.com", URI.create("relative"));

        // When / Then
        thenThrownBy(() -> configuration.jwkSource(client, givenMetadata))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("signing keys");
    }
}
