package com.infobip.openapi.mcp.auth.scope;

import com.infobip.openapi.mcp.auth.scope.ScopeDiscoveryService.OperationScopes;
import com.infobip.openapi.mcp.auth.scope.ToolSecurityScheme.NoAuthentication;
import com.infobip.openapi.mcp.auth.scope.ToolSecurityScheme.OAuth2;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/** Assembles the per-tool {@code _meta.securitySchemes} advertisement from what {@link ScopeDiscoveryService} detects. */
public class ToolSecuritySchemeResolver {

    private final Optional<ScopeDiscoveryService> scopeDiscoveryService;

    public ToolSecuritySchemeResolver(Optional<ScopeDiscoveryService> scopeDiscoveryService) {
        this.scopeDiscoveryService = scopeDiscoveryService;
    }

    public Optional<List<ToolSecurityScheme>> resolve(OpenAPI openApi, Operation operation) {
        var operationScopes = scopeDiscoveryService
                .map(service -> service.operationScopes(openApi, operation))
                .orElseGet(() -> ScopeDiscoveryService.operationScopesFromSecurityRequirements(openApi, operation));
        return advertisement(operationScopes);
    }

    private Optional<List<ToolSecurityScheme>> advertisement(OperationScopes operationScopes) {
        var mandatoryScopes = scopeDiscoveryService
                .map(ScopeDiscoveryService::mandatoryScopes)
                .orElse(List.of());
        var oauthAdvertised = operationScopes.scopes() != null || !mandatoryScopes.isEmpty();
        if (!operationScopes.anonymousAllowed() && !oauthAdvertised) {
            return Optional.empty();
        }

        var schemes = new ArrayList<ToolSecurityScheme>();
        if (operationScopes.anonymousAllowed()) {
            schemes.add(new NoAuthentication());
        }
        if (oauthAdvertised) {
            var scopes = new LinkedHashSet<String>();
            if (operationScopes.scopes() != null) {
                scopes.addAll(operationScopes.scopes());
            }
            scopes.addAll(mandatoryScopes);
            schemes.add(new OAuth2(scopes.stream().sorted().toList()));
        }
        return Optional.of(List.copyOf(schemes));
    }
}
