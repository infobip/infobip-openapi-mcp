package com.infobip.openapi.mcp.auth.jwt;

import static org.assertj.core.api.BDDAssertions.then;
import static org.assertj.core.api.BDDAssertions.thenThrownBy;

import com.infobip.openapi.mcp.auth.oauth.OAuthServerClient;
import com.infobip.openapi.mcp.auth.oauth.OAuthServerException;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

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
    void shouldRejectUriThatIsNotAbsolute() {
        // When / Then
        thenThrownBy(() -> JwkSourceFactory.create(client, URI.create("relative/jwks")))
                .isInstanceOf(OAuthServerException.class);
    }
}
