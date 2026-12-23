package com.infobip.openapi.mcp.util;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Optional;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerModernProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerSseProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.util.ForwardedHeaderUtils;
import org.springframework.web.util.UriComponentsBuilder;

// Spring AI deprecated the SSE transport properties for removal; the SSE protocol is supported, deprecated, until
// Spring AI removes it, and so is the SSE parameter of the constructors below.
@SuppressWarnings("removal")
public class XForwardedHostCalculator {

    private final @Nullable McpServerStreamableHttpProperties streamableProps;
    private final @Nullable McpServerSseProperties sseProps;
    private final @Nullable McpServerModernProperties modernProps;

    public XForwardedHostCalculator(
            Optional<McpServerStreamableHttpProperties> streamableProps, Optional<McpServerSseProperties> sseProps) {
        this(streamableProps, sseProps, Optional.empty());
    }

    /**
     * @param streamableProps the properties of the Streamable HTTP and Stateless HTTP transports, present when one
     *                        of them serves MCP
     * @param sseProps        the properties of the SSE transport, present when it serves MCP
     * @param modernProps     the properties of the MCP 2026-07-28 server, present when it serves MCP
     */
    public XForwardedHostCalculator(
            Optional<McpServerStreamableHttpProperties> streamableProps,
            Optional<McpServerSseProperties> sseProps,
            Optional<McpServerModernProperties> modernProps) {
        this.streamableProps = streamableProps.orElse(null);
        this.sseProps = sseProps.orElse(null);
        this.modernProps = modernProps.orElse(null);
    }

    public @NonNull UriComponentsBuilder hostWithRootPathBuilder(HttpServletRequest request) {
        var builder = hostBuilder(request);
        if (sseProps != null) {
            builder.path(sseProps.getSseEndpoint());
        } else if (streamableProps != null) {
            builder.path(streamableProps.getMcpEndpoint());
        } else if (modernProps != null) {
            builder.path(modernProps.getMcpEndpoint());
        }
        return builder;
    }

    public @NonNull UriComponentsBuilder hostBuilder(HttpServletRequest request) {
        var springReq = new ServletServerHttpRequest(request);
        var requestUri = springReq.getURI();
        try {
            var rootUrl = new URI(requestUri.getScheme(), requestUri.getAuthority(), null, null, null);
            return ForwardedHeaderUtils.adaptFromForwardedHeaders(rootUrl, springReq.getHeaders());
        } catch (URISyntaxException e) {
            throw new RuntimeException(e);
        }
    }
}
