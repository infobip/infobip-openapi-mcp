package com.infobip.openapi.mcp.auth;

import static org.assertj.core.api.BDDAssertions.then;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class AuthPropertiesValidationTest {

    private static final URI URL = URI.create("https://auth.example.com");

    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    void shouldRequireAuthUrlWhenJwtVerificationIsDisabled() {
        // Given
        var givenProperties = authProperties(null, oauth(true, jwtVerification(false, List.of())));

        // When
        var actual = validator.validate(givenProperties);

        // Then
        then(actual)
                .extracting(violation -> violation.getMessage())
                .containsExactly("auth-url must be configured unless JWT verification is enabled");
    }

    @Test
    void shouldNotRequireAuthUrlWhenJwtVerificationIsEnabled() {
        // Given
        var givenProperties = authProperties(null, oauth(true, jwtVerification(true, List.of("aud"))));

        // When
        var actual = validator.validate(givenProperties);

        // Then
        then(actual).isEmpty();
    }

    @Test
    void shouldAcceptAuthUrlWhenJwtVerificationIsDisabled() {
        // Given
        var givenProperties = authProperties(URL, oauth(true, jwtVerification(false, List.of())));

        // When
        var actual = validator.validate(givenProperties);

        // Then
        then(actual).isEmpty();
    }

    @Test
    void shouldRequireAudienceWhenJwtVerificationIsEnabled() {
        // Given
        var givenProperties = authProperties(null, oauth(true, jwtVerification(true, List.of())));

        // When
        var actual = validator.validate(givenProperties);

        // Then
        then(actual)
                .extracting(violation -> violation.getMessage())
                .containsExactly("At least one audience must be configured when JWT verification is enabled");
    }

    @Test
    void shouldRejectBlankAudienceWhenJwtVerificationIsEnabled() {
        // Given
        var givenProperties = authProperties(null, oauth(true, jwtVerification(true, List.of(" "))));

        // When
        var actual = validator.validate(givenProperties);

        // Then
        then(actual).hasSize(1);
    }

    @Test
    void shouldRequireOAuthToBeEnabledForJwtVerification() {
        // Given
        var givenProperties = authProperties(URL, oauth(false, jwtVerification(true, List.of("aud"))));

        // When
        var actual = validator.validate(givenProperties);

        // Then
        then(actual)
                .extracting(violation -> violation.getMessage())
                .containsExactly("JWT verification requires OAuth to be enabled");
    }

    @Test
    void shouldRejectNegativeClockSkew() {
        // Given
        var givenProperties = authProperties(
                null, oauth(true, new JwtVerificationProperties(true, List.of("aud"), Duration.ofSeconds(-1))));

        // When
        var actual = validator.validate(givenProperties);

        // Then
        then(actual).extracting(violation -> violation.getMessage()).containsExactly("Clock skew must not be negative");
    }

    @Test
    void shouldDefaultToJwtVerificationDisabled() {
        // When
        var actual = oauth(true, null);

        // Then
        then(actual.jwtVerification().enabled()).isFalse();
        then(actual.jwtVerification().clockSkew()).isEqualTo(Duration.ofSeconds(60));
    }

    private static AuthProperties authProperties(URI authUrl, OAuthProperties oauth) {
        return new AuthProperties(true, authUrl, null, null, false, oauth);
    }

    private static OAuthProperties oauth(boolean enabled, JwtVerificationProperties jwtVerification) {
        return new OAuthProperties(enabled, URL, null, null, null, null, jwtVerification);
    }

    private static JwtVerificationProperties jwtVerification(boolean enabled, List<String> audience) {
        return new JwtVerificationProperties(enabled, audience, null);
    }
}
