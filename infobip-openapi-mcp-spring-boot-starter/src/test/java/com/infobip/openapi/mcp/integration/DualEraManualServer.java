package com.infobip.openapi.mcp.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.infobip.openapi.mcp.TestApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;

/**
 * Starts a local MCP server that serves both protocol eras, for manual testing with MCP clients and the MCP
 * conformance suite. Not a test: run its {@code main} method. The server and its stub API listen on localhost only.
 * <p>
 * Usage: {@code DualEraManualServer [port] [protocol]}, for example {@code 8080 STREAMABLE}. The MCP endpoint is
 * {@code http://localhost:<port>/mcp}.
 */
public final class DualEraManualServer {

    private DualEraManualServer() {}

    public static void main(String[] args) {
        var port = args.length > 0 ? args[0] : "8080";
        var protocol = args.length > 1 ? args[1] : "STREAMABLE";

        var api = new WireMockServer(
                WireMockConfiguration.options().bindAddress("127.0.0.1").dynamicPort());
        api.start();
        api.stubFor(get(urlEqualTo("/openapi.json"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                    "openapi": "3.1.0",
                                    "info": {"title": "Dual-era demo", "version": "1.0.0",
                                             "description": "Demo API served over both MCP protocol eras."},
                                    "x-mcp-prompts": [
                                        {"name": "greet", "description": "Greet a user",
                                         "arguments": [{"name": "name", "description": "User name", "required": true}],
                                         "messages": [{"role": "user", "content": "Hello {{name}}!"}]}
                                    ],
                                    "paths": {
                                        "/messages": {"get": {"operationId": "get-messages", "summary": "List messages",
                                            "parameters": [{"name": "limit", "in": "query", "schema": {"type": "integer"}}],
                                            "responses": {"200": {"description": "OK", "content": {"application/json": {}}}}}},
                                        "/status": {"get": {"operationId": "get-status", "summary": "Service status",
                                            "x-mcp-resource": true,
                                            "responses": {"200": {"description": "OK", "content": {"application/json": {}}}}}},
                                        "/users/{id}": {"get": {"operationId": "get-user", "summary": "User profile",
                                            "x-mcp-resource": true,
                                            "parameters": [{"name": "id", "in": "path", "required": true, "schema": {"type": "string"}}],
                                            "responses": {"200": {"description": "OK", "content": {"application/json": {}}}}}}
                                    }
                                }
                                """)));
        api.stubFor(get(urlPathEqualTo("/messages")).willReturn(okJson("[{\"id\": 1, \"text\": \"Hello\"}]")));
        api.stubFor(get(urlPathEqualTo("/status")).willReturn(okJson("{\"status\": \"UP\"}")));
        api.stubFor(get(urlPathEqualTo("/users/42")).willReturn(okJson("{\"id\": \"42\", \"name\": \"Alice\"}")));

        new SpringApplicationBuilder(TestApplication.class)
                .properties(
                        "server.address=127.0.0.1",
                        "server.port=" + port,
                        "spring.ai.mcp.server.protocol=" + protocol,
                        "spring.ai.mcp.server.type=sync",
                        "infobip.openapi.mcp.open-api-url=" + api.baseUrl() + "/openapi.json",
                        "infobip.openapi.mcp.api-base-url=" + api.baseUrl(),
                        "infobip.openapi.mcp.security.auth.enabled=false",
                        "management.metrics.enable.all=false")
                .run();
    }
}
