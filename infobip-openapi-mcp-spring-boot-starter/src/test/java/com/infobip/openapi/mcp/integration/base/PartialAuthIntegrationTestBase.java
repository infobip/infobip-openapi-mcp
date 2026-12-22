package com.infobip.openapi.mcp.integration.base;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Extension point for the partial-authentication integration tests, which live outside {@code IntegrationTestBase}'s package. */
public abstract class PartialAuthIntegrationTestBase extends IntegrationTestBase {

    private static final HttpClient RAW_HTTP_CLIENT = HttpClient.newBuilder().build();

    /** Posts raw JSON-RPC with a chosen {@code User-Agent}, to inspect the HTTP response plane the SDK hides. */
    protected HttpResponse<String> postJsonRpcAs(String userAgent, String jsonRpcBody) {
        var request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + mcpServerStreamableHttpProperties.getMcpEndpoint()))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-06-18")
                .header("User-Agent", userAgent)
                .POST(HttpRequest.BodyPublishers.ofString(jsonRpcBody))
                .build();
        try {
            return RAW_HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while probing the MCP endpoint", e);
        }
    }

    protected String toolsCallBody(String toolName) {
        return """
                {"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"%s","arguments":{}}}\
                """.formatted(toolName);
    }

    protected String inBandChallengeBody() {
        var challenge = """
                Bearer resource_metadata="%s/.well-known/oauth-protected-resource", scope="required_scope", \
                error="invalid_token", error_description="You need to provide valid credentials to continue"\
                """.formatted(getStaticWireMockServer().baseUrl()).replace("\"", "\\\"");
        return """
                {
                    "jsonrpc": "2.0",
                    "id": 1,
                    "result": {
                        "content": [{"type": "text", "text": "{\\\"apiError\\\":\\\"denied\\\"}"}],
                        "isError": true,
                        "_meta": {
                            "mcp/www_authenticate": ["%s"]
                        }
                    }
                }
                """.formatted(challenge);
    }
}
