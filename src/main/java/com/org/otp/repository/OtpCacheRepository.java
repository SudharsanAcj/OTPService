package com.org.otp.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.org.otp.model.cache.OtpCacheEntry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.rubyeye.xmemcached.GetsResponse;
import net.rubyeye.xmemcached.MemcachedClient;
import net.rubyeye.xmemcached.exception.MemcachedException;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.UUID;
import java.util.concurrent.TimeoutException;

/**
 * Reactive wrapper around xmemcached (blocking) client.
 * All blocking calls are offloaded to Schedulers.boundedElastic().
 *
 * Key formats:
 *   OTP:          otp:{tenantId}:{identifierHash}
 *   Rate-send:    rate:send:{tenantId}:{identifierHash}
 *   Rate-send-ip: rate:send:ip:{tenantId}:{ipHash}
 *   Rate-verify:  rate:verify:{tenantId}:{identifierHash}
 *   Lock:         lock:{tenantId}:{identifierHash}
 *   TenantConfig: tenant:config:{apiKeyHash}
 */
@Repository
@RequiredArgsConstructor
@Slf4j
public class OtpCacheRepository {

    private final MemcachedClient memcachedClient;
    private final ObjectMapper objectMapper;

    // ===== OTP Entry =====

    public Mono<Void> saveOtp(UUID tenantId, String identifierHash, OtpCacheEntry entry, int ttlSeconds) {
        String key = otpKey(tenantId, identifierHash);
        return Mono.fromCallable(() -> {
            String json = objectMapper.writeValueAsString(entry);
            memcachedClient.set(key, ttlSeconds, json);
            log.debug("Cache SET otp key={}", key);
            return null;
        })
        .subscribeOn(Schedulers.boundedElastic())
        .then();
    }

    public Mono<OtpCacheEntry> getOtp(UUID tenantId, String identifierHash) {
        String key = otpKey(tenantId, identifierHash);
        return Mono.fromCallable(() -> {
            String json = memcachedClient.get(key);
            if (json == null) {
                log.debug("Cache MISS otp key={}", key);
                return null;
            }
            log.debug("Cache HIT otp key={}", key);
            return objectMapper.readValue(json, OtpCacheEntry.class);
        })
        .subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * CAS-based attempt increment. Returns updated attemptsUsed or -1 on CAS failure.
     */
    public Mono<Integer> incrementAttemptsWithCas(UUID tenantId, String identifierHash, int maxRetries) {
        String key = otpKey(tenantId, identifierHash);
        return Mono.fromCallable(() -> {
            for (int i = 0; i < maxRetries; i++) {
                GetsResponse<String> cas = memcachedClient.gets(key);
                if (cas == null) return -1;
                try {
                    OtpCacheEntry entry = objectMapper.readValue(cas.getValue(), OtpCacheEntry.class);
                    entry.setAttemptsUsed(entry.getAttemptsUsed() + 1);
                    String updated = objectMapper.writeValueAsString(entry);
                    // cas() returns boolean: true = success, false = conflict
                    boolean casOk = memcachedClient.cas(key, 0, updated, cas.getCas());
                    if (casOk) {
                        return entry.getAttemptsUsed();
                    }
                    log.debug("CAS conflict on attempts increment, retry {}/{}", i + 1, maxRetries);
                } catch (JsonProcessingException e) {
                    log.error("Failed to deserialize OTP cache entry for CAS update", e);
                    return -1;
                }
            }
            return -1;
        })
        .subscribeOn(Schedulers.boundedElastic());
    }

    public Mono<Void> deleteOtp(UUID tenantId, String identifierHash) {
        String key = otpKey(tenantId, identifierHash);
        return Mono.fromCallable(() -> {
            memcachedClient.delete(key);
            log.debug("Cache DELETE otp key={}", key);
            return null;
        })
        .subscribeOn(Schedulers.boundedElastic())
        .then();
    }

    public Mono<Void> updateOtpEntry(UUID tenantId, String identifierHash, OtpCacheEntry entry, int ttlSeconds) {
        return saveOtp(tenantId, identifierHash, entry, ttlSeconds);
    }

    // ===== Rate Limiting =====

    /**
     * Atomic rate limit check-and-increment.
     * Returns true if request is allowed, false if limit exceeded.
     * Pattern: ADD (sets TTL on first call) + INCR (atomic subsequent increments).
     */
    public Mono<Boolean> checkAndIncrementRateLimit(String key, int limitPerWindow, int windowTtlSeconds) {
        return Mono.fromCallable(() -> {
            // Try to add with TTL=windowTtlSeconds (only succeeds if key doesn't exist)
            memcachedClient.add(key, windowTtlSeconds, "0");

            // Atomic increment — returns new value
            long newCount = memcachedClient.incr(key, 1);
            boolean allowed = newCount <= limitPerWindow;
            log.debug("Rate limit key={} count={} limit={} allowed={}", key, newCount, limitPerWindow, allowed);
            return allowed;
        })
        .subscribeOn(Schedulers.boundedElastic());
    }

    public String rateSendKey(UUID tenantId, String identifierHash) {
        return "rate:send:" + tenantId + ":" + identifierHash;
    }

    public String rateSendIpKey(UUID tenantId, String ipHash) {
        return "rate:send:ip:" + tenantId + ":" + ipHash;
    }

    public String rateVerifyKey(UUID tenantId, String identifierHash) {
        return "rate:verify:" + tenantId + ":" + identifierHash;
    }

    // ===== Lockout =====

    public Mono<Void> setLock(UUID tenantId, String identifierHash, int ttlSeconds) {
        String key = lockKey(tenantId, identifierHash);
        return Mono.fromCallable(() -> {
            memcachedClient.set(key, ttlSeconds, "1");
            log.debug("Cache SET lock key={} ttl={}s", key, ttlSeconds);
            return null;
        })
        .subscribeOn(Schedulers.boundedElastic())
        .then();
    }

    public Mono<Boolean> isLocked(UUID tenantId, String identifierHash) {
        String key = lockKey(tenantId, identifierHash);
        return Mono.fromCallable(() -> {
            String val = memcachedClient.get(key);
            return val != null;
        })
        .subscribeOn(Schedulers.boundedElastic());
    }

    // ===== Key builders =====

    private String otpKey(UUID tenantId, String identifierHash) {
        return "otp:" + tenantId + ":" + identifierHash;
    }

    private String lockKey(UUID tenantId, String identifierHash) {
        return "lock:" + tenantId + ":" + identifierHash;
    }
}
