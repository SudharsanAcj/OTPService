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

@Table("otp_requests")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OtpRequest {

    @Id
    @Column("id")
    private Long id;

    @Column("request_id")
    private UUID requestId;

    @Column("tenant_id")
    private UUID tenantId;

    @Column("identifier_hash")
    private String identifierHash;

    @Column("otp_hash")
    private String otpHash;

    @Column("hmac")
    private String hmac;

    /** Values: ACTIVE, VERIFIED, EXPIRED, LOCKED */
    @Column("status")
    private String status;

    /** Values: SMS, EMAIL, VOICE */
    @Column("channel")
    private String channel;

    @Column("attempts_used")
    private Integer attemptsUsed;

    @Column("resends_used")
    private Integer resendsUsed;

    @Column("template_id")
    private String templateId;

    @Column("created_at")
    private OffsetDateTime createdAt;

    @Column("expires_at")
    private OffsetDateTime expiresAt;

    @Column("verified_at")
    private OffsetDateTime verifiedAt;

    @Column("locked_until")
    private OffsetDateTime lockedUntil;

    /** JSON string for pass-through metadata */
    @Column("metadata")
    private String metadata;
}
