package com.infobip.openapi.mcp.auth.jwt;

import static org.assertj.core.api.BDDAssertions.then;

import com.infobip.openapi.mcp.auth.JwtVerificationProperties;
import com.infobip.openapi.mcp.auth.MutableClock;
import com.infobip.openapi.mcp.auth.jwt.JwtVerificationResult.Invalid;
import com.infobip.openapi.mcp.auth.jwt.JwtVerificationResult.Invalid.Reason;
import com.infobip.openapi.mcp.auth.jwt.JwtVerificationResult.Unavailable;
import com.infobip.openapi.mcp.auth.jwt.JwtVerificationResult.Valid;
import com.infobip.openapi.mcp.infrastructure.metrics.MetricService;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.BDDMockito;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NimbusJwtVerifierTest {

    private static final String ISSUER = "https://issuer.example.com";
    private static final String AUDIENCE = "https://mcp.example.com";
    private static final String KEY_ID = "test-key";
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");

    private static RSAKey rsaKey;
    private static ECKey ecKey;

    @Mock
    private MetricService metricService;

    private NimbusJwtVerifier verifier;

    @BeforeEach
    void setUp() throws Exception {
        if (rsaKey == null) {
            rsaKey = new RSAKeyGenerator(2048).keyID(KEY_ID).generate();
            ecKey = new ECKeyGenerator(Curve.P_256).keyID("ec-key").generate();
        }
        verifier = givenVerifier(givenKeys(), List.of(AUDIENCE));
    }

    @Test
    void shouldAcceptValidRsaToken() throws Exception {
        // Given
        var givenToken = rsaToken(claims());

        // When
        var actual = verifier.verify("Bearer " + givenToken);

        // Then
        then(actual).isInstanceOfSatisfying(Valid.class, valid -> {
            then(valid.claims().getIssuer()).isEqualTo(ISSUER);
            then(valid.claims().getClaim("scope")).isEqualTo("read write");
        });
        BDDMockito.then(metricService).should().recordJwtVerification("valid", "none");
    }

    @Test
    void shouldAcceptValidEcToken() throws Exception {
        // Given
        var givenToken = sign(new ECDSASigner(ecKey), JWSAlgorithm.ES256, "ec-key", claims());

        // When
        var actual = verifier.verify("Bearer " + givenToken);

        // Then
        then(actual).isInstanceOf(Valid.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bearer", "bearer", "BEARER"})
    void shouldAcceptBearerPrefixIgnoringCase(String givenPrefix) throws Exception {
        // Given
        var givenToken = rsaToken(claims());

        // When
        var actual = verifier.verify(givenPrefix + " " + givenToken + "  ");

        // Then
        then(actual).isInstanceOf(Valid.class);
    }

    @Test
    void shouldAcceptTokenWhenAnyAudienceMatches() throws Exception {
        // Given
        var givenToken = rsaToken(claims(builder -> builder.audience(List.of("other", AUDIENCE))));

        // When
        var actual = verifier.verify("Bearer " + givenToken);

        // Then
        then(actual).isInstanceOf(Valid.class);
    }

    @Test
    void shouldAcceptRecentlyExpiredTokenWithinClockSkew() throws Exception {
        // Given
        var givenToken = rsaToken(claims(builder -> builder.expirationTime(Date.from(NOW.minusSeconds(30)))));

        // When
        var actual = verifier.verify("Bearer " + givenToken);

        // Then
        then(actual).isInstanceOf(Valid.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedClaims")
    void shouldRejectTokenWithInvalidClaims(
            String name, UnaryOperator<JWTClaimsSet.Builder> givenClaimsChange, Reason expectedReason)
            throws Exception {
        // Given
        var givenToken = rsaToken(claims(givenClaimsChange));

        // When
        var actual = verifier.verify("Bearer " + givenToken);

        // Then
        then(actual).isInstanceOfSatisfying(Invalid.class, invalid -> then(invalid.reason())
                .isEqualTo(expectedReason));
        BDDMockito.then(metricService).should().recordJwtVerification("invalid", expectedReason.name());
    }

    static Stream<Arguments> rejectedClaims() {
        return Stream.of(
                Arguments.of(
                        "expired",
                        (UnaryOperator<JWTClaimsSet.Builder>)
                                builder -> builder.expirationTime(Date.from(NOW.minusSeconds(120))),
                        Reason.EXPIRED),
                Arguments.of(
                        "not yet valid",
                        (UnaryOperator<JWTClaimsSet.Builder>)
                                builder -> builder.notBeforeTime(Date.from(NOW.plusSeconds(120))),
                        Reason.INVALID_CLAIMS),
                Arguments.of(
                        "wrong issuer",
                        (UnaryOperator<JWTClaimsSet.Builder>) builder -> builder.issuer("https://evil.example.com"),
                        Reason.INVALID_CLAIMS),
                Arguments.of(
                        "missing issuer",
                        (UnaryOperator<JWTClaimsSet.Builder>) builder -> builder.issuer(null),
                        Reason.INVALID_CLAIMS),
                Arguments.of(
                        "wrong audience",
                        (UnaryOperator<JWTClaimsSet.Builder>) builder -> builder.audience("https://other.example.com"),
                        Reason.INVALID_CLAIMS),
                Arguments.of(
                        "missing audience",
                        (UnaryOperator<JWTClaimsSet.Builder>) builder -> builder.audience((String) null),
                        Reason.INVALID_CLAIMS),
                Arguments.of(
                        "missing expiration",
                        (UnaryOperator<JWTClaimsSet.Builder>) builder -> builder.expirationTime(null),
                        Reason.INVALID_CLAIMS));
    }

    @Test
    void shouldRejectTokenSignedWithDifferentKey() throws Exception {
        // Given
        var givenOtherKey = new RSAKeyGenerator(2048).keyID(KEY_ID).generate();
        var givenToken = sign(new RSASSASigner(givenOtherKey), JWSAlgorithm.RS256, KEY_ID, claims());

        // When
        var actual = verifier.verify("Bearer " + givenToken);

        // Then
        then(actual).isInstanceOfSatisfying(Invalid.class, invalid -> then(invalid.reason())
                .isEqualTo(Reason.SIGNATURE_INVALID));
    }

    @Test
    void shouldRejectTokenWithUnknownKeyId() throws Exception {
        // Given
        var givenToken = sign(new RSASSASigner(rsaKey), JWSAlgorithm.RS256, "unknown-key", claims());

        // When
        var actual = verifier.verify("Bearer " + givenToken);

        // Then
        then(actual).isInstanceOfSatisfying(Invalid.class, invalid -> then(invalid.reason())
                .isEqualTo(Reason.SIGNATURE_INVALID));
    }

    @Test
    void shouldRejectTokenWithTamperedPayload() throws Exception {
        // Given
        var givenParts = rsaToken(claims()).split("\\.");
        var givenForgedClaims =
                claims(builder -> builder.subject("admin")).toPayload().toBase64URL();
        var givenToken = givenParts[0] + "." + givenForgedClaims + "." + givenParts[2];

        // When
        var actual = verifier.verify("Bearer " + givenToken);

        // Then
        then(actual).isInstanceOfSatisfying(Invalid.class, invalid -> then(invalid.reason())
                .isEqualTo(Reason.SIGNATURE_INVALID));
    }

    @Test
    void shouldRejectHmacSignedToken() throws Exception {
        // Given
        var givenSecret = new byte[32];
        java.util.Arrays.fill(givenSecret, (byte) 7);
        var givenToken = sign(new MACSigner(givenSecret), JWSAlgorithm.HS256, KEY_ID, claims());

        // When
        var actual = verifier.verify("Bearer " + givenToken);

        // Then
        then(actual).isInstanceOfSatisfying(Invalid.class, invalid -> then(invalid.reason())
                .isEqualTo(Reason.UNSUPPORTED_ALGORITHM));
    }

    @Test
    void shouldRejectUnsecuredToken() {
        // Given
        var givenToken = new PlainJWT(claims()).serialize();

        // When
        var actual = verifier.verify("Bearer " + givenToken);

        // Then
        then(actual).isInstanceOfSatisfying(Invalid.class, invalid -> then(invalid.reason())
                .isEqualTo(Reason.UNSUPPORTED_ALGORITHM));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Basic dXNlcjpwYXNz", "opaque-api-key", "Bearer", "Token abc"})
    void shouldRejectCredentialThatIsNotBearer(String givenCredential) {
        // When
        var actual = verifier.verify(givenCredential);

        // Then
        then(actual).isInstanceOfSatisfying(Invalid.class, invalid -> then(invalid.reason())
                .isEqualTo(Reason.NOT_BEARER));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bearer opaque-access-token", "Bearer a.b.c", "Bearer "})
    void shouldRejectBearerTokenThatIsNotJwt(String givenCredential) {
        // When
        var actual = verifier.verify(givenCredential);

        // Then
        then(actual).isInstanceOfSatisfying(Invalid.class, invalid -> then(invalid.reason())
                .isEqualTo(Reason.MALFORMED));
    }

    @Test
    void shouldReportUnavailableWhenSigningKeysCannotBeRetrieved() throws Exception {
        // Given
        JWKSource<SecurityContext> givenFailingSource = (selector, context) -> {
            throw new KeySourceException("jwks endpoint is down");
        };
        verifier = givenVerifier(givenFailingSource, List.of(AUDIENCE));
        var givenToken = rsaToken(claims());

        // When
        var actual = verifier.verify("Bearer " + givenToken);

        // Then
        then(actual).isInstanceOf(Unavailable.class);
    }

    @Test
    void shouldRejectTokenWhenNoAudienceIsAccepted() throws Exception {
        // Given
        verifier = givenVerifier(givenKeys(), List.of("another-audience"));
        var givenToken = rsaToken(claims());

        // When
        var actual = verifier.verify("Bearer " + givenToken);

        // Then
        then(actual).isInstanceOfSatisfying(Invalid.class, invalid -> then(invalid.reason())
                .isEqualTo(Reason.INVALID_CLAIMS));
    }

    private static ImmutableJWKSet<SecurityContext> givenKeys() {
        return new ImmutableJWKSet<>(new JWKSet(List.of(rsaKey.toPublicJWK(), ecKey.toPublicJWK())));
    }

    private NimbusJwtVerifier givenVerifier(JWKSource<SecurityContext> jwkSource, List<String> audience) {
        return new NimbusJwtVerifier(
                ISSUER,
                jwkSource,
                new JwtVerificationProperties(true, audience, Duration.ofSeconds(60), null),
                metricService,
                new MutableClock(NOW));
    }

    private static JWTClaimsSet claims() {
        return claims(UnaryOperator.identity());
    }

    private static JWTClaimsSet claims(UnaryOperator<JWTClaimsSet.Builder> change) {
        var builder = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject("user-1")
                .audience(AUDIENCE)
                .claim("scope", "read write")
                .expirationTime(Date.from(NOW.plusSeconds(300)))
                .notBeforeTime(Date.from(NOW.minusSeconds(10)));
        return change.apply(builder).build();
    }

    private static String rsaToken(JWTClaimsSet claims) throws Exception {
        return sign(new RSASSASigner(rsaKey), JWSAlgorithm.RS256, KEY_ID, claims);
    }

    private static String sign(JWSSigner signer, JWSAlgorithm algorithm, String keyId, JWTClaimsSet claims)
            throws Exception {
        var header = new JWSHeader.Builder(algorithm)
                .keyID(keyId)
                .type(JOSEObjectType.JWT)
                .build();
        var jwt = new SignedJWT(header, claims);
        jwt.sign(signer);
        return jwt.serialize();
    }
}
