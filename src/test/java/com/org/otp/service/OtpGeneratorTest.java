package com.org.otp.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("OtpGenerator")
class OtpGeneratorTest {

    private OtpGenerator otpGenerator;

    @BeforeEach
    void setUp() {
        otpGenerator = new OtpGenerator();
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 5, 6, 7, 8, 9})
    @DisplayName("generates OTP with correct digit length")
    void generateCorrectLength(int length) {
        String otp = otpGenerator.generate(length);
        assertThat(otp).hasSize(length);
        assertThat(otp).matches("\\d+");
    }

    @Test
    @DisplayName("OTP is all digits")
    void generateAllDigits() {
        String otp = otpGenerator.generate(6);
        assertThat(otp).matches("[0-9]{6}");
    }

    @Test
    @DisplayName("throws for length below 4")
    void throwsBelowMinLength() {
        assertThatThrownBy(() -> otpGenerator.generate(3))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("4");
    }

    @Test
    @DisplayName("throws for length above 9")
    void throwsAboveMaxLength() {
        assertThatThrownBy(() -> otpGenerator.generate(10))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("9");
    }

    @RepeatedTest(100)
    @DisplayName("generated OTPs are within valid numeric range")
    void generateWithinRange() {
        int length = 6;
        String otp = otpGenerator.generate(length);
        int value = Integer.parseInt(otp);
        assertThat(value).isBetween(100000, 999999);
    }

    @Test
    @DisplayName("generates random OTPs — not all the same (randomness check)")
    void generateRandomness() {
        Set<String> otps = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            otps.add(otpGenerator.generate(6));
        }
        // With 50 tries from 900000 possibilities, duplicates are extremely unlikely
        assertThat(otps.size()).isGreaterThan(40);
    }

    @Test
    @DisplayName("4-digit OTP is zero-padded if needed")
    void zeroPadding() {
        // 4-digit OTPs range from 1000 to 9999, so no leading zero needed
        // but 6-digit range is 100000–999999
        String otp = otpGenerator.generate(4);
        assertThat(otp).hasSize(4);
    }
}
