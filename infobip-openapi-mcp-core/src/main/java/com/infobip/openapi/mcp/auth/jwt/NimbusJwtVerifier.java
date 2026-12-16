package com.infobip.openapi.mcp.auth.jwt;

import com.infobip.openapi.mcp.auth.JwtVerificationProperties;
import com.infobip.openapi.mcp.auth.jwt.JwtVerificationResult.Invalid;
import com.infobip.openapi.mcp.auth.jwt.JwtVerificationResult.Invalid.Reason;
import com.infobip.openapi.mcp.auth.jwt.JwtVerificationResult.Unavailable;
import com.infobip.openapi.mcp.auth.jwt.JwtVerificationResult.Valid;
import com.infobip.openapi.mcp.infrastructure.metrics.MetricService;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jose.proc.BadJWSException;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.BadJWTException;
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import com.nimbusds.jwt.proc.ExpiredJWTException;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Default {@link JwtVerifier}, built on Nimbus JOSE + JWT.
 * <p>
 * Verifies that the credential is a {@code Bearer} JWT signed with an RSA or EC key published by the authorization
 * server, and lets Nimbus check the claims: {@code iss} must equal the issuer of the authorization server,
 * {@code aud} must contain one of the configured audiences, {@code exp} is required and not in the past, and
 * {@code nbf}, when present, must not be in the future. Symmetric (HMAC) and unsecured ({@code none}) tokens are
 * always rejected.
 * </p>
 * <p>
 * Neither the token nor its claims are ever logged. The outcome of every verification is reported to
 * {@link MetricService}.
 * </p>
 */
public class NimbusJwtVerifier implements JwtVerifier {

    private static final Logger LOGGER = LoggerFactory.getLogger(NimbusJwtVerifier.class);

    private static final String BEARER_PREFIX = "Bearer ";
    private static final long WARN_INTERVAL_MILLIS = Duration.ofSeconds(30).toMillis();

    private static final Set<JWSAlgorithm> ALLOWED_ALGORITHMS = allowedAlgorithms();

    private final DefaultJWTProcessor<SecurityContext> processor;
    private final MetricService metricService;
    private final Clock clock;
    private final AtomicLong lastKeySourceWarning = new AtomicLong();

    /**
     * @param issuer         the value that the {@code iss} claim of every token must have
     * @param jwkSource      source of the keys that tokens are signed with
     * @param properties     accepted audiences and clock skew
     * @param metricService  receives the outcome of every verification
     */
    public NimbusJwtVerifier(
            String issuer,
            JWKSource<SecurityContext> jwkSource,
            JwtVerificationProperties properties,
            MetricService metricService) {
        this(issuer, jwkSource, properties, metricService, Clock.systemUTC());
    }

    NimbusJwtVerifier(
            String issuer,
            JWKSource<SecurityContext> jwkSource,
            JwtVerificationProperties properties,
            MetricService metricService,
            Clock clock) {
        this.metricService = metricService;
        this.clock = clock;
        this.processor = new DefaultJWTProcessor<>();
        this.processor.setJWSKeySelector(new JWSVerificationKeySelector<>(ALLOWED_ALGORITHMS, jwkSource));
        this.processor.setJWTClaimsSetVerifier(claimsVerifier(issuer, properties, clock));
    }

    private static DefaultJWTClaimsVerifier<SecurityContext> claimsVerifier(
            String issuer, JwtVerificationProperties properties, Clock clock) {
        var verifier =
                new DefaultJWTClaimsVerifier<SecurityContext>(
                        Set.copyOf(properties.audience()),
                        new JWTClaimsSet.Builder().issuer(issuer).build(),
                        Set.of("exp"),
                        Set.of()) {
                    @Override
                    protected Date currentTime() {
                        return Date.from(clock.instant());
                    }
                };
        verifier.setMaxClockSkew(Math.toIntExact(properties.clockSkew().toSeconds()));
        return verifier;
    }

    @Override
    public JwtVerificationResult verify(String credential) {
        var result = doVerify(credential);
        report(result);
        return result;
    }

    private JwtVerificationResult doVerify(String credential) {
        if (!credential.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return new Invalid(Reason.NOT_BEARER, "Credential is not a Bearer token");
        }
        var token = credential.substring(BEARER_PREFIX.length()).trim();

        SignedJWT jwt;
        try {
            if (!(JWTParser.parse(token) instanceof SignedJWT signedJwt)) {
                return new Invalid(Reason.UNSUPPORTED_ALGORITHM, "Token is not a signed JWT");
            }
            jwt = signedJwt;
        } catch (ParseException e) {
            return new Invalid(Reason.MALFORMED, "Token is not a well-formed JWT");
        }

        var algorithm = jwt.getHeader().getAlgorithm();
        if (!ALLOWED_ALGORITHMS.contains(algorithm)) {
            return new Invalid(Reason.UNSUPPORTED_ALGORITHM, "Unsupported signing algorithm " + algorithm);
        }

        JWTClaimsSet claims;
        try {
            claims = processor.process(jwt, null);
        } catch (ExpiredJWTException e) {
            return new Invalid(Reason.EXPIRED, e.getMessage());
        } catch (BadJWTException e) {
            return new Invalid(Reason.INVALID_CLAIMS, e.getMessage());
        } catch (BadJWSException e) {
            return new Invalid(Reason.SIGNATURE_INVALID, e.getMessage());
        } catch (BadJOSEException e) {
            // No key that could verify the signature was found, as unsupported tokens are rejected above
            return new Invalid(Reason.SIGNATURE_INVALID, e.getMessage());
        } catch (KeySourceException e) {
            logKeySourceFailure(e);
            return new Unavailable("Signing keys are not available: " + e.getMessage(), e);
        } catch (JOSEException e) {
            LOGGER.warn("Failed to verify token signature: {}", e.getMessage(), e);
            return new Invalid(Reason.OTHER, "Token signature could not be verified");
        }

        return new Valid(claims);
    }

    private void logKeySourceFailure(KeySourceException e) {
        var now = clock.millis();
        var last = lastKeySourceWarning.get();
        if (now - last >= WARN_INTERVAL_MILLIS && lastKeySourceWarning.compareAndSet(last, now)) {
            LOGGER.warn("Failed to obtain signing keys: {}", e.getMessage(), e);
        } else {
            LOGGER.debug("Failed to obtain signing keys: {}", e.getMessage(), e);
        }
    }

    private void report(JwtVerificationResult result) {
        switch (result) {
            case Valid valid -> metricService.recordJwtVerification("valid", "none");
            case Invalid invalid -> {
                LOGGER.debug("JWT rejected ({}): {}", invalid.reason(), invalid.message());
                metricService.recordJwtVerification("invalid", invalid.reason().name());
            }
            case Unavailable unavailable -> {
                LOGGER.debug("JWT could not be verified: {}", unavailable.message());
                metricService.recordJwtVerification("unavailable", "none");
            }
        }
    }

    private static Set<JWSAlgorithm> allowedAlgorithms() {
        var algorithms = new HashSet<JWSAlgorithm>();
        algorithms.addAll(JWSAlgorithm.Family.RSA);
        algorithms.addAll(JWSAlgorithm.Family.EC);
        return Set.copyOf(algorithms);
    }
}
