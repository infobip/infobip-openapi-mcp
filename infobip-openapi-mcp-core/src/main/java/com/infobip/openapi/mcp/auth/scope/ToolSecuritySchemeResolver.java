package com.infobip.openapi.mcp.auth.scope;

import com.infobip.openapi.mcp.auth.scope.ToolSecurityScheme.NoAuthentication;
import com.infobip.openapi.mcp.auth.scope.ToolSecurityScheme.OAuth2;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Resolves the per-tool {@code _meta.securitySchemes} advertisement from the operation's own security
 * declarations: {@code noauth} when its effective security permits anonymous calls, {@code oauth2} when it
 * references a scope-bearing scheme or the deployment configures mandatory scopes. Reading scopes out of
 * the specification lives exclusively in {@link ScopeDiscoveryService}; this class only decides which
 * options the operation advertises and assembles them.
 */
public class ToolSecuritySchemeResolver {

    private final Optional<ScopeDiscoveryService> scopeDiscoveryService;

    public ToolSecuritySchemeResolver(Optional<ScopeDiscoveryService> scopeDiscoveryService) {
        this.scopeDiscoveryService = scopeDiscoveryService;
    }

    public Optional<List<ToolSecurityScheme>> resolve(OpenAPI openApi, Operation operation) {
        return scopeDiscoveryService
                .filter(service -> !service.scopeExtensions().isEmpty())
                .map(service -> service.readExtensionScopes(operation))
                .map(declaredScopes ->
                        declaredScopes.isEmpty() ? advertisement(true, null) : advertisement(false, declaredScopes))
                .orElseGet(() -> resolveFromSecurity(openApi, operation));
    }

    private Optional<List<ToolSecurityScheme>> resolveFromSecurity(OpenAPI openApi, Operation operation) {
        var scopeSchemeNames = ScopeDiscoveryService.namesOfScopeBearingSchemes(openApi);
        var effectiveSecurity = operation.getSecurity() != null ? operation.getSecurity() : openApi.getSecurity();
        if (effectiveSecurity == null || effectiveSecurity.isEmpty()) {
            return advertisement(true, null);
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
        return advertisement(anonymousAllowed, oauthReferenced ? scopes : null);
    }

    /**
     * Assembles the advertisement; a {@code null} scopes argument means the operation references no
     * scope-bearing scheme, while mandatory scopes still make OAuth2 an option.
     */
    private Optional<List<ToolSecurityScheme>> advertisement(
            boolean anonymousAllowed, @Nullable Collection<String> referencedScopes) {
        var mandatoryScopes = scopeDiscoveryService
                .map(ScopeDiscoveryService::mandatoryScopes)
                .orElse(List.of());
        var oauthAdvertised = referencedScopes != null || !mandatoryScopes.isEmpty();
        if (!anonymousAllowed && !oauthAdvertised) {
            return Optional.empty();
        }

        var schemes = new ArrayList<ToolSecurityScheme>();
        if (anonymousAllowed) {
            schemes.add(new NoAuthentication());
        }
        if (oauthAdvertised) {
            var scopes = new LinkedHashSet<String>();
            if (referencedScopes != null) {
                scopes.addAll(referencedScopes);
            }
            scopes.addAll(mandatoryScopes);
            schemes.add(new OAuth2(scopes.stream().sorted().toList()));
        }
        return Optional.of(List.copyOf(schemes));
    }
}
