package com.infobip.openapi.mcp.openapi.tool.registration;

import static org.assertj.core.api.BDDAssertions.then;

import com.infobip.openapi.mcp.openapi.OpenApiTestBase;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.transport.StdioMcpTransport;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * Integration test verifying tool registration for the MCP 2026-07-28 protocol over stdio.
 */
@ActiveProfiles("test-tool-registration-stdio")
@TestPropertySource(properties = "spring.ai.mcp.server.protocol = modern")
class ModernStdioProtocolToolRegistrationTest extends OpenApiTestBase {

    @Test
    void shouldRegisterToolsCorrectlyForModernProtocolOverStdio() {
        // then - verify the modern stdio transport and the modern tool beans are registered
        then(applicationContext.getBeanNamesForType(StdioMcpTransport.class)).hasSize(1);
        then(applicationContext.containsBean("modernToolSpecifications")).isTrue();
        then(applicationContext.containsBean("toolSpecificationsStdio")).isFalse();
        then(applicationContext.containsBean("promptSpecificationsStdio")).isFalse();
        then(applicationContext.containsBean("resourceSpecificationsStdio")).isFalse();
        then(applicationContext.containsBean("resourceTemplateSpecificationsStdio"))
                .isFalse();

        // and - verify correct number of tools and their names
        @SuppressWarnings("unchecked")
        var tools = (List<McpSyncTool>) applicationContext.getBean("modernToolSpecifications", List.class);

        var toolNames = tools.stream().map(tool -> tool.definition().name()).toList();
        then(toolNames).containsExactlyInAnyOrder("get_users", "create_user", "get_user_by_id");
    }
}
