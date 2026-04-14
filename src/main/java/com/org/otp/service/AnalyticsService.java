package com.org.otp.service;

import com.org.otp.model.dto.analytics.AnalyticsEventResponse;
import com.org.otp.model.dto.analytics.AnalyticsSummaryResponse;
import com.org.otp.model.entity.Tenant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.OffsetDateTime;

@Service
@RequiredArgsConstructor
@Slf4j
public class AnalyticsService {

    private final DatabaseClient databaseClient;

    /**
     * Hourly success rate summary for the tenant over [from, to].
     */
    public Flux<AnalyticsSummaryResponse> getSummary(Tenant tenant, OffsetDateTime from, OffsetDateTime to) {
        log.debug("[tenant={}] getSummary from={} to={}", tenant.getAppName(), from, to);

        return databaseClient.sql("""
                SELECT
                    :appName                                                              AS app_name,
                    date_trunc('hour', e.created_at)                                     AS hour,
                    COUNT(*) FILTER (WHERE e.event_type = 'OTP_SENT')                    AS sent,
                    COUNT(*) FILTER (WHERE e.event_type = 'OTP_VERIFIED')                AS verified,
                    COUNT(*) FILTER (WHERE e.event_type IN ('OTP_FAILED','OTP_EXPIRED')) AS failed,
                    ROUND(
                        100.0 * COUNT(*) FILTER (WHERE e.event_type = 'OTP_VERIFIED')
                        / NULLIF(COUNT(*) FILTER (WHERE e.event_type IN
                            ('OTP_VERIFIED','OTP_FAILED','OTP_EXPIRED')), 0),
                    2) AS success_pct
                FROM otp_events e
                WHERE e.tenant_id = :tenantId
                  AND e.created_at BETWEEN :from AND :to
                GROUP BY date_trunc('hour', e.created_at)
                ORDER BY hour DESC
                """)
                .bind("appName", tenant.getAppName())
                .bind("tenantId", tenant.getTenantId())
                .bind("from", from)
                .bind("to", to)
                .map((row, meta) -> AnalyticsSummaryResponse.builder()
                        .appName(row.get("app_name", String.class))
                        .hour(row.get("hour", OffsetDateTime.class))
                        .sent(nullToZero(row.get("sent", Long.class)))
                        .verified(nullToZero(row.get("verified", Long.class)))
                        .failed(nullToZero(row.get("failed", Long.class)))
                        .successPct(row.get("success_pct", Double.class))
                        .build())
                .all();
    }

    /**
     * Paginated raw event query with optional filters.
     */
    public Flux<AnalyticsEventResponse> getEvents(
            Tenant tenant, OffsetDateTime from, OffsetDateTime to,
            String eventType, String channel, int page, int size) {

        log.debug("[tenant={}] getEvents from={} to={} eventType={} channel={} page={} size={}",
                tenant.getAppName(), from, to, eventType, channel, page, size);

        long offset = (long) page * size;

        return databaseClient.sql("""
                SELECT e.event_id, e.request_id, e.event_type, e.channel,
                       e.attempt_number, e.failure_reason, e.latency_ms,
                       e.notification_status, e.created_at
                FROM otp_events e
                WHERE e.tenant_id = :tenantId
                  AND e.created_at BETWEEN :from AND :to
                  AND (:eventType::text IS NULL OR e.event_type = :eventType)
                  AND (:channel::text IS NULL OR e.channel = :channel)
                ORDER BY e.created_at DESC
                LIMIT :limit OFFSET :offset
                """)
                .bind("tenantId", tenant.getTenantId())
                .bind("from", from)
                .bind("to", to)
                .bind("eventType", eventType)
                .bind("channel", channel)
                .bind("limit", size)
                .bind("offset", offset)
                .map((row, meta) -> AnalyticsEventResponse.builder()
                        .eventId(row.get("event_id", java.util.UUID.class))
                        .requestId(row.get("request_id", java.util.UUID.class))
                        .eventType(row.get("event_type", String.class))
                        .channel(row.get("channel", String.class))
                        .attemptNumber(row.get("attempt_number", Integer.class))
                        .failureReason(row.get("failure_reason", String.class))
                        .latencyMs(row.get("latency_ms", Integer.class))
                        .notificationStatus(row.get("notification_status", String.class))
                        .createdAt(row.get("created_at", OffsetDateTime.class))
                        .build())
                .all();
    }

    private long nullToZero(Long value) {
        return value != null ? value : 0L;
    }
}
