package com.org.otp.model.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.org.otp.validator.ValidIdentifier;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SendOtpRequest {

    @NotBlank(message = "identifier is required")
    @ValidIdentifier
    private String identifier;

    @NotNull(message = "channel is required")
    @Pattern(regexp = "SMS|EMAIL|VOICE", message = "channel must be SMS, EMAIL, or VOICE")
    private String channel;

    @JsonProperty("otp_length")
    @Min(value = 4, message = "otp_length must be between 4 and 9")
    @Max(value = 9, message = "otp_length must be between 4 and 9")
    private Integer otpLength;

    @JsonProperty("expiry_seconds")
    @Min(value = 60, message = "expiry_seconds must be between 60 and 600")
    @Max(value = 600, message = "expiry_seconds must be between 60 and 600")
    private Integer expirySeconds;

    @JsonProperty("template_id")
    private String templateId;

    private Map<String, Object> metadata;
}
