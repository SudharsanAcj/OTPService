package com.org.otp.repository;

import com.org.otp.model.entity.OtpEvent;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

import java.time.OffsetDateTime;
import java.util.UUID;

@Repository
public interface OtpEventRepository extends ReactiveCrudRepository<OtpEvent, Long> {

    Flux<OtpEvent> findByRequestIdOrderByCreatedAtDesc(UUID requestId);

    @Query("""
            SELECT e.event_id, e.request_id, e.event_type, e.channel,
                   e.attempt_number, e.failure_reason, e.latency_ms,
                   e.notification_status, e.created_at, e.metadata
            FROM otp_events e
            WHERE e.tenant_id = :tenantId
              AND e.created_at BETWEEN :from AND :to
              AND (:eventType IS NULL OR e.event_type = :eventType)
              AND (:channel IS NULL OR e.channel = :channel)
            ORDER BY e.created_at DESC
            LIMIT :limit OFFSET :offset
            """)
    Flux<OtpEvent> findByTenantWithFilters(
            UUID tenantId,
            OffsetDateTime from,
            OffsetDateTime to,
            String eventType,
            String channel,
            int limit,
            long offset);

    /**
     * Find the last notification_status for a request (from OTP_SENT events).
     */
    @Query("""
            SELECT notification_status FROM otp_events
            WHERE request_id = :requestId AND event_type = 'OTP_SENT'
            ORDER BY created_at DESC
            LIMIT 1
            """)
    reactor.core.publisher.Mono<String> findLatestNotificationStatus(UUID requestId);
}
