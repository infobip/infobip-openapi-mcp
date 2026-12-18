package com.infobip.openapi.mcp.auth.jwt;

import static org.assertj.core.api.BDDAssertions.then;
import static org.assertj.core.api.BDDAssertions.thenThrownBy;
import static org.mockito.BDDMockito.given;

import com.infobip.openapi.mcp.auth.oauth.OAuthServerClient;
import com.infobip.openapi.mcp.auth.oauth.OAuthServerException;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

class JwkSourceFactoryTest {

    private final OAuthServerClient client = Mockito.mock(OAuthServerClient.class);

    @Test
    void shouldCreateSourceWithoutDownloadingKeys() throws Exception {
        // When
        var actual = JwkSourceFactory.create(client, URI.create("https://issuer.example.com/jwks"));

        // Then
        then(actual).isNotNull();
        Mockito.verifyNoInteractions(client);
    }

    @Test
    void shouldDownloadKeysThroughTheClient() throws Exception {
        // Given
        var givenKey = new RSAKeyGenerator(2048).keyID("key-1").generate();
        var givenJwksUri = URI.create("https://issuer.example.com/jwks");
        given(client.get(givenJwksUri))
                .willReturn(ResponseEntity.ok()
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new JWKSet(givenKey.toPublicJWK()).toString()));
        var givenSource = JwkSourceFactory.create(client, givenJwksUri);

        // When
        var actual = givenSource.get(
                new JWKSelector(new JWKMatcher.Builder().keyID("key-1").build()), null);

        // Then
        then(actual).hasSize(1);
        then(actual.getFirst().getKeyID()).isEqualTo("key-1");
    }

    @Test
    void shouldRejectUriThatIsNotAbsolute() {
        // When / Then
        thenThrownBy(() -> JwkSourceFactory.create(client, URI.create("relative/jwks")))
                .isInstanceOf(OAuthServerException.class);
    }
}
