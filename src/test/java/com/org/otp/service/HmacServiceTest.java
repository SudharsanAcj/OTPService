package com.org.otp.service;

import com.org.otp.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("HmacService")
class HmacServiceTest {

    private HmacService hmacService;

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties();
        props.setHmac(new AppProperties.Hmac());
        props.getHmac().setSecretKey("test-hmac-secret-key-32chars-xxxx");
        hmacService = new HmacService(props);
    }

    @Test
    @DisplayName("sign produces 64-character hex HMAC")
    void signProducesHex() {
        String hmac = hmacService.sign("tenant1", "identHash", "otpHash", 1234567890L);
        assertThat(hmac).hasSize(64);
        assertThat(hmac).matches("[a-f0-9]+");
    }

    @Test
    @DisplayName("sign is deterministic for same inputs")
    void signDeterministic() {
        String h1 = hmacService.sign("t1", "ih1", "oh1", 100L);
        String h2 = hmacService.sign("t1", "ih1", "oh1", 100L);
        assertThat(h1).isEqualTo(h2);
    }

    @Test
    @DisplayName("sign differs when any parameter differs")
    void signDiffersOnDifferentInput() {
        String h1 = hmacService.sign("t1", "ih1", "oh1", 100L);
        String h2 = hmacService.sign("t1", "ih1", "oh1", 101L); // different epoch
        assertThat(h1).isNotEqualTo(h2);
    }

    @Test
    @DisplayName("verify returns true for matching HMAC")
    void verifySuccess() {
        String hmac = hmacService.sign("tenantId", "identHash", "otpHash", 12345L);
        assertThat(hmacService.verify("tenantId", "identHash", "otpHash", 12345L, hmac)).isTrue();
    }

    @Test
    @DisplayName("verify returns false for tampered HMAC")
    void verifyFailure() {
        String hmac = hmacService.sign("tenantId", "identHash", "otpHash", 12345L);
        String tampered = hmac.substring(0, 63) + "x";
        assertThat(hmacService.verify("tenantId", "identHash", "otpHash", 12345L, tampered)).isFalse();
    }

    @Test
    @DisplayName("verify returns false when payload field differs")
    void verifyFailsOnPayloadChange() {
        String hmac = hmacService.sign("tenantId", "identHash", "otpHash", 12345L);
        assertThat(hmacService.verify("tenantId", "identHash", "DIFFERENT_HASH", 12345L, hmac)).isFalse();
    }
}
