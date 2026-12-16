package com.infobip.openapi.mcp.auth.jwt;

import com.infobip.openapi.mcp.auth.oauth.OAuthServerClient;
import com.infobip.openapi.mcp.auth.oauth.OAuthServerException;
import com.nimbusds.jose.util.Resource;
import com.nimbusds.jose.util.ResourceRetriever;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;

/**
 * Nimbus {@link ResourceRetriever} that downloads resources, such as the JWK set, through
 * {@link OAuthServerClient}. This keeps timeouts and the HTTP stack consistent with other calls made to the
 * authorization server.
 */
class RestClientResourceRetriever implements ResourceRetriever {

    private final OAuthServerClient oAuthServerClient;

    RestClientResourceRetriever(OAuthServerClient oAuthServerClient) {
        this.oAuthServerClient = oAuthServerClient;
    }

    @Override
    public Resource retrieveResource(URL url) throws IOException {
        try {
            return new Resource(oAuthServerClient.get(url.toURI()), null);
        } catch (OAuthServerException | URISyntaxException e) {
            throw new IOException("Failed to retrieve " + url + ": " + e.getMessage(), e);
        }
    }
}
