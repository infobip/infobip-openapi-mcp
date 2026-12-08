package com.infobip.openapi.mcp.auth.web;

import static org.assertj.core.api.BDDAssertions.then;

import com.infobip.openapi.mcp.auth.AuthProperties;
import com.infobip.openapi.mcp.openapi.OpenApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.test.context.ActiveProfiles;

/**
 * Proves that {@code auth-url} is truly optional with partial authentication on the HTTP challenge plane: the context starts with
 * authentication enabled, no {@code auth-url} configured at all. With the previous mandatory {@code auth-url}
 * validation the context would fail to start. The credential-validation filter is not registered with partial
 * authentication; the challenge delivery filter is.
 */
@ActiveProfiles("test-partial-auth-claude")
class PartialAuthClaudeAuthUrlOptionalTest extends OpenApiTestBase {

    @Test
    void shouldStartWithoutAuthUrlAndRegisterDeliveryFilterOnly() {
        // Then
        var authProperties = applicationContext.getBean(AuthProperties.class);
        then(authProperties.partial().enabled()).isTrue();
        then(authProperties.partial().challengePlane()).isEqualTo(AuthProperties.ChallengePlanePreference.HTTP);
        then(authProperties.authUrl()).isNull();
        var registeredFilters = applicationContext.getBeansOfType(FilterRegistrationBean.class).values().stream()
                .map(FilterRegistrationBean::getFilter)
                .map(bean -> (Class) bean.getClass())
                .toList();
        then(registeredFilters).contains(PartialAuthChallengeFilter.class);
        then(registeredFilters).doesNotContain(InitialAuthenticationFilter.class);
    }
}
