package com.infobip.openapi.mcp.modern;

import static org.assertj.core.api.BDDAssertions.then;
import static org.assertj.core.api.BDDAssertions.thenThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.infobip.openapi.mcp.McpRequestContext;
import com.infobip.openapi.mcp.McpRequestContextFactory;
import com.infobip.openapi.mcp.openapi.tool.FullOperation;
import com.infobip.openapi.mcp.openapi.tool.RegisteredTool;
import com.infobip.openapi.mcp.openapi.tool.ToolCallFilter;
import com.infobip.openapi.mcp.openapi.tool.ToolCallFilterChain;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.server.McpSyncNotifier;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.annotation.Order;
import org.springframework.web.context.request.RequestContextHolder;

@ExtendWith(MockitoExtension.class)
class ModernToolSpecBuilderTest {

    private static final McpSchema.Tool GIVEN_TOOL = McpSchema.Tool.builder()
            .name("get_messages")
            .description("List messages")
            .inputSchema(Map.of("type", "object"))
            .build();

    private final McpRequestContextFactory contextFactory = new McpRequestContextFactory();

    @Order(1)
    static class ShortCircuitingFilter implements ToolCallFilter {
        @Override
        public McpSchema.CallToolResult doFilter(
                McpRequestContext ctx, McpSchema.CallToolRequest req, ToolCallFilterChain chain) {
            return textResult("short-circuited");
        }
    }

    @Test
    void shouldConvertToolDefinition() {
        // Given
        var builder = new ModernToolSpecBuilder(List.of(), contextFactory, true);

        // When
        var actualTool = builder.buildSyncTool(givenRegisteredTool((request, context) -> textResult("ok")));

        // Then
        then(actualTool.definition().name()).isEqualTo("get_messages");
        then(actualTool.definition().description()).isEqualTo("List messages");
        then(actualTool.definition().inputSchema()).isEqualTo(Map.of("type", "object"));
    }

    @Test
    void shouldAnswerWithSingleResultWhenRequestHasNoProgressToken() {
        // Given
        var actualContext = new AtomicReference<McpRequestContext>();
        var builder = new ModernToolSpecBuilder(List.of(), contextFactory, true);
        var tool = builder.buildSyncTool(givenRegisteredTool((request, context) -> {
            actualContext.set(context);
            return textResult("ok");
        }));

        // When
        var actualResponse = tool.handler().call(givenModernContext(null), givenModernRequest(Map.of("limit", 5)));

        // Then
        then(actualResponse).isInstanceOf(McpSyncResponse.Result.class);
        var actualResult = (io.modelcontextprotocol.modern.McpSchema.CallToolResult)
                ((McpSyncResponse.Result<?>) actualResponse).result();
        then(actualResult.content())
                .singleElement()
                .isInstanceOfSatisfying(
                        io.modelcontextprotocol.modern.McpSchema.TextContent.class,
                        content -> then(content.text()).isEqualTo("ok"));
        then(actualContext.get().callToolRequest().arguments()).isEqualTo(Map.of("limit", 5));
        then(actualContext.get().protocolVersion()).isEqualTo("2026-07-28");
        then(actualContext.get().progressNotification()).isNull();
    }

    @Test
    void shouldStreamAndForwardProgressWhenRequestHasProgressToken() {
        // Given
        var builder = new ModernToolSpecBuilder(List.of(), contextFactory, true);
        var tool = builder.buildSyncTool(givenRegisteredTool((request, context) -> {
            context.progressNotification().accept(new McpSchema.ProgressNotification("token", 1.0, 10.0, "working"));
            return textResult("done");
        }));
        var givenNotifier = mock(McpSyncNotifier.class);

        // When
        var actualResponse = tool.handler().call(givenModernContext("token"), givenModernRequest(Map.of()));

        // Then
        then(actualResponse).isInstanceOf(McpSyncResponse.Streaming.class);
        var actualResult =
                ((McpSyncResponse.Streaming<?>) actualResponse).body().run(givenNotifier);
        then(actualResult).isInstanceOf(io.modelcontextprotocol.modern.McpSchema.CallToolResult.class);
        verify(givenNotifier).progress(1.0, 10.0, "working");
    }

    @Test
    void shouldAnswerWithSingleResultWhenProgressNotificationsAreDisabled() {
        // Given
        var builder = new ModernToolSpecBuilder(List.of(), contextFactory, false);
        var tool = builder.buildSyncTool(givenRegisteredTool((request, context) -> textResult("ok")));

        // When
        var actualResponse = tool.handler().call(givenModernContext("token"), givenModernRequest(Map.of()));

        // Then
        then(actualResponse).isInstanceOf(McpSyncResponse.Result.class);
    }

    @Test
    void shouldRunToolCallFilters() {
        // Given
        var builder = new ModernToolSpecBuilder(List.of(new ShortCircuitingFilter()), contextFactory, true);
        var tool = builder.buildSyncTool(givenRegisteredTool((request, context) -> textResult("from API")));

        // When
        var actualResponse = tool.handler().call(givenModernContext(null), givenModernRequest(Map.of()));

        // Then
        var actualResult = (io.modelcontextprotocol.modern.McpSchema.CallToolResult)
                ((McpSyncResponse.Result<?>) actualResponse).result();
        then(actualResult.content())
                .singleElement()
                .isInstanceOfSatisfying(
                        io.modelcontextprotocol.modern.McpSchema.TextContent.class,
                        content -> then(content.text()).isEqualTo("short-circuited"));
    }

    @Test
    void shouldTranslateProtocolErrors() {
        // Given
        var builder = new ModernToolSpecBuilder(List.of(), contextFactory, true);
        var tool = builder.buildSyncTool(givenRegisteredTool((request, context) -> {
            throw McpError.builder(McpSchema.ErrorCodes.INVALID_PARAMS)
                    .message("Bad input")
                    .build();
        }));

        // When / Then
        thenThrownBy(() -> tool.handler().call(givenModernContext(null), givenModernRequest(Map.of())))
                .isInstanceOfSatisfying(McpException.class, exception -> {
                    then(exception.error().code()).isEqualTo(McpSchema.ErrorCodes.INVALID_PARAMS);
                    then(exception.error().message()).isEqualTo("Bad input");
                });
    }

    private static RegisteredTool givenRegisteredTool(
            java.util.function.BiFunction<McpSchema.CallToolRequest, McpRequestContext, McpSchema.CallToolResult>
                    handler) {
        return new RegisteredTool(
                GIVEN_TOOL,
                handler,
                new FullOperation("/messages", PathItem.HttpMethod.GET, new Operation(), new OpenAPI()));
    }

    private static McpSchema.CallToolResult textResult(String text) {
        return McpSchema.CallToolResult.builder()
                .content(List.of(new McpSchema.TextContent(text)))
                .isError(false)
                .build();
    }

    private static io.modelcontextprotocol.modern.server.McpRequestContext givenModernContext(Object progressToken) {
        RequestContextHolder.resetRequestAttributes();
        var context = mock(io.modelcontextprotocol.modern.server.McpRequestContext.class);
        given(context.protocolVersion()).willReturn("2026-07-28");
        org.mockito.Mockito.lenient().when(context.progressToken()).thenReturn(progressToken);
        return context;
    }

    private static io.modelcontextprotocol.modern.McpSchema.CallToolRequest givenModernRequest(
            Map<String, Object> arguments) {
        return io.modelcontextprotocol.modern.McpSchema.CallToolRequest.builder("get_messages")
                .arguments(arguments)
                .build();
    }
}
