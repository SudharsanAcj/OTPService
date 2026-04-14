package com.org.otp.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("HashingService")
class HashingServiceTest {

    private HashingService hashingService;

    @BeforeEach
    void setUp() {
        hashingService = new HashingService();
    }

    @Test
    @DisplayName("SHA-256 produces 64-character hex string")
    void sha256Length() {
        String hash = hashingService.sha256("hello");
        assertThat(hash).hasSize(64);
        assertThat(hash).matches("[a-f0-9]+");
    }

    @Test
    @DisplayName("SHA-256 is deterministic for same input")
    void sha256Deterministic() {
        String h1 = hashingService.sha256("+919876543210");
        String h2 = hashingService.sha256("+919876543210");
        assertThat(h1).isEqualTo(h2);
    }

    @Test
    @DisplayName("SHA-256 differs for different inputs")
    void sha256DifferentInputs() {
        String h1 = hashingService.sha256("abc");
        String h2 = hashingService.sha256("ABC");
        assertThat(h1).isNotEqualTo(h2);
    }

    @Test
    @DisplayName("SHA-256 known vector: empty string")
    void sha256KnownVector() {
        String hash = hashingService.sha256("");
        assertThat(hash).isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    }

    @Test
    @DisplayName("constantTimeEquals returns true for identical strings")
    void constantTimeEqualsMatch() {
        assertThat(hashingService.constantTimeEquals("abc123", "abc123")).isTrue();
    }

    @Test
    @DisplayName("constantTimeEquals returns false for different strings")
    void constantTimeEqualsMismatch() {
        assertThat(hashingService.constantTimeEquals("abc123", "abc124")).isFalse();
    }

    @Test
    @DisplayName("constantTimeEquals returns false for nulls")
    void constantTimeEqualsNulls() {
        assertThat(hashingService.constantTimeEquals(null, "abc")).isFalse();
        assertThat(hashingService.constantTimeEquals("abc", null)).isFalse();
        assertThat(hashingService.constantTimeEquals(null, null)).isFalse();
    }
}
