package com.infobip.openapi.mcp.autoconfiguration;

import com.infobip.openapi.mcp.McpRequestContextFactory;
import com.infobip.openapi.mcp.config.ModernProtocolProperties;
import com.infobip.openapi.mcp.config.OpenApiMcpProperties;
import com.infobip.openapi.mcp.modern.InMemoryModernServerRegistrar;
import com.infobip.openapi.mcp.modern.ModernPromptSpecBuilder;
import com.infobip.openapi.mcp.modern.ModernProtocolRequestMatcher;
import com.infobip.openapi.mcp.modern.ModernResourceSpecBuilder;
import com.infobip.openapi.mcp.modern.ModernToolSpecBuilder;
import com.infobip.openapi.mcp.openapi.McpServerMetaData;
import com.infobip.openapi.mcp.openapi.ModernServerRegistrar;
import com.infobip.openapi.mcp.openapi.tool.ToolCallFilter;
import com.infobip.openapi.mcp.openapi.tool.ToolRegistry;
import com.infobip.openapi.mcp.prompt.PromptCallFilter;
import com.infobip.openapi.mcp.prompt.PromptRegistry;
import com.infobip.openapi.mcp.resource.RegisteredResource;
import com.infobip.openapi.mcp.resource.ResourceCallFilter;
import com.infobip.openapi.mcp.resource.ResourceRegistry;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.HmacRequestStateCodec;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.feature.McpChangeFeed;
import io.modelcontextprotocol.modern.server.feature.McpSyncPrompt;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.PromptsFeature;
import io.modelcontextprotocol.modern.server.feature.ResourcesFeature;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import io.modelcontextprotocol.server.transport.ServerHttpHeaderValidator;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpPrompt;
import org.springframework.ai.mcp.annotation.McpResource;
import org.springframework.ai.mcp.annotation.spring.SyncMcpAnnotationProviders;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.ai.mcp.modern.InMemorySyncPromptRepository;
import org.springframework.ai.mcp.modern.InMemorySyncResourceRepository;
import org.springframework.ai.mcp.modern.InMemorySyncToolRepository;
import org.springframework.ai.mcp.modern.SyncResourceRegistration;
import org.springframework.ai.mcp.modern.SyncResourceTemplateRegistration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerStatelessAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.ModernToolCallbackConverterAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.StatelessToolCallbackConverterAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.annotations.McpServerAnnotationScannerAutoConfiguration.ServerMcpAnnotatedBeans;
import org.springframework.ai.mcp.server.common.autoconfigure.annotations.McpServerAnnotationScannerProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.annotations.ModernServerSpecificationFactoryAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerModernProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcModernServerTransport;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.util.Assert;
import org.springframework.web.servlet.function.RequestPredicate;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * Serves the MCP 2026-07-28 protocol revision next to the earlier, {@code initialize}-based revisions on the
 * Streamable HTTP endpoint of a {@code STREAMABLE} or {@code STATELESS} server.
 * <p>
 * Spring AI serves the 2026-07-28 revision only with {@code protocol=MODERN}, instead of the earlier revisions. This
 * configuration builds a 2026-07-28 server of its own, fed by the same tools, prompts and resources, and puts a
 * router in front of Spring AI's router for the endpoint: requests whose {@code MCP-Protocol-Version} header names a
 * 2026-07-28 or later revision are served by the 2026-07-28 server, every other request reaches Spring AI's server of
 * the earlier revisions unchanged. See {@link ModernProtocolRequestMatcher}.
 */
