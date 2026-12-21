package com.infobip.openapi.mcp.modern;

import static org.assertj.core.api.BDDAssertions.then;
import static org.mockito.BDDMockito.given;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCRequest;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCResponse;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCResponse.JSONRPCError;
import io.modelcontextprotocol.modern.McpSchema.ErrorCodes;
import io.modelcontextprotocol.modern.McpSchema.UnsupportedProtocolVersionData;
import io.modelcontextprotocol.modern.server.McpRequestManager;
import io.modelcontextprotocol.modern.server.McpTransportResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;

@ExtendWith(MockitoExtension.class)
class DualEraRequestManagerTest {

    private static final JSONRPCRequest GIVEN_REQUEST = new JSONRPCRequest("tools/list", 1, Map.of());

    @Mock
    private McpRequestManager delegate;

    @Test
    void shouldAppendLegacyVersionsToUnsupportedProtocolVersionError() {
        // Given
        var givenError = McpTransportResponse.error(JSONRPCResponse.error(
                1,
                new JSONRPCError(
                        ErrorCodes.UNSUPPORTED_PROTOCOL_VERSION,
                        "Unsupported protocol version",
                        new UnsupportedProtocolVersionData(List.of("2026-07-28"), "1900-01-01"))));
        given(delegate.handleBlocking(McpTransportContext.EMPTY, GIVEN_REQUEST)).willReturn(Mono.just(givenError));

        // When
        var actualResponse = givenManager()
                .handleBlocking(McpTransportContext.EMPTY, GIVEN_REQUEST)
                .block();

        // Then
        then(actualResponse).isInstanceOf(McpTransportResponse.Error.class);
        var actualError =
                ((McpTransportResponse.Error) actualResponse).response().error();
        then(actualError.code()).isEqualTo(ErrorCodes.UNSUPPORTED_PROTOCOL_VERSION);
        then(actualError.data())
                .usingRecursiveComparison()
                .isEqualTo(new UnsupportedProtocolVersionData(
                        List.of("2026-07-28", "2025-11-25", "2025-06-18"), "1900-01-01"));
        then(((McpTransportResponse.Error) actualResponse).response().id()).isEqualTo(1);
    }

    @Test
    void shouldNotDuplicateVersionsTheModernServerAlreadyLists() {
        // Given
        var givenError = McpTransportResponse.error(JSONRPCResponse.error(
                1,
                new JSONRPCError(
                        ErrorCodes.UNSUPPORTED_PROTOCOL_VERSION,
                        "Unsupported protocol version",
                        Map.of("supported", List.of("2026-07-28", "2025-11-25"), "requested", "x"))));
        given(delegate.handle(McpTransportContext.EMPTY, GIVEN_REQUEST)).willReturn(Mono.just(givenError));

        // When
        var actualResponse =
                givenManager().handle(McpTransportContext.EMPTY, GIVEN_REQUEST).block();

        // Then
        var actualData = (UnsupportedProtocolVersionData)
                ((McpTransportResponse.Error) actualResponse).response().error().data();
        then(actualData.supported()).containsExactly("2026-07-28", "2025-11-25", "2025-06-18");
    }

    @Test
    void shouldPassThroughOtherResponses() {
        // Given
        var givenResult = McpTransportResponse.result(JSONRPCResponse.result(1, Map.of("tools", List.of())));
        var givenOtherError = McpTransportResponse.error(
                JSONRPCResponse.error(1, new JSONRPCError(ErrorCodes.INVALID_PARAMS, "Bad params")));
        given(delegate.handleBlocking(McpTransportContext.EMPTY, GIVEN_REQUEST))
                .willReturn(Mono.just(givenResult))
                .willReturn(Mono.just(givenOtherError));
        var manager = givenManager();

        // When
        var actualResult =
                manager.handleBlocking(McpTransportContext.EMPTY, GIVEN_REQUEST).block();
        var actualOtherError =
                manager.handleBlocking(McpTransportContext.EMPTY, GIVEN_REQUEST).block();

        // Then
        then(actualResult).isSameAs(givenResult);
        then(actualOtherError).isSameAs(givenOtherError);
    }

    private DualEraRequestManager givenManager() {
        return new DualEraRequestManager(delegate, McpJsonDefaults.getMapper(), List.of("2025-11-25", "2025-06-18"));
    }
}
