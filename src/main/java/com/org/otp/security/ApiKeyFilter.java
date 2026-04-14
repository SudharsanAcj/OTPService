package com.org.otp.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.org.otp.exception.ErrorCode;
import com.org.otp.model.dto.response.ErrorResponse;
import com.org.otp.service.TenantService;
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

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

@Component
@Order(-2)
@RequiredArgsConstructor
@Slf4j
public class ApiKeyFilter implements WebFilter {

    private static final String API_KEY_HEADER = "X-API-Key";
    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/api/v1/health",
            "/actuator/health",
            "/actuator/prometheus",
            "/actuator/metrics"
    );

    private final TenantService tenantService;
    private final ObjectMapper objectMapper;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().value();

        // Bypass auth for public paths
        if (isPublicPath(path)) {
            return chain.filter(exchange);
        }

        String apiKey = exchange.getRequest().getHeaders().getFirst(API_KEY_HEADER);
        String requestId = resolveRequestId(exchange);
        String clientIp = resolveClientIp(exchange);

        exchange.getAttributes().put(TenantContext.REQUEST_ID_ATTR, requestId);
        exchange.getAttributes().put(TenantContext.CLIENT_IP_ATTR, clientIp);

        if (apiKey == null || apiKey.isBlank()) {
            log.warn("[requestId={}] Missing X-API-Key header", requestId);
            return writeUnauthorized(exchange, "X-API-Key header is required");
        }

        return tenantService.findByApiKey(apiKey)
                .flatMap(tenant -> {
                    log.debug("[requestId={}] Authenticated tenant={}", requestId, tenant.getAppName());
                    exchange.getAttributes().put(TenantContext.TENANT_ATTR, tenant);
                    exchange.getResponse().getHeaders().add("X-Tenant-ID", tenant.getTenantId().toString());
                    exchange.getResponse().getHeaders().add("X-Request-ID", requestId);
                    return chain.filter(exchange)
                            .contextWrite(ctx -> ctx
                                    .put("mdc.requestId", requestId)
                                    .put("mdc.tenantId", tenant.getTenantId().toString()));
                })
                .switchIfEmpty(Mono.defer(() -> {
                    log.warn("[requestId={}] Invalid or inactive API key", requestId);
                    return writeUnauthorized(exchange, ErrorCode.INVALID_API_KEY.getDefaultMessage());
                }))
                .contextWrite(ctx -> ctx.put("mdc.requestId", requestId));
    }

    private boolean isPublicPath(String path) {
        return PUBLIC_PATHS.stream().anyMatch(path::startsWith);
    }

    private String resolveRequestId(ServerWebExchange exchange) {
        String provided = exchange.getRequest().getHeaders().getFirst("X-Request-ID");
        return (provided != null && !provided.isBlank()) ? provided : UUID.randomUUID().toString();
    }

    private String resolveClientIp(ServerWebExchange exchange) {
        String forwarded = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        var remoteAddress = exchange.getRequest().getRemoteAddress();
        return remoteAddress != null ? remoteAddress.getAddress().getHostAddress() : "unknown";
    }

    private Mono<Void> writeUnauthorized(ServerWebExchange exchange, String message) {
        try {
            ErrorResponse body = ErrorResponse.builder()
                    .error(ErrorResponse.ErrorBody.builder()
                            .code(ErrorCode.INVALID_API_KEY.name())
                            .message(message)
                            .timestamp(OffsetDateTime.now())
                            .build())
                    .build();
            byte[] bytes = objectMapper.writeValueAsBytes(body);
            exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
            exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
            return exchange.getResponse().writeWith(
                    Mono.just(exchange.getResponse().bufferFactory().wrap(bytes)));
        } catch (Exception e) {
            log.error("Failed to write unauthorized response", e);
            exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
            return exchange.getResponse().setComplete();
        }
    }
}
