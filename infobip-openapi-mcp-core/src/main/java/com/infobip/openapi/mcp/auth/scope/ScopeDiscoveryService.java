package com.infobip.openapi.mcp.auth.scope;

import com.infobip.openapi.mcp.auth.ScopeProperties;
import com.infobip.openapi.mcp.openapi.OpenApiRegistry;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.*;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;

public class ScopeDiscoveryService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ScopeDiscoveryService.class);

    private final ScopeProperties scopeProperties;
    private final OpenApiRegistry openApiRegistry;
    private final MinimalSetCalculator minimalSetCalculator;

    private Set<String> discoveredScopes = null;

    public ScopeDiscoveryService(
            ScopeProperties scopeProperties,
            OpenApiRegistry openApiRegistry,
            MinimalSetCalculator minimalSetCalculator) {
        this.scopeProperties = scopeProperties;
        this.openApiRegistry = openApiRegistry;
        this.minimalSetCalculator = minimalSetCalculator;
    }

    public Set<String> getDiscoveredScopes() {
        if (discoveredScopes == null) {
            discover();
        }
        return discoveredScopes;
    }

    public Set<String> discover() {
        var discoveredScopesList = discoverScopes(openApiRegistry.openApi());
        var scopeSet = calculateScopeSet(discoveredScopesList);

        scopeSet.addAll(mandatoryScopes(scopeProperties));

        var discoverScopesSet = Set.copyOf(scopeSet); // unmodifiable copy
        this.discoveredScopes = discoverScopesSet;

        LOGGER.info("Discovered scopes: {}", discoverScopesSet);

        return discoverScopesSet;
    }

    private List<List<String>> discoverScopesFromExtensions(OpenAPI openApi) {
        var discoveredScopes = new ArrayList<List<String>>();
        for (var pathEntry : openApi.getPaths().entrySet()) {
            for (var operationEntry : pathEntry.getValue().readOperationsMap().entrySet()) {
                var scopes = readExtensionScopes(operationEntry.getValue(), scopeProperties);
                if (!scopes.isEmpty()) {
                    discoveredScopes.add(scopes);
                }
            }
        }
        return discoveredScopes;
    }

    record OperationScopes(
            boolean anonymousAllowed, @Nullable List<String> scopes) {}

    OperationScopes operationScopes(OpenAPI openApi, Operation operation) {
        return scopeProperties.scopeExtensions().isEmpty()
                ? operationScopesFromSecurityRequirements(openApi, operation)
                : operationScopesFromExtension(operation);
    }

    private OperationScopes operationScopesFromExtension(Operation operation) {
        var declaredScopes = readExtensionScopes(operation, scopeProperties);
        return declaredScopes.isEmpty() ? new OperationScopes(true, null) : new OperationScopes(false, declaredScopes);
    }

    static OperationScopes operationScopesFromSecurityRequirements(OpenAPI openApi, Operation operation) {
        var scopeSchemeNames = namesOfScopeBearingSchemes(openApi);
        var effectiveSecurity = operation.getSecurity() != null ? operation.getSecurity() : openApi.getSecurity();
        if (effectiveSecurity == null || effectiveSecurity.isEmpty()) {
            return new OperationScopes(true, null);
        }

        var anonymousAllowed = false;
        var oauthReferenced = false;
        var scopes = new LinkedHashSet<String>();
        for (var requirement : effectiveSecurity) {
            if (requirement.isEmpty()) {
                anonymousAllowed = true;
                continue;
            }
            for (var entry : requirement.entrySet()) {
                if (scopeSchemeNames.contains(entry.getKey())) {
                    oauthReferenced = true;
                    if (entry.getValue() != null) {
                        scopes.addAll(entry.getValue());
                    }
                }
            }
        }
        return new OperationScopes(anonymousAllowed, oauthReferenced ? List.copyOf(scopes) : null);
    }

    /** Scopes an operation declares through the configured {@code scope-extensions} entry, as a list or single string. */
    static List<String> readExtensionScopes(Operation operation, ScopeProperties scopeProperties) {
        var extensions = operation.getExtensions();
        if (extensions == null) {
            return List.of();
        }

        var extensionValue = extensions.get(scopeProperties.scopeExtensions());
        if (extensionValue instanceof List<?> scopes) {
            return scopes.stream()
                    .filter(Objects::nonNull)
                    .map(Object::toString)
                    .filter(scope -> !scope.isBlank())
                    .toList();
        }
        if (extensionValue instanceof String scope && !scope.isBlank()) {
            return List.of(scope);
        }
        return List.of();
    }

    /** Names of the declared security schemes that carry scopes: OAuth2 and OpenID Connect. */
    static Set<String> namesOfScopeBearingSchemes(OpenAPI openApi) {
        var securitySchemes = Optional.of(openApi)
                .map(OpenAPI::getComponents)
                .map(Components::getSecuritySchemes)
                .map(Map::entrySet)
                .orElse(Set.of());

        var names = new HashSet<String>();
        for (var securitySchemeEntry : securitySchemes) {
            var type = securitySchemeEntry.getValue().getType();
            if (type == SecurityScheme.Type.OAUTH2 || type == SecurityScheme.Type.OPENIDCONNECT) {
                names.add(securitySchemeEntry.getKey());
            }
        }
        return names;
    }

    List<String> mandatoryScopes() {
        return mandatoryScopes(scopeProperties);
    }

    static List<String> mandatoryScopes(ScopeProperties scopeProperties) {
        var mandatory = scopeProperties.mandatoryScopes();
        return mandatory.isEmpty()
                ? List.of()
                : Arrays.stream(mandatory.split(",")).toList();
    }

    private List<List<String>> discoverScopesFromSecurity(OpenAPI openApi) {
        var namesOfSchemesThatUseScopes = namesOfScopeBearingSchemes(openApi);

        var globalScopes = extractScopes(namesOfSchemesThatUseScopes, openApi.getSecurity());
        var globalScopesUsed = false;

        var discoveredScopes = new ArrayList<List<String>>();
        for (var pathEntry : openApi.getPaths().entrySet()) {
            for (var operationEntry : pathEntry.getValue().readOperationsMap().entrySet()) {
                var operation = operationEntry.getValue();
                if (operation.getSecurity() != null) {
                    discoveredScopes.addAll(extractScopes(namesOfSchemesThatUseScopes, operation.getSecurity()));
                } else {
                    globalScopesUsed = true;
                }
            }
        }

        if (globalScopesUsed) {
            discoveredScopes.addAll(globalScopes);
        }

        return discoveredScopes;
    }

    private List<? extends List<String>> extractScopes(
            Set<String> namesOfSchemesThatUseScopes, List<SecurityRequirement> securityRequirements) {
        if (securityRequirements == null) {
            return List.of();
        }

        var result = new ArrayList<List<String>>();
        for (var securityRequirement : securityRequirements) {
            if (securityRequirement.isEmpty()) {
                // Empty security requirement signals that security requirements
                // are optional. In this case we shouldn't use any scopes.
                return List.of();
            }

            for (var requirementEntry : securityRequirement.entrySet()) {
                var securitySchemeName = requirementEntry.getKey();
                var requirementValues = requirementEntry.getValue();
                var schemeUsesScopes = namesOfSchemesThatUseScopes.contains(securitySchemeName);
                var requirementHasValues = requirementValues != null && !requirementValues.isEmpty();
                if (schemeUsesScopes && requirementHasValues) {
                    result.add(requirementValues);
                }
            }
        }
        return result;
    }

    private List<List<String>> discoverScopes(OpenAPI openApi) {
        if (scopeProperties.scopeExtensions().isEmpty()) {
            return discoverScopesFromSecurity(openApi);
        }
        return discoverScopesFromExtensions(openApi);
    }

    private Set<String> calculateScopeSet(List<List<String>> discoveredScopes) {
        if (scopeProperties.calculateMinimalScopes() != ScopeProperties.ScopeAlgorithm.NONE) {
            return minimalSetCalculator.calculateMinimalScopes(
                    discoveredScopes, scopeProperties.calculateMinimalScopes());
        }
        return calculateUnionSet(discoveredScopes);
    }

    private Set<String> calculateUnionSet(List<List<String>> discoveredScopes) {
        return discoveredScopes.stream().flatMap(List::stream).collect(Collectors.toSet());
    }

    @EventListener(ContextRefreshedEvent.class)
    private void onApplicationReady() {
        this.discover();
    }
}
