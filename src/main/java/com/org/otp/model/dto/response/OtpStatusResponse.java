package com.org.otp.model.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OtpStatusResponse {

    @JsonProperty("request_id")
    private UUID requestId;

    private String identifier;
    private String status;
    private String channel;

    @JsonProperty("delivery_status")
    private String deliveryStatus;

    @JsonProperty("attempts_used")
    private int attemptsUsed;

    @JsonProperty("max_attempts")
    private int maxAttempts;

    @JsonProperty("resends_used")
    private int resendsUsed;

    @JsonProperty("max_resends")
    private int maxResends;

    @JsonProperty("created_at")
    private OffsetDateTime createdAt;

    @JsonProperty("expires_at")
    private OffsetDateTime expiresAt;
}
