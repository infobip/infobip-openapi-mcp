package com.infobip.openapi.mcp.autoconfiguration;

import static com.infobip.openapi.mcp.autoconfiguration.Qualifiers.AUTHORIZATION_REST_CLIENT_QUALIFIER;

import com.infobip.openapi.mcp.McpRequestContextFactory;
import com.infobip.openapi.mcp.auth.AuthProperties;
import com.infobip.openapi.mcp.auth.CredentialProvider;
import com.infobip.openapi.mcp.auth.scope.JwtScopeService;
import com.infobip.openapi.mcp.auth.scope.WwwAuthenticateProvider;
import com.infobip.openapi.mcp.auth.web.InitialAuthenticationFilter;
import com.infobip.openapi.mcp.config.HttpRequestFactories;
import com.infobip.openapi.mcp.enricher.ApiRequestEnricherChain;
import com.infobip.openapi.mcp.error.ErrorModelWriter;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerStdioDisabledCondition;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerModernProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerSseProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.web.client.RestClient;

@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(AuthProperties.class)
@Conditional({AuthEnabledCondition.class, McpServerStdioDisabledCondition.class})
@SuppressWarnings("removal") // Spring AI deprecated SSE for removal; supported until Spring AI removes it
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
    public FilterRegistrationBean<InitialAuthenticationFilter> initialAuthenticationFilterRegistration(
            @Qualifier(AUTHORIZATION_REST_CLIENT_QUALIFIER) RestClient restClient,
            AuthProperties authProperties,
            ErrorModelWriter errorModelWriter,
            McpServerProperties mcpServerProperties,
            Optional<McpServerSseProperties> mcpServerSseProperties,
            Optional<McpServerStreamableHttpProperties> mcpServerStreamableHttpProperties,
            Optional<McpServerModernProperties> mcpServerModernProperties,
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
        registration.setUrlPatterns(provideUrlPatterns(
                mcpServerProperties,
                mcpServerSseProperties,
                mcpServerStreamableHttpProperties,
                mcpServerModernProperties));
        return registration;
    }

    private Collection<String> provideUrlPatterns(
            McpServerProperties mcpServerProperties,
            Optional<McpServerSseProperties> mcpServerSseProperties,
            Optional<McpServerStreamableHttpProperties> mcpServerStreamableHttpProperties,
            Optional<McpServerModernProperties> mcpServerModernProperties) {
        if (!mcpServerProperties.isEnabled() || mcpServerProperties.isStdio()) {
            return List.of();
        }

        return switch (mcpServerProperties.getProtocol()) {
            case STATELESS, STREAMABLE ->
                mcpServerStreamableHttpProperties
                        .map(McpServerStreamableHttpProperties::getMcpEndpoint)
                        .map(List::of)
                        .orElse(List.of());
            case SSE ->
                // todo: Process SSE base path properly
                mcpServerSseProperties
                        .map(properties -> List.of(properties.getSseEndpoint(), properties.getSseMessageEndpoint()))
                        .orElse(List.of());
            case MODERN ->
                mcpServerModernProperties
                        .map(McpServerModernProperties::getMcpEndpoint)
                        .map(List::of)
                        .orElse(List.of());
        };
    }
}
