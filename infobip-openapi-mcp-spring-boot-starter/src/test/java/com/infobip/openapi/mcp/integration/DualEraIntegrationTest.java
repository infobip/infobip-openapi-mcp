package com.infobip.openapi.mcp.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.BDDAssertions.then;
import static org.assertj.core.api.BDDAssertions.tuple;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.infobip.openapi.mcp.openapi.OpenApiTestBase;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.mcp.annotation.McpComplete;
import org.springframework.ai.mcp.annotation.McpPrompt;
import org.springframework.ai.mcp.annotation.McpResource;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * Serves clients of the earlier, {@code initialize}-based protocol revisions and clients of the MCP 2026-07-28
 * revision from the same Streamable HTTP endpoint.
 */
class DualEraIntegrationTest {

    @Nested
    @ActiveProfiles("integration")
    @TestPropertySource(properties = "spring.ai.mcp.server.protocol = streamable")
    class StreamableTest extends DualEraTestBase {

        /**
         * Streamable HTTP also serves the 2024-11-05 revision; the stateless protocol starts at 2025-03-26.
         */
        @Test
        void shouldNegotiateOldestEarlierRevision() throws Exception {
            // Given
            var givenInitializeRequest = """
                    {"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {
                      "protocolVersion": "2024-11-05",
                      "capabilities": {},
                      "clientInfo": {"name": "legacy-client", "version": "1.0.0"}
                    }}
                    """;

            // When
            var actualResponse = postToMcpEndpoint(port, givenInitializeRequest, Map.of());

            // Then
            then(actualResponse.statusCode()).isEqualTo(200);
            then(actualResponse.body()).contains("\"protocolVersion\":\"2024-11-05\"");
        }
    }

    @Nested
    @ActiveProfiles("integration")
    @TestPropertySource(properties = "spring.ai.mcp.server.protocol = stateless")
    class StatelessTest extends DualEraTestBase {}

    @Nested
    @ActiveProfiles("integration")
    @TestPropertySource(
            properties = {
                "spring.ai.mcp.server.protocol = stateless",
                "spring.ai.mcp.server.capabilities.completion = false"
            })
    class CompletionDisabledTest extends OpenApiTestBase {

        @Test
        void shouldNotAdvertiseCompletionsToClientOfModernRevision() {
            // Given
            var transport = HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp")
                    .build();
            var client =
                    McpClient.sync(transport).callTimeout(Duration.ofSeconds(5)).build();

            // When
            var discoverResult = client.discover();

            // Then
            then(discoverResult.capabilities().completions()).isNull();
        }
    }

    @Nested
    @ActiveProfiles("integration")
    @TestPropertySource(
            properties = {
                "spring.ai.mcp.server.protocol = streamable",
                "infobip.openapi.mcp.modern-protocol.enabled = false"
            })
    class ModernProtocolDisabledTest extends OpenApiTestBase {

        @Test
        void shouldServeOnlyEarlierRevisions() throws Exception {
            // When
            var actualResponse = postToMcpEndpoint(port, MODERN_TOOLS_LIST_REQUEST, MODERN_TOOLS_LIST_HEADERS);

            // Then - the server of the earlier revisions rejects the request, which has no session
            then(actualResponse.statusCode()).isBetween(400, 499);
            then(actualResponse.body()).doesNotContain("\"tools\"");
        }
    }

    static final String MODERN_TOOLS_LIST_REQUEST = """
            {"jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {"_meta": {
              "io.modelcontextprotocol/protocolVersion": "2026-07-28",
              "io.modelcontextprotocol/clientCapabilities": {}
            }}}
            """;

    static final Map<String, String> MODERN_TOOLS_LIST_HEADERS =
            Map.of("MCP-Protocol-Version", "2026-07-28", "Mcp-Method", "tools/list");

    /**
     * Features that an application defines in code, next to the OpenAPI specification. The completions belong to a
     * prompt and a resource template of the specification.
     */
    static class CodeDefinedFeatures {

        @McpTool(name = "annotated_tool", description = "Tool defined with an annotation")
        public String annotatedTool() {
            return "Hello from code";
        }

        @Bean
        ToolCallback callbackTool() {
            return FunctionToolCallback.builder("callback_tool", () -> "Hello from code")
                    .description("Tool defined as a ToolCallback bean")
                    .build();
        }

        @McpPrompt(name = "annotated_prompt", description = "Prompt defined with an annotation")
        public String annotatedPrompt() {
            return "Hello from code";
        }

        @McpPrompt(name = "overridden_prompt", description = "From code")
        public String overriddenPrompt() {
            return "Hello from code";
        }

        @McpResource(uri = "test://annotated", name = "annotated_resource")
        public String annotatedResource() {
            return "Hello from code";
        }

