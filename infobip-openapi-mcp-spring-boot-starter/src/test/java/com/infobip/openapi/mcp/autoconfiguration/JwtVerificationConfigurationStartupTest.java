package com.infobip.openapi.mcp.autoconfiguration;

import static org.assertj.core.api.BDDAssertions.then;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.infobip.openapi.mcp.auth.jwt.JwtVerifier;
import com.infobip.openapi.mcp.auth.oauth.AuthorizationServerMetadata;
import com.infobip.openapi.mcp.auth.oauth.OAuthServerClient;
import com.infobip.openapi.mcp.auth.oauth.OAuthServerException;
import com.infobip.openapi.mcp.infrastructure.metrics.MetricService;
import com.infobip.openapi.mcp.infrastructure.metrics.NoOpMetricService;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.net.URI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

class JwtVerificationConfigurationStartupTest {

    private final OAuthServerClient client = mock(OAuthServerClient.class);
    private WebApplicationContextRunner contextRunner;

    @BeforeEach
    void setUp() {
        contextRunner = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JwtVerificationConfiguration.class))
                .withBean(OAuthServerClient.class, () -> client)
                .withBean(MetricService.class, NoOpMetricService::new)
                .withPropertyValues(
                        "infobip.openapi.mcp.security.auth.enabled=true",
                        "infobip.openapi.mcp.security.auth.oauth.enabled=true",
                        "infobip.openapi.mcp.security.auth.oauth.jwt-verification.enabled=true",
                        "infobip.openapi.mcp.security.auth.oauth.jwt-verification.audience[0]=https://mcp.example.com");
    }

    @Test
    void shouldFailToStartWhenAuthorizationServerCannotBeReached() throws Exception {
        // Given
        given(client.getOpenIdConfiguration()).willThrow(new OAuthServerException("connection refused"));

        // When / Then
        contextRunner.run(context -> {
            then(context).hasFailed();
            then(context.getStartupFailure()).rootCause().hasMessageContaining("connection refused");
        });
    }

    @Test
    void shouldStartAndRegisterVerifierWhenOpenIdConfigurationIsAvailable() throws Exception {
        // Given
        given(client.getOpenIdConfiguration())
                .willReturn(new AuthorizationServerMetadata(
                        "{}", "https://issuer.example.com", URI.create("https://issuer.example.com/jwks")));

        // When / Then
        contextRunner.run(context -> {
            then(context).hasNotFailed();
            then(context).hasSingleBean(JwtVerifier.class);
        });
    }

    @Test
    void shouldNotFetchAnythingWhenJwtVerificationIsDisabled() {
        // When / Then
        contextRunner
                .withPropertyValues("infobip.openapi.mcp.security.auth.oauth.jwt-verification.enabled=false")
                .run(context -> {
                    then(context).hasNotFailed();
                    then(context).doesNotHaveBean(JwtVerifier.class);
                    org.mockito.Mockito.verifyNoInteractions(client);
                });
    }

    @Test
    void shouldLetApplicationReplaceTheKeySource() throws Exception {
        // Given
        given(client.getOpenIdConfiguration())
                .willReturn(new AuthorizationServerMetadata(
                        "{}", "https://issuer.example.com", URI.create("https://issuer.example.com/jwks")));
        @SuppressWarnings("unchecked")
        JWKSource<SecurityContext> givenCustomSource = mock(JWKSource.class);

        // When / Then
        contextRunner
                .withBean(Qualifiers.JWT_VERIFICATION_JWK_SOURCE_QUALIFIER, JWKSource.class, () -> givenCustomSource)
                .run(context -> {
                    then(context).hasNotFailed();
                    then(context.getBean(Qualifiers.JWT_VERIFICATION_JWK_SOURCE_QUALIFIER))
                            .isSameAs(givenCustomSource);
                });
    }
}
