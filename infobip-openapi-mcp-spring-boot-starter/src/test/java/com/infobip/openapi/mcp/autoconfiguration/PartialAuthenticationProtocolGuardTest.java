package com.infobip.openapi.mcp.autoconfiguration;

import static com.infobip.openapi.mcp.auth.AuthProperties.ChallengePlanePreference.HTTP;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.BDDAssertions.then;

import com.infobip.openapi.mcp.auth.AuthProperties;
import com.infobip.openapi.mcp.auth.web.PartialAuthChallengeFilter;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties.ServerProtocol;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;

/**
 * Partial authentication on the legacy SSE protocol can never produce an HTTP challenge (tool results
 * travel on the long-lived GET stream), so the bean factory must fail startup instead of registering a
 * half-working delivery filter; on the streamable protocol the filter registers as usual.
 */
class PartialAuthenticationProtocolGuardTest {

    private final AuthConfiguration.PartialAuthentication partialAuthentication =
            new AuthConfiguration.PartialAuthentication();

    @Test
    void shouldFailStartupOnSseProtocol() {
        var serverProperties = new McpServerProperties();
        serverProperties.setProtocol(ServerProtocol.SSE);

        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> registerDeliveryFilter(serverProperties))
                .withMessageContaining("infobip.openapi.mcp.security.auth.partial")
                .withMessageContaining("STREAMABLE or STATELESS");
    }

    @Test
    void shouldRegisterDeliveryFilterOnStreamableProtocol() {
        var registration = registerDeliveryFilter(new McpServerProperties());

        then(registration.isEnabled()).isTrue();
        then(registration.getFilter()).isInstanceOf(PartialAuthChallengeFilter.class);
        then(registration.getUrlPatterns()).containsExactly("/mcp");
    }

    private FilterRegistrationBean<PartialAuthChallengeFilter> registerDeliveryFilter(
            McpServerProperties serverProperties) {
        var authProperties = new AuthProperties(
                true, null, null, null, false, null, new AuthProperties.Partial(true, HTTP, null, List.of()));
        // the writer is only held by the filter, never exercised during registration
        return partialAuthentication.partialAuthChallengeFilterRegistration(
                authProperties,
                null,
                serverProperties,
                Optional.empty(),
                Optional.of(new McpServerStreamableHttpProperties()),
                Optional.empty());
    }
}
