package com.org.otp.controller;

import com.org.otp.model.dto.analytics.AnalyticsEventResponse;
import com.org.otp.model.dto.analytics.AnalyticsSummaryResponse;
import com.org.otp.model.entity.Tenant;
import com.org.otp.security.TenantContext;
import com.org.otp.service.AnalyticsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.OffsetDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
@Slf4j
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    /**
     * GET /api/v1/analytics/summary?from=...&to=...
     * Returns hourly OTP success rate summary for the authenticated tenant.
     */
    @GetMapping("/summary")
    public Mono<ResponseEntity<List<AnalyticsSummaryResponse>>> getSummary(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            ServerWebExchange exchange) {

        Tenant tenant = TenantContext.getTenant(exchange);

        return analyticsService.getSummary(tenant, from, to)
                .collectList()
                .map(ResponseEntity::ok);
    }

    /**
     * GET /api/v1/analytics/events?from=...&to=...&eventType=...&channel=...&page=0&size=20
     * Returns paginated raw event stream for the authenticated tenant.
     */
    @GetMapping("/events")
    public Flux<AnalyticsEventResponse> getEvents(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) String channel,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            ServerWebExchange exchange) {

        Tenant tenant = TenantContext.getTenant(exchange);

        // Clamp page size to prevent oversized responses
        int clampedSize = Math.min(size, 100);

        return analyticsService.getEvents(tenant, from, to, eventType, channel, page, clampedSize);
    }
}
