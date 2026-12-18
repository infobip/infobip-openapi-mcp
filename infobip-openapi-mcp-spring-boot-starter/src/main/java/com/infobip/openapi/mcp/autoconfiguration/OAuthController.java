package com.infobip.openapi.mcp.autoconfiguration;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.infobip.openapi.mcp.auth.OAuthProperties;
import com.infobip.openapi.mcp.auth.oauth.AuthorizationServerMetadata;
import com.infobip.openapi.mcp.auth.oauth.OAuthServerClient;
import com.infobip.openapi.mcp.auth.oauth.OAuthServerException;
import com.infobip.openapi.mcp.auth.scope.ScopeDiscoveryService;
import com.infobip.openapi.mcp.error.ErrorModelWriter;
import com.infobip.openapi.mcp.util.XForwardedHostCalculator;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerStdioDisabledCondition;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Conditional({OAuthEnabledCondition.class, McpServerStdioDisabledCondition.class})
public class OAuthController {

    private static final Logger LOGGER = LoggerFactory.getLogger(OAuthController.class);

    private final OAuthServerClient oAuthServerClient;
    private final OAuthProperties oAuthProperties;
    private final ObjectMapper objectMapper;
    private final ErrorModelWriter errorModelWriter;
    private final Optional<ScopeDiscoveryService> scopeDiscoveryServiceOptional;
    private final XForwardedHostCalculator xForwardedHostCalculator;
    private final McpServerProperties mcpServerProperties;

    public static final String OAUTH_AUTHORIZATION_SERVER_WELL_KNOWN_PATH =
            OAuthProperties.OAUTH_AUTHORIZATION_SERVER_WELL_KNOWN_PATH;
    public static final String OPENID_CONFIGURATION_WELL_KNOWN_PATH =
            OAuthProperties.OPENID_CONFIGURATION_WELL_KNOWN_PATH;
    public static final String OAUTH_PROTECTED_RESOURCE_WELL_KNOWN_PATH = OAuthProperties.WELL_KNOWN_PATH;

    /**
     * @see <a href="https://www.rfc-editor.org/rfc/rfc9728.txt">RFC 9728</a>
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProtectedResource(
            String resource,
            String resource_name,
            Collection<String> authorization_servers,
            Collection<String> bearer_methods_supported,
            Collection<String> scopes_supported) {
        public ProtectedResource(String resource, String mcpServerName, URI oauthBaseUrl, Collection<String> scopes) {
            this(resource, mcpServerName, List.of(oauthBaseUrl.toString()), List.of("header"), scopes);
        }
    }

    public OAuthController(
            OAuthServerClient oAuthServerClient,
            OAuthProperties oAuthProperties,
            ObjectMapper objectMapper,
            ErrorModelWriter errorModelWriter,
            Optional<ScopeDiscoveryService> scopeDiscoveryServiceOptional,
            XForwardedHostCalculator xForwardedHostCalculator,
            McpServerProperties mcpServerProperties) {
        this.oAuthServerClient = oAuthServerClient;
        this.oAuthProperties = oAuthProperties;
        this.objectMapper = objectMapper;
        this.errorModelWriter = errorModelWriter;
        this.scopeDiscoveryServiceOptional = scopeDiscoveryServiceOptional;
        this.xForwardedHostCalculator = xForwardedHostCalculator;
        this.mcpServerProperties = mcpServerProperties;
    }

    @GetMapping(path = OAUTH_AUTHORIZATION_SERVER_WELL_KNOWN_PATH)
    public ResponseEntity<String> getOauthAuthorizationServer() {
        return respond(OAuthServerClient::getOauthAuthorizationServer, OAUTH_AUTHORIZATION_SERVER_WELL_KNOWN_PATH);
    }

    @GetMapping(path = OPENID_CONFIGURATION_WELL_KNOWN_PATH)
    public ResponseEntity<String> getOpenidConfiguration() {
        return respond(OAuthServerClient::getOpenIdConfiguration, OPENID_CONFIGURATION_WELL_KNOWN_PATH);
    }

    @GetMapping(path = OAUTH_PROTECTED_RESOURCE_WELL_KNOWN_PATH, produces = "application/json;charset=UTF-8")
    public ProtectedResource getProtectedResource(HttpServletRequest request) {
        return new ProtectedResource(
                xForwardedHostCalculator.hostWithRootPathBuilder(request).toUriString(),
                mcpServerProperties.getName(),
                oAuthProperties.url(),
                scopeDiscoveryServiceOptional
                        .map(ScopeDiscoveryService::getDiscoveredScopes)
                        .filter(scopes -> !scopes.isEmpty())
                        .orElse(null));
    }

    @FunctionalInterface
    private interface MetadataSource {
        AuthorizationServerMetadata get(OAuthServerClient client) throws OAuthServerException;
    }

    private ResponseEntity<String> respond(MetadataSource source, String path) {
        var responseContentType = new MediaType(APPLICATION_JSON.getType(), APPLICATION_JSON.getSubtype(), UTF_8);

        try {
            var jsonResponse = source.get(oAuthServerClient).json();

            if (scopeDiscoveryServiceOptional.isEmpty()) {
                return ResponseEntity.ok().contentType(responseContentType).body(jsonResponse);
            }

            var discoveredScopes = scopeDiscoveryServiceOptional.get().getDiscoveredScopes();

            var json = (ObjectNode) objectMapper.readTree(jsonResponse);
            json.putPOJO("scopes_supported", discoveredScopes);
            return ResponseEntity.ok().contentType(responseContentType).body(json.toString());
        } catch (JacksonException | OAuthServerException e) {
            LOGGER.error("Error serving well-known endpoint: {}", path, e);
            var errorResponse = errorModelWriter.writeErrorModelAsJson(HttpStatus.INTERNAL_SERVER_ERROR);
            return ResponseEntity.internalServerError()
                    .contentType(responseContentType)
                    .body(errorResponse);
        }
    }
}
