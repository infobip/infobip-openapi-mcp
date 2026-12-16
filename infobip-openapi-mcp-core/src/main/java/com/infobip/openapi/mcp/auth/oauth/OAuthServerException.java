package com.infobip.openapi.mcp.auth.oauth;

/**
 * Thrown when a document cannot be obtained from the authorization server or is not usable.
 */
public class OAuthServerException extends Exception {

    public OAuthServerException(String message) {
        super(message);
    }

    public OAuthServerException(String message, Throwable cause) {
        super(message, cause);
    }
}
