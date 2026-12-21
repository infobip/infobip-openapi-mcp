package com.infobip.openapi.mcp.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration of the MCP 2026-07-28 protocol revision on servers that serve the earlier, {@code initialize}-based
 * revisions over HTTP.
 *
 * @param enabled Whether a server whose {@code spring.ai.mcp.server.protocol} is {@code STREAMABLE} or
 *                {@code STATELESS} also serves the MCP 2026-07-28 revision on the same endpoint. Requests whose
 *                {@code MCP-Protocol-Version} header names a 2026-07-28 or later revision are served by the
 *                2026-07-28 server; all other requests, including every {@code initialize} handshake, keep being
 *                served as before. Default is true.
 */
@ConfigurationProperties(prefix = ModernProtocolProperties.PREFIX)
public record ModernProtocolProperties(Boolean enabled) {

    public static final String PREFIX = OpenApiMcpProperties.PREFIX + ".modern-protocol";
    public static final boolean DEFAULT_ENABLED = true;

    /**
     * Constructor with defaults for optional properties.
     */
    public ModernProtocolProperties {
        if (enabled == null) {
            enabled = DEFAULT_ENABLED;
        }
    }
}
