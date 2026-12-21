package com.infobip.openapi.mcp.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.BDDAssertions.then;
import static org.assertj.core.api.BDDAssertions.thenThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.infobip.openapi.mcp.auth.web.AuthenticationTestBase;
import com.infobip.openapi.mcp.openapi.OpenApiRegistry;
import com.infobip.openapi.mcp.openapi.OpenApiTestBase;
import com.infobip.openapi.mcp.openapi.ToolLiveReload;
import com.infobip.openapi.mcp.openapi.tool.ToolRegistry;
import com.infobip.openapi.mcp.prompt.PromptRegistry;
import com.infobip.openapi.mcp.resource.ResourceRegistry;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpHttpRequestCustomizer;
import io.modelcontextprotocol.modern.client.transport.McpHttpStatusException;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * Live reload and authentication of an endpoint that serves both protocol eras.
 */
class DualEraLiveReloadAndAuthIntegrationTest {

    @Nested
    @ActiveProfiles("integration")
    @TestPropertySource(
            properties = {"spring.ai.mcp.server.protocol = streamable", "infobip.openapi.mcp.live-reload.enabled = true"
            })
    @DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
    class LiveReloadTest extends OpenApiTestBase {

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
            stubSpec(staticWireMockServer, "1.0.0", "/messages", "get-messages");
        }

        @BeforeEach
        void setupInitialSpecStub() {
            stubSpec(staticWireMockServer, "1.0.0", "/messages", "get-messages");
        }

        @Test
        void shouldApplyReloadedSpecificationToBothEras() {
            // Given
            var modernClient = givenModernClient(port, null);
            var givenCurrentVersion = openApiRegistry.openApi().getInfo().getVersion();
            var givenCurrentTools = toolRegistry.getRegisteredToolsCache();
            var givenCurrentPrompts = promptRegistry.getRegisteredPromptsCache();
            var givenCurrentResources = resourceRegistry.getRegisteredResourcesCache();
            stubSpec(staticWireMockServer, "2.0.0", "/users", "get-users");

            // When
            var actualChanged = toolLiveReload.reload(
                    givenCurrentVersion, givenCurrentTools, givenCurrentPrompts, givenCurrentResources);

            // Then
            then(actualChanged).isTrue();
            then(modernClient.tools().list().tools())
                    .extracting(McpSchema.Tool::name)
                    .containsExactly("get_users");
            try (var legacyClient = givenLegacyClient(port)) {
                legacyClient.initialize();
                then(legacyClient.listTools().tools())
                        .extracting(io.modelcontextprotocol.spec.McpSchema.Tool::name)
                        .containsExactly("get_users");
            }
        }
    }

    @Nested
    @ActiveProfiles({"integration", "integration-security"})
    @TestPropertySource(properties = "spring.ai.mcp.server.protocol = streamable")
    class AuthTest extends AuthenticationTestBase {

        @Test
        void shouldServeModernClientWithValidCredentials() {
            // Given
            staticWireMockServer.stubFor(get(urlEqualTo("/auth/validate"))
                    .withHeader("Authorization", equalTo("Bearer correct-token"))
                    .willReturn(aResponse().withStatus(200)));

            // When
            var actualTools =
                    givenModernClient(port, "Bearer correct-token").tools().list();

            // Then
            then(actualTools.tools()).isNotEmpty();
        }

        @Test
        void shouldRejectModernClientWithoutCredentials() {
            // Given
            staticWireMockServer.stubFor(get(urlEqualTo("/auth/validate"))
                    .withHeader("Authorization", absent())
                    .willReturn(aResponse().withStatus(401)));

            // When / Then
            thenThrownBy(() -> givenModernClient(port, null).tools().list())
                    .isInstanceOfSatisfying(McpHttpStatusException.class, exception -> then(exception.statusCode())
                            .isEqualTo(HttpStatus.UNAUTHORIZED.value()));
        }
    }

    private static McpSyncClient givenModernClient(int port, String authHeaderValue) {
        var transport = HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp");
        if (authHeaderValue != null) {
            transport.requestCustomizer(McpHttpRequestCustomizer.fromSync(
                    (request, headers, context) -> headers.set("Authorization", authHeaderValue)));
        }
        return McpClient.sync(transport.build())
                .callTimeout(Duration.ofSeconds(5))
                .build();
    }

    private static io.modelcontextprotocol.client.McpSyncClient givenLegacyClient(int port) {
        var transport = HttpClientStreamableHttpTransport.builder("http://localhost:" + port + "/mcp")
                .build();
        return io.modelcontextprotocol.client.McpClient.sync(transport)
                .requestTimeout(Duration.ofSeconds(5))
                .build();
    }

    private static void stubSpec(WireMockServer server, String version, String path, String operationId) {
        server.stubFor(get(urlEqualTo("/openapi.json"))
                .atPriority(1)
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                    "openapi": "3.1.0",
                                    "info": {"title": "Dual-era API", "version": "%s"},
                                    "paths": {
                                        "%s": {
                                            "get": {
                                                "operationId": "%s",
                                                "responses": {"200": {"description": "OK"}}
                                            }
                                        }
                                    }
                                }
                                """.formatted(version, path, operationId))));
    }
}
