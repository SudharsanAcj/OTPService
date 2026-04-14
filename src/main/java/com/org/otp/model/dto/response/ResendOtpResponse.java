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
public class ResendOtpResponse {

    @JsonProperty("request_id")
    private UUID requestId;

    private String channel;

    @JsonProperty("resends_used")
    private int resendsUsed;

    @JsonProperty("max_resends")
    private int maxResends;

    @JsonProperty("expires_at")
    private OffsetDateTime expiresAt;

    private String message;
}
