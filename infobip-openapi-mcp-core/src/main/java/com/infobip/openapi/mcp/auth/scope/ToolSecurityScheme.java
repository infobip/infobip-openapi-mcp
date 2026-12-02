package com.infobip.openapi.mcp.auth.scope;

import java.util.List;
import java.util.Map;

/**
 * One entry of the per-tool {@code _meta.securitySchemes} advertisement. The advertised types form a
 * closed set; {@link #toWire()} projects an entry onto its over-the-wire map shape.
 */
public sealed interface ToolSecurityScheme {

    /**
     * The entry as it appears under the {@code securitySchemes} metadata key.
     */
    Map<String, Object> toWire();

    /**
     * The {@code noauth} option, offered for operations the specification permits to be called
     * without credentials.
     */
    record NoAuthentication() implements ToolSecurityScheme {

        @Override
        public Map<String, Object> toWire() {
            return Map.of("type", "noauth");
        }
    }

    /**
     * The {@code oauth2} option, carrying the sorted scopes the operation references plus the
     * configured mandatory ones.
     *
     * @param scopes the advertised scopes, possibly empty when the referenced scheme declares none
     */
    record OAuth2(List<String> scopes) implements ToolSecurityScheme {

        @Override
        public Map<String, Object> toWire() {
            return Map.of("type", "oauth2", "scopes", scopes);
        }
    }
}
