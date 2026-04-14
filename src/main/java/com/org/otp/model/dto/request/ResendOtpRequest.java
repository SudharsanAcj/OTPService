package com.org.otp.model.dto.request;

import com.org.otp.validator.ValidIdentifier;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ResendOtpRequest {

    @NotBlank(message = "identifier is required")
    @ValidIdentifier
    private String identifier;

    @Pattern(regexp = "SMS|EMAIL|VOICE", message = "channel must be SMS, EMAIL, or VOICE")
    private String channel;
}
