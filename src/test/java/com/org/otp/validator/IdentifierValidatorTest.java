package com.org.otp.validator;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("IdentifierValidator")
class IdentifierValidatorTest {

    private static Validator validator;

    record TestRecord(@ValidIdentifier String identifier) {}

    @BeforeAll
    static void setUp() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "+919876543210",
            "+12025551234",
            "+447911123456",
            "user@example.com",
            "test.email+tag@sub.domain.org"
    })
    @DisplayName("valid identifiers pass validation")
    void validIdentifiers(String identifier) {
        Set<ConstraintViolation<TestRecord>> violations = validator.validate(new TestRecord(identifier));
        assertThat(violations).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "9876543210",         // missing +
            "+0000000000",        // invalid country code
            "notanemail",         // missing @
            "@nodomain",          // no local part
            "no@",                // no TLD
            "",                   // empty
            "  "                  // blank
    })
    @DisplayName("invalid identifiers fail validation")
    void invalidIdentifiers(String identifier) {
        Set<ConstraintViolation<TestRecord>> violations = validator.validate(new TestRecord(identifier));
        assertThat(violations).isNotEmpty();
    }
}
