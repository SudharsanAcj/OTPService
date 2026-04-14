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

@Table("tenants")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Tenant {

    @Id
    @Column("tenant_id")
    private UUID tenantId;

    @Column("app_name")
    private String appName;

    @Column("api_key_hash")
    private String apiKeyHash;

    @Column("otp_length")
    private Integer otpLength;

    @Column("expiry_seconds")
    private Integer expirySeconds;

    @Column("max_attempts")
    private Integer maxAttempts;

    @Column("max_resends")
    private Integer maxResends;

    @Column("rate_limit_send")
    private Integer rateLimitSend;

    @Column("rate_limit_send_ip")
    private Integer rateLimitSendIp;

    @Column("default_template_id")
    private String defaultTemplateId;

    @Column("is_active")
    private Boolean isActive;

    @Column("created_at")
    private OffsetDateTime createdAt;

    @Column("updated_at")
    private OffsetDateTime updatedAt;
}