@AutoConfiguration(after = {McpServerAutoConfiguration.class, McpServerStatelessAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({McpServer.class, WebMvcModernServerTransport.class})
@EnableConfigurationProperties({ModernProtocolProperties.class, McpServerModernProperties.class})
@Conditional(DualEraProtocolCondition.class)
class DualEraConfiguration {

    private static final Logger LOGGER = LoggerFactory.getLogger(DualEraConfiguration.class);

    /**
     * The order of the router of the 2026-07-28 revision, ahead of Spring AI's router of the earlier revisions,
     * which has no order.
     */
    static final int ROUTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 100;

    @Bean
    ModernToolSpecBuilder dualEraModernToolSpecBuilder(
            List<ToolCallFilter> filters, McpRequestContextFactory contextFactory, OpenApiMcpProperties properties) {
        return new ModernToolSpecBuilder(filters, contextFactory, properties.progressNotificationsEnabled());
    }

    @Bean
    ModernPromptSpecBuilder dualEraModernPromptSpecBuilder(
            List<PromptCallFilter> filters, McpRequestContextFactory contextFactory) {
        return new ModernPromptSpecBuilder(filters, contextFactory);
    }

    @Bean
    ModernResourceSpecBuilder dualEraModernResourceSpecBuilder(
            List<ResourceCallFilter> filters, McpRequestContextFactory contextFactory) {
        return new ModernResourceSpecBuilder(filters, contextFactory);
    }

    @Bean
    McpChangeFeed dualEraModernChangeFeed() {
        return new McpChangeFeed();
    }

    @Bean
    InMemorySyncToolRepository dualEraModernToolRepository(
            ToolRegistry toolRegistry,
            ModernToolSpecBuilder dualEraModernToolSpecBuilder,
            ObjectProvider<List<McpSyncTool>> codeDefinedTools,
            McpChangeFeed dualEraModernChangeFeed,
            McpServerModernProperties modernProperties) {
        return InMemorySyncToolRepository.builder()
                .tools(toolRegistry.getTools().stream()
                        .map(dualEraModernToolSpecBuilder::buildSyncTool)
                        .toList())
                .tools(codeDefinedTools.stream().flatMap(List::stream).toList())
                .changeBroadcaster(dualEraModernChangeFeed)
                .pageSize(modernProperties.getPageSize())
                .build();
    }

    @Bean
    InMemorySyncPromptRepository dualEraModernPromptRepository(
            PromptRegistry promptRegistry,
            ModernPromptSpecBuilder dualEraModernPromptSpecBuilder,
            ObjectProvider<List<McpSyncPrompt>> codeDefinedPrompts,
            McpChangeFeed dualEraModernChangeFeed,
            McpServerProperties serverProperties,
            McpServerModernProperties modernProperties) {
        return InMemorySyncPromptRepository.builder()
                .prompts(merge(
                        promptRegistry.getPrompts().stream().map(dualEraModernPromptSpecBuilder::buildSyncPrompt),
                        codeDefinedPrompts,
                        prompt -> prompt.definition().name()))
                .changeBroadcaster(dualEraModernChangeFeed)
                .completionSupported(serverProperties.getCapabilities().isCompletion())
                .pageSize(modernProperties.getPageSize())
                .build();
    }

    @Bean
    InMemorySyncResourceRepository dualEraModernResourceRepository(
            ResourceRegistry resourceRegistry,
            ModernResourceSpecBuilder dualEraModernResourceSpecBuilder,
            ObjectProvider<List<SyncResourceRegistration>> codeDefinedResources,
            ObjectProvider<List<SyncResourceTemplateRegistration>> codeDefinedResourceTemplates,
            McpChangeFeed dualEraModernChangeFeed,
            McpServerProperties serverProperties,
            McpServerModernProperties modernProperties) {
        var resources = resourceRegistry.getResources();
        return InMemorySyncResourceRepository.builder()
                .resources(merge(
                        resources.stream()
                                .filter(resource -> !resource.isTemplate())
                                .map(dualEraModernResourceSpecBuilder::buildSyncResource),
                        codeDefinedResources,
                        registration -> registration.resource().uri()))
                .resourceTemplates(merge(
                        resources.stream()
                                .filter(RegisteredResource::isTemplate)
                                .map(dualEraModernResourceSpecBuilder::buildSyncResourceTemplate),
                        codeDefinedResourceTemplates,
                        registration -> registration.template().definition().uriTemplate()))
                .changeBroadcaster(dualEraModernChangeFeed)
                .subscribeSupported(modernProperties.isResourceSubscribe())
                .completionSupported(serverProperties.getCapabilities().isCompletion())
                .pageSize(modernProperties.getPageSize())
                .build();
    }

    /**
     * Applies live reload changes to the 2026-07-28 server, next to Spring AI's server of the earlier revisions.
     */
    @Bean
    ModernServerRegistrar dualEraModernServerRegistrar(
            InMemorySyncToolRepository dualEraModernToolRepository,
            InMemorySyncPromptRepository dualEraModernPromptRepository,
            InMemorySyncResourceRepository dualEraModernResourceRepository,
            ModernToolSpecBuilder dualEraModernToolSpecBuilder,
            ModernPromptSpecBuilder dualEraModernPromptSpecBuilder,
            ModernResourceSpecBuilder dualEraModernResourceSpecBuilder) {
        return new InMemoryModernServerRegistrar(
                dualEraModernToolRepository,
                dualEraModernPromptRepository,
                dualEraModernResourceRepository,
                dualEraModernToolSpecBuilder,
                dualEraModernPromptSpecBuilder,
                dualEraModernResourceSpecBuilder);
    }

    /**
     * The 2026-07-28 server, configured from Spring AI's {@code spring.ai.mcp.server.*} and
     * {@code spring.ai.mcp.server.modern.*} properties the same way Spring AI configures it for
     * {@code protocol=MODERN}.
     */
    @Bean
    McpServer dualEraModernServer(
            @Qualifier("mcpServerJsonMapper") ObjectProvider<JsonMapper> jsonMapper,
            McpServerProperties serverProperties,
            McpServerModernProperties modernProperties,
            McpServerMetaData metaData,
            InMemorySyncToolRepository dualEraModernToolRepository,
            InMemorySyncPromptRepository dualEraModernPromptRepository,
            InMemorySyncResourceRepository dualEraModernResourceRepository,
            McpChangeFeed dualEraModernChangeFeed,
            ObjectProvider<McpServerCustomizer<McpServer.Builder>> customizers) {
        var mcpJsonMapper = mcpJsonMapper(jsonMapper);
        var listTtlMs = modernProperties.getListTtl().toMillis();
        var listCacheScope = modernProperties.getListCacheScope();
        var builder = McpServer.builder()
                .serverInfo(McpSchema.Implementation.builder(metaData.getName(), metaData.getVersion())
                        .build())
                .instructions(metaData.getInstructions())
                .supportedVersions(modernProperties.getSupportedVersions())
                .jsonMapper(mcpJsonMapper)
                .discoverCache(modernProperties.getDiscoverTtl().toMillis(), modernProperties.getDiscoverCacheScope());
        var capabilities = serverProperties.getCapabilities();
        if (capabilities.isTool()) {
            builder.feature(ToolsFeature.ofSync(
                    dualEraModernToolRepository,
                    mcpJsonMapper,
                    McpJsonDefaults.getSchemaValidator(),
                    listTtlMs,
                    listCacheScope));
        }
        if (capabilities.isResource()) {
            builder.feature(
                    ResourcesFeature.ofSync(dualEraModernResourceRepository, mcpJsonMapper, listTtlMs, listCacheScope));
        }
        if (capabilities.isPrompt()) {
            builder.feature(
                    PromptsFeature.ofSync(dualEraModernPromptRepository, mcpJsonMapper, listTtlMs, listCacheScope));
        }
        if (modernProperties.isSubscriptions()) {
            builder.subscriptions(dualEraModernChangeFeed);
        }
        builder.requestStateCodec(requestStateCodec(modernProperties, mcpJsonMapper));
        customizers.orderedStream().forEach(customizer -> customizer.customize(builder));
        return builder.build();
    }

    @Bean
    WebMvcModernServerTransport dualEraModernServerTransport(
            McpServer dualEraModernServer,
            @Qualifier("mcpServerJsonMapper") ObjectProvider<JsonMapper> jsonMapper,
            McpServerStreamableHttpProperties streamableHttpProperties,
            McpServerModernProperties modernProperties,
            ObjectProvider<ServerHttpHeaderValidator> headerValidator,
            ObjectProvider<McpTransportContextExtractor<org.springframework.web.servlet.function.ServerRequest>>
                    contextExtractor,
            ObjectProvider<McpServerCustomizer<WebMvcModernServerTransport.Builder>> customizers) {
        var builder = WebMvcModernServerTransport.builder(dualEraModernServer)
                .jsonMapper(mcpJsonMapper(jsonMapper))
                // Both eras are served on the endpoint of the earlier revisions.
                .messageEndpoint(streamableHttpProperties.getMcpEndpoint())
                .keepAliveInterval(modernProperties.effectiveKeepAliveInterval())
                .maxRequestSize((int) Math.min(
                        Integer.MAX_VALUE, modernProperties.getMaxRequestSize().toBytes()));
        // Validate Origin/Host like Spring AI's transport of the earlier revisions on the same endpoint does.
        builder.httpHeaderValidator(headerValidator.getIfAvailable(() -> ServerHttpHeaderValidator.NOOP));
        contextExtractor.ifAvailable(builder::contextExtractor);
        customizers.orderedStream().forEach(customizer -> customizer.customize(builder));
        return builder.build();
    }

    /**
     * Routes the requests of the 2026-07-28 revision to its server, ahead of Spring AI's router of the earlier
     * revisions, which serves every request this router does not match.
     */
    @Bean
    @Order(ROUTER_ORDER)
    RouterFunction<ServerResponse> dualEraModernServerRouterFunction(
            WebMvcModernServerTransport dualEraModernServerTransport) {
        RequestPredicate modernRequest = request -> {
            var protocolVersions = request.headers().header(ModernProtocolRequestMatcher.PROTOCOL_VERSION_HEADER);
            var modern = ModernProtocolRequestMatcher.isModernRequest(protocolVersions);
            LOGGER.debug(
                    "Serving {} {} with MCP-Protocol-Version {} over the {} protocol revisions.",
                    request.method(),
                    request.path(),
                    protocolVersions,
                    modern ? "2026-07-28" : "initialize-based");
            return modern;
        };
        return RouterFunctions.nest(modernRequest, dualEraModernServerTransport.getRouterFunction());
    }

    /**
     * Closes the transport, and with it the open {@code subscriptions/listen} streams, when the application context
     * is closed. A closed transport cannot be reopened and answers every request with HTTP 503, so it is not closed
     * on a mere {@link org.springframework.context.Lifecycle#stop() stop}, after which the context can be started
     * again.
     */
    @Bean
    ApplicationListener<ContextClosedEvent> dualEraModernServerTransportCloser(
            WebMvcModernServerTransport dualEraModernServerTransport) {
        return event -> dualEraModernServerTransport.closeGracefully().block();
    }

    /**
     * Adds the tools, prompts and resources defined in code with {@code @McpTool}, {@code @McpPrompt} and
     * {@code @McpResource}. Spring AI adds them only to its own servers.
     */
    @Configuration(proxyBeanMethods = false)
    @Conditional(DualEraProtocolCondition.class)
    @ConditionalOnProperty(
            prefix = McpServerAnnotationScannerProperties.CONFIG_PREFIX,
            name = "enabled",
            havingValue = "true",
            matchIfMissing = true)
    static class AnnotatedFeatures extends ModernServerSpecificationFactoryAutoConfiguration {

        @Bean
        @Override
        public List<McpSyncPrompt> modernPrompts(
                ServerMcpAnnotatedBeans beans,
                @Qualifier("mcpServerJsonMapper") ObjectProvider<JsonMapper> jsonMapper) {
            return withoutCompletionsIfRejected(
                    () -> super.modernPrompts(beans, jsonMapper),
                    () -> SyncMcpAnnotationProviders.modernPrompts(
                            beans.getBeansByAnnotation(McpPrompt.class), mcpJsonMapper(jsonMapper)));
        }

        @Bean
        @Override
        public List<SyncResourceTemplateRegistration> modernResourceTemplates(
                ServerMcpAnnotatedBeans beans,
                @Qualifier("mcpServerJsonMapper") ObjectProvider<JsonMapper> jsonMapper) {
            return withoutCompletionsIfRejected(
                    () -> super.modernResourceTemplates(beans, jsonMapper),
                    () -> SyncMcpAnnotationProviders.modernResourceTemplates(
                            beans.getBeansByAnnotation(McpResource.class), mcpJsonMapper(jsonMapper)));
        }

        /**
         * Spring AI rejects {@code @McpComplete} methods for prompts and resource templates of the OpenAPI
         * specification, which must not keep the application from starting.
         */
        private static <T> List<T> withoutCompletionsIfRejected(
                Supplier<List<T>> withCompletions, Supplier<List<T>> withoutCompletions) {
            try {
                return withCompletions.get();
            } catch (IllegalStateException | IllegalArgumentException e) {
                LOGGER.warn("Completions are not served over MCP 2026-07-28: {}", e.getMessage());
                return withoutCompletions.get();
            }
        }
    }

    /**
     * Adds the tools defined in code as {@code ToolCallback} beans. Spring AI adds them only to its own servers.
     */
    @Configuration(proxyBeanMethods = false)
    @Conditional({
        DualEraProtocolCondition.class,
        StatelessToolCallbackConverterAutoConfiguration.ToolCallbackConverterCondition.class
    })
    static class ToolCallbacks extends ModernToolCallbackConverterAutoConfiguration {}

    /**
     * Code wins over the OpenAPI specification for the same key, as on the server of the earlier revisions.
     */
    private static <T> List<T> merge(
            Stream<T> fromSpecification, ObjectProvider<List<T>> fromCode, Function<T, String> key) {
        var merged = new LinkedHashMap<String, T>();
        Stream.concat(fromSpecification, fromCode.stream().flatMap(List::stream))
                .forEach(feature -> merged.put(key.apply(feature), feature));
        return List.copyOf(merged.values());
    }

    private static McpJsonMapper mcpJsonMapper(ObjectProvider<JsonMapper> jsonMapper) {
        var mapper = jsonMapper.getIfAvailable();
        return mapper != null ? new JacksonMcpJsonMapper(mapper) : McpJsonDefaults.getMapper();
    }

    /**
     * Builds the codec that seals the {@code requestState} of multi round-trip requests, as Spring AI does for
     * {@code protocol=MODERN}.
     */
    private static HmacRequestStateCodec requestStateCodec(
            McpServerModernProperties properties, McpJsonMapper jsonMapper) {
        var codec = HmacRequestStateCodec.builder().jsonMapper(jsonMapper);
        var secret = properties.getRequestStateSecret();
        if (secret != null && !secret.isBlank()) {
            var key = secret.getBytes(StandardCharsets.UTF_8);
            Assert.isTrue(
                    key.length >= 32,
                    () -> McpServerModernProperties.CONFIG_PREFIX + ".request-state-secret must be at least 32 bytes");
            codec.key(key);
        }
        if (properties.getRequestStateTtl() != null) {
            codec.ttl(properties.getRequestStateTtl());
        }
        return codec.build();
    }
}
