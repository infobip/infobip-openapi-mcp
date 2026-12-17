package com.infobip.openapi.mcp.auth.oauth;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.BDDAssertions.then;
import static org.assertj.core.api.BDDAssertions.thenThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.infobip.openapi.mcp.auth.OAuthProperties;
import com.infobip.openapi.mcp.config.HttpRequestFactories;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

class OAuthServerClientTest {

    private static final String OPENID_PATH = "/realm/.well-known/openid-configuration";
    private static final String OAUTH_AS_PATH = "/realm/.well-known/oauth-authorization-server";

    private static WireMockServer authorizationServer;
    private OAuthServerClient client;

    @BeforeAll
    static void startAuthorizationServer() {
        // One server for the whole class: every started server takes a port that later tests may be handed again
        authorizationServer = new WireMockServer(wireMockConfig().port(0));
        authorizationServer.start();
    }

    @AfterAll
    static void stopAuthorizationServer() {
        authorizationServer.stop();
    }

    @BeforeEach
    void setUp() {
        authorizationServer.resetAll();
        var oAuthProperties = new OAuthProperties(
                true, URI.create(authorizationServer.baseUrl() + "/realm"), null, null, null, null, null);
        client = new OAuthServerClient(restClient(), oAuthProperties);
    }

    @Test
    void shouldFetchOpenIdConfigurationAndExtractIssuerAndJwksUri() throws Exception {
        // Given
        var givenBody = configuration("https://issuer.example.com", "https://issuer.example.com/jwks");
        givenBody(OPENID_PATH, givenBody);

        // When
        var actual = client.getOpenIdConfiguration();

        // Then
        then(actual)
                .isEqualTo(new AuthorizationServerMetadata(
                        givenBody, "https://issuer.example.com", URI.create("https://issuer.example.com/jwks")));
    }

    @Test
    void shouldFetchOauthAuthorizationServerMetadataFromItsOwnPath() throws Exception {
        // Given
        var givenBody = configuration("https://issuer.example.com", "https://issuer.example.com/jwks");
        givenBody(OAUTH_AS_PATH, givenBody);

        // When
        var actual = client.getOauthAuthorizationServer();

        // Then
        then(actual.json()).isEqualTo(givenBody);
        authorizationServer.verify(0, getRequestedFor(urlEqualTo(OPENID_PATH)));
    }

    @Test
    void shouldKeepTheDocumentVerbatim() throws Exception {
        // Given
        var givenBody = "{ \"issuer\" : \"https://issuer.example.com\",\n \"custom_member\": [1, 2, 3] }";
        givenBody(OPENID_PATH, givenBody);

        // When
        var actual = client.getOpenIdConfiguration();

        // Then
        then(actual.json()).isEqualTo(givenBody);
    }

    @Test
    void shouldAcceptDocumentWithoutIssuerAndJwksUri() throws Exception {
        // Given
        givenBody(OPENID_PATH, "{\"token_endpoint\":\"https://issuer.example.com/token\"}");

        // When
        var actual = client.getOpenIdConfiguration();

        // Then
        then(actual.issuer()).isNull();
        then(actual.jwksUri()).isNull();
    }

    @Test
    void shouldIgnoreJwksUriThatIsNotAValidUri() throws Exception {
        // Given
        givenBody(OPENID_PATH, configuration("https://issuer.example.com", "not a uri"));

        // When
        var actual = client.getOpenIdConfiguration();

        // Then
        then(actual.issuer()).isEqualTo("https://issuer.example.com");
        then(actual.jwksUri()).isNull();
    }

    @Test
    void shouldAcceptIssuerThatDiffersFromConfiguredOAuthUrl() throws Exception {
        // Given
        givenBody(OPENID_PATH, configuration("https://completely-different.example.org", "https://keys.example.org"));

        // When
        var actual = client.getOpenIdConfiguration();

        // Then
        then(actual.issuer()).isEqualTo("https://completely-different.example.org");
    }

    @Test
    void shouldFetchFromAuthorizationServerOnEveryCall() throws Exception {
        // Given
        givenBody(OPENID_PATH, configuration("https://issuer.example.com", "https://issuer.example.com/jwks"));

        // When
        client.getOpenIdConfiguration();
        client.getOpenIdConfiguration();

        // Then
        authorizationServer.verify(2, getRequestedFor(urlEqualTo(OPENID_PATH)));
    }

    @Test
    void shouldFailWhenAuthorizationServerReturnsError() {
        // Given
        givenServerError(OPENID_PATH);

        // When / Then
        thenThrownBy(() -> client.getOpenIdConfiguration()).isInstanceOf(OAuthServerException.class);
    }

    @Test
    void shouldFailWhenResponseIsNotJson() {
        // Given
        givenBody(OPENID_PATH, "<html/>");

        // When / Then
        thenThrownBy(() -> client.getOpenIdConfiguration()).isInstanceOf(OAuthServerException.class);
    }

    @Test
    void shouldFailWhenResponseIsEmpty() {
        // Given
        givenBody(OPENID_PATH, "");

        // When / Then
        thenThrownBy(() -> client.getOpenIdConfiguration()).isInstanceOf(OAuthServerException.class);
    }

    @Test
    void shouldDownloadArbitraryDocument() throws Exception {
        // Given
        givenBody("/realm/jwks", "{\"keys\":[]}");

        // When
        var actual = client.get(URI.create(authorizationServer.baseUrl() + "/realm/jwks"));

        // Then
        then(actual.getBody()).isEqualTo("{\"keys\":[]}");
        then(actual.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
    }

    /**
     * A client with its own connection pool. A shared one would keep connections to servers that were stopped by
     * earlier tests, and fail when a later test gets the same port.
     */
    private static RestClient restClient() {
        return RestClient.builder()
                .requestFactory(HttpRequestFactories.create(Duration.ofSeconds(2), Duration.ofSeconds(2)))
                .build();
    }

    private static String configuration(String issuer, String jwksUri) {
        return "{\"issuer\":\"" + issuer + "\",\"jwks_uri\":\"" + jwksUri + "\"}";
    }

    private void givenBody(String path, String body) {
        authorizationServer.stubFor(get(urlEqualTo(path))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)));
    }

    private void givenServerError(String path) {
        authorizationServer.stubFor(get(urlEqualTo(path)).willReturn(aResponse().withStatus(500)));
    }
}
