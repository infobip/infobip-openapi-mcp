package com.infobip.openapi.mcp.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.BDDAssertions.then;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.infobip.openapi.mcp.openapi.OpenApiRegistry;
import com.infobip.openapi.mcp.openapi.OpenApiTestBase;
import com.infobip.openapi.mcp.openapi.ToolLiveReload;
import com.infobip.openapi.mcp.openapi.tool.ToolRegistry;
import com.infobip.openapi.mcp.prompt.PromptRegistry;
import com.infobip.openapi.mcp.resource.ResourceRegistry;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * Applies a changed OpenAPI specification to the tools, prompts and resources served over the MCP 2026-07-28
 * protocol.
 */
@ActiveProfiles("integration")
@TestPropertySource(
        properties = {"spring.ai.mcp.server.protocol = modern", "infobip.openapi.mcp.live-reload.enabled = true"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class ModernProtocolLiveReloadIntegrationTest extends OpenApiTestBase {

    @Autowired
    private ToolLiveReload toolLiveReload;

    @Autowired
    private OpenApiRegistry openApiRegistry;

    @Autowired
    private ToolRegistry toolRegistry;

    @Autowired
    private PromptRegistry promptRegistry;

    @Autowired
    private ResourceRegistry resourceRegistry;

    @DynamicPropertySource
    static void setupInitialSpec(DynamicPropertyRegistry registry) {
        if (staticWireMockServer == null) {
            staticWireMockServer = new WireMockServer(0);
        }
        if (!staticWireMockServer.isRunning()) {
            staticWireMockServer.start();
        }
        stubSpec(initialSpec());
    }

    @BeforeEach
    void setupInitialSpecStub() {
        stubSpec(initialSpec());
    }

    @Test
    void shouldServeToolsPromptsAndResourcesOfReloadedSpecification() {
        // Given
        var client = givenClient();
        then(client.tools().list().tools()).extracting(McpSchema.Tool::name).containsExactly("get_messages");
        var givenCurrentVersion = openApiRegistry.openApi().getInfo().getVersion();
        var givenCurrentTools = toolRegistry.getRegisteredToolsCache();
        var givenCurrentPrompts = promptRegistry.getRegisteredPromptsCache();
        var givenCurrentResources = resourceRegistry.getRegisteredResourcesCache();
        stubSpec(reloadedSpec());

        // When
        var actualChanged = toolLiveReload.reload(
                givenCurrentVersion, givenCurrentTools, givenCurrentPrompts, givenCurrentResources);

        // Then
        then(actualChanged).isTrue();
        then(client.tools().list().tools()).extracting(McpSchema.Tool::name).containsExactly("get_users");
        then(client.prompts().list().prompts())
                .extracting(McpSchema.Prompt::name)
                .containsExactly("greet");
        then(client.resources().list().resources())
                .extracting(McpSchema.Resource::uri)
                .containsExactly("api://status");
    }

    private McpSyncClient givenClient() {
        var transport = HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp")
                .build();
        return McpClient.sync(transport).callTimeout(Duration.ofSeconds(5)).build();
    }

    private static void stubSpec(String spec) {
        staticWireMockServer.stubFor(get(urlEqualTo("/openapi.json"))
                .atPriority(1)
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(spec)));
    }

    private static String initialSpec() {
        return """
                {
                    "openapi": "3.1.0",
                    "info": {"title": "Live reload API", "version": "1.0.0"},
                    "paths": {
                        "/messages": {
                            "get": {
                                "operationId": "get-messages",
                                "responses": {"200": {"description": "OK"}}
                            }
                        }
                    }
                }
                """;
    }

    private static String reloadedSpec() {
        return """
                {
                    "openapi": "3.1.0",
                    "info": {"title": "Live reload API", "version": "2.0.0"},
                    "x-mcp-prompts": [
                        {
                            "name": "greet",
                            "description": "Greet a user",
                            "messages": [{"role": "user", "content": "Hello!"}]
                        }
                    ],
                    "paths": {
                        "/users": {
                            "get": {
                                "operationId": "get-users",
                                "responses": {"200": {"description": "OK"}}
                            }
                        },
                        "/status": {
                            "get": {
                                "operationId": "get-status",
                                "x-mcp-resource": true,
                                "responses": {"200": {"description": "OK", "content": {"application/json": {}}}}
                            }
                        }
                    }
                }
                """;
    }
}
