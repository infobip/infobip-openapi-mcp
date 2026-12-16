package com.infobip.openapi.mcp.auth.jwt;

import com.nimbusds.jwt.JWTClaimsSet;
import org.jspecify.annotations.Nullable;

/**
 * Outcome of {@link JwtVerifier#verify(String)}.
 */
public sealed interface JwtVerificationResult {

    /**
     * The credential is a valid token.
     *
     * @param claims the verified claims of the token
     */
    record Valid(JWTClaimsSet claims) implements JwtVerificationResult {}

    /**
     * The credential was rejected. The client is answered with {@code 401 Unauthorized}.
     *
     * @param reason  bounded classification of the failure, also used as a metric tag
     * @param message human-readable description for logs; must not contain the token
     */
    record Invalid(Reason reason, String message) implements JwtVerificationResult {

        /**
         * Bounded set of rejection reasons.
         */
        public enum Reason {
            /** The credential is not a {@code Bearer} token. */
            NOT_BEARER,
            /** The token is not a well-formed JWT. */
            MALFORMED,
            /** The token is unsigned, encrypted, or signed with an algorithm that is not accepted. */
            UNSUPPORTED_ALGORITHM,
            /** The signature does not match, or no key that could verify it was found. */
            SIGNATURE_INVALID,
            /** The token has expired. */
            EXPIRED,
            /** A claim was rejected: issuer, audience, validity start or a missing required claim. */
            INVALID_CLAIMS,
            /** The token could not be verified for any other reason. */
            OTHER
        }
    }

    /**
     * The credential could not be verified because of a problem that is not the client's fault, for example the
     * authorization server cannot be reached. The client is answered with {@code 502 Bad Gateway}.
     *
     * @param message human-readable description for logs
     * @param cause   the underlying problem, if any
     */
    record Unavailable(String message, @Nullable Throwable cause) implements JwtVerificationResult {}
}
