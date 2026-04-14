package com.org.otp.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.org.otp.config.AppProperties;
import com.org.otp.exception.ErrorCode;
import com.org.otp.exception.OtpException;
import com.org.otp.model.cache.OtpCacheEntry;
import com.org.otp.model.dto.request.SendOtpRequest;
import com.org.otp.model.dto.request.VerifyOtpRequest;
import com.org.otp.model.dto.request.ResendOtpRequest;
import com.org.otp.model.entity.OtpEvent;
import com.org.otp.model.entity.OtpRequest;
import com.org.otp.model.entity.Tenant;
import com.org.otp.repository.OtpCacheRepository;
import com.org.otp.repository.OtpEventRepository;
import com.org.otp.repository.OtpRequestRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("OtpService")
class OtpServiceTest {

    @Mock private OtpGenerator otpGenerator;
    @Mock private HmacService hmacService;
    @Mock private HashingService hashingService;
    @Mock private NotificationClient notificationClient;
    @Mock private OtpRequestRepository otpRequestRepository;
    @Mock private OtpEventRepository otpEventRepository;
    @Mock private OtpCacheRepository otpCacheRepository;

    private OtpService otpService;
    private Tenant tenant;
    private static final String REQUEST_ID = UUID.randomUUID().toString();
    private static final String CLIENT_IP  = "127.0.0.1";
    private static final String IDENTIFIER = "+919876543210";
    private static final String ID_HASH    = "abc123identifierHash";
    private static final String OTP_CODE   = "123456";
    private static final String OTP_HASH   = "otpHashValue";

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties();
        AppProperties.Hmac hmac = new AppProperties.Hmac();
        hmac.setSecretKey("test-key");
        props.setHmac(hmac);

        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

        otpService = new OtpService(
                otpGenerator, hmacService, hashingService, notificationClient,
                otpRequestRepository, otpEventRepository, otpCacheRepository,
                props, objectMapper);

        tenant = Tenant.builder()
                .tenantId(UUID.randomUUID())
                .appName("TestApp")
                .otpLength(6)
                .expirySeconds(300)
                .maxAttempts(5)
                .maxResends(3)
                .rateLimitSend(5)
                .rateLimitSendIp(20)
                .defaultTemplateId("otp_default")
                .isActive(true)
                .build();

