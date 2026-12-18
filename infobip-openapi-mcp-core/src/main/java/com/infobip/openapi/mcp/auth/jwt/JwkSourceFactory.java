package com.infobip.openapi.mcp.auth.jwt;

import com.infobip.openapi.mcp.auth.oauth.OAuthServerClient;
import com.infobip.openapi.mcp.auth.oauth.OAuthServerException;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.Resource;
import com.nimbusds.jose.util.ResourceRetriever;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Objects;
import org.springframework.http.HttpHeaders;

/**
 * Creates the {@link JWKSource} that serves the signing keys published at a {@code jwks_uri}.
 * <p>
 * The source caches the key set, refreshes it (rate limited) when a token carries an unknown key id, retries failed
 * downloads and keeps serving the last known keys during an outage. Keys are downloaded through
 * {@link OAuthServerClient}.
 * </p>
 */
public final class JwkSourceFactory {

    private static final long CACHE_TTL_MILLIS = Duration.ofMinutes(5).toMillis();
    private static final long REFRESH_TIMEOUT_MILLIS = Duration.ofSeconds(15).toMillis();

    private JwkSourceFactory() {}

    /**
     * Creates a key source for the given {@code jwks_uri}. No request is made until keys are first needed.
     *
     * @throws OAuthServerException if the URI cannot be used to download keys
     */
    public static JWKSource<SecurityContext> create(OAuthServerClient oAuthServerClient, URI jwksUri)
            throws OAuthServerException {
        try {
            return JWKSourceBuilder.create(jwksUri.toURL(), resourceRetrieverBaseOn(oAuthServerClient))
                    .cache(CACHE_TTL_MILLIS, REFRESH_TIMEOUT_MILLIS)
                    .rateLimited(true)
                    .retrying(true)
                    .outageTolerant(true)
                    .build();
        } catch (MalformedURLException | IllegalArgumentException e) {
            throw new OAuthServerException("Invalid 'jwks_uri': " + jwksUri, e);
        }
    }

    private static ResourceRetriever resourceRetrieverBaseOn(OAuthServerClient oAuthServerClient) {
        return url -> {
            try {
                var response = oAuthServerClient.get(url.toURI());
                var contentType = response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE);
                return new Resource(Objects.requireNonNull(response.getBody()), contentType);
            } catch (OAuthServerException | URISyntaxException e) {
                throw new IOException("Failed to retrieve " + url + ": " + e.getMessage(), e);
            }
        };
    }
}
