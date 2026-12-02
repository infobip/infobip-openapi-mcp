package com.infobip.openapi.mcp.openapi.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.infobip.openapi.mcp.apps.AppMeta;
import com.infobip.openapi.mcp.apps.AppStructuredContent;
import com.infobip.openapi.mcp.apps.AppToolExtension;
import com.infobip.openapi.mcp.auth.scope.ToolSecurityScheme;
import com.infobip.openapi.mcp.auth.scope.ToolSecuritySchemeResolver;
import com.infobip.openapi.mcp.config.OpenApiMcpProperties;
import com.infobip.openapi.mcp.openapi.OpenApiRegistry;
import com.infobip.openapi.mcp.openapi.schema.ComposedExample;
import com.infobip.openapi.mcp.openapi.schema.InputExampleComposer;
import com.infobip.openapi.mcp.openapi.schema.InputSchemaComposer;
import com.infobip.openapi.mcp.openapi.schema.Spec;
import com.infobip.openapi.mcp.openapi.tool.exception.ToolRegistrationException;
import com.infobip.openapi.mcp.openapi.tool.naming.NamingStrategy;
import com.infobip.openapi.mcp.prompt.PromptEndpoints;
import com.infobip.openapi.mcp.resource.ResourceRegistry;
import com.infobip.openapi.mcp.util.OpenApiMapperFactory;
import io.modelcontextprotocol.spec.McpSchema;
import io.swagger.v3.oas.models.PathItem;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Registry for converting OpenAPI operations into MCP (Model Context Protocol) tool specifications.
 * <p>
 * This component is responsible for:
 * <ul>
 *   <li>Reading OpenAPI specifications from the {@link OpenApiRegistry}</li>
 *   <li>Converting each OpenAPI operation into an MCP tool specification</li>
 *   <li>Generating tool names using configurable {@link NamingStrategy}</li>
 *   <li>Resolving JSON schemas for tool input parameters</li>
 *   <li>Creating executable tool handlers for API calls</li>
 * </ul>
 * <p>
 * The registry processes all paths and operations defined in the OpenAPI specification
 * and creates corresponding MCP tools that can be executed by MCP clients. Each tool
 * represents a single API operation with its input schema and execution logic.
 *
 * @see OpenApiRegistry
 * @see NamingStrategy
 * @see ToolHandler
 * @see InputSchemaComposer
 */
public class ToolRegistry {

    private static final Logger LOGGER = LoggerFactory.getLogger(ToolRegistry.class);
    private static final TypeReference<Map<String, Object>> JSON_SCHEMA_MAP_TYPE = new TypeReference<>() {};

    /** {@code _meta} key advertising a tool's authentication options in the partial-authentication modes. */
    private static final String SECURITY_SCHEMES_META_KEY = "securitySchemes";

    private final OpenApiRegistry openApiRegistry;
    private final NamingStrategy namingStrategy;
    private final InputSchemaComposer inputSchemaComposer;
    private final InputExampleComposer inputExampleComposer;
    private final ToolHandler toolHandler;
    private final OpenApiMapperFactory openApiMapperFactory;
    private final ToolAnnotationResolver toolAnnotationResolver;
    private final JsonMapper jsonSchemaMapper = JsonMapper.builder().build();
    private final OpenApiMcpProperties properties;
    private final @Nullable ResourceRegistry resourceRegistry;
    private final boolean declareSecuritySchemes;
    private final @Nullable ToolSecuritySchemeResolver securitySchemeResolver;

    private List<RegisteredTool> registeredToolsCache = List.of();

    public ToolRegistry(
            OpenApiRegistry openApiRegistry,
            NamingStrategy namingStrategy,
            InputSchemaComposer inputSchemaComposer,
            InputExampleComposer inputExampleComposer,
            ToolHandler toolHandler,
            OpenApiMapperFactory openApiMapperFactory,
            ToolAnnotationResolver toolAnnotationResolver,
            OpenApiMcpProperties properties) {
        this(
                openApiRegistry,
                namingStrategy,
                inputSchemaComposer,
                inputExampleComposer,
                toolHandler,
                openApiMapperFactory,
                toolAnnotationResolver,
                properties,
                null);
    }

