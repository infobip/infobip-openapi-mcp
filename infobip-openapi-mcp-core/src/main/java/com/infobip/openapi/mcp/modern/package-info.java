/**
 * Serves tools, prompts and resources over the MCP 2026-07-28 protocol revision.
 * <p>
 * Spring AI and the MCP Java SDK call the 2026-07-28 revision, and later revisions that declare the
 * protocol version and client information on every request instead of in an {@code initialize}
 * handshake, the "modern" protocol. Its server has its own schema types
 * ({@code io.modelcontextprotocol.modern.McpSchema}), which serialize to the same JSON as the types
 * of the earlier revisions ({@code io.modelcontextprotocol.spec.McpSchema}).
 * <p>
 * The builders in this package adapt the tools, prompts and resources registered from the OpenAPI
 * specification to the modern server. Each request is converted to the earlier schema types and
 * run through the same filter chain as on the other protocols, so {@code ToolCallFilter},
 * {@code PromptCallFilter}, {@code ResourceCallFilter} and {@code ApiRequestEnricher}
 * implementations work unchanged, and the result is converted back.
 */
@NullMarked
package com.infobip.openapi.mcp.modern;

import org.jspecify.annotations.NullMarked;
