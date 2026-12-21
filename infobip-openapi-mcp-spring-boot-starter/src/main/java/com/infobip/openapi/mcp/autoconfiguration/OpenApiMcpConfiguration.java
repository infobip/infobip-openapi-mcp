package com.infobip.openapi.mcp.autoconfiguration;

import static com.infobip.openapi.mcp.autoconfiguration.Qualifiers.TOOL_HANDLER_REST_CLIENT_QUALIFIER;

import com.infobip.openapi.mcp.McpRequestContextFactory;
import com.infobip.openapi.mcp.auth.CredentialProvider;
import com.infobip.openapi.mcp.auth.HttpServletRequestCredentialProvider;
import com.infobip.openapi.mcp.auth.scope.ScopeDiscoveryService;
import com.infobip.openapi.mcp.config.ApiBaseUrlConfig;
import com.infobip.openapi.mcp.config.ApiBaseUrlProvider;
import com.infobip.openapi.mcp.config.DownstreamApiRestClients;
import com.infobip.openapi.mcp.config.OpenApiMcpProperties;
import com.infobip.openapi.mcp.enricher.*;
import com.infobip.openapi.mcp.error.DefaultErrorModelProvider;
import com.infobip.openapi.mcp.error.ErrorModelProvider;
import com.infobip.openapi.mcp.error.ErrorModelWriter;
import com.infobip.openapi.mcp.infrastructure.metrics.MetricService;
import com.infobip.openapi.mcp.infrastructure.metrics.MicrometerMetricService;
import com.infobip.openapi.mcp.infrastructure.metrics.NoOpMetricService;
import com.infobip.openapi.mcp.modern.InMemoryModernServerRegistrar;
import com.infobip.openapi.mcp.modern.ModernPromptSpecBuilder;
import com.infobip.openapi.mcp.modern.ModernResourceSpecBuilder;
import com.infobip.openapi.mcp.modern.ModernToolSpecBuilder;
import com.infobip.openapi.mcp.openapi.*;
import com.infobip.openapi.mcp.openapi.filter.DiscriminatorFlattener;
import com.infobip.openapi.mcp.openapi.filter.NullableTypeNormalizer;
import com.infobip.openapi.mcp.openapi.filter.OpenApiFilter;
import com.infobip.openapi.mcp.openapi.filter.OpenApiFilterChain;
import com.infobip.openapi.mcp.openapi.filter.PatternPropertyRemover;
import com.infobip.openapi.mcp.openapi.schema.InputExampleComposer;
import com.infobip.openapi.mcp.openapi.schema.InputSchemaComposer;
import com.infobip.openapi.mcp.openapi.tool.*;
import com.infobip.openapi.mcp.openapi.tool.naming.NamingStrategy;
import com.infobip.openapi.mcp.openapi.tool.naming.NamingStrategyFactory;
import com.infobip.openapi.mcp.progress.DefaultProgressUpdateProvider;
import com.infobip.openapi.mcp.progress.ProgressUpdateProvider;
import com.infobip.openapi.mcp.prompt.PromptCallFilter;
import com.infobip.openapi.mcp.prompt.PromptRegistry;
import com.infobip.openapi.mcp.prompt.PromptSpecBuilder;
import com.infobip.openapi.mcp.resource.DefaultResourceContentsConverter;
import com.infobip.openapi.mcp.resource.RegisteredResource;
import com.infobip.openapi.mcp.resource.ResourceCallFilter;
import com.infobip.openapi.mcp.resource.ResourceContentsConverter;
import com.infobip.openapi.mcp.resource.ResourceHandler;
import com.infobip.openapi.mcp.resource.ResourceRegistry;
import com.infobip.openapi.mcp.resource.ResourceSpecBuilder;
import com.infobip.openapi.mcp.resource.ResourceUriBuilder;
import com.infobip.openapi.mcp.util.OpenApiMapperFactory;
import com.infobip.openapi.mcp.util.ToolSpecBuilder;
import com.infobip.openapi.mcp.util.XForwardedForCalculator;
import com.infobip.openapi.mcp.util.XForwardedHostCalculator;
import io.micrometer.core.instrument.MeterRegistry;
import io.modelcontextprotocol.modern.server.feature.McpSyncPrompt;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.server.*;
import io.swagger.v3.parser.OpenAPIV3Parser;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.ai.mcp.modern.InMemorySyncPromptRepository;
import org.springframework.ai.mcp.modern.InMemorySyncResourceRepository;
import org.springframework.ai.mcp.modern.InMemorySyncToolRepository;
import org.springframework.ai.mcp.modern.SyncResourceRegistration;
import org.springframework.ai.mcp.modern.SyncResourceTemplateRegistration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerModernAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerModernProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerSseProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.beans.factory.BeanCreationNotAllowedException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureBefore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration
@AutoConfigureBefore({McpServerAutoConfiguration.class, McpServerModernAutoConfiguration.class})
@EnableConfigurationProperties(OpenApiMcpProperties.class)
class OpenApiMcpConfiguration {

