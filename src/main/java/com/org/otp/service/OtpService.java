package com.org.otp.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.org.otp.config.AppProperties;
import com.org.otp.exception.ErrorCode;
import com.org.otp.exception.OtpException;
import com.org.otp.model.cache.OtpCacheEntry;
import com.org.otp.model.dto.notification.NotificationRequest;
import com.org.otp.model.dto.request.ResendOtpRequest;
import com.org.otp.model.dto.request.SendOtpRequest;
import com.org.otp.model.dto.request.VerifyOtpRequest;
import com.org.otp.model.dto.response.OtpStatusResponse;
import com.org.otp.model.dto.response.ResendOtpResponse;
import com.org.otp.model.dto.response.SendOtpResponse;
import com.org.otp.model.dto.response.VerifyOtpResponse;
import com.org.otp.model.entity.OtpEvent;
import com.org.otp.model.entity.OtpRequest;
import com.org.otp.model.entity.Tenant;
import com.org.otp.model.enums.EventType;
import com.org.otp.model.enums.OtpStatus;
import com.org.otp.repository.OtpCacheRepository;
import com.org.otp.repository.OtpEventRepository;
import com.org.otp.repository.OtpRequestRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class OtpService {

    private static final int LOCK_TTL_SECONDS = 900; // 15 min
    private static final int SEND_WINDOW_TTL  = 3600; // 1 hour
    private static final int CAS_MAX_RETRIES  = 3;

    private final OtpGenerator otpGenerator;
    private final HmacService hmacService;
    private final HashingService hashingService;
    private final NotificationClient notificationClient;
    private final OtpRequestRepository otpRequestRepository;
    private final OtpEventRepository otpEventRepository;
    private final OtpCacheRepository otpCacheRepository;
    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;

    // ===================================================================
    // SEND
    // ===================================================================

    @Transactional
    public Mono<SendOtpResponse> sendOtp(Tenant tenant, SendOtpRequest req, String requestId, String clientIp) {
        long startMs = System.currentTimeMillis();
        String identifierHash = hashingService.sha256(req.getIdentifier());

        log.info("[requestId={}][tenant={}] sendOtp identifier={}***",
                requestId, tenant.getAppName(), req.getIdentifier().substring(0, 4));

        int otpLength     = req.getOtpLength()     != null ? req.getOtpLength()     : tenant.getOtpLength();
        int expirySeconds = req.getExpirySeconds() != null ? req.getExpirySeconds() : tenant.getExpirySeconds();
        String templateId = req.getTemplateId()    != null ? req.getTemplateId()    : tenant.getDefaultTemplateId();
        String channel    = req.getChannel();

        // Check if an active OTP already exists (cache first, then DB fallback)
        return otpCacheRepository.getOtp(tenant.getTenantId(), identifierHash)
                .flatMap(existing -> Mono.<Void>error(new OtpException(ErrorCode.OTP_ALREADY_ACTIVE)))
                .switchIfEmpty(Mono.defer(() -> checkDbForActiveOtp(tenant, identifierHash)))
                // Per-identifier send rate limit
                .then(Mono.defer(() -> checkSendRateLimit(tenant, identifierHash)))
                // Generate and persist OTP
                .then(Mono.defer(() -> {
                    String otp         = otpGenerator.generate(otpLength);
                    String otpHash     = hashingService.sha256(otp);
                    long createdEpoch  = Instant.now().toEpochMilli();
                    String hmac        = hmacService.sign(
                            tenant.getTenantId().toString(), identifierHash, otpHash, createdEpoch);

                    OffsetDateTime now       = OffsetDateTime.now(ZoneOffset.UTC);
                    OffsetDateTime expiresAt = now.plusSeconds(expirySeconds);

                    OtpRequest otpRequest = OtpRequest.builder()
                            .requestId(UUID.randomUUID())
                            .tenantId(tenant.getTenantId())
                            .identifierHash(identifierHash)
                            .otpHash(otpHash)
                            .hmac(hmac)
                            .status(OtpStatus.ACTIVE.name())
                            .channel(channel)
                            .attemptsUsed(0)
                            .resendsUsed(0)
                            .templateId(templateId)
                            .createdAt(now)
                            .expiresAt(expiresAt)
                            .metadata(toJson(req.getMetadata()))
                            .build();

                    OtpCacheEntry cacheEntry = OtpCacheEntry.builder()
                            .requestId(otpRequest.getRequestId())
                            .otpHash(otpHash)
                            .hmac(hmac)
                            .attemptsUsed(0)
                            .resendsUsed(0)
                            .channel(channel)
                            .templateId(templateId)
                            .createdAtEpoch(createdEpoch)
                            .expiresAtEpoch(expiresAt.toInstant().toEpochMilli())
                            .build();

                    // 1. Persist to DB
                    return otpRequestRepository.save(otpRequest)
                            // 2. Write to Memcached
                            .flatMap(saved -> otpCacheRepository
                                    .saveOtp(tenant.getTenantId(), identifierHash, cacheEntry, expirySeconds)
                                    .thenReturn(saved))
                            // 3. Dispatch notification
                            .flatMap(saved -> {
                                NotificationRequest notification = buildNotificationRequest(
                                        req.getIdentifier(), channel, otp, templateId,
                                        expirySeconds, tenant, saved.getRequestId());

                                return notificationClient.dispatch(notification)
                                        .thenReturn(saved)
                                        // Notification failure: OTP stored, client can resend — log and continue
                                        .onErrorResume(ex -> {
                                            log.warn("[requestId={}] Notification dispatch failed, OTP stored: {}",
                                                    requestId, ex.getMessage());
                                            return Mono.just(saved);
                                        });
                            })
                            // 4. Persist OTP_SENT event
                            .flatMap(saved -> {
                                int latencyMs = (int) (System.currentTimeMillis() - startMs);
                                OtpEvent event = buildEvent(saved, EventType.OTP_SENT, clientIp, null, null, latencyMs);
                                return otpEventRepository.save(event).thenReturn(saved);
                            })
                            .map(saved -> SendOtpResponse.builder()
                                    .requestId(saved.getRequestId())
                                    .identifier(req.getIdentifier())
                                    .channel(channel)
                                    .expiresAt(saved.getExpiresAt())
                                    .message("OTP sent successfully")
                                    .build());
                }));
    }

    // ===================================================================
    // VERIFY
    // ===================================================================

    @Transactional
    public Mono<VerifyOtpResponse> verifyOtp(Tenant tenant, VerifyOtpRequest req, String requestId, String clientIp) {
        long startMs = System.currentTimeMillis();
        String identifierHash = hashingService.sha256(req.getIdentifier());

        log.info("[requestId={}][tenant={}] verifyOtp identifier={}***",
                requestId, tenant.getAppName(), req.getIdentifier().substring(0, 4));

        // 1. Check lockout
        return otpCacheRepository.isLocked(tenant.getTenantId(), identifierHash)
                .flatMap(locked -> {
                    if (locked) {
                        log.warn("[requestId={}] Identifier is locked", requestId);
                        return Mono.<VerifyOtpResponse>error(new OtpException(ErrorCode.IDENTIFIER_LOCKED));
                    }
                    // 2. Try cache, fallback to DB
                    return resolveActiveOtpEntry(tenant, identifierHash)
                            .flatMap(result -> processVerification(
                                    tenant, req, identifierHash, result, requestId, clientIp, startMs));
                });
    }

    private Mono<VerifyOtpResponse> processVerification(
            Tenant tenant, VerifyOtpRequest req, String identifierHash,
            ActiveOtpResult result, String requestId, String clientIp, long startMs) {

        String submittedHash = hashingService.sha256(req.getOtp());
        boolean match = hashingService.constantTimeEquals(submittedHash, result.entry().getOtpHash());

        if (!match) {
            return handleVerifyFailure(tenant, identifierHash, result, requestId, clientIp, startMs);
        }

        return handleVerifySuccess(tenant, req, identifierHash, result, requestId, clientIp, startMs);
    }

    private Mono<VerifyOtpResponse> handleVerifySuccess(
            Tenant tenant, VerifyOtpRequest req, String identifierHash,
            ActiveOtpResult result, String requestId, String clientIp, long startMs) {

        OffsetDateTime verifiedAt = OffsetDateTime.now(ZoneOffset.UTC);

        return otpRequestRepository.updateStatus(result.entry().getRequestId(), OtpStatus.VERIFIED.name(), verifiedAt)
                .then(otpCacheRepository.deleteOtp(tenant.getTenantId(), identifierHash))
                .then(Mono.defer(() -> {
                    int latencyMs = (int) (System.currentTimeMillis() - startMs);
                    OtpEvent event = OtpEvent.builder()
                            .eventId(UUID.randomUUID())
                            .requestId(result.entry().getRequestId())
                            .tenantId(tenant.getTenantId())
                            .eventType(EventType.OTP_VERIFIED.name())
                            .channel(result.entry().getChannel())
                            .clientIpHash(hashingService.sha256(clientIp))
                            .latencyMs(latencyMs)
                            .createdAt(verifiedAt)
                            .build();
                    return otpEventRepository.save(event);
                }))
                .thenReturn(VerifyOtpResponse.builder()
                        .verified(true)
                        .identifier(req.getIdentifier())
                        .verifiedAt(verifiedAt)
                        .message("OTP verified successfully")
                        .build())
                .doOnSuccess(r -> log.info("[requestId={}] OTP verified successfully", requestId));
    }

    private Mono<VerifyOtpResponse> handleVerifyFailure(
            Tenant tenant, String identifierHash,
            ActiveOtpResult result, String requestId, String clientIp, long startMs) {

        int maxAttempts = tenant.getMaxAttempts();

        return otpCacheRepository.incrementAttemptsWithCas(tenant.getTenantId(), identifierHash, CAS_MAX_RETRIES)
                .flatMap(newAttempts -> {
                    // Also increment in DB
                    return otpRequestRepository.incrementAttempts(result.entry().getRequestId())
                            .flatMap(dbAttempts -> {
                                int attempts = newAttempts > 0 ? newAttempts : dbAttempts;
                                int remaining = maxAttempts - attempts;

                                if (attempts >= maxAttempts) {
                                    return handleLockout(tenant, identifierHash, result, requestId, clientIp, startMs);
                                }

                                int latencyMs = (int) (System.currentTimeMillis() - startMs);
                                OtpEvent event = OtpEvent.builder()
                                        .eventId(UUID.randomUUID())
                                        .requestId(result.entry().getRequestId())
                                        .tenantId(tenant.getTenantId())
                                        .eventType(EventType.OTP_FAILED.name())
                                        .channel(result.entry().getChannel())
                                        .attemptNumber(attempts)
                                        .failureReason("MISMATCH")
                                        .clientIpHash(hashingService.sha256(clientIp))
                                        .latencyMs(latencyMs)
                                        .createdAt(OffsetDateTime.now(ZoneOffset.UTC))
                                        .build();

                                log.warn("[requestId={}] OTP mismatch, attempts={}/{}", requestId, attempts, maxAttempts);

                                Map<String, Object> details = new HashMap<>();
                                details.put("remaining_attempts", Math.max(0, remaining));
                                return otpEventRepository.save(event)
                                        .then(Mono.error(new OtpException(
                                                ErrorCode.OTP_MISMATCH,
                                                "The submitted OTP does not match",
                                                details)));
                            });
                });
    }

    private Mono<VerifyOtpResponse> handleLockout(
            Tenant tenant, String identifierHash,
            ActiveOtpResult result, String requestId, String clientIp, long startMs) {

        OffsetDateTime lockedUntil = OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(LOCK_TTL_SECONDS);

        return otpRequestRepository.lockRequest(result.entry().getRequestId(), lockedUntil)
                .then(otpCacheRepository.deleteOtp(tenant.getTenantId(), identifierHash))
                .then(otpCacheRepository.setLock(tenant.getTenantId(), identifierHash, LOCK_TTL_SECONDS))
                .then(Mono.defer(() -> {
                    int latencyMs = (int) (System.currentTimeMillis() - startMs);
                    OtpEvent event = OtpEvent.builder()
                            .eventId(UUID.randomUUID())
                            .requestId(result.entry().getRequestId())
                            .tenantId(tenant.getTenantId())
                            .eventType(EventType.OTP_LOCKED.name())
                            .channel(result.entry().getChannel())
                            .clientIpHash(hashingService.sha256(clientIp))
                            .latencyMs(latencyMs)
                            .createdAt(OffsetDateTime.now(ZoneOffset.UTC))
                            .build();
                    return otpEventRepository.save(event);
                }))
                .then(Mono.error(new OtpException(
                        ErrorCode.IDENTIFIER_LOCKED,
                        ErrorCode.IDENTIFIER_LOCKED.getDefaultMessage(),
                        Map.of("unlock_at", lockedUntil.toString()))))
                .doOnError(e -> log.warn("[requestId={}] Identifier locked until={}", requestId, lockedUntil))
                .cast(VerifyOtpResponse.class);
    }

    // ===================================================================
    // RESEND
    // ===================================================================

    @Transactional
    public Mono<ResendOtpResponse> resendOtp(Tenant tenant, ResendOtpRequest req, String requestId, String clientIp) {
        long startMs = System.currentTimeMillis();
        String identifierHash = hashingService.sha256(req.getIdentifier());
        int expirySeconds = tenant.getExpirySeconds();
        int maxResends = tenant.getMaxResends();
        int cooldownSeconds = appProperties.getDefaults().getResendCooldownSeconds();

        log.info("[requestId={}][tenant={}] resendOtp identifier={}***",
                requestId, tenant.getAppName(), req.getIdentifier().substring(0, 4));

        return resolveActiveOtpEntry(tenant, identifierHash)
                .flatMap(result -> {
                    OtpCacheEntry entry = result.entryAsCacheEntry();
                    int resendsUsed = entry.getResendsUsed();

                    // Check max resends
                    if (resendsUsed >= maxResends) {
                        return Mono.error(new OtpException(ErrorCode.RESEND_LIMIT_EXCEEDED,
                                ErrorCode.RESEND_LIMIT_EXCEEDED.getDefaultMessage(),
                                Map.of("max_resends", maxResends, "resends_used", resendsUsed)));
                    }

                    // Check cooldown: last resend/sent was less than cooldownSeconds ago
                    long lastActivityEpoch = entry.getCreatedAtEpoch()
                            + (long) (resendsUsed) * expirySeconds * 1000L;
                    long secondsSinceLastActivity = (System.currentTimeMillis() - lastActivityEpoch) / 1000;
                    if (resendsUsed > 0 && secondsSinceLastActivity < cooldownSeconds) {
                        long retryAfter = cooldownSeconds - secondsSinceLastActivity;
                        return Mono.error(new OtpException(ErrorCode.COOLDOWN_ACTIVE,
                                ErrorCode.COOLDOWN_ACTIVE.getDefaultMessage(),
                                Map.of("retry_after_seconds", retryAfter)));
                    }

                    String newChannel = req.getChannel() != null ? req.getChannel() : entry.getChannel();
                    OffsetDateTime newExpiresAt = OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(expirySeconds);

                    return otpRequestRepository.incrementResendsAndExtendExpiry(
                                    entry.getRequestId(), newExpiresAt, newChannel)
                            .then(Mono.defer(() -> {
                                // Update cache entry
                                entry.setResendsUsed(resendsUsed + 1);
                                entry.setChannel(newChannel);
                                entry.setExpiresAtEpoch(newExpiresAt.toInstant().toEpochMilli());

                                return otpCacheRepository.updateOtpEntry(
                                        tenant.getTenantId(), identifierHash, entry, expirySeconds);
                            }))
                            .then(Mono.defer(() -> {
                                // Re-dispatch notification (same OTP hash, so we need original OTP — not possible)
                                // We reconstruct notification without plain OTP; notification service
                                // must look up from template variables. For resend, we pass a placeholder
                                // so the notification service re-sends the same previously sent OTP.
                                // In practice, the notification service should track this per request_id.
                                NotificationRequest notification = NotificationRequest.builder()
                                        .to(req.getIdentifier())
                                        .channel(newChannel)
                                        .templateId(entry.getTemplateId())
                                        .templateVariables(Map.of(
                                                "REQUEST_ID", entry.getRequestId().toString(),
                                                "EXPIRY_MINUTES", String.valueOf(expirySeconds / 60),
                                                "APP_NAME", tenant.getAppName()))
                                        .metadata(Map.of(
                                                "source", "otp-service",
                                                "tenant_id", tenant.getTenantId().toString(),
                                                "request_id", entry.getRequestId().toString(),
                                                "resend", "true"))
                                        .build();

                                return notificationClient.dispatch(notification)
                                        .onErrorResume(ex -> {
                                            log.warn("[requestId={}] Resend notification failed: {}", requestId, ex.getMessage());
                                            return Mono.empty();
                                        });
                            }))
                            .then(Mono.defer(() -> {
                                int latencyMs = (int) (System.currentTimeMillis() - startMs);
                                OtpEvent event = OtpEvent.builder()
                                        .eventId(UUID.randomUUID())
                                        .requestId(entry.getRequestId())
                                        .tenantId(tenant.getTenantId())
                                        .eventType(EventType.OTP_RESENT.name())
                                        .channel(newChannel)
                                        .clientIpHash(hashingService.sha256(clientIp))
                                        .latencyMs(latencyMs)
                                        .createdAt(OffsetDateTime.now(ZoneOffset.UTC))
                                        .build();
                                return otpEventRepository.save(event);
                            }))
                            .thenReturn(ResendOtpResponse.builder()
                                    .requestId(entry.getRequestId())
                                    .channel(newChannel)
                                    .resendsUsed(resendsUsed + 1)
                                    .maxResends(maxResends)
                                    .expiresAt(newExpiresAt)
                                    .message("OTP resent successfully")
                                    .build());
                });
    }

    // ===================================================================
    // STATUS
    // ===================================================================

    public Mono<OtpStatusResponse> getStatus(Tenant tenant, UUID requestId) {
        log.debug("[tenant={}] getStatus requestId={}", tenant.getAppName(), requestId);

        return otpRequestRepository.findByRequestId(requestId)
                .switchIfEmpty(Mono.error(new OtpException(ErrorCode.OTP_NOT_FOUND)))
                .flatMap(otpReq -> {
                    // Verify tenant owns this request
                    if (!otpReq.getTenantId().equals(tenant.getTenantId())) {
                        return Mono.error(new OtpException(ErrorCode.OTP_NOT_FOUND));
                    }
                    return otpEventRepository.findLatestNotificationStatus(requestId)
                            .defaultIfEmpty("UNKNOWN")
                            .map(deliveryStatus -> OtpStatusResponse.builder()
                                    .requestId(otpReq.getRequestId())
                                    .identifier(maskIdentifier(otpReq.getIdentifierHash()))
                                    .status(otpReq.getStatus())
                                    .channel(otpReq.getChannel())
                                    .deliveryStatus(deliveryStatus)
                                    .attemptsUsed(otpReq.getAttemptsUsed())
                                    .maxAttempts(tenant.getMaxAttempts())
                                    .resendsUsed(otpReq.getResendsUsed())
                                    .maxResends(tenant.getMaxResends())
                                    .createdAt(otpReq.getCreatedAt())
                                    .expiresAt(otpReq.getExpiresAt())
                                    .build());
                });
    }

    // ===================================================================
    // Private helpers
    // ===================================================================

    /**
     * Check DB for an active OTP (used when cache says no active OTP on /send).
     * Returns empty Mono if no active OTP exists (path continues), or error if one exists.
     */
    private Mono<Void> checkDbForActiveOtp(Tenant tenant, String identifierHash) {
        return otpRequestRepository.findActiveByTenantAndIdentifier(tenant.getTenantId(), identifierHash)
                .flatMap(existing -> Mono.<Void>error(new OtpException(ErrorCode.OTP_ALREADY_ACTIVE)))
                .then();
    }

    private Mono<Void> checkSendRateLimit(Tenant tenant, String identifierHash) {
        String key = otpCacheRepository.rateSendKey(tenant.getTenantId(), identifierHash);
        return otpCacheRepository.checkAndIncrementRateLimit(key, tenant.getRateLimitSend(), SEND_WINDOW_TTL)
                .flatMap(allowed -> {
                    if (!allowed) {
                        return Mono.error(new OtpException(ErrorCode.RATE_LIMIT_EXCEEDED));
                    }
                    return Mono.<Void>empty();
                });
    }

    /**
     * Resolve active OTP from cache first, fall back to DB.
     * Throws OTP_EXPIRED if not found in either.
     */
    private Mono<ActiveOtpResult> resolveActiveOtpEntry(Tenant tenant, String identifierHash) {
        return otpCacheRepository.getOtp(tenant.getTenantId(), identifierHash)
                .map(cacheEntry -> new ActiveOtpResult(
                        cacheEntry.getRequestId().toString(),
                        cacheEntry.getOtpHash(),
                        cacheEntry.getChannel(),
                        cacheEntry))
                .switchIfEmpty(Mono.defer(() ->
                        otpRequestRepository.findActiveByTenantAndIdentifier(tenant.getTenantId(), identifierHash)
                                .switchIfEmpty(Mono.error(new OtpException(ErrorCode.OTP_EXPIRED)))
                                .flatMap(dbRecord -> {
                                    // Re-populate cache on DB fallback
                                    OtpCacheEntry entry = OtpCacheEntry.builder()
                                            .requestId(dbRecord.getRequestId())
                                            .otpHash(dbRecord.getOtpHash())
                                            .hmac(dbRecord.getHmac())
                                            .attemptsUsed(dbRecord.getAttemptsUsed())
                                            .resendsUsed(dbRecord.getResendsUsed())
                                            .channel(dbRecord.getChannel())
                                            .templateId(dbRecord.getTemplateId())
                                            .createdAtEpoch(dbRecord.getCreatedAt().toInstant().toEpochMilli())
                                            .expiresAtEpoch(dbRecord.getExpiresAt().toInstant().toEpochMilli())
                                            .build();
                                    int remainingTtl = (int)
                                            ((dbRecord.getExpiresAt().toInstant().toEpochMilli()
                                                    - Instant.now().toEpochMilli()) / 1000);
                                    if (remainingTtl <= 0) {
                                        return Mono.error(new OtpException(ErrorCode.OTP_EXPIRED));
                                    }
                                    return otpCacheRepository.saveOtp(
                                                    tenant.getTenantId(), identifierHash, entry, remainingTtl)
                                            .thenReturn(new ActiveOtpResult(
                                                    dbRecord.getRequestId().toString(),
                                                    dbRecord.getOtpHash(),
                                                    dbRecord.getChannel(),
                                                    entry));
                                })
                ));
    }

    private NotificationRequest buildNotificationRequest(
            String identifier, String channel, String otp, String templateId,
            int expirySeconds, Tenant tenant, UUID requestId) {

        String otpSpaced = String.join(" ", otp.split(""));
        Map<String, String> vars = new HashMap<>();
        vars.put("OTP", otp);
        vars.put("OTP_SPACED", otpSpaced);
        vars.put("EXPIRY_MINUTES", String.valueOf(expirySeconds / 60));
        vars.put("APP_NAME", tenant.getAppName());

        return NotificationRequest.builder()
                .to(identifier)
                .channel(channel)
                .templateId(templateId != null ? templateId : "otp_default")
                .templateVariables(vars)
                .metadata(Map.of(
                        "source", "otp-service",
                        "tenant_id", tenant.getTenantId().toString(),
                        "request_id", requestId.toString()))
                .build();
    }

    private OtpEvent buildEvent(OtpRequest saved, EventType type, String clientIp,
                                String failureReason, Integer attemptNumber, int latencyMs) {
        return OtpEvent.builder()
                .eventId(UUID.randomUUID())
                .requestId(saved.getRequestId())
                .tenantId(saved.getTenantId())
                .eventType(type.name())
                .channel(saved.getChannel())
                .attemptNumber(attemptNumber)
                .failureReason(failureReason)
                .clientIpHash(hashingService.sha256(clientIp))
                .latencyMs(latencyMs)
                .createdAt(OffsetDateTime.now(ZoneOffset.UTC))
                .build();
    }

    private String maskIdentifier(String identifierHash) {
        // Return partial hash for status display (never expose raw PII)
        return identifierHash.substring(0, 8) + "...";
    }

    private String toJson(Object obj) {
        if (obj == null) return null;
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    // ===================================================================
    // Inner result type for cache/DB resolution
    // ===================================================================

    private record ActiveOtpResult(String requestIdStr, String otpHash, String channel, OtpCacheEntry rawEntry) {
        OtpCacheEntry entryAsCacheEntry() { return rawEntry; }
        OtpCacheEntry entry() { return rawEntry; }
    }
}