    /**
     * Creates a registry that additionally cross-checks {@code x-mcp-app} links against the app resources of the
     * given {@link ResourceRegistry}. The cross-check only produces warnings: app resources may also be registered
     * by application code, outside of the OpenAPI specification.
     */
    public ToolRegistry(
            OpenApiRegistry openApiRegistry,
            NamingStrategy namingStrategy,
            InputSchemaComposer inputSchemaComposer,
            InputExampleComposer inputExampleComposer,
            ToolHandler toolHandler,
            OpenApiMapperFactory openApiMapperFactory,
            ToolAnnotationResolver toolAnnotationResolver,
            OpenApiMcpProperties properties,
            @Nullable ResourceRegistry resourceRegistry) {
        this(
                openApiRegistry,
                namingStrategy,
                inputSchemaComposer,
                inputExampleComposer,
                toolHandler,
                openApiMapperFactory,
                toolAnnotationResolver,
                properties,
                resourceRegistry,
                false,
                null);
    }

    /**
     * Creates a registry that resolves and declares the per-operation {@code _meta.securitySchemes}
     * advertisement via the given {@link ToolSecuritySchemeResolver}.
     */
    public ToolRegistry(
            OpenApiRegistry openApiRegistry,
            NamingStrategy namingStrategy,
            InputSchemaComposer inputSchemaComposer,
            InputExampleComposer inputExampleComposer,
            ToolHandler toolHandler,
            OpenApiMapperFactory openApiMapperFactory,
            ToolAnnotationResolver toolAnnotationResolver,
            OpenApiMcpProperties properties,
            @Nullable ResourceRegistry resourceRegistry,
            boolean declareSecuritySchemes,
            @Nullable ToolSecuritySchemeResolver securitySchemeResolver) {
        if (declareSecuritySchemes && securitySchemeResolver == null) {
            throw new IllegalArgumentException(
                    "A tool security scheme resolver is required when security schemes are declared");
        }
        this.openApiRegistry = openApiRegistry;
        this.namingStrategy = namingStrategy;
        this.inputSchemaComposer = inputSchemaComposer;
        this.inputExampleComposer = inputExampleComposer;
        this.toolHandler = toolHandler;
        this.openApiMapperFactory = openApiMapperFactory;
        this.toolAnnotationResolver = toolAnnotationResolver;
        this.properties = properties;
        this.resourceRegistry = resourceRegistry;
        this.declareSecuritySchemes = declareSecuritySchemes;
        this.securitySchemeResolver = securitySchemeResolver;
    }

