package com.infobip.openapi.mcp.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.BDDAssertions.then;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.infobip.openapi.mcp.apps.AppMeta;
import com.infobip.openapi.mcp.openapi.OpenApiTestBase;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * Serves MCP Apps tools and UI resources over the MCP 2026-07-28 protocol with the same metadata and structured
 * content as over the other protocols.
 */
@ActiveProfiles("integration")
@TestPropertySource(properties = "spring.ai.mcp.server.protocol = modern")
class ModernProtocolMcpAppsIntegrationTest extends OpenApiTestBase {

    private static final String DASHBOARD_HTML = "<!doctype html><html><body>Dashboard</body></html>";

    @DynamicPropertySource
    static void setupAppSpec(DynamicPropertyRegistry registry) {
        if (staticWireMockServer == null) {
            staticWireMockServer = new WireMockServer(0);
        }
        if (!staticWireMockServer.isRunning()) {
            staticWireMockServer.start();
        }
        stubAppOpenApiSpec();
    }

    @BeforeEach
    void setupAppStubs() {
        stubAppOpenApiSpec();
        staticWireMockServer.stubFor(get(urlPathEqualTo("/dashboard"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/html")
                        .withBody(DASHBOARD_HTML)));
        staticWireMockServer.stubFor(
                get(urlPathEqualTo("/forecast")).willReturn(okJson("{\"city\": \"Vim\", \"temperature\": 21}")));
    }

    @Test
    void shouldLinkAppToolToUiResourceViaMeta() {
        // When
        var actualTools = givenClient().tools().list();

        // Then
        then(actualTools.tools()).singleElement().satisfies(tool -> {
            then(tool.meta()).containsEntry(AppMeta.DEPRECATED_TOOL_RESOURCE_URI_KEY, "ui://dashboard");
            then(tool.meta()).containsEntry(AppMeta.UI_META_KEY, Map.of("resourceUri", "ui://dashboard"));
        });
    }

    @Test
    void shouldReturnStructuredContentForAppTool() {
        // When
        var actualResult = givenClient().tool("getforecast").call();

        // Then
        then(actualResult.isError()).isFalse();
        then(actualResult.structuredContent()).isEqualTo(Map.of("city", "Vim", "temperature", 21));
    }

    @Test
    void shouldReadUiResourceWithAppMimeTypeAndUiMeta() {
        // When
        var actualResult = givenClient().resource("ui://dashboard").read();

        // Then
        then(actualResult.contents())
                .singleElement()
                .isInstanceOfSatisfying(McpSchema.TextResourceContents.class, contents -> {
                    then(contents.mimeType()).isEqualTo(AppMeta.MIME_TYPE);
                    then(contents.text()).isEqualTo(DASHBOARD_HTML);
                    then(contents.meta()).containsEntry(AppMeta.UI_META_KEY, Map.of("prefersBorder", true));
                });
    }

    private McpSyncClient givenClient() {
        var transport = HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp")
                .build();
        return McpClient.sync(transport).callTimeout(Duration.ofSeconds(5)).build();
    }

    private static void stubAppOpenApiSpec() {
        staticWireMockServer.stubFor(get(urlEqualTo("/openapi.json"))
                .atPriority(1)
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                    "openapi": "3.1.0",
                                    "info": {"title": "MCP Apps API", "version": "1.0.0"},
                                    "paths": {
                                        "/dashboard": {
                                            "get": {
                                                "operationId": "getDashboard",
                                                "x-mcp-app-resource": {"uri": "ui://dashboard", "prefersBorder": true},
                                                "responses": {"200": {"description": "OK", "content": {
                                                    "text/html": {"schema": {"type": "string"}}
                                                }}}
                                            }
                                        },
                                        "/forecast": {
                                            "get": {
                                                "operationId": "getForecast",
                                                "x-mcp-app": {"resourceUri": "ui://dashboard"},
                                                "responses": {"200": {"description": "OK", "content": {
                                                    "application/json": {"schema": {"type": "object"}}
                                                }}}
                                            }
                                        }
                                    }
                                }
                                """)));
    }
}
