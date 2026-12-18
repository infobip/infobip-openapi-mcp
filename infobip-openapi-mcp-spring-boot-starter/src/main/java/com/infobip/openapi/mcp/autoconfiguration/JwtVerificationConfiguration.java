package com.infobip.openapi.mcp.autoconfiguration;

import static com.infobip.openapi.mcp.autoconfiguration.Qualifiers.JWT_VERIFICATION_JWK_SOURCE_QUALIFIER;
import static com.infobip.openapi.mcp.autoconfiguration.Qualifiers.JWT_VERIFICATION_OPENID_CONFIGURATION_QUALIFIER;

import com.infobip.openapi.mcp.auth.JwtVerificationProperties;
import com.infobip.openapi.mcp.auth.jwt.JwkSourceFactory;
import com.infobip.openapi.mcp.auth.jwt.JwtVerifier;
import com.infobip.openapi.mcp.auth.jwt.NimbusJwtVerifier;
import com.infobip.openapi.mcp.auth.oauth.AuthorizationServerMetadata;
import com.infobip.openapi.mcp.auth.oauth.OAuthServerClient;
import com.infobip.openapi.mcp.auth.oauth.OAuthServerException;
import com.infobip.openapi.mcp.auth.scope.JwtScopeService;
import com.infobip.openapi.mcp.auth.scope.ScopeDiscoveryService;
import com.infobip.openapi.mcp.infrastructure.metrics.MetricService;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.util.Objects;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerStdioDisabledCondition;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;

/**
 * Wires local JWT verification. Active only when
 * {@code infobip.openapi.mcp.security.auth.oauth.jwt-verification.enabled} is {@code true}.
 * <p>
 * The OpenID Connect configuration of the authorization server is fetched while the application starts. The
 * application does not start if it cannot be obtained, because it would otherwise be unable to verify any token.
 * The issuer and the signing key source are derived from it once and shared by all verifications.
 * </p>
 */
@AutoConfiguration(after = ScopeConfiguration.class, before = AuthConfiguration.class)
@EnableConfigurationProperties(JwtVerificationProperties.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Conditional({JwtVerificationEnabledCondition.class, McpServerStdioDisabledCondition.class})
class JwtVerificationConfiguration {

    @Bean(name = JWT_VERIFICATION_OPENID_CONFIGURATION_QUALIFIER)
    @ConditionalOnMissingBean(name = JWT_VERIFICATION_OPENID_CONFIGURATION_QUALIFIER)
    public AuthorizationServerMetadata openIdConfiguration(OAuthServerClient oAuthServerClient) {
        AuthorizationServerMetadata metadata;
        try {
            metadata = oAuthServerClient.getOpenIdConfiguration();
        } catch (OAuthServerException e) {
            throw new IllegalStateException(
                    "JWT verification is enabled, but the OpenID Connect configuration could not be fetched from the"
                            + " authorization server configured in infobip.openapi.mcp.security.auth.oauth.url: "
                            + e.getMessage(),
                    e);
        }
        if (metadata.issuer() == null) {
            throw new IllegalStateException(
                    "JWT verification is enabled, but the OpenID Connect configuration of the authorization server"
                            + " has no 'issuer'");
        }
        if (metadata.jwksUri() == null) {
            throw new IllegalStateException(
                    "JWT verification is enabled, but the OpenID Connect configuration of the authorization server"
                            + " has no valid 'jwks_uri'");
        }
        return metadata;
    }

    @Bean(name = JWT_VERIFICATION_JWK_SOURCE_QUALIFIER)
    @ConditionalOnMissingBean(name = JWT_VERIFICATION_JWK_SOURCE_QUALIFIER)
    public JWKSource<SecurityContext> jwkSource(
            OAuthServerClient oAuthServerClient,
            @Qualifier(JWT_VERIFICATION_OPENID_CONFIGURATION_QUALIFIER)
                    AuthorizationServerMetadata openIdConfiguration) {
        var jwksUri = Objects.requireNonNull(openIdConfiguration.jwksUri(), "jwks_uri");
        try {
            return JwkSourceFactory.create(oAuthServerClient, jwksUri);
        } catch (OAuthServerException e) {
            throw new IllegalStateException(
                    "JWT verification is enabled, but signing keys cannot be used: " + e.getMessage(), e);
        }
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtVerifier jwtVerifier(
            @Qualifier(JWT_VERIFICATION_OPENID_CONFIGURATION_QUALIFIER) AuthorizationServerMetadata openIdConfiguration,
            @Qualifier(JWT_VERIFICATION_JWK_SOURCE_QUALIFIER) JWKSource<SecurityContext> jwkSource,
            JwtVerificationProperties jwtVerificationProperties,
            MetricService metricService) {
        var issuer = Objects.requireNonNull(openIdConfiguration.issuer(), "issuer");
        return new NimbusJwtVerifier(issuer, jwkSource, jwtVerificationProperties, metricService);
    }

    /**
     * The scope check is registered only together with local verification, so that it is applied to tokens whose
     * claims were verified. Deployments that validate credentials through {@code auth-url} are not affected.
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(ScopeDiscoveryService.class)
    public JwtScopeService jwtScopeService(ScopeDiscoveryService scopeDiscoveryService, MetricService metricService) {
        return new JwtScopeService(scopeDiscoveryService, metricService);
    }
}
