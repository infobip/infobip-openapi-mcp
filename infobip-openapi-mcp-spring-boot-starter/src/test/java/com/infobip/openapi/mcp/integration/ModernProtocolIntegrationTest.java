package com.infobip.openapi.mcp.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.BDDAssertions.then;
import static org.assertj.core.api.BDDAssertions.thenThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.infobip.openapi.mcp.openapi.OpenApiTestBase;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * Serves the tools, prompts and resources of an OpenAPI specification over the MCP 2026-07-28
 * protocol, which Spring AI enables with {@code spring.ai.mcp.server.protocol=MODERN}.
 */
@ActiveProfiles("integration")
@TestPropertySource(
        properties = {
            "spring.ai.mcp.server.protocol = modern",
            "infobip.openapi.mcp.progress-notifications-interval = PT0.1S"
        })
class ModernProtocolIntegrationTest extends OpenApiTestBase {

    private static final String MODERN_PROTOCOL_VERSION = "2026-07-28";

    @DynamicPropertySource
    static void setupModernSpec(DynamicPropertyRegistry registry) {
        if (staticWireMockServer == null) {
            staticWireMockServer = new WireMockServer(0);
        }
        if (!staticWireMockServer.isRunning()) {
            staticWireMockServer.start();
        }
        stubModernOpenApiSpec();
    }

    @BeforeEach
    void setupStubs() {
        stubModernOpenApiSpec();
    }

    @Test
    void shouldDiscoverServerDerivedFromOpenApiSpecification() {
        // When
        var actualResult = givenClient().discover();

        // Then
        then(actualResult.supportedVersions()).containsExactly(MODERN_PROTOCOL_VERSION);
        then(actualResult.meta())
                .extractingByKey(McpSchema.MetaKeys.SERVER_INFO)
                .isEqualTo(Map.of("name", "Modern API", "version", "1.0.0"));
        then(actualResult.instructions()).isEqualTo("API served over the modern MCP protocol.");
        then(actualResult.capabilities().tools()).isNotNull();
        then(actualResult.capabilities().prompts()).isNotNull();
        then(actualResult.capabilities().resources()).isNotNull();
    }

    @Test
    void shouldListToolsFromOpenApiSpecification() {
        // When
        var actualResult = givenClient().tools().list();

        // Then
        then(actualResult.tools()).extracting(McpSchema.Tool::name).containsExactly("get_messages");
    }

    @Test
    void shouldCallToolThroughDownstreamApi() {
        // Given
        staticWireMockServer.stubFor(
                get(urlPathEqualTo("/messages")).willReturn(okJson("[{\"id\": 1, \"text\": \"Hello\"}]")));

        // When
        var actualResult =
                givenClient().tool("get_messages").arguments(Map.of("limit", 5)).call();

        // Then
        then(actualResult.isError()).isFalse();
        then(actualResult.content())
                .singleElement()
                .isInstanceOfSatisfying(McpSchema.TextContent.class, content -> then(content.text())
                        .isEqualTo("[{\"id\": 1, \"text\": \"Hello\"}]"));
        staticWireMockServer.verify(getRequestedFor(urlPathEqualTo("/messages")).withQueryParam("limit", equalTo("5")));
    }

    @Test
    void shouldReturnToolErrorWhenDownstreamApiFails() {
        // Given
        staticWireMockServer.stubFor(get(urlPathEqualTo("/messages"))
                .willReturn(aResponse().withStatus(500).withBody("{\"error\": \"boom\"}")));

        // When
        var actualResult = givenClient().tool("get_messages").call();

        // Then
        then(actualResult.isError()).isTrue();
    }

    @Test
    void shouldSendProgressNotificationsWhileApiCallIsInFlight() {
        // Given
        staticWireMockServer.stubFor(
                get(urlPathEqualTo("/messages")).willReturn(okJson("[]").withFixedDelay(600)));
        var actualProgress = new CopyOnWriteArrayList<McpSchema.ProgressParams>();

        // When
        var actualResult =
                givenClient().tool("get_messages").progress(actualProgress::add).call();

        // Then
        then(actualResult.isError()).isFalse();
        then(actualProgress).isNotEmpty();
        var progressValues =
                actualProgress.stream().map(McpSchema.ProgressParams::progress).toList();
        then(progressValues).isSorted().doesNotHaveDuplicates();
    }

    @Test
    void shouldGetInlinePrompt() {
        // When
        var actualResult =
                givenClient().prompt("greet").arguments(Map.of("name", "Alice")).get();

        // Then
        then(actualResult.messages()).singleElement().satisfies(message -> {
            then(message.role()).isEqualTo(McpSchema.Role.USER);
            then(message.content()).isInstanceOfSatisfying(McpSchema.TextContent.class, content -> then(content.text())
                    .isEqualTo("Hello Alice!"));
        });
    }

    @Test
    void shouldRejectPromptWithoutRequiredArgument() {
        // When / Then
        thenThrownBy(() -> givenClient().prompt("greet").get())
                .isInstanceOf(McpException.class)
                .hasMessage("Missing required argument: name");
    }

