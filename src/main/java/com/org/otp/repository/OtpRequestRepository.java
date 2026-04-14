package com.org.otp.repository;

import com.org.otp.model.entity.OtpRequest;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.OffsetDateTime;
import java.util.UUID;

@Repository
public interface OtpRequestRepository extends ReactiveCrudRepository<OtpRequest, Long> {

    @Query("SELECT * FROM otp_requests WHERE request_id = :requestId LIMIT 1")
    Mono<OtpRequest> findByRequestId(UUID requestId);

    @Query("""
            SELECT * FROM otp_requests
            WHERE tenant_id = :tenantId
              AND identifier_hash = :identifierHash
              AND status = 'ACTIVE'
              AND expires_at > now()
            ORDER BY created_at DESC
            LIMIT 1
            """)
    Mono<OtpRequest> findActiveByTenantAndIdentifier(UUID tenantId, String identifierHash);

    @Query("""
            UPDATE otp_requests
            SET status = :status, verified_at = :verifiedAt
            WHERE request_id = :requestId
            """)
    @Modifying
    Mono<Integer> updateStatus(UUID requestId, String status, OffsetDateTime verifiedAt);

    @Query("""
            UPDATE otp_requests
            SET attempts_used = attempts_used + 1
            WHERE request_id = :requestId
            RETURNING attempts_used
            """)
    Mono<Integer> incrementAttempts(UUID requestId);

    @Query("""
            UPDATE otp_requests
            SET resends_used = resends_used + 1, expires_at = :newExpiresAt, channel = :channel
            WHERE request_id = :requestId
            """)
    @Modifying
    Mono<Integer> incrementResendsAndExtendExpiry(UUID requestId, OffsetDateTime newExpiresAt, String channel);

    @Query("""
            UPDATE otp_requests
            SET status = 'LOCKED', locked_until = :lockedUntil
            WHERE request_id = :requestId
            """)
    @Modifying
    Mono<Integer> lockRequest(UUID requestId, OffsetDateTime lockedUntil);

    /**
     * Batch expiry sweep — called by ExpirySweeperService every 60 seconds.
     * Returns request_ids of newly expired rows.
     */
    @Query("""
            UPDATE otp_requests
            SET status = 'EXPIRED'
            WHERE status = 'ACTIVE'
              AND expires_at <= now()
            RETURNING request_id
            """)
    Flux<UUID> markExpiredBatch();
}
