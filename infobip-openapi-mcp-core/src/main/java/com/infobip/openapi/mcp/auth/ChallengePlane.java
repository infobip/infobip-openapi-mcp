package com.infobip.openapi.mcp.auth;

/** The plane on which a downstream API authorization failure reaches the MCP client. */
public enum ChallengePlane {

    /** HTTP {@code 401}/{@code 403} + {@code WWW-Authenticate}, what Claude-family hosts act on. */
    HTTP,

    /** {@code isError} result carrying {@code _meta["mcp/www_authenticate"]}, what ChatGPT connectors act on. */
    IN_META
}