    /**
     * Retrieves all available MCP tool specifications from the OpenAPI specification.
     * <p>
     * This method processes the OpenAPI specification and converts each operation
     * into an MCP tool specification. The process includes:
     * <ol>
     *   <li>Loading the OpenAPI specification from the registry</li>
     *   <li>Iterating through all paths and their operations</li>
     *   <li>Generating tool names using the configured naming strategy</li>
     *   <li>Resolving JSON schemas for input parameters</li>
     *   <li>Creating executable tool specifications</li>
     * </ol>
     *
     * Operations marked as resources, and {@code GET} operations used as the {@code resolve.path} of a prompt,
     * are not tools: they are exposed as resources or prompts only.
     *
     * @return a list of registered tools, one for each OpenAPI operation that is not a resource or a prompt endpoint
     * @throws ToolRegistrationException if a tool name cannot be determined for any operation or JSON schema resolution fails critically
     */
    public List<RegisteredTool> getTools() {
        var openApi = openApiRegistry.openApi();
        if (openApi.getPaths() == null || openApi.getPaths().isEmpty()) {
            return List.of();
        }
        var appLinkedTools = new LinkedHashMap<String, AppToolExtension>();
        var promptPaths = PromptEndpoints.relativeResolvePaths(openApi);
        var registeredTools = openApi.getPaths().entrySet().stream()
                .flatMap(pathEntry -> pathEntry.getValue().readOperationsMap().entrySet().stream()
                        .map(operationEntry -> new FullOperation(
                                pathEntry.getKey(), operationEntry.getKey(), operationEntry.getValue(), openApi)))
                .filter(fullOperation -> !Spec.isResourceOperation(fullOperation.operation()))
                .filter(fullOperation -> !isPromptOperation(fullOperation, promptPaths))
                .map(fullOperation -> {
                    var toolName = determineToolName(fullOperation);
                    var appToolExtension = parseAppToolExtension(fullOperation);

                    var toolBuilder = McpSchema.Tool.builder()
                            .name(toolName)
                            .title(resolveTitle(fullOperation, toolName))
                            .description(buildDescription(fullOperation))
                            .inputSchema(resolveJsonSchema(fullOperation))
                            .annotations(toolAnnotationResolver.resolve(fullOperation, toolName));
                    if (appToolExtension != null) {
                        appLinkedTools.put(toolName, appToolExtension);
                    }
                    var meta = composeToolMeta(appToolExtension, fullOperation);
                    if (!meta.isEmpty()) {
                        toolBuilder.meta(meta);
                    }
                    var tool = toolBuilder.build();

                    // Decided once here, so that the structuredContent shape of a tool is fixed at registration
                    // time and predictable for MCP Apps UI authors.
                    var declaredSchemaKind = appToolExtension == null
                            ? null
                            : AppStructuredContent.declaredSchemaKind(fullOperation.operation());

                    return new RegisteredTool(
                            tool,
                            (callToolRequest, context) -> {
                                var decomposedArguments =
                                        inputSchemaComposer.decompose(callToolRequest, fullOperation.operation());
                                return toolHandler.handleToolCall(
                                        fullOperation, decomposedArguments, context, declaredSchemaKind);
                            },
                            fullOperation);
                })
                .toList();
        warnAboutUnknownAppResourceUris(appLinkedTools);
        this.registeredToolsCache = List.copyOf(registeredTools);
        return registeredTools;
    }

    private boolean isPromptOperation(FullOperation fullOperation, Set<String> promptPaths) {
        return fullOperation.method() == PathItem.HttpMethod.GET && promptPaths.contains(fullOperation.path());
    }

    /**
     * Merges the MCP Apps keys with the per-operation {@code securitySchemes} advertisement. The tool builder
     * replaces rather than merges metadata, so all producers go through this single composition.
     */
    private Map<String, Object> composeToolMeta(
            @Nullable AppToolExtension appToolExtension, FullOperation fullOperation) {
        Map<String, Object> meta = appToolExtension != null
                ? new LinkedHashMap<>(AppMeta.toolMeta(appToolExtension))
                : new LinkedHashMap<>();
        if (declareSecuritySchemes && securitySchemeResolver != null) {
            securitySchemeResolver
                    .resolve(fullOperation.openApi(), fullOperation.operation())
                    .ifPresent(schemes -> meta.put(
                            SECURITY_SCHEMES_META_KEY,
                            schemes.stream().map(ToolSecurityScheme::toWire).toList()));
        }
        return meta;
    }

    private @Nullable AppToolExtension parseAppToolExtension(FullOperation fullOperation) {
        var extensions = fullOperation.operation().getExtensions();
        if (extensions == null || extensions.get(Spec.MCP_APP_EXTENSION) == null) {
            return null;
        }

        try {
            return jsonSchemaMapper.convertValue(extensions.get(Spec.MCP_APP_EXTENSION), AppToolExtension.class);
        } catch (JacksonException exception) {
            throw ToolRegistrationException.becauseInvalidAppToolExtension(fullOperation, exception);
        }
    }