        @McpComplete(prompt = "specification_prompt")
        public List<String> completePrompt(String value) {
            return List.of(value + " from code");
        }

        @McpComplete(uri = "api://users/{id}")
        public List<String> completeResourceTemplate(String value) {
            return List.of(value + " from code");
        }
    }

    @Import(CodeDefinedFeatures.class)
    abstract static class DualEraTestBase extends OpenApiTestBase {

        @DynamicPropertySource
        static void setupSpec(DynamicPropertyRegistry registry) {
            if (staticWireMockServer == null) {
                staticWireMockServer = new WireMockServer(0);
            }
            if (!staticWireMockServer.isRunning()) {
                staticWireMockServer.start();
            }
            stubSpec();
        }

        @BeforeEach
        void setupStubs() {
            stubSpec();
            staticWireMockServer.stubFor(
                    get(urlPathEqualTo("/messages")).willReturn(okJson("[{\"id\": 1, \"text\": \"Hello\"}]")));
        }

        @Test
        void shouldServeClientOfEarlierRevision() {
            // Given
            var transport = HttpClientStreamableHttpTransport.builder("http://localhost:" + port + "/mcp")
                    .build();

            try (McpSyncClient client = io.modelcontextprotocol.client.McpClient.sync(transport)
                    .requestTimeout(Duration.ofSeconds(5))
                    .build()) {
                // When
                var initializeResult = client.initialize();
                var tools = client.listTools().tools();
                var result = client.callTool(McpSchema.CallToolRequest.builder()
                        .name("get_messages")
                        .arguments(Map.of())
                        .build());

                // Then
                then(initializeResult.protocolVersion()).isEqualTo("2025-11-25");
                then(tools)
                        .extracting(McpSchema.Tool::name)
                        .containsExactlyInAnyOrder("get_messages", "annotated_tool", "callback_tool");
                then(result.isError()).isFalse();
                then(client.completeCompletion(new McpSchema.CompleteRequest(
                                        new McpSchema.PromptReference("specification_prompt"),
                                        new McpSchema.CompleteRequest.CompleteArgument("name", "A")))
                                .completion()
                                .values())
                        .containsExactly("A from code");
            }
        }

        @Test
        void shouldServeClientOfModernRevision() {
            // Given
            var transport = HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp")
                    .build();
            var client =
                    McpClient.sync(transport).callTimeout(Duration.ofSeconds(5)).build();

            // When
            var discoverResult = client.discover();
            var tools = client.tools().list().tools();
            var result = client.tool("get_messages").call();
            var annotatedToolResult = client.tool("annotated_tool").call();
            var callbackToolResult = client.tool("callback_tool").call();
            var prompts = client.prompts().list().prompts();
            var resources = client.resources().list().resources();

            // Then
            then(discoverResult.supportedVersions()).containsExactly("2026-07-28");
            then(tools)
                    .extracting(io.modelcontextprotocol.modern.McpSchema.Tool::name)
                    .containsExactlyInAnyOrder("get_messages", "annotated_tool", "callback_tool");
            then(result.isError()).isFalse();
            then(annotatedToolResult.isError()).isFalse();
            then(callbackToolResult.isError()).isFalse();
            then(prompts)
                    .extracting(
                            io.modelcontextprotocol.modern.McpSchema.Prompt::name,
                            io.modelcontextprotocol.modern.McpSchema.Prompt::description)
                    .containsExactlyInAnyOrder(
                            tuple("annotated_prompt", "Prompt defined with an annotation"),
                            tuple("overridden_prompt", "From code"),
                            tuple("specification_prompt", "From specification"));
            then(resources)
                    .extracting(io.modelcontextprotocol.modern.McpSchema.Resource::name)
                    .containsExactly("annotated_resource");
        }

        @ParameterizedTest
        @ValueSource(strings = {"2025-11-25", "2025-06-18", "2025-03-26"})
        void shouldNegotiateEarlierRevisionRequestedInInitialize(String givenVersion) throws Exception {
            // Given
            var givenInitializeRequest = """
                    {"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {
                      "protocolVersion": "%s",
                      "capabilities": {},
                      "clientInfo": {"name": "legacy-client", "version": "1.0.0"}
                    }}
                    """.formatted(givenVersion);

            // When
            var actualResponse = postToMcpEndpoint(port, givenInitializeRequest, Map.of());

            // Then
            then(actualResponse.statusCode()).isEqualTo(200);
            then(actualResponse.body()).contains("\"protocolVersion\":\"" + givenVersion + "\"");
        }

