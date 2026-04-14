package com.org.otp.model.dto.notification;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NotificationRequest {

    private String to;
    private String channel;

    @JsonProperty("template_id")
    private String templateId;

    @JsonProperty("template_variables")
    private Map<String, String> templateVariables;

    @Builder.Default
    private String priority = "HIGH";

    private Map<String, String> metadata;
}