    private void warnAboutUnknownAppResourceUris(Map<String, AppToolExtension> appLinkedTools) {
        if (resourceRegistry == null || appLinkedTools.isEmpty()) {
            return;
        }

        resourceRegistry.getResources();
        var knownUris = resourceRegistry.getRegisteredAppResourceUris();
        appLinkedTools.forEach((toolName, extension) -> {
            if (!knownUris.contains(extension.resourceUri())) {
                LOGGER.warn(
                        "Tool '{}' is linked to MCP app resource '{}', which is not among the app resources"
                                + " registered from the OpenAPI spec. Unless application code registers it,"
                                + " MCP Apps-capable hosts will not find the UI resource.",
                        toolName,
                        extension.resourceUri());
            }
        });
    }

    private String determineToolName(FullOperation operation) {
        try {
            return namingStrategy.name(operation);
        } catch (RuntimeException exception) {
            throw ToolRegistrationException.becauseNameCannotBeDetermined(operation, exception);
        }
    }

    /**
     * Resolves the title for a tool with fallback logic.
     * <p>
     * If the operation has a non-blank summary, it will be used as the title.
     * Otherwise, the tool name will be used as a fallback.
     *
     * @param fullOperation the OpenAPI operation
     * @param toolName      the name of the tool (used as fallback)
     * @return the resolved title
     */
    private String resolveTitle(FullOperation fullOperation, String toolName) {
        var summary = fullOperation.operation().getSummary();
        if (summary != null && !summary.isBlank()) {
            return summary;
        }
        return toolName;
    }

    /**
     * Resolves the JSON schema for an OpenAPI operation's input parameters.
     * <p>
     * This method creates a JSON schema representation of the operation's parameters
     * that can be used by MCP clients to understand the expected input format.
     * The schema is generated based on the OpenAPI specification version.
     *
     * @param fullOperation the OpenAPI operation to create a schema for
     * @return a map representing the input JSON schema, or an empty object schema if resolution fails
     */
    private Map<String, Object> resolveJsonSchema(FullOperation fullOperation) {
        var composedSchema = inputSchemaComposer.compose(fullOperation);
        if (composedSchema == null) {
            // Due to the way how the underlying framework works, we need to explicitly provide an empty object schema
            return Map.of("type", "object", "properties", Map.of());
        }

        try {
            var stringSchemaRepresentation =
                    openApiMapperFactory.mapper(fullOperation.openApi()).writeValueAsString(composedSchema);
            LOGGER.debug(
                    "Resolved JSON schema for operation {}: {}",
                    fullOperation.operation().getOperationId(),
                    stringSchemaRepresentation);
            // Deserialized into a Map rather than McpSchema.JsonSchema: that record narrows fields like
            // `type` to String and `additionalProperties` to Boolean, which cannot represent valid
            // OpenAPI 3.1 / JSON Schema constructs such as `"type": ["object", "null"]` or a schema-valued
            // `additionalProperties`.
            return jsonSchemaMapper.readValue(stringSchemaRepresentation, JSON_SCHEMA_MAP_TYPE);
            // TODO: catch only JacksonException once swagger-core migrates to Jackson 3
        } catch (JacksonException | JsonProcessingException exception) {
            LOGGER.error(
                    "Failed to resolve JSON schema for operation: {}",
                    fullOperation.operation().getOperationId(),
                    exception);
            throw ToolRegistrationException.becauseOfJsonSchemaProcessingError(
                    fullOperation.operation().getOperationId(), exception);
        }
    }

