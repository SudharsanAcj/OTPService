package com.org.otp.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

@Table("otp_events")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OtpEvent {

    @Id
    @Column("id")
    private Long id;

    @Column("event_id")
    private UUID eventId;

    @Column("request_id")
    private UUID requestId;

    @Column("tenant_id")
    private UUID tenantId;

    /** Values: OTP_SENT, OTP_VERIFIED, OTP_FAILED, OTP_EXPIRED, OTP_RESENT, OTP_LOCKED, RATE_LIMITED */
    @Column("event_type")
    private String eventType;

    @Column("channel")
    private String channel;

    @Column("attempt_number")
    private Integer attemptNumber;

    /** Values: MISMATCH, EXPIRED, LOCKED, RATE_LIMITED */
    @Column("failure_reason")
    private String failureReason;

    @Column("latency_ms")
    private Integer latencyMs;

    @Column("notification_status")
    private String notificationStatus;

    @Column("client_ip_hash")
    private String clientIpHash;

    @Column("created_at")
    private OffsetDateTime createdAt;

    @Column("metadata")
    private String metadata;
}
