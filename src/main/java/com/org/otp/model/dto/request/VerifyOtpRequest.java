package com.org.otp.model.dto.request;

import com.org.otp.validator.ValidIdentifier;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VerifyOtpRequest {

    @NotBlank(message = "identifier is required")
    @ValidIdentifier
    private String identifier;

    @NotBlank(message = "otp is required")
    private String otp;
}
