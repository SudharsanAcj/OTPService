package com.org.otp.exception;

import org.springframework.http.HttpStatus;

public enum ErrorCode {

    // 400
    INVALID_IDENTIFIER(HttpStatus.BAD_REQUEST, "Invalid phone number (must be E.164) or email address"),
    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "Request validation failed"),

    // 401
    INVALID_API_KEY(HttpStatus.UNAUTHORIZED, "API key not recognized or tenant is inactive"),
    OTP_MISMATCH(HttpStatus.UNAUTHORIZED, "The submitted OTP does not match"),

    // 409
    OTP_ALREADY_ACTIVE(HttpStatus.CONFLICT, "An unexpired OTP already exists for this identifier; use /resend"),

    // 410
    OTP_EXPIRED(HttpStatus.GONE, "OTP has expired or was not found"),
    OTP_NOT_FOUND(HttpStatus.GONE, "No active OTP found; use /send to create a new one"),

    // 423
    IDENTIFIER_LOCKED(HttpStatus.LOCKED, "Identifier is locked after too many failed attempts"),

    // 429
    RATE_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded; check Retry-After header"),
    RESEND_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "Maximum resend count reached"),
    COOLDOWN_ACTIVE(HttpStatus.TOO_MANY_REQUESTS, "Resend cooldown active; wait before retrying"),

    // 500
    NOTIFICATION_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to dispatch notification"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred");

    private final HttpStatus httpStatus;
    private final String defaultMessage;

    ErrorCode(HttpStatus httpStatus, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
