package com.infobip.openapi.mcp.autoconfiguration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * Logs a warning at startup when the MCP server uses the deprecated {@code SSE} protocol. The MCP specification
 * deprecated the HTTP+SSE transport in revision 2025-03-26, and Spring AI deprecated its support for removal in 2.0.
 * The framework keeps supporting it until Spring AI removes it.
 */
class SseProtocolDeprecationWarning implements SmartInitializingSingleton {

    static final String MESSAGE = "The SSE MCP server protocol ('" + McpServerProperties.CONFIG_PREFIX
            + ".protocol=SSE') is deprecated and will be removed when Spring AI removes it. Migrate to the"
            + " STREAMABLE or STATELESS protocol, which also serve clients of the MCP 2026-07-28 protocol revision.";

    private static final Logger LOGGER = LoggerFactory.getLogger(SseProtocolDeprecationWarning.class);

    @Override
    public void afterSingletonsInstantiated() {
        LOGGER.warn(MESSAGE);
    }
}
