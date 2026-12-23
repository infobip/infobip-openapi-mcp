package com.infobip.openapi.mcp.modern;

import com.infobip.openapi.mcp.openapi.ModernServerRegistrar;
import com.infobip.openapi.mcp.openapi.tool.RegisteredTool;
import com.infobip.openapi.mcp.prompt.RegisteredPrompt;
import com.infobip.openapi.mcp.resource.RegisteredResource;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.mcp.modern.InMemorySyncPromptRepository;
import org.springframework.ai.mcp.modern.InMemorySyncResourceRepository;
import org.springframework.ai.mcp.modern.InMemorySyncToolRepository;

/**
 * Applies changes to the in-memory repositories that Spring AI's MCP 2026-07-28 server serves tools, prompts
 * and resources from. The repositories refuse to add an entry whose name or URI is taken, so a changed entry is
 * removed before it is added again, and clients listening for list changes are notified of both.
 * <p>
 * A repository is absent when its capability is disabled, or when the application replaced it with a repository
 * of its own, which the application then keeps up to date. Changes to an absent repository are skipped.
 */
public class InMemoryModernServerRegistrar implements ModernServerRegistrar {

    private final @Nullable InMemorySyncToolRepository toolRepository;
    private final @Nullable InMemorySyncPromptRepository promptRepository;
    private final @Nullable InMemorySyncResourceRepository resourceRepository;
    private final ModernToolSpecBuilder toolSpecBuilder;
    private final ModernPromptSpecBuilder promptSpecBuilder;
    private final ModernResourceSpecBuilder resourceSpecBuilder;

    public InMemoryModernServerRegistrar(
            @Nullable InMemorySyncToolRepository toolRepository,
            @Nullable InMemorySyncPromptRepository promptRepository,
            @Nullable InMemorySyncResourceRepository resourceRepository,
            ModernToolSpecBuilder toolSpecBuilder,
            ModernPromptSpecBuilder promptSpecBuilder,
            ModernResourceSpecBuilder resourceSpecBuilder) {
        this.toolRepository = toolRepository;
        this.promptRepository = promptRepository;
        this.resourceRepository = resourceRepository;
        this.toolSpecBuilder = toolSpecBuilder;
        this.promptSpecBuilder = promptSpecBuilder;
        this.resourceSpecBuilder = resourceSpecBuilder;
    }

    @Override
    public void putTool(RegisteredTool tool) {
        if (toolRepository != null) {
            toolRepository.remove(tool.tool().name());
            toolRepository.add(toolSpecBuilder.buildSyncTool(tool));
        }
    }

    @Override
    public void removeTool(RegisteredTool tool) {
        if (toolRepository != null) {
            toolRepository.remove(tool.tool().name());
        }
    }

    @Override
    public void putPrompt(RegisteredPrompt prompt) {
        if (promptRepository != null) {
            promptRepository.remove(prompt.prompt().name());
            promptRepository.add(promptSpecBuilder.buildSyncPrompt(prompt));
        }
    }

    @Override
    public void removePrompt(RegisteredPrompt prompt) {
        if (promptRepository != null) {
            promptRepository.remove(prompt.prompt().name());
        }
    }

    @Override
    public void putResource(RegisteredResource resource) {
        if (resourceRepository == null) {
            return;
        }
        resourceRepository.remove(resource.uri());
        if (resource.isTemplate()) {
            resourceRepository.add(resourceSpecBuilder.buildSyncResourceTemplate(resource));
        } else {
            resourceRepository.add(resourceSpecBuilder.buildSyncResource(resource));
        }
    }

    @Override
    public void removeResource(RegisteredResource resource) {
        if (resourceRepository != null) {
            resourceRepository.remove(resource.uri());
        }
    }
}
