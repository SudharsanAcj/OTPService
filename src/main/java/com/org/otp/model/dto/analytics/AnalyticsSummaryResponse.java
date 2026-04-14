package com.org.otp.model.dto.analytics;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnalyticsSummaryResponse {

    @JsonProperty("app_name")
    private String appName;

    private OffsetDateTime hour;

    private long verified;
    private long failed;
    private long sent;

    @JsonProperty("success_pct")
    private Double successPct;
}
