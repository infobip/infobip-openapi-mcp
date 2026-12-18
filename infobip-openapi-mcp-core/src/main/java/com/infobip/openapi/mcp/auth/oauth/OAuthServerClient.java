package com.infobip.openapi.mcp.auth.oauth;

import com.infobip.openapi.mcp.auth.OAuthProperties;
import com.nimbusds.jose.util.JSONObjectUtils;
import java.net.URI;
import java.text.ParseException;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Client for the metadata documents published by the authorization server configured in
 * {@code infobip.openapi.mcp.security.auth.oauth.url}.
 * <p>
 * Every call fetches the document from the authorization server; nothing is cached by this client.
 * </p>
 */
public class OAuthServerClient {

    private static final Logger LOGGER = LoggerFactory.getLogger(OAuthServerClient.class);

    private final RestClient restClient;
    private final URI openIdConfigurationUri;
    private final URI oauthAuthorizationServerUri;

    public OAuthServerClient(RestClient restClient, OAuthProperties oAuthProperties) {
        this.restClient = restClient;
        this.openIdConfigurationUri =
                wellKnownUri(oAuthProperties, OAuthProperties.OPENID_CONFIGURATION_WELL_KNOWN_PATH);
        this.oauthAuthorizationServerUri =
                wellKnownUri(oAuthProperties, OAuthProperties.OAUTH_AUTHORIZATION_SERVER_WELL_KNOWN_PATH);
    }

    /**
     * Fetches the OpenID Connect configuration ({@code /.well-known/openid-configuration}) of the authorization server.
     *
     * @throws OAuthServerException if the document cannot be fetched or is not a JSON object
     */
    public AuthorizationServerMetadata getOpenIdConfiguration() throws OAuthServerException {
        return parse(openIdConfigurationUri, getBody(openIdConfigurationUri));
    }

    /**
     * Fetches the OAuth 2.0 Authorization Server Metadata ({@code /.well-known/oauth-authorization-server}).
     *
     * @throws OAuthServerException if the document cannot be fetched or is not a JSON object
     */
    public AuthorizationServerMetadata getOauthAuthorizationServer() throws OAuthServerException {
        return parse(oauthAuthorizationServerUri, getBody(oauthAuthorizationServerUri));
    }

    /**
     * Downloads an arbitrary document, such as a JWK set, from the authorization server.
     *
     * @return the response, whose body is never empty
     * @throws OAuthServerException if the document cannot be downloaded or is empty
     */
    public ResponseEntity<String> get(URI uri) throws OAuthServerException {
        ResponseEntity<String> response;
        try {
            response = restClient.get().uri(uri).retrieve().toEntity(String.class);
        } catch (RestClientException e) {
            throw new OAuthServerException("Failed to fetch " + uri + ": " + e.getMessage(), e);
        }
        var body = response.getBody();
        if (body == null || body.isBlank()) {
            throw new OAuthServerException("Empty response from " + uri);
        }
        return response;
    }

    private String getBody(URI uri) throws OAuthServerException {
        return Objects.requireNonNull(get(uri).getBody());
    }

    private static URI wellKnownUri(OAuthProperties oAuthProperties, String path) {
        return UriComponentsBuilder.fromUri(oAuthProperties.url())
                .path(path)
                .build()
                .toUri();
    }

    private static AuthorizationServerMetadata parse(URI uri, String json) throws OAuthServerException {
        Map<String, Object> document;
        try {
            document = JSONObjectUtils.parse(json);
        } catch (ParseException e) {
            throw new OAuthServerException("Response from " + uri + " is not a JSON object", e);
        }
        var issuer = document.get("issuer") instanceof String value && !value.isBlank() ? value : null;
        URI jwksUri = null;
        if (document.get("jwks_uri") instanceof String value) {
            try {
                jwksUri = URI.create(value);
            } catch (IllegalArgumentException e) {
                LOGGER.debug("Ignoring invalid jwks_uri in response from {}", uri);
            }
        }
        return new AuthorizationServerMetadata(json, issuer, jwksUri);
    }
}
