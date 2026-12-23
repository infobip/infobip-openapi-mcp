package com.infobip.openapi.mcp.modern;

import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Decides whether an HTTP request to an MCP endpoint that serves both protocol eras belongs to the MCP 2026-07-28
 * server or to the server of the earlier, {@code initialize}-based revisions.
 * <p>
 * Every request of the 2026-07-28 revision carries the {@code MCP-Protocol-Version} header with the revision it
 * follows. Clients on earlier revisions either send no such header (revisions before 2025-06-18, and every
 * {@code initialize} request) or send one of the earlier revisions negotiated in the handshake. A request is
 * therefore routed to the 2026-07-28 server exactly when it has the header and the header names a revision that is
 * not one of the earlier ones, which also covers revisions released after 2026-07-28: the 2026-07-28 server answers
 * them with an {@code UnsupportedProtocolVersion} error listing the revisions it supports.
 * <p>
 * The decision is made on the header alone, without reading the request body, so that a client which sends an
 * earlier revision in the header always reaches the server of the earlier revisions, and can fall back to the
 * {@code initialize} handshake when the 2026-07-28 request it attempted is rejected there.
 */
public final class ModernProtocolRequestMatcher {

    /**
     * The name of the HTTP header that carries the MCP protocol revision of a request.
     */
    public static final String PROTOCOL_VERSION_HEADER = "MCP-Protocol-Version";

    /**
     * The revisions that start with an {@code initialize} handshake.
     */
    public static final Set<String> LEGACY_PROTOCOL_VERSIONS =
            Set.of("2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25");

    private ModernProtocolRequestMatcher() {}

    /**
     * @param protocolVersionHeaders the values of the {@code MCP-Protocol-Version} header of the request
     * @return whether the request belongs to the MCP 2026-07-28 server
     */
    public static boolean isModernRequest(List<String> protocolVersionHeaders) {
        if (protocolVersionHeaders.size() != 1) {
            // No header: an initialize request, or a client on a revision before 2025-06-18. More than one value: an
            // invalid request, which the server of the earlier revisions rejects the same way as before.
            return false;
        }
        return isModernVersion(protocolVersionHeaders.getFirst());
    }

    private static boolean isModernVersion(@Nullable String protocolVersion) {
        if (protocolVersion == null || protocolVersion.isBlank()) {
            return false;
        }
        return !LEGACY_PROTOCOL_VERSIONS.contains(protocolVersion.trim());
    }
}
