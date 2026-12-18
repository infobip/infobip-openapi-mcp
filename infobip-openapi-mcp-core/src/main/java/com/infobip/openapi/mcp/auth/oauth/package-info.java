/**
 * Access to the authorization server that issues the tokens protecting the API.
 * <p>
 * {@link com.infobip.openapi.mcp.auth.oauth.OAuthServerClient} is the single place that knows where the authorization
 * server publishes its metadata documents, fetches them, caches them and handles failures. It is shared by the
 * {@code /.well-known} proxy endpoints and by local JWT verification.
 * </p>
 */
@NullMarked
package com.infobip.openapi.mcp.auth.oauth;

import org.jspecify.annotations.NullMarked;
