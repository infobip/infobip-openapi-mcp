package com.infobip.openapi.mcp.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = ModernProtocolProperties.PREFIX)
public record ModernProtocolProperties(Boolean enabled) {

    public static final String PREFIX = OpenApiMcpProperties.PREFIX + ".modern-protocol";
    public static final boolean DEFAULT_ENABLED = true;

    public ModernProtocolProperties {
        if (enabled == null) {
            enabled = DEFAULT_ENABLED;
        }
    }
}
