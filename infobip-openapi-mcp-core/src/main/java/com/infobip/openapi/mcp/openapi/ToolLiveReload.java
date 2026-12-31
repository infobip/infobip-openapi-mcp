package com.infobip.openapi.mcp.openapi;

import com.infobip.openapi.mcp.auth.scope.ScopeDiscoveryService;
import com.infobip.openapi.mcp.config.OpenApiMcpProperties;
import com.infobip.openapi.mcp.infrastructure.metrics.MetricService;
import com.infobip.openapi.mcp.openapi.tool.RegisteredTool;
import com.infobip.openapi.mcp.openapi.tool.ToolRegistry;
import com.infobip.openapi.mcp.prompt.PromptRegistry;
import com.infobip.openapi.mcp.prompt.PromptSpecBuilder;
import com.infobip.openapi.mcp.prompt.RegisteredPrompt;
import com.infobip.openapi.mcp.resource.RegisteredResource;
import com.infobip.openapi.mcp.resource.ResourceRegistry;
import com.infobip.openapi.mcp.resource.ResourceSpecBuilder;
import com.infobip.openapi.mcp.util.ToolSpecBuilder;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.McpSyncServer;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Handles automatic reloading of the OpenAPI specification at runtime.
 *
 * <p>This component periodically fetches the OpenAPI specification and synchronizes MCP tools,
 * prompts and resources with any detected changes. It is designed to support zero-downtime updates
 * in distributed deployments where multiple server instances need to converge on the same
 * specification.
 *
 * <h2>Scheduling</h2>
 * <p>The reload job is triggered by a cron expression (default: every 10 minutes). The job runs
 * directly on Spring's task scheduler thread and blocks the thread during execution. If the
 * application has other scheduled tasks, consider configuring a larger scheduler thread pool.
 *
 * <h2>Retry Mechanism</h2>
 * <p>To handle eventual consistency scenarios (e.g., multiple deployments converging on the same
 * specification version), each scheduled execution attempts up to {@code maxRetries} reloads.
 * The retry loop terminates early on the first successful reload, whether or not tools changed.
 * Retries only occur when the reload fails (e.g., due to network errors), using exponential
 * backoff between attempts.
 *
 * <h2>Change Detection</h2>
 * <p>Changes are detected by comparing the OpenAPI specification version string. When a version
 * change is found, the framework compares the current tool, prompt and resource sets with the new
 * specification:
 * <ul>
 *   <li>Tools no longer present in the specification are removed</li>
 *   <li>New tools are added</li>
 *   <li>Modified tools (changed name, description, or schema) are replaced</li>
 * </ul>
 *
 * <p>Prompts and resources are diffed the same way, keyed by prompt name and resource URI
 * respectively. Because a resource may change between a static resource and a resource template
 * (for example when a query parameter is added to the operation), each kind is diffed separately
 * so that such a change is applied as a removal from one collection and an addition to the other.
 *
 * <h2>Scope Reloading</h2>
 * <p>When tools are updated and a {@link ScopeDiscoveryService} is available, OAuth scopes are
 * rediscovered from the updated specification.
 *
 * <h2>Client Notification</h2>
 * <p>After tools are updated, connected MCP clients are notified via
 * {@link McpSyncServer#notifyToolsListChanged()} for stateful servers, and correspondingly via
 * {@link McpSyncServer#notifyPromptsListChanged()} and
 * {@link McpSyncServer#notifyResourcesListChanged()} when prompts or resources change. Stateless
 * servers do not maintain client connections, so no notification is needed.
 *
 * <h2>SDK Limitations</h2>
 * <p>Due to constraints in the MCP SDK (as of Spring AI 1.1.0), tools cannot be updated in batch.
 * Each tool addition or removal triggers a separate operation on the server. This may result in
 * multiple tool change notifications.
 *
 * <h2>Concurrency</h2>
 * <p>Only one refresh operation can run at a time. If a scheduled execution triggers while a
 * previous refresh is still in progress, the new execution is skipped.
 *
 * @see OpenApiMcpProperties.LiveReload
 * @see OpenApiRegistry
 * @see ToolRegistry
 */
public class ToolLiveReload {

    private static final Logger LOGGER = LoggerFactory.getLogger(ToolLiveReload.class);

    private enum Status {
        SUCCESS_TOOLS_UPDATED("success_tools_updated"),
        SUCCESS_NO_CHANGE("success_no_change"),
        FAILURE("failure");

        private final String value;

        Status(String value) {
            this.value = value;
        }

        public String getValue() {
            return value;
        }
    }

    private final Optional<McpSyncServer> mcpSyncServer;
    private final Optional<McpStatelessSyncServer> mcpStatelessSyncServer;
    private final Optional<ModernServerRegistrar> modernServerRegistrar;
    private final Optional<ScopeDiscoveryService> scopeDiscoveryService;
    private final OpenApiRegistry openApiRegistry;
    private final ToolRegistry toolRegistry;
    private final ToolSpecBuilder toolSpecBuilder;
    private final PromptRegistry promptRegistry;
    private final PromptSpecBuilder promptSpecBuilder;
    private final ResourceRegistry resourceRegistry;
    private final ResourceSpecBuilder resourceSpecBuilder;
    private final OpenApiMcpProperties.LiveReload liveReloadConfig;
    private final MetricService metricService;
    private final McpServerMetaData mcpServerMetaData;

    private final AtomicBoolean refreshInProgress = new AtomicBoolean(false);

    public ToolLiveReload(
            Optional<McpSyncServer> mcpSyncServer,
            Optional<McpStatelessSyncServer> mcpStatelessSyncServer,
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
        this(
                mcpSyncServer,
                mcpStatelessSyncServer,
                Optional.empty(),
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
     * @param modernServerRegistrar applies the changes to the server of the MCP 2026-07-28 protocol, present
     *                              when that server serves MCP
     */
    public ToolLiveReload(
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
        this.mcpSyncServer = mcpSyncServer;
        this.mcpStatelessSyncServer = mcpStatelessSyncServer;
        this.modernServerRegistrar = modernServerRegistrar;
        this.scopeDiscoveryService = scopeDiscoveryService;
        this.openApiRegistry = openApiRegistry;
        this.toolRegistry = toolRegistry;
        this.toolSpecBuilder = toolSpecBuilder;
        this.promptRegistry = promptRegistry;
        this.promptSpecBuilder = promptSpecBuilder;
        this.resourceRegistry = resourceRegistry;
        this.resourceSpecBuilder = resourceSpecBuilder;
        this.liveReloadConfig = properties.liveReload();
        this.metricService = metricService;
        this.mcpServerMetaData = mcpServerMetaData;
    }

    @Scheduled(cron = "${infobip.openapi.mcp.live-reload.cron-expression:0 */10 * * * *}")
    public void reloadOnSchedule() throws InterruptedException {
        if (!refreshInProgress.compareAndSet(false, true)) {
            LOGGER.info("OpenAPI refresh already in progress, skipping this execution.");
            return;
        }

        var timer = metricService.startLiveReloadTimer();
        var status = Status.FAILURE;

        try {
            LOGGER.info("Refreshing OpenAPI on schedule.");

            var currentOpenApiVersion = openApiRegistry.openApi().getInfo().getVersion();
            var currentTools = toolRegistry.getRegisteredToolsCache();
            var currentPrompts = promptRegistry.getRegisteredPromptsCache();
            var currentResources = resourceRegistry.getRegisteredResourcesCache();

            var maxRetries = liveReloadConfig.maxRetries();
            for (int attempt = 1; attempt <= maxRetries; attempt++) {
                try {
                    var changed = reload(currentOpenApiVersion, currentTools, currentPrompts, currentResources);
                    status = changed ? Status.SUCCESS_TOOLS_UPDATED : Status.SUCCESS_NO_CHANGE;
                    break;
                } catch (Exception e) {
                    LOGGER.error("Error refreshing OpenAPI (attempt {}/{}): {}", attempt, maxRetries, e.getMessage());
                    if (attempt < maxRetries) {
                        try {
                            // This sleep causes thread blocking, consider configuring a larger scheduler thread pool.
                            var backoff = (long) Math.pow(2, attempt - 1);
                            TimeUnit.SECONDS.sleep(backoff);
                        } catch (InterruptedException ex) {
                            LOGGER.warn("Interrupted while waiting for next OpenAPI refresh attempt.");
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
            }

            if (status == Status.FAILURE) {
                LOGGER.warn("OpenAPI refresh failed after {} attempts.", maxRetries);
            } else {
                LOGGER.info("OpenAPI refreshed successfully.");
            }
        } finally {
            metricService.recordLiveReloadExecution(status.getValue());
            timer.record(status.getValue());
            refreshInProgress.set(false);
        }
    }

    /**
     * Refreshes the OpenAPI specification and updates tools, prompts and resources if needed.
     *
     * @param currentOpenApiVersion the current OpenAPI version
     * @param currentTools          the current list of registered tools
     * @param currentPrompts        the current list of registered prompts
     * @param currentResources      the current list of registered resources
     * @return true if tools, prompts or resources were updated, false if no changes detected
     */
    public boolean reload(
            String currentOpenApiVersion,
            List<RegisteredTool> currentTools,
            List<RegisteredPrompt> currentPrompts,
            List<RegisteredResource> currentResources) {
        openApiRegistry.reload();
        var newOpenApiVersion = openApiRegistry.openApi().getInfo().getVersion();
        if (currentOpenApiVersion.equals(newOpenApiVersion)) {
            return false;
        }

        // Reload metadata
        mcpServerMetaData.reload();

        // Reload scopes - always discover as tools can stay the same but the scopes can change
        scopeDiscoveryService.ifPresent(ScopeDiscoveryService::discover);

        // Compute diffs before applying any changes so that a failure during diff computation
        // leaves the server in a consistent state (either both are applied or neither is).
        var toolDiff = computeToolDiff(currentTools);
        var promptDiff = computePromptDiff(currentPrompts);
        var resourceDiff = computeResourceDiff(currentResources);

        var toolsUpdated = applyToolDiff(toolDiff);
        var promptsUpdated = applyPromptDiff(promptDiff);
        var resourcesUpdated = applyResourceDiff(resourceDiff);

        return toolsUpdated || promptsUpdated || resourcesUpdated;
    }

    private record ToolDiff(
            List<RegisteredTool> addedOrChanged,
            List<RegisteredTool> deleted,
            Map<String, RegisteredTool> currentToolMap) {}

    private record PromptDiff(
            List<RegisteredPrompt> addedOrChanged,
            List<RegisteredPrompt> deleted,
            Map<String, RegisteredPrompt> currentPromptMap) {}

    private record ResourceDiff(
            List<RegisteredResource> addedOrChanged,
            List<RegisteredResource> deleted,
            Map<String, RegisteredResource> currentResourceMap) {

        boolean isEmpty() {
            return addedOrChanged.isEmpty() && deleted.isEmpty();
        }
    }

    private record ResourceDiffs(ResourceDiff staticResources, ResourceDiff templates) {}

    private ToolDiff computeToolDiff(List<RegisteredTool> currentTools) {
        var registeredTools = toolRegistry.getTools();
        var registeredToolMap = getToolMap(registeredTools);
        var currentToolMap = getToolMap(currentTools);
        var deleted = findDeletedTools(currentToolMap, registeredToolMap);
        var addedOrChanged = findAddedOrChangedTools(currentToolMap, registeredTools);
        return new ToolDiff(addedOrChanged, deleted, currentToolMap);
    }

    private PromptDiff computePromptDiff(List<RegisteredPrompt> currentPrompts) {
        var currentPromptMap = getPromptMap(currentPrompts);
        var newPrompts = promptRegistry.getPrompts();
        var newPromptMap = getPromptMap(newPrompts);
        var deleted = currentPrompts.stream()
                .filter(p -> !newPromptMap.containsKey(p.prompt().name()))
                .toList();
        var addedOrChanged = newPrompts.stream()
                .filter(p -> {
                    var existing = currentPromptMap.get(p.prompt().name());
                    return existing == null || !existing.prompt().equals(p.prompt());
                })
                .toList();
        return new PromptDiff(addedOrChanged, deleted, currentPromptMap);
    }

    /**
     * Computes the resource diff, keeping static resources and resource templates apart. An operation that
     * changes from one kind to the other therefore shows up as a deletion in one diff and an addition in the
     * other, which is exactly how the MCP server has to be updated.
     */
    private ResourceDiffs computeResourceDiff(List<RegisteredResource> currentResources) {
        var newResources = resourceRegistry.getResources();
        return new ResourceDiffs(
                computeResourceDiffOfKind(currentResources, newResources, false),
                computeResourceDiffOfKind(currentResources, newResources, true));
    }

    private ResourceDiff computeResourceDiffOfKind(
            List<RegisteredResource> currentResources, List<RegisteredResource> newResources, boolean template) {
        var currentResourceMap = getResourceMap(currentResources, template);
        var newResourceMap = getResourceMap(newResources, template);
        var deleted = currentResourceMap.values().stream()
                .filter(resource -> !newResourceMap.containsKey(resource.uri()))
                .toList();
        var addedOrChanged = newResourceMap.values().stream()
                .filter(resource -> {
                    var existing = currentResourceMap.get(resource.uri());
                    return existing == null || !isSameDefinition(existing, resource);
                })
                .toList();
        return new ResourceDiff(addedOrChanged, deleted, currentResourceMap);
    }

    private boolean isSameDefinition(RegisteredResource left, RegisteredResource right) {
        return left.isTemplate()
                ? left.resourceTemplate().equals(right.resourceTemplate())
                : left.resource().equals(right.resource());
    }

    private boolean applyResourceDiff(ResourceDiffs diffs) {
        if (diffs.staticResources().isEmpty() && diffs.templates().isEmpty()) {
            return false;
        }
        mcpSyncServer.ifPresent(ignored -> registerStatefulResources(diffs));
        mcpStatelessSyncServer.ifPresent(ignored -> registerStatelessResources(diffs));
        modernServerRegistrar.ifPresent(registrar -> {
            diffs.staticResources().deleted().forEach(resource -> {
                logResourceDeletion(resource);
                registrar.removeResource(resource);
            });
            diffs.templates().deleted().forEach(resource -> {
                logResourceDeletion(resource);
                registrar.removeResource(resource);
            });
            diffs.staticResources().addedOrChanged().forEach(resource -> {
                logResourceAdditionOrChange(resource, diffs.staticResources().currentResourceMap());
                registrar.putResource(resource);
            });
            diffs.templates().addedOrChanged().forEach(resource -> {
                logResourceAdditionOrChange(resource, diffs.templates().currentResourceMap());
                registrar.putResource(resource);
            });
        });
        mcpSyncServer.ifPresent(McpSyncServer::notifyResourcesListChanged);
        return true;
    }

    private void registerStatefulResources(ResourceDiffs diffs) {
        var server = mcpSyncServer.get();
        diffs.staticResources().deleted().forEach(resource -> {
            logResourceDeletion(resource);
            server.removeResource(resource.uri());
        });
        diffs.templates().deleted().forEach(resource -> {
            logResourceDeletion(resource);
            server.removeResourceTemplate(resource.uri());
        });
        diffs.staticResources().addedOrChanged().forEach(resource -> {
            logResourceAdditionOrChange(resource, diffs.staticResources().currentResourceMap());
            server.addResource(resourceSpecBuilder.buildSyncResourceSpecification(resource));
        });
        diffs.templates().addedOrChanged().forEach(resource -> {
            logResourceAdditionOrChange(resource, diffs.templates().currentResourceMap());
            server.addResourceTemplate(resourceSpecBuilder.buildSyncResourceTemplateSpecification(resource));
        });
    }

    private void registerStatelessResources(ResourceDiffs diffs) {
        var server = mcpStatelessSyncServer.get();
        diffs.staticResources().deleted().forEach(resource -> {
            logResourceDeletion(resource);
            server.removeResource(resource.uri());
        });
        diffs.templates().deleted().forEach(resource -> {
            logResourceDeletion(resource);
            server.removeResourceTemplate(resource.uri());
        });
        diffs.staticResources().addedOrChanged().forEach(resource -> {
            logResourceAdditionOrChange(resource, diffs.staticResources().currentResourceMap());
            server.addResource(resourceSpecBuilder.buildSyncStatelessResourceSpecification(resource));
        });
        diffs.templates().addedOrChanged().forEach(resource -> {
            logResourceAdditionOrChange(resource, diffs.templates().currentResourceMap());
            server.addResourceTemplate(resourceSpecBuilder.buildSyncStatelessResourceTemplateSpecification(resource));
        });
    }

    private void logResourceDeletion(RegisteredResource resource) {
        LOGGER.info("Removing resource {} ({}) from MCP server.", resource.name(), resource.uri());
    }

    private void logResourceAdditionOrChange(
            RegisteredResource resource, Map<String, RegisteredResource> currentResourceMap) {
        var action = currentResourceMap.containsKey(resource.uri()) ? "Updating" : "Adding";
        LOGGER.info("{} resource {} ({}) in MCP server.", action, resource.name(), resource.uri());
    }

    private Map<String, RegisteredResource> getResourceMap(List<RegisteredResource> resources, boolean template) {
        return resources.stream()
                .filter(resource -> resource.isTemplate() == template)
                .collect(Collectors.toMap(RegisteredResource::uri, Function.identity(), (first, second) -> first));
    }

    private boolean applyToolDiff(ToolDiff diff) {
        if (diff.addedOrChanged().isEmpty() && diff.deleted().isEmpty()) {
            return false;
        }
        mcpSyncServer.ifPresent(
                ignored -> registerStatefulTools(diff.addedOrChanged(), diff.deleted(), diff.currentToolMap()));
        mcpStatelessSyncServer.ifPresent(
                ignored -> registerStatelessTools(diff.addedOrChanged(), diff.deleted(), diff.currentToolMap()));
        modernServerRegistrar.ifPresent(registrar -> {
            diff.deleted().forEach(deletedTool -> {
                logToolDeletion(deletedTool);
                registrar.removeTool(deletedTool);
            });
            diff.addedOrChanged().forEach(changedTool -> {
                logToolAdditionOrChange(changedTool, diff.currentToolMap());
                registrar.putTool(changedTool);
            });
        });
        return true;
    }

    private boolean applyPromptDiff(PromptDiff diff) {
        if (diff.addedOrChanged().isEmpty() && diff.deleted().isEmpty()) {
            return false;
        }
        mcpSyncServer.ifPresent(
                ignored -> registerStatefulPrompts(diff.addedOrChanged(), diff.deleted(), diff.currentPromptMap()));
        mcpStatelessSyncServer.ifPresent(
                ignored -> registerStatelessPrompts(diff.addedOrChanged(), diff.deleted(), diff.currentPromptMap()));
        modernServerRegistrar.ifPresent(registrar -> {
            diff.deleted().forEach(p -> {
                LOGGER.info("Removing prompt {} from MCP server.", p.prompt().name());
                registrar.removePrompt(p);
            });
            diff.addedOrChanged().forEach(p -> {
                var action = diff.currentPromptMap().containsKey(p.prompt().name()) ? "Updating" : "Adding";
                LOGGER.info("{} prompt {} in MCP server.", action, p.prompt().name());
                registrar.putPrompt(p);
            });
        });
        mcpSyncServer.ifPresent(McpSyncServer::notifyPromptsListChanged);
        return true;
    }

    private List<RegisteredTool> findDeletedTools(
            Map<String, RegisteredTool> currentToolMap, Map<String, RegisteredTool> registeredToolMap) {
        return currentToolMap.values().stream()
                .filter(currentTool ->
                        !registeredToolMap.containsKey(currentTool.tool().name()))
                .toList();
    }

    private List<RegisteredTool> findAddedOrChangedTools(
            Map<String, RegisteredTool> currentToolMap, List<RegisteredTool> registeredTools) {
        return registeredTools.stream()
                .filter(regTool -> {
                    var registeredTool = regTool.tool();
                    var registeredToolName = registeredTool.name();

                    if (!currentToolMap.containsKey(registeredToolName)) {
                        return true;
                    }

                    // Tools changed if they are different
                    var currentTool = currentToolMap.get(registeredToolName).tool();
                    return !currentTool.equals(registeredTool);
                })
                .toList();
    }

    private void registerStatefulTools(
            List<RegisteredTool> addedOrChangedTools,
            List<RegisteredTool> deletedTools,
            Map<String, RegisteredTool> currentToolMap) {
        var server = mcpSyncServer.get();
        deletedTools.forEach(deletedTool -> {
            logToolDeletion(deletedTool);
            server.removeTool(deletedTool.tool().name());
        });
        addedOrChangedTools.forEach(changedTool -> {
            logToolAdditionOrChange(changedTool, currentToolMap);
            server.addTool(toolSpecBuilder.buildSyncToolSpecification(changedTool));
        });
    }

    private void registerStatelessTools(
            List<RegisteredTool> addedOrChangedTools,
            List<RegisteredTool> deletedTools,
            Map<String, RegisteredTool> currentToolMap) {
        var server = mcpStatelessSyncServer.get();
        deletedTools.forEach(deletedTool -> {
            logToolDeletion(deletedTool);
            server.removeTool(deletedTool.tool().name());
        });
        addedOrChangedTools.forEach(changedTool -> {
            logToolAdditionOrChange(changedTool, currentToolMap);
            server.addTool(toolSpecBuilder.buildSyncStatelessToolSpecification(changedTool));
        });
    }

    private void registerStatefulPrompts(
            List<RegisteredPrompt> addedOrChanged,
            List<RegisteredPrompt> deleted,
            Map<String, RegisteredPrompt> currentPromptMap) {
        var server = mcpSyncServer.get();
        deleted.forEach(p -> {
            LOGGER.info("Removing prompt {} from MCP server.", p.prompt().name());
            server.removePrompt(p.prompt().name());
        });
        addedOrChanged.forEach(p -> {
            var action = currentPromptMap.containsKey(p.prompt().name()) ? "Updating" : "Adding";
            LOGGER.info("{} prompt {} in MCP server.", action, p.prompt().name());
            server.addPrompt(promptSpecBuilder.buildSyncPromptSpecification(p));
        });
    }

    private void registerStatelessPrompts(
            List<RegisteredPrompt> addedOrChanged,
            List<RegisteredPrompt> deleted,
            Map<String, RegisteredPrompt> currentPromptMap) {
        var server = mcpStatelessSyncServer.get();
        deleted.forEach(p -> {
            LOGGER.info("Removing prompt {} from MCP server.", p.prompt().name());
            server.removePrompt(p.prompt().name());
        });
        addedOrChanged.forEach(p -> {
            var action = currentPromptMap.containsKey(p.prompt().name()) ? "Updating" : "Adding";
            LOGGER.info("{} prompt {} in MCP server.", action, p.prompt().name());
            server.addPrompt(promptSpecBuilder.buildSyncStatelessPromptSpecification(p));
        });
    }

    private void logToolDeletion(RegisteredTool deletedTool) {
        LOGGER.info("Removing tool {} from MCP server.", deletedTool.tool().name());
    }

    private void logToolAdditionOrChange(RegisteredTool addedTool, Map<String, RegisteredTool> currentToolMap) {
        if (currentToolMap.containsKey(addedTool.tool().name())) {
            LOGGER.info("Updating tool {} in MCP server.", addedTool.tool().name());
        } else {
            LOGGER.info("Adding tool {} to MCP server.", addedTool.tool().name());
        }
    }

    private Map<String, RegisteredTool> getToolMap(List<RegisteredTool> tools) {
        return tools.stream().collect(Collectors.toMap(tool -> tool.tool().name(), Function.identity()));
    }

    private Map<String, RegisteredPrompt> getPromptMap(List<RegisteredPrompt> prompts) {
        return prompts.stream().collect(Collectors.toMap(p -> p.prompt().name(), Function.identity()));
    }
}