        @Test
        void shouldOfferLatestEarlierRevisionWhenInitializeRequestsUnknownRevision() throws Exception {
            // Given
            var givenInitializeRequest = """
                    {"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {
                      "protocolVersion": "2026-07-28",
                      "capabilities": {},
                      "clientInfo": {"name": "legacy-client", "version": "1.0.0"}
                    }}
                    """;

            // When
            var actualResponse = postToMcpEndpoint(port, givenInitializeRequest, Map.of());

            // Then - initialize carries no MCP-Protocol-Version header, so it is served by the earlier revisions
            then(actualResponse.statusCode()).isEqualTo(200);
            then(actualResponse.body()).contains("\"protocolVersion\":\"2025-11-25\"");
        }

        @Test
        void shouldRejectModernRequestNamingUnsupportedRevision() throws Exception {
            // Given
            var givenRequest = """
                    {"jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {"_meta": {
                      "io.modelcontextprotocol/protocolVersion": "2099-01-01",
                      "io.modelcontextprotocol/clientCapabilities": {}
                    }}}
                    """;
            var givenHeaders = Map.of("MCP-Protocol-Version", "2099-01-01", "Mcp-Method", "tools/list");

            // When
            var actualResponse = postToMcpEndpoint(port, givenRequest, givenHeaders);

            // Then
            then(actualResponse.statusCode()).isEqualTo(400);
            then(actualResponse.body()).contains("-32022").contains("\"supported\":[\"2026-07-28\"]");
        }

        @Test
        void shouldServeModernRequestOnModernServer() throws Exception {
            // When
            var actualResponse = postToMcpEndpoint(port, MODERN_TOOLS_LIST_REQUEST, MODERN_TOOLS_LIST_HEADERS);

            // Then
            then(actualResponse.statusCode()).isEqualTo(200);
            then(actualResponse.body()).contains("\"resultType\":\"complete\"").contains("get_messages");
        }

        @Test
        void shouldServeModernRequestWithOriginHeaderLikeEarlierRevisions() throws Exception {
            // Given
            var givenHeaders = new java.util.HashMap<>(MODERN_TOOLS_LIST_HEADERS);
            givenHeaders.put("Origin", "http://localhost:" + port);

            // When
            var actualResponse = postToMcpEndpoint(port, MODERN_TOOLS_LIST_REQUEST, givenHeaders);

            // Then
            then(actualResponse.statusCode()).isEqualTo(200);
        }

        /**
         * A client that sends an earlier revision in the header but 2026-07-28 in {@code _meta} reaches the server of
         * the earlier revisions, which rejects it, so the client falls back to the {@code initialize} handshake instead
         * of failing on a header mismatch.
         */
        @Test
        void shouldRouteRequestWithEarlierRevisionHeaderToEarlierRevisions() throws Exception {
            // Given
            var givenHeaders = Map.of("MCP-Protocol-Version", "2025-11-25", "Mcp-Method", "tools/list");

            // When
            var actualResponse = postToMcpEndpoint(port, MODERN_TOOLS_LIST_REQUEST, givenHeaders);

            // Then
            then(actualResponse.body()).doesNotContain("-32020").doesNotContain("\"resultType\"");
        }

        private static void stubSpec() {
            staticWireMockServer.stubFor(get(urlEqualTo("/openapi.json"))
                    .atPriority(1)
                    .willReturn(aResponse()
                            .withStatus(200)
                            .withHeader("Content-Type", "application/json")
                            .withBody("""
                                    {
                                        "openapi": "3.1.0",
                                        "info": {"title": "Dual-era API", "version": "1.0.0"},
                                        "x-mcp-prompts": [
                                            {"name": "specification_prompt", "description": "From specification",
                                             "arguments": [{"name": "name", "required": true}],
                                             "messages": [{"role": "user", "content": "Hello {{name}}!"}]},
                                            {"name": "overridden_prompt", "description": "From specification",
                                             "messages": [{"role": "user", "content": "Hello!"}]}
                                        ],
                                        "paths": {
                                            "/users/{id}": {
                                                "get": {
                                                    "operationId": "get-user",
                                                    "x-mcp-resource": true,
                                                    "parameters": [{"name": "id", "in": "path", "required": true,
                                                        "schema": {"type": "string"}}],
                                                    "responses": {"200": {"description": "OK"}}
                                                }
                                            },
                                            "/messages": {
                                                "get": {
                                                    "operationId": "get-messages",
                                                    "responses": {"200": {"description": "OK",
                                                        "content": {"application/json": {}}}}
                                                }
                                            }
                                        }
                                    }
                                    """)));
        }
    }

    static HttpResponse<String> postToMcpEndpoint(int port, String body, Map<String, String> headers) throws Exception {
        var headerArguments = new ArrayList<>(
                List.of("Content-Type", "application/json", "Accept", "application/json, text/event-stream"));
        headers.forEach((name, value) -> {
            headerArguments.add(name);
            headerArguments.add(value);
        });
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .headers(headerArguments.toArray(String[]::new))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try (var httpClient = HttpClient.newHttpClient()) {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
