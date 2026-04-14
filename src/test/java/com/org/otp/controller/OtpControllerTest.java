package com.org.otp.controller;

import com.org.otp.exception.ErrorCode;
import com.org.otp.exception.GlobalExceptionHandler;
import com.org.otp.exception.OtpException;
import com.org.otp.model.dto.request.SendOtpRequest;
import com.org.otp.model.dto.request.VerifyOtpRequest;
import com.org.otp.model.dto.request.ResendOtpRequest;
import com.org.otp.model.dto.response.SendOtpResponse;
import com.org.otp.model.dto.response.VerifyOtpResponse;
import com.org.otp.model.dto.response.ResendOtpResponse;
import com.org.otp.model.dto.response.OtpStatusResponse;
import com.org.otp.model.entity.Tenant;
import com.org.otp.security.TenantContext;
import com.org.otp.service.OtpService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.server.WebFilter;
import reactor.core.publisher.Mono;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("OtpController")
class OtpControllerTest {

    @Mock
    private OtpService otpService;

    private WebTestClient webTestClient;
    private Tenant tenant;

    @BeforeEach
    void setUp() {
        tenant = Tenant.builder()
                .tenantId(UUID.randomUUID())
                .appName("TestApp")
                .maxAttempts(5)
                .maxResends(3)
                .build();

        OtpController controller = new OtpController(otpService);

        // Inject tenant context the same way ApiKeyFilter does at runtime
        WebFilter tenantInjector = (exchange, chain) -> {
            exchange.getAttributes().put(TenantContext.TENANT_ATTR, tenant);
            exchange.getAttributes().put(TenantContext.REQUEST_ID_ATTR, "test-request-id");
            exchange.getAttributes().put(TenantContext.CLIENT_IP_ATTR, "127.0.0.1");
            return chain.filter(exchange);
        };

        webTestClient = WebTestClient
                .bindToController(controller)
                .webFilter(tenantInjector)
                .controllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("POST /api/v1/otp/send returns 200 on success")
    void sendOtp_success() {
        UUID requestId = UUID.randomUUID();
        SendOtpResponse response = SendOtpResponse.builder()
                .requestId(requestId)
                .identifier("+919876543210")
                .channel("SMS")
                .expiresAt(OffsetDateTime.now().plusMinutes(5))
                .message("OTP sent successfully")
                .build();

        when(otpService.sendOtp(any(), any(SendOtpRequest.class), anyString(), anyString()))
                .thenReturn(Mono.just(response));

        webTestClient.post()
                .uri("/api/v1/otp/send")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"identifier":"+919876543210","channel":"SMS"}
                        """)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.request_id").isEqualTo(requestId.toString())
                .jsonPath("$.channel").isEqualTo("SMS")
                .jsonPath("$.message").isEqualTo("OTP sent successfully");
    }

    @Test
    @DisplayName("POST /api/v1/otp/send returns 409 when OTP already active")
    void sendOtp_alreadyActive_returns409() {
        when(otpService.sendOtp(any(), any(SendOtpRequest.class), anyString(), anyString()))
                .thenReturn(Mono.error(new OtpException(ErrorCode.OTP_ALREADY_ACTIVE)));

        webTestClient.post()
                .uri("/api/v1/otp/send")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"identifier":"+919876543210","channel":"SMS"}
                        """)
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody()
                .jsonPath("$.error.code").isEqualTo("OTP_ALREADY_ACTIVE");
    }

    @Test
    @DisplayName("POST /api/v1/otp/send returns 400 for missing identifier")
    void sendOtp_missingIdentifier_returns400() {
        webTestClient.post()
                .uri("/api/v1/otp/send")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"channel":"SMS"}
                        """)
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.error.code").isEqualTo("VALIDATION_ERROR");
    }

    @Test
    @DisplayName("POST /api/v1/otp/verify returns 200 on success")
    void verifyOtp_success() {
        VerifyOtpResponse response = VerifyOtpResponse.builder()
                .verified(true)
                .identifier("+919876543210")
                .verifiedAt(OffsetDateTime.now())
                .message("OTP verified successfully")
                .build();

        when(otpService.verifyOtp(any(), any(VerifyOtpRequest.class), anyString(), anyString()))
                .thenReturn(Mono.just(response));

        webTestClient.post()
                .uri("/api/v1/otp/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"identifier":"+919876543210","otp":"123456"}
                        """)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.verified").isEqualTo(true);
    }

    @Test
    @DisplayName("POST /api/v1/otp/verify returns 401 on mismatch")
    void verifyOtp_mismatch_returns401() {
        when(otpService.verifyOtp(any(), any(VerifyOtpRequest.class), anyString(), anyString()))
                .thenReturn(Mono.error(new OtpException(ErrorCode.OTP_MISMATCH)));

        webTestClient.post()
                .uri("/api/v1/otp/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"identifier":"+919876543210","otp":"000000"}
                        """)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.error.code").isEqualTo("OTP_MISMATCH");
    }

    @Test
    @DisplayName("POST /api/v1/otp/verify returns 410 when OTP expired")
    void verifyOtp_expired_returns410() {
        when(otpService.verifyOtp(any(), any(VerifyOtpRequest.class), anyString(), anyString()))
                .thenReturn(Mono.error(new OtpException(ErrorCode.OTP_EXPIRED)));

        webTestClient.post()
                .uri("/api/v1/otp/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"identifier":"+919876543210","otp":"123456"}
                        """)
                .exchange()
                .expectStatus().isEqualTo(410);
    }

    @Test
    @DisplayName("POST /api/v1/otp/verify returns 423 when identifier locked")
    void verifyOtp_locked_returns423() {
        when(otpService.verifyOtp(any(), any(VerifyOtpRequest.class), anyString(), anyString()))
                .thenReturn(Mono.error(new OtpException(ErrorCode.IDENTIFIER_LOCKED)));

        webTestClient.post()
                .uri("/api/v1/otp/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"identifier":"+919876543210","otp":"123456"}
                        """)
                .exchange()
                .expectStatus().isEqualTo(423);
    }

    @Test
    @DisplayName("POST /api/v1/otp/resend returns 200 on success")
    void resendOtp_success() {
        UUID reqId = UUID.randomUUID();
        ResendOtpResponse response = ResendOtpResponse.builder()
                .requestId(reqId)
                .channel("EMAIL")
                .resendsUsed(1)
                .maxResends(3)
                .expiresAt(OffsetDateTime.now().plusMinutes(5))
                .message("OTP resent successfully")
                .build();

        when(otpService.resendOtp(any(), any(ResendOtpRequest.class), anyString(), anyString()))
                .thenReturn(Mono.just(response));

        webTestClient.post()
                .uri("/api/v1/otp/resend")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"identifier":"+919876543210","channel":"EMAIL"}
                        """)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.resends_used").isEqualTo(1)
                .jsonPath("$.channel").isEqualTo("EMAIL");
    }

    @Test
    @DisplayName("POST /api/v1/otp/resend returns 429 when resend limit exceeded")
    void resendOtp_limitExceeded_returns429() {
        when(otpService.resendOtp(any(), any(ResendOtpRequest.class), anyString(), anyString()))
                .thenReturn(Mono.error(new OtpException(ErrorCode.RESEND_LIMIT_EXCEEDED)));

        webTestClient.post()
                .uri("/api/v1/otp/resend")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"identifier":"+919876543210"}
                        """)
                .exchange()
                .expectStatus().isEqualTo(429);
    }

    @Test
    @DisplayName("GET /api/v1/otp/status/{requestId} returns 200")
    void getStatus_success() {
        UUID reqId = UUID.randomUUID();
        OtpStatusResponse response = OtpStatusResponse.builder()
                .requestId(reqId)
                .status("ACTIVE")
                .channel("SMS")
                .deliveryStatus("DELIVERED")
                .attemptsUsed(0)
                .maxAttempts(5)
                .resendsUsed(0)
                .maxResends(3)
                .createdAt(OffsetDateTime.now())
                .expiresAt(OffsetDateTime.now().plusMinutes(5))
                .build();

        when(otpService.getStatus(any(), eq(reqId))).thenReturn(Mono.just(response));

        webTestClient.get()
                .uri("/api/v1/otp/status/{id}", reqId)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("ACTIVE")
                .jsonPath("$.delivery_status").isEqualTo("DELIVERED");
    }

    @Test
    @DisplayName("GET /api/v1/otp/status/{requestId} returns 410 when not found")
    void getStatus_notFound_returns410() {
        UUID reqId = UUID.randomUUID();
        when(otpService.getStatus(any(), eq(reqId)))
                .thenReturn(Mono.error(new OtpException(ErrorCode.OTP_NOT_FOUND)));

        webTestClient.get()
                .uri("/api/v1/otp/status/{id}", reqId)
                .exchange()
                .expectStatus().isEqualTo(410);
    }
}