    @Test
    void shouldListAndReadStaticResource() {
        // Given
        staticWireMockServer.stubFor(get(urlPathEqualTo("/status")).willReturn(okJson("{\"status\": \"UP\"}")));
        var client = givenClient();

        // When
        var actualResources = client.resources().list();
        var actualContents = client.resource("api://status").read();

        // Then
        then(actualResources.resources()).extracting(McpSchema.Resource::uri).containsExactly("api://status");
        then(actualContents.contents())
                .singleElement()
                .isInstanceOfSatisfying(McpSchema.TextResourceContents.class, contents -> {
                    then(contents.uri()).isEqualTo("api://status");
                    then(contents.mimeType()).isEqualTo("application/json");
                    then(contents.text()).isEqualTo("{\"status\": \"UP\"}");
                });
    }

    @Test
    void shouldListAndReadResourceTemplate() {
        // Given
        staticWireMockServer.stubFor(
                get(urlPathEqualTo("/users/42")).willReturn(okJson("{\"id\": \"42\", \"name\": \"Alice\"}")));
        var client = givenClient();

        // When
        var actualTemplates = client.resourceTemplates().list();
        var actualContents = client.resource("api://users/42").read();

        // Then
        then(actualTemplates.resourceTemplates())
                .extracting(McpSchema.ResourceTemplate::uriTemplate)
                .containsExactly("api://users/{id}");
        then(actualContents.contents())
                .singleElement()
                .isInstanceOfSatisfying(McpSchema.TextResourceContents.class, contents -> then(contents.text())
                        .isEqualTo("{\"id\": \"42\", \"name\": \"Alice\"}"));
    }

    /**
     * A server that serves only the MCP 2026-07-28 protocol cannot answer the {@code initialize}
     * handshake of a client on an earlier protocol revision. Spring AI's WebMVC transport rejects it
     * with a header error before the server can name its supported versions.
     */
    @Test
    void shouldRejectLegacyInitialize() throws Exception {
        // Given
        var givenInitializeRequest = """
                {"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {
                  "protocolVersion": "2025-11-25",
                  "capabilities": {},
                  "clientInfo": {"name": "legacy-client", "version": "1.0.0"}
                }}
                """;

        // When
        var actualResponse = postToMcpEndpoint(givenInitializeRequest, Map.of());

        // Then
        then(actualResponse.statusCode()).isEqualTo(400);
        then(actualResponse.body()).contains("-32020");
    }

    @Test
    void shouldRejectRequestWhoseHeadersDoNotMatchBody() throws Exception {
        // Given
        var givenListRequest = """
                {"jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {"_meta": {
                  "io.modelcontextprotocol/protocolVersion": "2026-07-28",
                  "io.modelcontextprotocol/clientCapabilities": {}
                }}}
                """;
        var givenMismatchingHeaders =
                Map.of("MCP-Protocol-Version", MODERN_PROTOCOL_VERSION, "Mcp-Method", "prompts/list");

        // When
        var actualResponse = postToMcpEndpoint(givenListRequest, givenMismatchingHeaders);

        // Then
        then(actualResponse.statusCode()).isEqualTo(400);
        then(actualResponse.body()).contains("-32020");
    }

    private McpSyncClient givenClient() {
        var transport = HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp")
                .build();
        return McpClient.sync(transport).callTimeout(Duration.ofSeconds(5)).build();
    }

    private HttpResponse<String> postToMcpEndpoint(String body, Map<String, String> headers) throws Exception {
        var headerArguments = new ArrayList<String>(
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

    private static void stubModernOpenApiSpec() {
        staticWireMockServer.stubFor(get(urlEqualTo("/openapi.json"))
                .atPriority(1)
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(getModernOpenApiSpec())));
    }

    private static String getModernOpenApiSpec() {
        return """
                {
                    "openapi": "3.1.0",
                    "info": {
                        "title": "Modern API",
                        "version": "1.0.0",
                        "description": "API served over the modern MCP protocol."
                    },
                    "x-mcp-prompts": [
                        {
                            "name": "greet",
                            "description": "Greet a user",
                            "arguments": [
                                {"name": "name", "description": "User name", "required": true}
                            ],
                            "messages": [
                                {"role": "user", "content": "Hello {{name}}!"}
                            ]
                        }
                    ],
                    "paths": {
                        "/messages": {
                            "get": {
                                "operationId": "get-messages",
                                "description": "List messages",
                                "parameters": [
                                    {"name": "limit", "in": "query", "schema": {"type": "integer"}}
                                ],
                                "responses": {
                                    "200": {"description": "OK", "content": {"application/json": {}}}
                                }
                            }
                        },
                        "/status": {
                            "get": {
                                "operationId": "get-status",
                                "summary": "Service status",
                                "x-mcp-resource": true,
                                "responses": {
                                    "200": {"description": "OK", "content": {"application/json": {}}}
                                }
                            }
                        },
                        "/users/{id}": {
                            "get": {
                                "operationId": "get-user-by-id",
                                "summary": "User profile",
                                "x-mcp-resource": true,
                                "parameters": [
                                    {"name": "id", "in": "path", "required": true, "schema": {"type": "string"}}
                                ],
                                "responses": {
                                    "200": {"description": "OK", "content": {"application/json": {}}}
                                }
                            }
                        }
                    }
                }
                """;
    }
}