    @Bean
    public OpenAPIV3Parser openApiParser() {
        OpenAPIV3Parser.setEncoding(StandardCharsets.UTF_8.name());
        return new OpenAPIV3Parser();
    }

    @Bean
    @ConditionalOnMissingBean
    public ErrorModelProvider<?> errorModelProvider() {
        return new DefaultErrorModelProvider();
    }

    @Bean
    public XForwardedForCalculator xffCalculator() {
        return new XForwardedForCalculator();
    }

    @Bean
    @SuppressWarnings("removal") // Spring AI deprecated SSE for removal; supported until Spring AI removes it
    public XForwardedHostCalculator xForwardedHostCalculator(
            Optional<McpServerStreamableHttpProperties> streamableProps,
            Optional<McpServerSseProperties> sseProps,
            Optional<McpServerModernProperties> modernProps) {
        return new XForwardedHostCalculator(streamableProps, sseProps, modernProps);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "protocol", havingValue = "SSE")
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "stdio",
            havingValue = "false",
            matchIfMissing = true)
    SseProtocolDeprecationWarning sseProtocolDeprecationWarning() {
        return new SseProtocolDeprecationWarning();
    }

    @Bean
    public InputSchemaComposer inputSchemaComposer(OpenApiMcpProperties properties) {
        return new InputSchemaComposer(properties.tools().schema());
    }

    @Bean
    public InputExampleComposer inputExampleComposer(OpenApiMcpProperties properties) {
        return new InputExampleComposer(properties);
    }

    @Bean
    public ErrorModelWriter jsonErrorModelWriter(ObjectMapper objectMapper, ErrorModelProvider<?> errorModelProvider) {
        return new ErrorModelWriter(objectMapper, errorModelProvider);
    }

    @Bean
    public ApiBaseUrlProvider apiBaseUrlResolver(OpenApiMcpProperties properties, OpenApiRegistry openApiRegistry) {
        var config = ApiBaseUrlConfig.parse(properties.apiBaseUrl());
        return new ApiBaseUrlProvider(config, openApiRegistry);
    }

    /**
     * {@code RestClient} used for downstream API calls. Performs no URI encoding of its own (see
     * {@link DownstreamApiRestClients}) — callers must pre-encode query and path parameter values
     * themselves (see {@code PlusAwareUriEncoder}) before building the request URI.
     */
    @Bean
    @Qualifier(TOOL_HANDLER_REST_CLIENT_QUALIFIER)
    @ConditionalOnMissingBean(name = TOOL_HANDLER_REST_CLIENT_QUALIFIER)
    public RestClient toolHandlerRestClient(OpenApiMcpProperties properties, ApiBaseUrlProvider apiBaseUrlProvider) {
        // Resolve the base URL from the loaded OpenAPI spec
        var resolvedBaseUrl = apiBaseUrlProvider.get();

        return DownstreamApiRestClients.builder(
                        resolvedBaseUrl.toString(), properties.connectTimeout(), properties.readTimeout())
                .build();
    }

    @Bean
    public XForwardedForEnricher xForwardedForEnricher(XForwardedForCalculator xForwardedForCalculator) {
        return new XForwardedForEnricher(xForwardedForCalculator);
    }

    @Bean
    public XForwardedHostEnricher xForwardedHostEnricher(XForwardedHostCalculator xForwardedHostCalculator) {
        return new XForwardedHostEnricher(xForwardedHostCalculator);
    }

    @Bean
    public UserAgentEnricher userAgentEnricher(OpenApiMcpProperties properties) {
        return new UserAgentEnricher(properties);
    }

    @Bean
    public ApiRequestEnricherChain apiRequestEnricherChain(List<ApiRequestEnricher> enrichers) {
        return new ApiRequestEnricherChain(enrichers);
    }

    @Bean
    public McpRequestContextFactory mcpRequestContextFactory() {
        return new McpRequestContextFactory();
    }

    @Bean
    @ConditionalOnMissingBean
    public CredentialProvider credentialProvider() {
        return new HttpServletRequestCredentialProvider();
    }

    @Bean
    @ConditionalOnMissingBean
    public ProgressUpdateProvider progressUpdateProvider() {
        return new DefaultProgressUpdateProvider();
    }

    @Bean
    @ConditionalOnBean(MeterRegistry.class)
    public MetricService micrometerMetricService(MeterRegistry meterRegistry, NamingStrategy namingStrategy) {
        return new MicrometerMetricService(meterRegistry, namingStrategy);
    }

    @Bean
    @ConditionalOnMissingBean(MeterRegistry.class)
    public MetricService noOpMetricService() {
        return new NoOpMetricService();
    }

    @Bean
    public ToolResultMocker toolResultMocker(
            OpenApiMcpProperties properties, OpenApiMapperFactory openApiMapperFactory) {
        return new ToolResultMocker(properties, openApiMapperFactory);
    }

    @Bean
    public ToolHandler toolHandler(
            @Qualifier(TOOL_HANDLER_REST_CLIENT_QUALIFIER) RestClient restClient,
            ErrorModelWriter errorModelWriter,
            OpenApiMcpProperties properties,
            ApiRequestEnricherChain enricherChain,
            MetricService metricService,
            CredentialProvider credentialProvider,
            ProgressUpdateProvider progressUpdateProvider) {
        return new ToolHandler(
                restClient,
                errorModelWriter,
                properties,
                enricherChain,
                metricService,
                credentialProvider,
                progressUpdateProvider);
    }

    @Bean
    public ToolAnnotationResolver toolAnnotationResolver(OpenApiMcpProperties properties) {
        return new ToolAnnotationResolver(properties.tools().annotations());
    }

    @Bean
    public ToolRegistry toolRegistry(
            OpenApiRegistry openApiRegistry,
            NamingStrategy namingStrategy,
            InputSchemaComposer inputSchemaComposer,
            InputExampleComposer inputExampleComposer,
            ToolHandler toolHandler,
            OpenApiMapperFactory openApiMapperFactory,
            ToolAnnotationResolver toolAnnotationResolver,
            OpenApiMcpProperties properties,
            ResourceRegistry resourceRegistry) {
        return new ToolRegistry(
                openApiRegistry,
                namingStrategy,
                inputSchemaComposer,
                inputExampleComposer,
                toolHandler,
                openApiMapperFactory,
                toolAnnotationResolver,
                properties,
                resourceRegistry);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "protocol", havingValue = "SSE")
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "stdio",
            havingValue = "false",
            matchIfMissing = true)
    public List<McpServerFeatures.SyncToolSpecification> toolSpecificationsSSE(
            ToolRegistry toolRegistry, ToolSpecBuilder toolSpecBuilder) {
        return registerTools(toolRegistry, toolSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "protocol", havingValue = "STREAMABLE")
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "stdio",
            havingValue = "false",
            matchIfMissing = true)
    public List<McpServerFeatures.SyncToolSpecification> toolSpecificationsStreamable(
            ToolRegistry toolRegistry, ToolSpecBuilder toolSpecBuilder) {
        return registerTools(toolRegistry, toolSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "protocol", havingValue = "STATELESS")
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "stdio",
            havingValue = "false",
            matchIfMissing = true)
    public List<McpStatelessServerFeatures.SyncToolSpecification> toolSpecificationsStateless(
            ToolRegistry toolRegistry, ToolSpecBuilder toolSpecBuilder) {
        return registerStatelessTools(toolRegistry, toolSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "stdio", havingValue = "true")
    @Conditional(NotModernProtocolCondition.class)
    public List<McpServerFeatures.SyncToolSpecification> toolSpecificationsStdio(
            ToolRegistry toolRegistry, ToolSpecBuilder toolSpecBuilder) {
        return registerTools(toolRegistry, toolSpecBuilder);
    }

    @Bean
    @Conditional(ModernProtocolCondition.class)
    public ModernToolSpecBuilder modernToolSpecBuilder(
            List<ToolCallFilter> filters, McpRequestContextFactory contextFactory, OpenApiMcpProperties properties) {
        return new ModernToolSpecBuilder(filters, contextFactory, properties.progressNotificationsEnabled());
    }

    @Bean
    @Conditional(ModernProtocolCondition.class)
    public ModernPromptSpecBuilder modernPromptSpecBuilder(
            List<PromptCallFilter> filters, McpRequestContextFactory contextFactory) {
        return new ModernPromptSpecBuilder(filters, contextFactory);
    }

    @Bean
    @Conditional(ModernProtocolCondition.class)
    public ModernResourceSpecBuilder modernResourceSpecBuilder(
            List<ResourceCallFilter> filters, McpRequestContextFactory contextFactory) {
        return new ModernResourceSpecBuilder(filters, contextFactory);
    }

    /**
     * Tools served over the MCP 2026-07-28 protocol, read by Spring AI's in-memory tool repository.
     */
    @Bean
    @Conditional(ModernProtocolCondition.class)
    public List<McpSyncTool> modernToolSpecifications(
            ToolRegistry toolRegistry, ModernToolSpecBuilder modernToolSpecBuilder) {
        return toolRegistry.getTools().stream()
                .map(modernToolSpecBuilder::buildSyncTool)
                .toList();
    }

    @Bean
    @Conditional(ModernProtocolCondition.class)
    public List<McpSyncPrompt> modernPromptSpecifications(
            PromptRegistry promptRegistry, ModernPromptSpecBuilder modernPromptSpecBuilder) {
        return promptRegistry.getPrompts().stream()
                .map(modernPromptSpecBuilder::buildSyncPrompt)
                .toList();
    }

    @Bean
    @Conditional(ModernProtocolCondition.class)
    public List<SyncResourceRegistration> modernResourceSpecifications(
            ResourceRegistry resourceRegistry, ModernResourceSpecBuilder modernResourceSpecBuilder) {
        return resourceRegistry.getResources().stream()
                .filter(registeredResource -> !registeredResource.isTemplate())
                .map(modernResourceSpecBuilder::buildSyncResource)
                .toList();
    }

    @Bean
    @Conditional(ModernProtocolCondition.class)
    public List<SyncResourceTemplateRegistration> modernResourceTemplateSpecifications(
            ResourceRegistry resourceRegistry, ModernResourceSpecBuilder modernResourceSpecBuilder) {
        return resourceRegistry.getResources().stream()
                .filter(RegisteredResource::isTemplate)
                .map(modernResourceSpecBuilder::buildSyncResourceTemplate)
                .toList();
    }

    @Bean
    public DiscriminatorFlattener discriminatorFlattener() {
        return new DiscriminatorFlattener();
    }

    @Bean
    public PatternPropertyRemover patternPropertyRemover() {
        return new PatternPropertyRemover();
    }

    @Bean
    public NullableTypeNormalizer nullableTypeNormalizer() {
        return new NullableTypeNormalizer();
    }

    @Bean
    public OpenApiFilterChain openApiFilterChain(List<OpenApiFilter> openApiFilters, OpenApiMcpProperties properties) {
        return new OpenApiFilterChain(openApiFilters, properties);
    }

    @Bean
    public OpenApiReader openApiReader(OpenAPIV3Parser openApiParser) {
        return new OpenApiReader(openApiParser);
    }

    @Bean
    public OpenApiMapperFactory openApiMapperFactory() {
        return new OpenApiMapperFactory();
    }

    @Bean
    public OpenApiResolver openApiResolver(OpenAPIV3Parser openApiParser, OpenApiMapperFactory openApiMapperFactory) {
        return new OpenApiResolver(openApiParser, openApiMapperFactory);
    }

    @Bean
    OpenApiRegistry openApiRegistry(
            OpenApiMcpProperties openApiMcpProperties,
            OpenApiReader openApiReader,
            OpenApiFilterChain openApiFilterChain,
            OpenApiResolver openApiResolver) {
        return new OpenApiRegistry(openApiMcpProperties, openApiReader, openApiFilterChain, openApiResolver);
    }

    @Bean
    public NamingStrategyFactory namingStrategyFactory() {
        return new NamingStrategyFactory();
    }

    @Bean
    @ConditionalOnMissingBean
    public NamingStrategy namingStrategy(NamingStrategyFactory factory, OpenApiMcpProperties properties) {
        return factory.create(properties.tools().naming());
    }

    @Bean
    @Primary
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "type",
            havingValue = "ASYNC",
            matchIfMissing = true)
    public McpAsyncServer mcpAsyncServer() {
        throw new BeanCreationNotAllowedException(
                McpAsyncServer.class.getName(),
                "McpAsyncServer is not supported in this configuration. "
                        + "Please use McpSyncServer for synchronous operations by setting the property '"
                        + McpServerProperties.CONFIG_PREFIX + ".type' to 'SYNC'.");
    }

    @Bean
    public McpServerMetaData mcpServerMetaData(Environment environment, OpenApiRegistry registry) {
        return new McpServerMetaData(environment, registry);
    }

    @Bean
    public OpenApiBasedMcpServerPropertiesCustomizer openApiBasedMcpServerPropertiesRegistry(
            Optional<McpServerProperties> properties, McpServerMetaData metaData) {
        return new OpenApiBasedMcpServerPropertiesCustomizer(properties.orElse(null), metaData);
    }

    /**
     * Sets the server name, version and instructions derived from the OpenAPI specification on the
     * MCP 2026-07-28 server, which reports them in {@code server/discover} and in the {@code _meta} of
     * every result.
     */
    @Bean
    @Conditional(ModernProtocolCondition.class)
    public McpServerCustomizer<io.modelcontextprotocol.modern.server.McpServer.Builder>
            openApiBasedModernServerCustomizer(McpServerMetaData metaData) {
        return builder -> builder.serverInfo(io.modelcontextprotocol.modern.McpSchema.Implementation.builder(
                                metaData.getName(), metaData.getVersion())
                        .build())
                .instructions(metaData.getInstructions());
    }

    @Bean
    public ToolSpecBuilder toolSpecBuilder(List<ToolCallFilter> filters, McpRequestContextFactory contextFactory) {
        return new ToolSpecBuilder(filters, contextFactory);
    }

    @Bean
    public PromptRegistry promptRegistry(
            OpenApiRegistry openApiRegistry,
            @Qualifier(TOOL_HANDLER_REST_CLIENT_QUALIFIER) RestClient restClient,
            ObjectMapper objectMapper,
            CredentialProvider credentialProvider,
            ApiRequestEnricherChain enricherChain,
            MetricService metricService) {
        return new PromptRegistry(
                openApiRegistry, restClient, objectMapper, credentialProvider, enricherChain, metricService);
    }

    @Bean
    public PromptSpecBuilder promptSpecBuilder(
            List<PromptCallFilter> filters, McpRequestContextFactory contextFactory) {
        return new PromptSpecBuilder(filters, contextFactory);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "protocol", havingValue = "SSE")
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "stdio",
            havingValue = "false",
            matchIfMissing = true)
    public List<McpServerFeatures.SyncPromptSpecification> promptSpecificationsSSE(
            PromptRegistry promptRegistry, PromptSpecBuilder promptSpecBuilder) {
        return registerPrompts(promptRegistry, promptSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "protocol", havingValue = "STREAMABLE")
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "stdio",
            havingValue = "false",
            matchIfMissing = true)
    public List<McpServerFeatures.SyncPromptSpecification> promptSpecificationsStreamable(
            PromptRegistry promptRegistry, PromptSpecBuilder promptSpecBuilder) {
        return registerPrompts(promptRegistry, promptSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "protocol", havingValue = "STATELESS")
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "stdio",
            havingValue = "false",
            matchIfMissing = true)
    public List<McpStatelessServerFeatures.SyncPromptSpecification> promptSpecificationsStateless(
            PromptRegistry promptRegistry, PromptSpecBuilder promptSpecBuilder) {
        return registerStatelessPrompts(promptRegistry, promptSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "stdio", havingValue = "true")
    @Conditional(NotModernProtocolCondition.class)
    public List<McpServerFeatures.SyncPromptSpecification> promptSpecificationsStdio(
            PromptRegistry promptRegistry, PromptSpecBuilder promptSpecBuilder) {
        return registerPrompts(promptRegistry, promptSpecBuilder);
    }

    @Bean
    public ResourceUriBuilder resourceUriBuilder(OpenApiMcpProperties properties) {
        return new ResourceUriBuilder(properties.resources().uriScheme());
    }

    @Bean
    @ConditionalOnMissingBean
    public ResourceContentsConverter resourceContentsConverter() {
        return new DefaultResourceContentsConverter();
    }

    @Bean
    public ResourceHandler resourceHandler(
            @Qualifier(TOOL_HANDLER_REST_CLIENT_QUALIFIER) RestClient restClient,
            CredentialProvider credentialProvider,
            ApiRequestEnricherChain enricherChain,
            MetricService metricService,
            ResourceUriBuilder resourceUriBuilder,
            ResourceContentsConverter resourceContentsConverter) {
        return new ResourceHandler(
                restClient,
                credentialProvider,
                enricherChain,
                metricService,
                resourceUriBuilder,
                resourceContentsConverter);
    }

    @Bean
    public ResourceRegistry resourceRegistry(
            OpenApiRegistry openApiRegistry,
            NamingStrategy namingStrategy,
            ResourceUriBuilder resourceUriBuilder,
            ResourceHandler resourceHandler,
            ObjectMapper objectMapper) {
        return new ResourceRegistry(openApiRegistry, namingStrategy, resourceUriBuilder, resourceHandler, objectMapper);
    }

    @Bean
    public ResourceSpecBuilder resourceSpecBuilder(
            List<ResourceCallFilter> filters, McpRequestContextFactory contextFactory) {
        return new ResourceSpecBuilder(filters, contextFactory);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "protocol", havingValue = "SSE")
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "stdio",
            havingValue = "false",
            matchIfMissing = true)
    public List<McpServerFeatures.SyncResourceSpecification> resourceSpecificationsSSE(
            ResourceRegistry resourceRegistry, ResourceSpecBuilder resourceSpecBuilder) {
        return registerResources(resourceRegistry, resourceSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "protocol", havingValue = "STREAMABLE")
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "stdio",
            havingValue = "false",
            matchIfMissing = true)
    public List<McpServerFeatures.SyncResourceSpecification> resourceSpecificationsStreamable(
            ResourceRegistry resourceRegistry, ResourceSpecBuilder resourceSpecBuilder) {
        return registerResources(resourceRegistry, resourceSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "stdio", havingValue = "true")
    @Conditional(NotModernProtocolCondition.class)
    public List<McpServerFeatures.SyncResourceSpecification> resourceSpecificationsStdio(
            ResourceRegistry resourceRegistry, ResourceSpecBuilder resourceSpecBuilder) {
        return registerResources(resourceRegistry, resourceSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "protocol", havingValue = "STATELESS")
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "stdio",
            havingValue = "false",
            matchIfMissing = true)
    public List<McpStatelessServerFeatures.SyncResourceSpecification> resourceSpecificationsStateless(
            ResourceRegistry resourceRegistry, ResourceSpecBuilder resourceSpecBuilder) {
        return registerStatelessResources(resourceRegistry, resourceSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "protocol", havingValue = "SSE")
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "stdio",
            havingValue = "false",
            matchIfMissing = true)
    public List<McpServerFeatures.SyncResourceTemplateSpecification> resourceTemplateSpecificationsSSE(
            ResourceRegistry resourceRegistry, ResourceSpecBuilder resourceSpecBuilder) {
        return registerResourceTemplates(resourceRegistry, resourceSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "protocol", havingValue = "STREAMABLE")
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "stdio",
            havingValue = "false",
            matchIfMissing = true)
    public List<McpServerFeatures.SyncResourceTemplateSpecification> resourceTemplateSpecificationsStreamable(
            ResourceRegistry resourceRegistry, ResourceSpecBuilder resourceSpecBuilder) {
        return registerResourceTemplates(resourceRegistry, resourceSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "stdio", havingValue = "true")
    @Conditional(NotModernProtocolCondition.class)
    public List<McpServerFeatures.SyncResourceTemplateSpecification> resourceTemplateSpecificationsStdio(
            ResourceRegistry resourceRegistry, ResourceSpecBuilder resourceSpecBuilder) {
        return registerResourceTemplates(resourceRegistry, resourceSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = McpServerProperties.CONFIG_PREFIX, name = "protocol", havingValue = "STATELESS")
    @ConditionalOnProperty(
            prefix = McpServerProperties.CONFIG_PREFIX,
            name = "stdio",
            havingValue = "false",
            matchIfMissing = true)
    public List<McpStatelessServerFeatures.SyncResourceTemplateSpecification> resourceTemplateSpecificationsStateless(
            ResourceRegistry resourceRegistry, ResourceSpecBuilder resourceSpecBuilder) {
        return registerStatelessResourceTemplates(resourceRegistry, resourceSpecBuilder);
    }

    /**
     * Applies live reload changes to Spring AI's in-memory repositories of the MCP 2026-07-28 server. The
     * repositories are resolved when the bean is created rather than with a bean condition, because this
     * configuration runs before Spring AI's, which defines them.
     */
    @Bean
    @Conditional(ModernProtocolCondition.class)
    public ModernServerRegistrar modernServerRegistrar(
            ObjectProvider<InMemorySyncToolRepository> toolRepository,
            ObjectProvider<InMemorySyncPromptRepository> promptRepository,
            ObjectProvider<InMemorySyncResourceRepository> resourceRepository,
            ModernToolSpecBuilder modernToolSpecBuilder,
            ModernPromptSpecBuilder modernPromptSpecBuilder,
            ModernResourceSpecBuilder modernResourceSpecBuilder) {
        return new InMemoryModernServerRegistrar(
                toolRepository.getIfAvailable(),
                promptRepository.getIfAvailable(),
                resourceRepository.getIfAvailable(),
                modernToolSpecBuilder,
                modernPromptSpecBuilder,
                modernResourceSpecBuilder);
    }

    @Bean
    @ConditionalOnProperty(prefix = OpenApiMcpProperties.LiveReload.PREFIX, name = "enabled", havingValue = "true")
    public ToolLiveReload openApiLiveReload(
            Optional<McpSyncServer> mcpSyncServer,
            Optional<McpStatelessSyncServer> mcpStatelessSyncServer,
            Optional<ModernServerRegistrar> modernServerRegistrar,
            Optional<ScopeDiscoveryService> scopeDiscoveryService,
            OpenApiRegistry openApiRegistry,
            ToolRegistry toolRegistry,
            ToolSpecBuilder toolSpecBuilder,
            PromptRegistry promptRegistry,
            PromptSpecBuilder promptSpecBuilder,
            ResourceRegistry resourceRegistry,
            ResourceSpecBuilder resourceSpecBuilder,
            OpenApiMcpProperties properties,
            MetricService metricService,
            McpServerMetaData mcpServerMetaData) {
        return new ToolLiveReload(
                mcpSyncServer,
                mcpStatelessSyncServer,
                modernServerRegistrar,
                scopeDiscoveryService,
                openApiRegistry,
                toolRegistry,
                toolSpecBuilder,
                promptRegistry,
                promptSpecBuilder,
                resourceRegistry,
                resourceSpecBuilder,
                properties,
                metricService,
                mcpServerMetaData);
    }

    /**
     * Helper method that loads the OpenAPI registry and executes a registration function.
     * This encapsulates the common pattern of loading the registry and transforming tools.
     *
     * @param toolRegistry     the tool registry containing registered tools
     * @param registerFunction the function to transform registered tools into specifications
     * @param <T>              the type of tool specification to return
     * @return a list of tool specifications
     */
    private <T> List<T> registerAfterLoadingOpenApiRegistry(
            ToolRegistry toolRegistry, Function<RegisteredTool, T> registerFunction) {
        return toolRegistry.getTools().stream().map(registerFunction).toList();
    }

    /**
     * Helper method to register tools for non-stateless MCP protocols (SSE, Streamable, Stdio).
     * These tools receive both the server exchange context and the call tool request.
     */
    private List<McpServerFeatures.SyncToolSpecification> registerTools(
            ToolRegistry toolRegistry, ToolSpecBuilder toolSpecBuilder) {
        return registerAfterLoadingOpenApiRegistry(toolRegistry, toolSpecBuilder::buildSyncToolSpecification);
    }

    /**
     * Helper method to register stateless tools for the stateless MCP protocol.
     * These tools receive the transport context and the call tool request.
     */
    private List<McpStatelessServerFeatures.SyncToolSpecification> registerStatelessTools(
            ToolRegistry toolRegistry, ToolSpecBuilder toolSpecBuilder) {
        return registerAfterLoadingOpenApiRegistry(toolRegistry, toolSpecBuilder::buildSyncStatelessToolSpecification);
    }

    private List<McpServerFeatures.SyncPromptSpecification> registerPrompts(
            PromptRegistry promptRegistry, PromptSpecBuilder promptSpecBuilder) {
        return promptRegistry.getPrompts().stream()
                .map(promptSpecBuilder::buildSyncPromptSpecification)
                .toList();
    }

    private List<McpStatelessServerFeatures.SyncPromptSpecification> registerStatelessPrompts(
            PromptRegistry promptRegistry, PromptSpecBuilder promptSpecBuilder) {
        return promptRegistry.getPrompts().stream()
                .map(promptSpecBuilder::buildSyncStatelessPromptSpecification)
                .toList();
    }

    private List<McpServerFeatures.SyncResourceSpecification> registerResources(
            ResourceRegistry resourceRegistry, ResourceSpecBuilder resourceSpecBuilder) {
        return resourceRegistry.getResources().stream()
                .filter(registeredResource -> !registeredResource.isTemplate())
                .map(resourceSpecBuilder::buildSyncResourceSpecification)
                .toList();
    }

    private List<McpStatelessServerFeatures.SyncResourceSpecification> registerStatelessResources(
            ResourceRegistry resourceRegistry, ResourceSpecBuilder resourceSpecBuilder) {
        return resourceRegistry.getResources().stream()
                .filter(registeredResource -> !registeredResource.isTemplate())
                .map(resourceSpecBuilder::buildSyncStatelessResourceSpecification)
                .toList();
    }

    private List<McpServerFeatures.SyncResourceTemplateSpecification> registerResourceTemplates(
            ResourceRegistry resourceRegistry, ResourceSpecBuilder resourceSpecBuilder) {
        return resourceRegistry.getResources().stream()
                .filter(RegisteredResource::isTemplate)
                .map(resourceSpecBuilder::buildSyncResourceTemplateSpecification)
                .toList();
    }

    private List<McpStatelessServerFeatures.SyncResourceTemplateSpecification> registerStatelessResourceTemplates(
            ResourceRegistry resourceRegistry, ResourceSpecBuilder resourceSpecBuilder) {
        return resourceRegistry.getResources().stream()
                .filter(RegisteredResource::isTemplate)
                .map(resourceSpecBuilder::buildSyncStatelessResourceTemplateSpecification)
                .toList();
    }
}
