package com.org.otp.exception;

import com.org.otp.model.dto.response.ErrorResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebExchangeBindException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(OtpException.class)
    public Mono<ResponseEntity<ErrorResponse>> handleOtpException(OtpException ex, ServerWebExchange exchange) {
        String requestId = exchange.getRequest().getHeaders().getFirst("X-Request-ID");

        log.warn("[requestId={}] OtpException: code={} message={}",
                requestId, ex.getErrorCode().name(), ex.getMessage());

        ErrorResponse body = ErrorResponse.builder()
                .error(ErrorResponse.ErrorBody.builder()
                        .code(ex.getErrorCode().name())
                        .message(ex.getMessage())
                        .requestId(requestId != null ? UUID.fromString(requestId) : UUID.randomUUID())
                        .timestamp(OffsetDateTime.now())
                        .details(ex.getDetails())
                        .build())
                .build();

        return Mono.just(ResponseEntity.status(ex.getErrorCode().getHttpStatus()).body(body));
    }

    @ExceptionHandler(WebExchangeBindException.class)
    public Mono<ResponseEntity<ErrorResponse>> handleValidationException(
            WebExchangeBindException ex, ServerWebExchange exchange) {

        Map<String, Object> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .collect(Collectors.toMap(
                        FieldError::getField,
                        fe -> fe.getDefaultMessage() != null ? fe.getDefaultMessage() : "invalid",
                        (existing, replacement) -> existing));

        log.warn("Validation failed: {}", fieldErrors);

        ErrorResponse body = ErrorResponse.builder()
                .error(ErrorResponse.ErrorBody.builder()
                        .code(ErrorCode.VALIDATION_ERROR.name())
                        .message("Request validation failed")
                        .timestamp(OffsetDateTime.now())
                        .details(fieldErrors)
                        .build())
                .build();

        return Mono.just(ResponseEntity.badRequest().body(body));
    }

    @ExceptionHandler(Exception.class)
    public Mono<ResponseEntity<ErrorResponse>> handleUnexpected(Exception ex, ServerWebExchange exchange) {
        log.error("Unexpected error on path={}: {}", exchange.getRequest().getPath(), ex.getMessage(), ex);

        ErrorResponse body = ErrorResponse.builder()
                .error(ErrorResponse.ErrorBody.builder()
                        .code(ErrorCode.INTERNAL_ERROR.name())
                        .message("An unexpected error occurred")
                        .timestamp(OffsetDateTime.now())
                        .build())
                .build();

        return Mono.just(ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body));
    }
}
