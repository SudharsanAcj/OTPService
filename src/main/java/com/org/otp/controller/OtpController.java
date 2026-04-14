package com.org.otp.controller;

import com.org.otp.model.dto.request.ResendOtpRequest;
import com.org.otp.model.dto.request.SendOtpRequest;
import com.org.otp.model.dto.request.VerifyOtpRequest;
import com.org.otp.model.dto.response.OtpStatusResponse;
import com.org.otp.model.dto.response.ResendOtpResponse;
import com.org.otp.model.dto.response.SendOtpResponse;
import com.org.otp.model.dto.response.VerifyOtpResponse;
import com.org.otp.model.entity.Tenant;
import com.org.otp.security.TenantContext;
import com.org.otp.service.OtpService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/otp")
@RequiredArgsConstructor
@Slf4j
public class OtpController {

    private final OtpService otpService;

    /**
     * POST /api/v1/otp/send
     * Generate and send a new OTP to the given identifier via the specified channel.
     */
    @PostMapping("/send")
    public Mono<ResponseEntity<SendOtpResponse>> sendOtp(
            @Valid @RequestBody SendOtpRequest request,
            ServerWebExchange exchange) {

        Tenant tenant    = TenantContext.getTenant(exchange);
        String requestId = TenantContext.getRequestId(exchange);
        String clientIp  = TenantContext.getClientIp(exchange);

        return otpService.sendOtp(tenant, request, requestId, clientIp)
                .map(ResponseEntity::ok);
    }

    /**
     * POST /api/v1/otp/verify
     * Verify a user-submitted OTP code. Single-use: invalidated on success.
     */
    @PostMapping("/verify")
    public Mono<ResponseEntity<VerifyOtpResponse>> verifyOtp(
            @Valid @RequestBody VerifyOtpRequest request,
            ServerWebExchange exchange) {

        Tenant tenant    = TenantContext.getTenant(exchange);
        String requestId = TenantContext.getRequestId(exchange);
        String clientIp  = TenantContext.getClientIp(exchange);

        return otpService.verifyOtp(tenant, request, requestId, clientIp)
                .map(ResponseEntity::ok);
    }

    /**
     * POST /api/v1/otp/resend
     * Resend the existing active OTP, optionally on a different channel.
     * Enforces cooldown and max resend limits.
     */
    @PostMapping("/resend")
    public Mono<ResponseEntity<ResendOtpResponse>> resendOtp(
            @Valid @RequestBody ResendOtpRequest request,
            ServerWebExchange exchange) {

        Tenant tenant    = TenantContext.getTenant(exchange);
        String requestId = TenantContext.getRequestId(exchange);
        String clientIp  = TenantContext.getClientIp(exchange);

        return otpService.resendOtp(tenant, request, requestId, clientIp)
                .map(ResponseEntity::ok);
    }

    /**
     * GET /api/v1/otp/status/{requestId}
     * Returns current OTP lifecycle status and delivery status.
     * Does not reveal the OTP code.
     */
    @GetMapping("/status/{requestId}")
    public Mono<ResponseEntity<OtpStatusResponse>> getStatus(
            @PathVariable UUID requestId,
            ServerWebExchange exchange) {

        Tenant tenant = TenantContext.getTenant(exchange);

        return otpService.getStatus(tenant, requestId)
                .map(ResponseEntity::ok);
    }
}
