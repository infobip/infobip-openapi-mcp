package com.infobip.openapi.mcp.auth.scope;

import java.util.List;
import java.util.Map;

/** One entry of the per-tool {@code _meta.securitySchemes} advertisement. */
public sealed interface ToolSecurityScheme {

    Map<String, Object> toWire();

    record NoAuthentication() implements ToolSecurityScheme {

        @Override
        public Map<String, Object> toWire() {
            return Map.of("type", "noauth");
        }
    }

    record OAuth2(List<String> scopes) implements ToolSecurityScheme {

        @Override
        public Map<String, Object> toWire() {
            return Map.of("type", "oauth2", "scopes", scopes);
        }
    }
}
