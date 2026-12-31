package com.infobip.openapi.mcp.openapi;

import com.infobip.openapi.mcp.openapi.tool.RegisteredTool;
import com.infobip.openapi.mcp.prompt.RegisteredPrompt;
import com.infobip.openapi.mcp.resource.RegisteredResource;
import org.jspecify.annotations.NullMarked;

/**
 * Adds, replaces and removes the tools, prompts and resources served over the MCP 2026-07-28 protocol, so
 * {@link ToolLiveReload} can apply a changed OpenAPI specification to that server. Each change notifies the
 * clients that listen for list changes.
 */
@NullMarked
public interface ModernServerRegistrar {

    /**
     * Adds the tool, or replaces the tool of the same name.
     */
    void putTool(RegisteredTool tool);

    void removeTool(RegisteredTool tool);

    /**
     * Adds the prompt, or replaces the prompt of the same name.
     */
    void putPrompt(RegisteredPrompt prompt);

    void removePrompt(RegisteredPrompt prompt);

    /**
     * Adds the resource or resource template, or replaces the one of the same URI or URI template.
     */
    void putResource(RegisteredResource resource);

    void removeResource(RegisteredResource resource);
}
