package com.org.otp.model.dto.analytics;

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
public class AnalyticsEventResponse {

    @JsonProperty("event_id")
    private UUID eventId;

    @JsonProperty("request_id")
    private UUID requestId;

    @JsonProperty("event_type")
    private String eventType;

    private String channel;

    @JsonProperty("attempt_number")
    private Integer attemptNumber;

    @JsonProperty("failure_reason")
    private String failureReason;

    @JsonProperty("latency_ms")
    private Integer latencyMs;

    @JsonProperty("notification_status")
    private String notificationStatus;

    @JsonProperty("created_at")
    private OffsetDateTime createdAt;
}
