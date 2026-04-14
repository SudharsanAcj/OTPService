package com.org.otp.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.org.otp.exception.ErrorCode;
import com.org.otp.model.dto.response.ErrorResponse;
import com.org.otp.model.entity.Tenant;
import com.org.otp.repository.OtpCacheRepository;
import com.org.otp.service.HashingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.time.OffsetDateTime;

/**
 * Applies per-identifier and per-IP send rate limits on POST /api/v1/otp/send.
 * Verify rate limiting is handled inside OtpService after reading the request body.
 */
@Component
@Order(-1)
@RequiredArgsConstructor
@Slf4j
public class RateLimitFilter implements WebFilter {

    private static final String SEND_PATH   = "/api/v1/otp/send";
    private static final int SEND_WINDOW_TTL = 3600; // 1 hour
    private static final int VERIFY_WINDOW_TTL = 900; // 15 min

    private final OtpCacheRepository cacheRepository;
    private final HashingService hashingService;
    private final ObjectMapper objectMapper;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        Tenant tenant = TenantContext.getTenant(exchange);

        // Only apply to authenticated requests
        if (tenant == null) {
            return chain.filter(exchange);
        }

        String path = exchange.getRequest().getPath().value();
        String clientIp = TenantContext.getClientIp(exchange);

        // Per-IP rate limiting on /send
        if (path.equals(SEND_PATH)) {
            String ipHash = hashingService.sha256(clientIp);
            String ipRateKey = cacheRepository.rateSendIpKey(tenant.getTenantId(), ipHash);
            int ipLimit = tenant.getRateLimitSendIp();

            return cacheRepository.checkAndIncrementRateLimit(ipRateKey, ipLimit, SEND_WINDOW_TTL)
                    .flatMap(allowed -> {
                        if (!allowed) {
                            log.warn("[tenant={}] IP rate limit exceeded for ipHash={}", tenant.getAppName(), ipHash);
                            return writeTooManyRequests(exchange, "Send rate limit exceeded for your IP", SEND_WINDOW_TTL);
                        }
                        return chain.filter(exchange);
                    });
        }

        return chain.filter(exchange);
    }

    private Mono<Void> writeTooManyRequests(ServerWebExchange exchange, String message, int retryAfterSeconds) {
        try {
            ErrorResponse body = ErrorResponse.builder()
                    .error(ErrorResponse.ErrorBody.builder()
                            .code(ErrorCode.RATE_LIMIT_EXCEEDED.name())
                            .message(message)
                            .timestamp(OffsetDateTime.now())
                            .build())
                    .build();
            byte[] bytes = objectMapper.writeValueAsBytes(body);
            exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
            exchange.getResponse().getHeaders().set("Retry-After", String.valueOf(retryAfterSeconds));
            return exchange.getResponse().writeWith(
                    Mono.just(exchange.getResponse().bufferFactory().wrap(bytes)));
        } catch (Exception e) {
            exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            return exchange.getResponse().setComplete();
        }
    }
}