    /**
     * Builds the description for a tool, optionally prepending the summary as a markdown title
     * and appending request examples as a JSON code block.
     * <p>
     * If the {@code prependSummaryToDescription} property is enabled, both summary and description exist,
     * the summary will be prepended to the description as a markdown H1 heading in the format:
     * {@code # {summary}\n\n{description}}
     * <p>
     * If request examples exist in the OpenAPI spec (as determined by the configured
     * {@code examplesMode}), they are appended as a Markdown JSON code block.
     * <p>
     * If only one of summary/description exists, returns whichever is present.
     *
     * @param fullOperation the OpenAPI operation
     * @return the constructed description, or null if neither description, summary, nor examples exist
     */
    private String buildDescription(FullOperation fullOperation) {
        var summary = fullOperation.operation().getSummary();
        var description = fullOperation.operation().getDescription();

        var hasSummary = summary != null && !summary.isBlank();
        var hasDescription = description != null && !description.isBlank();

        String baseDescription = null;

        // If both exist and feature is enabled, prepend summary as markdown H1 title
        if (hasSummary && hasDescription && properties.tools().prependSummaryToDescription()) {
            baseDescription = new StringBuilder("# ")
                    .append(summary)
                    .append("\n\n")
                    .append(description)
                    .toString();
        } else if (hasDescription) {
            baseDescription = description;
        } else if (hasSummary) {
            baseDescription = summary;
        }

        // Append examples if feature is enabled
        var exampleBlock = buildExampleBlock(fullOperation);
        if (exampleBlock != null) {
            return baseDescription != null
                    ? new StringBuilder(baseDescription)
                            .append("\n\n")
                            .append(exampleBlock)
                            .toString()
                    : exampleBlock;
        }

        return baseDescription;
    }

    /**
     * Builds a Markdown block from the composed examples for the given operation.
     * <p>
     * A single unnamed example is rendered as:
     * <pre>
     * ## Example
     *
     * ```json
     * { ... }
     * ```
     * </pre>
     * Multiple examples, or a single example that carries a title, are each rendered as:
     * <pre>
     * ### {title}
     *
     * {description}
     *
     * ```json
     * { ... }
     * ```
     * </pre>
     * where the description paragraph is omitted when absent.
     *
     * @param fullOperation the OpenAPI operation
     * @return a Markdown block string, or null if no examples found or serialization fails
     */
    private String buildExampleBlock(FullOperation fullOperation) {
        var examples = inputExampleComposer.composeExamples(fullOperation);
        if (examples.isEmpty()) {
            return null;
        }

        var prettyPrintMapper =
                openApiMapperFactory.mapper(fullOperation.openApi()).copy().enable(SerializationFeature.INDENT_OUTPUT);

        try {
            if (examples.size() == 1 && examples.getFirst().title() == null) {
                var example = examples.getFirst();
                var json = prettyPrintMapper.writeValueAsString(example.value());
                var sb = new StringBuilder("## Example");
                if (example.description() != null) {
                    sb.append("\n\n").append(example.description());
                }
                sb.append("\n\n```json\n").append(json).append("\n```");
                return sb.toString();
            }

            var sb = new StringBuilder("## Examples");
            for (ComposedExample composedExample : examples) {
                sb.append("\n\n");
                var title = composedExample.title();
                sb.append("### ").append(title != null ? title : "Example");
                if (composedExample.description() != null) {
                    sb.append("\n\n").append(composedExample.description());
                }
                var json = prettyPrintMapper.writeValueAsString(composedExample.value());
                sb.append("\n\n```json\n").append(json).append("\n```");
            }
            return sb.toString();
            // TODO: catch only JacksonException once swagger-core migrates to Jackson 3
        } catch (JacksonException | JsonProcessingException exception) {
            LOGGER.warn(
                    "Failed to serialize example for operation '{}': {},\n "
                            + "will leave the examples section of tool description blank",
                    fullOperation.operation().getOperationId(),
                    exception.getMessage());
            return null;
        }
    }

    public List<RegisteredTool> getRegisteredToolsCache() {
        return registeredToolsCache;
    }
}
