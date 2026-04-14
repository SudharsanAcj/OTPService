package com.org.otp.model.cache;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

/**
 * Stored as JSON in Memcached under key: otp:{tenantId}:{identifierHash}
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OtpCacheEntry {

    private UUID requestId;
    private String otpHash;
    private String hmac;
    private int attemptsUsed;
    private int resendsUsed;
    private String channel;
    private String templateId;
    private long createdAtEpoch;
    private long expiresAtEpoch;
}
