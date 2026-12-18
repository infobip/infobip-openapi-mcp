package com.infobip.openapi.mcp.autoconfiguration;

import static com.infobip.openapi.mcp.autoconfiguration.Qualifiers.AUTHORIZATION_REST_CLIENT_QUALIFIER;

import com.infobip.openapi.mcp.McpRequestContextFactory;
import com.infobip.openapi.mcp.auth.AuthProperties;
import com.infobip.openapi.mcp.auth.ChallengePlaneResolver;
import com.infobip.openapi.mcp.auth.CredentialProvider;
import com.infobip.openapi.mcp.auth.PartialAuthChallengeHandler;
import com.infobip.openapi.mcp.auth.scope.JwtScopeService;
import com.infobip.openapi.mcp.auth.scope.WwwAuthenticateProvider;
import com.infobip.openapi.mcp.auth.web.InitialAuthenticationFilter;
import com.infobip.openapi.mcp.auth.web.PartialAuthChallengeFilter;
import com.infobip.openapi.mcp.config.HttpRequestFactories;
import com.infobip.openapi.mcp.enricher.ApiRequestEnricherChain;
import com.infobip.openapi.mcp.error.ErrorModelWriter;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerStdioDisabledCondition;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties.ServerProtocol;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerSseProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.beans.factory.BeanCreationNotAllowedException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(AuthProperties.class)
@Conditional({AuthEnabledCondition.class, McpServerStdioDisabledCondition.class})
class AuthConfiguration {

    @Bean
    @Qualifier(AUTHORIZATION_REST_CLIENT_QUALIFIER)
    @ConditionalOnMissingBean(name = AUTHORIZATION_REST_CLIENT_QUALIFIER)
    public RestClient openapiMcpAuthorizationRestClientBuilder(AuthProperties authProperties) {
        var factory = HttpRequestFactories.create(authProperties.connectTimeout(), authProperties.readTimeout());

        return RestClient.builder()
                .requestFactory(factory)
                .defaultStatusHandler(httpStatusCode -> !httpStatusCode.is2xxSuccessful(), (request, response) -> {
                    // Do not throw an exception for non-2xx responses
                })
                .build();
    }

    @Bean
    @Conditional(FullAuthCondition.class)
    public FilterRegistrationBean<InitialAuthenticationFilter> initialAuthenticationFilterRegistration(
            @Qualifier(AUTHORIZATION_REST_CLIENT_QUALIFIER) RestClient restClient,
            AuthProperties authProperties,
            ErrorModelWriter errorModelWriter,
            McpServerProperties mcpServerProperties,
            Optional<McpServerSseProperties> mcpServerSseProperties,
            Optional<McpServerStreamableHttpProperties> mcpServerStreamableHttpProperties,
            ApiRequestEnricherChain enricherChain,
            McpRequestContextFactory contextFactory,
            Optional<WwwAuthenticateProvider> wwwAuthenticateProvider,
            Optional<JwtScopeService> jwtScopeService,
            CredentialProvider credentialProvider) {
        var filter = new InitialAuthenticationFilter(
                restClient,
                authProperties,
                errorModelWriter,
                enricherChain,
                contextFactory,
                wwwAuthenticateProvider,
                jwtScopeService,
                credentialProvider);

        var registration = new FilterRegistrationBean<>(filter);
        registration.setUrlPatterns(
                provideUrlPatterns(mcpServerProperties, mcpServerSseProperties, mcpServerStreamableHttpProperties));
        return registration;
    }

    /** Partial-authentication-only beans: challenge delivery filter, AUTO plane resolver, challenge handler. */
    @Configuration
    @Conditional(PartialAuthCondition.class)
    static class PartialAuthentication {

        @Bean
        @Conditional(HttpChallengeCapableAuthCondition.class)
        public FilterRegistrationBean<PartialAuthChallengeFilter> partialAuthChallengeFilterRegistration(
                AuthProperties authProperties,
                ErrorModelWriter errorModelWriter,
                McpServerProperties mcpServerProperties,
                Optional<McpServerSseProperties> mcpServerSseProperties,
                Optional<McpServerStreamableHttpProperties> mcpServerStreamableHttpProperties,
                Optional<ChallengePlaneResolver> challengePlaneResolver) {
            if (mcpServerProperties.getProtocol() == ServerProtocol.SSE) {
                throw new BeanCreationNotAllowedException(
                        PartialAuthChallengeFilter.class.getName(),
                        "Partial authentication (infobip.openapi.mcp.security.auth.partial) requires the"
                                + " STREAMABLE or STATELESS protocol; on the SSE protocol tool results travel on"
                                + " the long-lived GET stream, where an HTTP authentication challenge cannot be produced.");
            }

            var registration = new FilterRegistrationBean<>(new PartialAuthChallengeFilter(
                    authProperties.planeOrDefault(), challengePlaneResolver, errorModelWriter, new ObjectMapper()));
            registration.setUrlPatterns(
                    provideUrlPatterns(mcpServerProperties, mcpServerSseProperties, mcpServerStreamableHttpProperties));
            return registration;
        }

        @Bean
        @Conditional(AutoChallengePlaneCondition.class)
        @ConditionalOnMissingBean
        public ChallengePlaneResolver challengePlaneResolver(AuthProperties authProperties) {
            return new ChallengePlaneResolver(
                    authProperties.partial().clientHints(),
                    authProperties.partial().defaultChallengePlane());
        }

        @Bean
        public PartialAuthChallengeHandler partialAuthChallengeHandler(
                Optional<WwwAuthenticateProvider> wwwAuthenticateProvider) {
            return new PartialAuthChallengeHandler(wwwAuthenticateProvider);
        }
    }

    private static Collection<String> provideUrlPatterns(
            McpServerProperties mcpServerProperties,
            Optional<McpServerSseProperties> mcpServerSseProperties,
            Optional<McpServerStreamableHttpProperties> mcpServerStreamableHttpProperties) {
        if (!mcpServerProperties.isEnabled() || mcpServerProperties.isStdio()) {
            return List.of();
        }

        switch (mcpServerProperties.getProtocol()) {
            case STATELESS, STREAMABLE -> {
                return mcpServerStreamableHttpProperties
                        .map(McpServerStreamableHttpProperties::getMcpEndpoint)
                        .map(List::of)
                        .orElse(List.of());
            }
            case SSE -> {
                // todo: Process SSE base path properly
                return mcpServerSseProperties
                        .map(properties -> List.of(properties.getSseEndpoint(), properties.getSseMessageEndpoint()))
                        .orElse(List.of());
            }
            default -> {
                return List.of();
            }
        }
    }
}
