package com.org.otp.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.org.otp.model.cache.OtpCacheEntry;
import net.rubyeye.xmemcached.GetsResponse;
import net.rubyeye.xmemcached.MemcachedClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.test.StepVerifier;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("OtpCacheRepository")
class OtpCacheRepositoryTest {

    @Mock
    private MemcachedClient memcachedClient;

    private OtpCacheRepository cacheRepository;
    private ObjectMapper objectMapper;

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final String ID_HASH  = "identifierHash123";

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        cacheRepository = new OtpCacheRepository(memcachedClient, objectMapper);
    }

    @Test
    @DisplayName("saveOtp calls memcached set with correct TTL")
    void saveOtp_callsSet() throws Exception {
        OtpCacheEntry entry = buildEntry();

        StepVerifier.create(cacheRepository.saveOtp(TENANT_ID, ID_HASH, entry, 300))
                .verifyComplete();

        verify(memcachedClient).set(
                eq("otp:" + TENANT_ID + ":" + ID_HASH),
                eq(300),
                anyString());
    }

    @Test
    @DisplayName("getOtp returns entry on cache hit")
    void getOtp_cacheHit() throws Exception {
        OtpCacheEntry entry = buildEntry();
        String json = objectMapper.writeValueAsString(entry);

        when(memcachedClient.get("otp:" + TENANT_ID + ":" + ID_HASH)).thenReturn(json);

        StepVerifier.create(cacheRepository.getOtp(TENANT_ID, ID_HASH))
                .assertNext(result -> {
                    assertThat(result.getOtpHash()).isEqualTo(entry.getOtpHash());
                    assertThat(result.getChannel()).isEqualTo("SMS");
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("getOtp returns empty on cache miss")
    void getOtp_cacheMiss() throws Exception {
        when(memcachedClient.get("otp:" + TENANT_ID + ":" + ID_HASH)).thenReturn(null);

        StepVerifier.create(cacheRepository.getOtp(TENANT_ID, ID_HASH))
                .verifyComplete();
    }

    @Test
    @DisplayName("deleteOtp calls memcached delete")
    void deleteOtp_callsDelete() throws Exception {
        StepVerifier.create(cacheRepository.deleteOtp(TENANT_ID, ID_HASH))
                .verifyComplete();

        verify(memcachedClient).delete("otp:" + TENANT_ID + ":" + ID_HASH);
    }

    @Test
    @DisplayName("isLocked returns true when lock key exists")
    void isLocked_returnsTrue() throws Exception {
        when(memcachedClient.get("lock:" + TENANT_ID + ":" + ID_HASH)).thenReturn("1");

        StepVerifier.create(cacheRepository.isLocked(TENANT_ID, ID_HASH))
                .expectNext(true)
                .verifyComplete();
    }

    @Test
    @DisplayName("isLocked returns false when lock key absent")
    void isLocked_returnsFalse() throws Exception {
        when(memcachedClient.get("lock:" + TENANT_ID + ":" + ID_HASH)).thenReturn(null);

        StepVerifier.create(cacheRepository.isLocked(TENANT_ID, ID_HASH))
                .expectNext(false)
                .verifyComplete();
    }

    @Test
    @DisplayName("setLock calls memcached set with correct TTL")
    void setLock_callsSet() throws Exception {
        StepVerifier.create(cacheRepository.setLock(TENANT_ID, ID_HASH, 900))
                .verifyComplete();

        verify(memcachedClient).set("lock:" + TENANT_ID + ":" + ID_HASH, 900, "1");
    }

    @Test
    @DisplayName("checkAndIncrementRateLimit allows when under limit")
    void checkAndIncrementRateLimit_allowed() throws Exception {
        when(memcachedClient.add(anyString(), anyInt(), anyString())).thenReturn(true);
        when(memcachedClient.incr(anyString(), eq(1L))).thenReturn(1L);

        StepVerifier.create(cacheRepository.checkAndIncrementRateLimit("rate:key", 5, 3600))
                .expectNext(true)
                .verifyComplete();
    }

    @Test
    @DisplayName("checkAndIncrementRateLimit blocks when over limit")
    void checkAndIncrementRateLimit_blocked() throws Exception {
        when(memcachedClient.add(anyString(), anyInt(), anyString())).thenReturn(false);
        when(memcachedClient.incr(anyString(), eq(1L))).thenReturn(6L); // over limit of 5

        StepVerifier.create(cacheRepository.checkAndIncrementRateLimit("rate:key", 5, 3600))
                .expectNext(false)
                .verifyComplete();
    }

    private OtpCacheEntry buildEntry() {
        long now = System.currentTimeMillis();
        return OtpCacheEntry.builder()
                .requestId(UUID.randomUUID())
                .otpHash("otpHash123")
                .hmac("hmacValue")
                .attemptsUsed(0)
                .resendsUsed(0)
                .channel("SMS")
                .templateId("otp_default")
                .createdAtEpoch(now)
                .expiresAtEpoch(now + 300_000L)
                .build();
    }
}