        // Common mock stubs
        when(hashingService.sha256(IDENTIFIER)).thenReturn(ID_HASH);
        when(hashingService.sha256(OTP_CODE)).thenReturn(OTP_HASH);
        when(hashingService.sha256(CLIENT_IP)).thenReturn("ipHash");
    }

    // ===================================================================
    // SEND
    // ===================================================================

    @Nested
    @DisplayName("sendOtp")
    class SendOtpTests {

        @Test
        @DisplayName("successfully sends OTP when no active OTP exists")
        void sendOtp_success() {
            SendOtpRequest request = SendOtpRequest.builder()
                    .identifier(IDENTIFIER)
                    .channel("SMS")
                    .build();

            OtpRequest savedReq = buildSavedOtpRequest();

            when(otpCacheRepository.getOtp(any(), eq(ID_HASH))).thenReturn(Mono.empty());
            when(otpRequestRepository.findActiveByTenantAndIdentifier(any(), eq(ID_HASH))).thenReturn(Mono.empty());
            when(otpCacheRepository.checkAndIncrementRateLimit(any(), anyInt(), anyInt())).thenReturn(Mono.just(true));
            when(otpGenerator.generate(6)).thenReturn(OTP_CODE);
            when(hashingService.sha256(OTP_CODE)).thenReturn(OTP_HASH);
            when(hmacService.sign(anyString(), anyString(), anyString(), anyLong())).thenReturn("hmacValue");
            when(otpRequestRepository.save(any(OtpRequest.class))).thenReturn(Mono.just(savedReq));
            when(otpCacheRepository.saveOtp(any(), anyString(), any(), anyInt())).thenReturn(Mono.empty());
            when(notificationClient.dispatch(any())).thenReturn(Mono.empty());
            when(otpEventRepository.save(any(OtpEvent.class))).thenReturn(Mono.just(buildEvent()));

            StepVerifier.create(otpService.sendOtp(tenant, request, REQUEST_ID, CLIENT_IP))
                    .assertNext(response -> {
                        assertThat(response.getRequestId()).isNotNull();
                        assertThat(response.getChannel()).isEqualTo("SMS");
                        assertThat(response.getMessage()).contains("successfully");
                    })
                    .verifyComplete();

            verify(otpRequestRepository).save(any(OtpRequest.class));
            verify(notificationClient).dispatch(any());
            verify(otpEventRepository).save(any(OtpEvent.class));
        }

        @Test
        @DisplayName("throws OTP_ALREADY_ACTIVE when cache has active OTP")
        void sendOtp_alreadyActive_cacheHit() {
            SendOtpRequest request = SendOtpRequest.builder()
                    .identifier(IDENTIFIER).channel("SMS").build();

            OtpCacheEntry existing = buildCacheEntry();
            when(otpCacheRepository.getOtp(any(), eq(ID_HASH))).thenReturn(Mono.just(existing));

            StepVerifier.create(otpService.sendOtp(tenant, request, REQUEST_ID, CLIENT_IP))
                    .expectErrorMatches(ex -> ex instanceof OtpException
                            && ((OtpException) ex).getErrorCode() == ErrorCode.OTP_ALREADY_ACTIVE)
                    .verify();

            verify(otpRequestRepository, never()).save(any());
        }

        @Test
        @DisplayName("throws OTP_ALREADY_ACTIVE when DB has active OTP (cache miss)")
        void sendOtp_alreadyActive_dbFallback() {
            SendOtpRequest request = SendOtpRequest.builder()
                    .identifier(IDENTIFIER).channel("SMS").build();

            when(otpCacheRepository.getOtp(any(), eq(ID_HASH))).thenReturn(Mono.empty());
            when(otpRequestRepository.findActiveByTenantAndIdentifier(any(), eq(ID_HASH)))
                    .thenReturn(Mono.just(buildSavedOtpRequest()));

            StepVerifier.create(otpService.sendOtp(tenant, request, REQUEST_ID, CLIENT_IP))
                    .expectErrorMatches(ex -> ex instanceof OtpException
                            && ((OtpException) ex).getErrorCode() == ErrorCode.OTP_ALREADY_ACTIVE)
                    .verify();
        }

        @Test
        @DisplayName("throws RATE_LIMIT_EXCEEDED when send rate limit hit")
        void sendOtp_rateLimitExceeded() {
            SendOtpRequest request = SendOtpRequest.builder()
                    .identifier(IDENTIFIER).channel("SMS").build();

            when(otpCacheRepository.getOtp(any(), eq(ID_HASH))).thenReturn(Mono.empty());
            when(otpRequestRepository.findActiveByTenantAndIdentifier(any(), eq(ID_HASH))).thenReturn(Mono.empty());
            when(otpCacheRepository.checkAndIncrementRateLimit(any(), anyInt(), anyInt())).thenReturn(Mono.just(false));

            StepVerifier.create(otpService.sendOtp(tenant, request, REQUEST_ID, CLIENT_IP))
                    .expectErrorMatches(ex -> ex instanceof OtpException
                            && ((OtpException) ex).getErrorCode() == ErrorCode.RATE_LIMIT_EXCEEDED)
                    .verify();
        }

        @Test
        @DisplayName("stores OTP even when notification dispatch fails")
        void sendOtp_notificationFails_otpStoredAnyway() {
            SendOtpRequest request = SendOtpRequest.builder()
                    .identifier(IDENTIFIER).channel("SMS").build();

            OtpRequest savedReq = buildSavedOtpRequest();

            when(otpCacheRepository.getOtp(any(), eq(ID_HASH))).thenReturn(Mono.empty());
            when(otpRequestRepository.findActiveByTenantAndIdentifier(any(), eq(ID_HASH))).thenReturn(Mono.empty());
            when(otpCacheRepository.checkAndIncrementRateLimit(any(), anyInt(), anyInt())).thenReturn(Mono.just(true));
            when(otpGenerator.generate(6)).thenReturn(OTP_CODE);
            when(hmacService.sign(anyString(), anyString(), anyString(), anyLong())).thenReturn("hmacValue");
            when(otpRequestRepository.save(any(OtpRequest.class))).thenReturn(Mono.just(savedReq));
            when(otpCacheRepository.saveOtp(any(), anyString(), any(), anyInt())).thenReturn(Mono.empty());
            when(notificationClient.dispatch(any())).thenReturn(Mono.error(
                    new OtpException(ErrorCode.NOTIFICATION_FAILED)));
            when(otpEventRepository.save(any(OtpEvent.class))).thenReturn(Mono.just(buildEvent()));

            // Should NOT fail — notification error is swallowed
            StepVerifier.create(otpService.sendOtp(tenant, request, REQUEST_ID, CLIENT_IP))
                    .assertNext(response -> assertThat(response.getRequestId()).isNotNull())
                    .verifyComplete();
        }
    }

    // ===================================================================
    // VERIFY
    // ===================================================================

    @Nested
    @DisplayName("verifyOtp")
    class VerifyOtpTests {

        @Test
        @DisplayName("successfully verifies correct OTP")
        void verifyOtp_success() {
            VerifyOtpRequest request = VerifyOtpRequest.builder()
                    .identifier(IDENTIFIER).otp(OTP_CODE).build();

            OtpCacheEntry entry = buildCacheEntry();

            when(otpCacheRepository.isLocked(any(), eq(ID_HASH))).thenReturn(Mono.just(false));
            when(otpCacheRepository.getOtp(any(), eq(ID_HASH))).thenReturn(Mono.just(entry));
            when(hashingService.constantTimeEquals(OTP_HASH, entry.getOtpHash())).thenReturn(true);
            when(otpRequestRepository.updateStatus(any(), eq("VERIFIED"), any())).thenReturn(Mono.just(1));
            when(otpCacheRepository.deleteOtp(any(), eq(ID_HASH))).thenReturn(Mono.empty());
            when(otpEventRepository.save(any(OtpEvent.class))).thenReturn(Mono.just(buildEvent()));

            StepVerifier.create(otpService.verifyOtp(tenant, request, REQUEST_ID, CLIENT_IP))
                    .assertNext(response -> {
                        assertThat(response.isVerified()).isTrue();
                        assertThat(response.getMessage()).contains("successfully");
                    })
                    .verifyComplete();

            verify(otpRequestRepository).updateStatus(any(), eq("VERIFIED"), any());
            verify(otpCacheRepository).deleteOtp(any(), eq(ID_HASH));
        }

        @Test
        @DisplayName("throws OTP_MISMATCH for wrong OTP, decrements attempts")
        void verifyOtp_mismatch() {
            VerifyOtpRequest request = VerifyOtpRequest.builder()
                    .identifier(IDENTIFIER).otp("000000").build();

            OtpCacheEntry entry = buildCacheEntry();
            when(hashingService.sha256("000000")).thenReturn("wrongHash");

            when(otpCacheRepository.isLocked(any(), eq(ID_HASH))).thenReturn(Mono.just(false));
            when(otpCacheRepository.getOtp(any(), eq(ID_HASH))).thenReturn(Mono.just(entry));
            when(hashingService.constantTimeEquals(anyString(), anyString())).thenReturn(false);
            when(otpCacheRepository.incrementAttemptsWithCas(any(), eq(ID_HASH), anyInt())).thenReturn(Mono.just(1));
            when(otpRequestRepository.incrementAttempts(any())).thenReturn(Mono.just(1));
            when(otpEventRepository.save(any(OtpEvent.class))).thenReturn(Mono.just(buildEvent()));

            StepVerifier.create(otpService.verifyOtp(tenant, request, REQUEST_ID, CLIENT_IP))
                    .expectErrorMatches(ex -> ex instanceof OtpException
                            && ((OtpException) ex).getErrorCode() == ErrorCode.OTP_MISMATCH)
                    .verify();
        }

        @Test
        @DisplayName("throws IDENTIFIER_LOCKED when lockout is active")
        void verifyOtp_locked() {
            VerifyOtpRequest request = VerifyOtpRequest.builder()
                    .identifier(IDENTIFIER).otp(OTP_CODE).build();

            when(otpCacheRepository.isLocked(any(), eq(ID_HASH))).thenReturn(Mono.just(true));

            StepVerifier.create(otpService.verifyOtp(tenant, request, REQUEST_ID, CLIENT_IP))
                    .expectErrorMatches(ex -> ex instanceof OtpException
                            && ((OtpException) ex).getErrorCode() == ErrorCode.IDENTIFIER_LOCKED)
                    .verify();

            verify(otpCacheRepository, never()).getOtp(any(), any());
        }

        @Test
        @DisplayName("throws OTP_EXPIRED when not found in cache or DB")
        void verifyOtp_expired() {
            VerifyOtpRequest request = VerifyOtpRequest.builder()
                    .identifier(IDENTIFIER).otp(OTP_CODE).build();

            when(otpCacheRepository.isLocked(any(), eq(ID_HASH))).thenReturn(Mono.just(false));
            when(otpCacheRepository.getOtp(any(), eq(ID_HASH))).thenReturn(Mono.empty());
            when(otpRequestRepository.findActiveByTenantAndIdentifier(any(), eq(ID_HASH))).thenReturn(Mono.empty());

            StepVerifier.create(otpService.verifyOtp(tenant, request, REQUEST_ID, CLIENT_IP))
                    .expectErrorMatches(ex -> ex instanceof OtpException
                            && ((OtpException) ex).getErrorCode() == ErrorCode.OTP_EXPIRED)
                    .verify();
        }

        @Test
        @DisplayName("locks identifier after maxAttempts failures")
        void verifyOtp_locksAfterMaxAttempts() {
            VerifyOtpRequest request = VerifyOtpRequest.builder()
                    .identifier(IDENTIFIER).otp("wrong").build();

            OtpCacheEntry entry = buildCacheEntry();
            when(hashingService.sha256("wrong")).thenReturn("wrongHash");

            when(otpCacheRepository.isLocked(any(), eq(ID_HASH))).thenReturn(Mono.just(false));
            when(otpCacheRepository.getOtp(any(), eq(ID_HASH))).thenReturn(Mono.just(entry));
            when(hashingService.constantTimeEquals(anyString(), anyString())).thenReturn(false);
            // Return maxAttempts (5) to trigger lockout
            when(otpCacheRepository.incrementAttemptsWithCas(any(), eq(ID_HASH), anyInt())).thenReturn(Mono.just(5));
            when(otpRequestRepository.incrementAttempts(any())).thenReturn(Mono.just(5));
            when(otpRequestRepository.lockRequest(any(), any())).thenReturn(Mono.just(1));
            when(otpCacheRepository.deleteOtp(any(), eq(ID_HASH))).thenReturn(Mono.empty());
            when(otpCacheRepository.setLock(any(), eq(ID_HASH), anyInt())).thenReturn(Mono.empty());
            when(otpEventRepository.save(any(OtpEvent.class))).thenReturn(Mono.just(buildEvent()));

            StepVerifier.create(otpService.verifyOtp(tenant, request, REQUEST_ID, CLIENT_IP))
                    .expectErrorMatches(ex -> ex instanceof OtpException
                            && ((OtpException) ex).getErrorCode() == ErrorCode.IDENTIFIER_LOCKED)
                    .verify();

            verify(otpCacheRepository).setLock(any(), eq(ID_HASH), anyInt());
        }
    }

    // ===================================================================
    // RESEND
    // ===================================================================

    @Nested
    @DisplayName("resendOtp")
    class ResendOtpTests {

        @Test
        @DisplayName("successfully resends OTP")
        void resendOtp_success() {
            ResendOtpRequest request = ResendOtpRequest.builder()
                    .identifier(IDENTIFIER).build();

            OtpCacheEntry entry = buildCacheEntry();

            when(otpCacheRepository.getOtp(any(), eq(ID_HASH))).thenReturn(Mono.just(entry));
            when(otpRequestRepository.incrementResendsAndExtendExpiry(any(), any(), any())).thenReturn(Mono.just(1));
            when(otpCacheRepository.updateOtpEntry(any(), anyString(), any(), anyInt())).thenReturn(Mono.empty());
            when(notificationClient.dispatch(any())).thenReturn(Mono.empty());
            when(otpEventRepository.save(any(OtpEvent.class))).thenReturn(Mono.just(buildEvent()));

            StepVerifier.create(otpService.resendOtp(tenant, request, REQUEST_ID, CLIENT_IP))
                    .assertNext(response -> {
                        assertThat(response.getResendsUsed()).isEqualTo(1);
                        assertThat(response.getMaxResends()).isEqualTo(3);
                        assertThat(response.getMessage()).contains("resent");
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("throws RESEND_LIMIT_EXCEEDED when max resends reached")
        void resendOtp_limitExceeded() {
            ResendOtpRequest request = ResendOtpRequest.builder()
                    .identifier(IDENTIFIER).build();

            // Already used 3 resends (== maxResends)
            OtpCacheEntry entry = buildCacheEntry();
            entry.setResendsUsed(3);

            when(otpCacheRepository.getOtp(any(), eq(ID_HASH))).thenReturn(Mono.just(entry));

            StepVerifier.create(otpService.resendOtp(tenant, request, REQUEST_ID, CLIENT_IP))
                    .expectErrorMatches(ex -> ex instanceof OtpException
                            && ((OtpException) ex).getErrorCode() == ErrorCode.RESEND_LIMIT_EXCEEDED)
                    .verify();
        }

        @Test
        @DisplayName("throws OTP_EXPIRED when no active OTP exists")
        void resendOtp_noActiveOtp() {
            ResendOtpRequest request = ResendOtpRequest.builder()
                    .identifier(IDENTIFIER).build();

            when(otpCacheRepository.getOtp(any(), eq(ID_HASH))).thenReturn(Mono.empty());
            when(otpRequestRepository.findActiveByTenantAndIdentifier(any(), eq(ID_HASH))).thenReturn(Mono.empty());

            StepVerifier.create(otpService.resendOtp(tenant, request, REQUEST_ID, CLIENT_IP))
                    .expectErrorMatches(ex -> ex instanceof OtpException
                            && ((OtpException) ex).getErrorCode() == ErrorCode.OTP_EXPIRED)
                    .verify();
        }
    }

    // ===================================================================
    // STATUS
    // ===================================================================

    @Nested
    @DisplayName("getStatus")
    class GetStatusTests {

        @Test
        @DisplayName("returns status for own request")
        void getStatus_success() {
            UUID reqId = UUID.randomUUID();
            OtpRequest dbRecord = buildSavedOtpRequest();
            dbRecord.setRequestId(reqId);
            dbRecord.setTenantId(tenant.getTenantId()); // same tenant

            when(otpRequestRepository.findByRequestId(reqId)).thenReturn(Mono.just(dbRecord));
            when(otpEventRepository.findLatestNotificationStatus(reqId)).thenReturn(Mono.just("DELIVERED"));

            StepVerifier.create(otpService.getStatus(tenant, reqId))
                    .assertNext(response -> {
                        assertThat(response.getRequestId()).isEqualTo(reqId);
                        assertThat(response.getStatus()).isEqualTo("ACTIVE");
                        assertThat(response.getDeliveryStatus()).isEqualTo("DELIVERED");
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("throws OTP_NOT_FOUND for different tenant's request")
        void getStatus_differentTenant_throws() {
            UUID reqId = UUID.randomUUID();
            OtpRequest dbRecord = buildSavedOtpRequest();
            dbRecord.setTenantId(UUID.randomUUID()); // different tenant

            when(otpRequestRepository.findByRequestId(reqId)).thenReturn(Mono.just(dbRecord));

            StepVerifier.create(otpService.getStatus(tenant, reqId))
                    .expectErrorMatches(ex -> ex instanceof OtpException
                            && ((OtpException) ex).getErrorCode() == ErrorCode.OTP_NOT_FOUND)
                    .verify();
        }
    }

    // ===================================================================
    // Helpers
    // ===================================================================

    private OtpCacheEntry buildCacheEntry() {
        long now = System.currentTimeMillis();
        return OtpCacheEntry.builder()
                .requestId(UUID.randomUUID())
                .otpHash(OTP_HASH)
                .hmac("hmacValue")
                .attemptsUsed(0)
                .resendsUsed(0)
                .channel("SMS")
                .templateId("otp_default")
                .createdAtEpoch(now)
                .expiresAtEpoch(now + 300_000L)
                .build();
    }

    private OtpRequest buildSavedOtpRequest() {
        return OtpRequest.builder()
                .id(1L)
                .requestId(UUID.randomUUID())
                .tenantId(tenant.getTenantId())
                .identifierHash(ID_HASH)
                .otpHash(OTP_HASH)
                .hmac("hmacValue")
                .status("ACTIVE")
                .channel("SMS")
                .attemptsUsed(0)
                .resendsUsed(0)
                .templateId("otp_default")
                .createdAt(OffsetDateTime.now(ZoneOffset.UTC))
                .expiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5))
                .build();
    }

    private OtpEvent buildEvent() {
        return OtpEvent.builder()
                .id(1L)
                .eventId(UUID.randomUUID())
                .requestId(UUID.randomUUID())
                .tenantId(tenant.getTenantId())
                .eventType("OTP_SENT")
                .channel("SMS")
                .createdAt(OffsetDateTime.now(ZoneOffset.UTC))
                .build();
    }
}
