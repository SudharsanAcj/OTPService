package com.org.otp.service;

import com.org.otp.exception.ErrorCode;
import com.org.otp.exception.OtpException;
import com.org.otp.model.dto.notification.NotificationRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.time.Duration;

@Service
@Slf4j
public class NotificationClient {

    private final WebClient webClient;
    private final int maxRetries;
    private final long backoffMs;

    public NotificationClient(
            @Qualifier("notificationWebClient") WebClient webClient,
            @Value("${notification.retry.max-attempts:3}") int maxRetries,
            @Value("${notification.retry.backoff-ms:1000}") long backoffMs) {
        this.webClient = webClient;
        this.maxRetries = maxRetries;
        this.backoffMs = backoffMs;
    }

    /**
     * Dispatch OTP notification. Retries up to maxRetries times with exponential backoff.
     * Throws OtpException(NOTIFICATION_FAILED) on permanent failure.
     */
    public Mono<Void> dispatch(NotificationRequest request) {
        log.info("Dispatching notification to={} channel={} template={}",
                maskIdentifier(request.getTo()), request.getChannel(), request.getTemplateId());

        return webClient.post()
                .uri("/api/v1/notify")
                .bodyValue(request)
                .retrieve()
                .onStatus(status -> status.is4xxClientError(), res ->
                        res.bodyToMono(String.class)
                                .flatMap(body -> {
                                    log.error("Notification service 4xx: status={} body={}", res.statusCode(), body);
                                    return Mono.error(new OtpException(ErrorCode.NOTIFICATION_FAILED,
                                            "Notification service rejected request: " + res.statusCode()));
                                }))
                .onStatus(status -> status.is5xxServerError(), res ->
                        res.bodyToMono(String.class)
                                .flatMap(body -> {
                                    log.warn("Notification service 5xx (retryable): status={}", res.statusCode());
                                    return Mono.error(new RuntimeException("Notification service 5xx: " + res.statusCode()));
                                }))
                .bodyToMono(Void.class)
                .retryWhen(Retry.backoff(maxRetries, Duration.ofMillis(backoffMs))
                        .filter(ex -> !(ex instanceof OtpException)) // Don't retry 4xx
                        .onRetryExhaustedThrow((spec, signal) ->
                                new OtpException(ErrorCode.NOTIFICATION_FAILED,
                                        "Notification service unreachable after " + maxRetries + " retries")))
                .doOnSuccess(v -> log.info("Notification dispatched successfully to={}", maskIdentifier(request.getTo())))
                .doOnError(ex -> log.error("Notification dispatch failed for to={}: {}",
                        maskIdentifier(request.getTo()), ex.getMessage()));
    }

    private String maskIdentifier(String identifier) {
        if (identifier == null || identifier.length() < 4) return "****";
        return identifier.substring(0, 4) + "****";
    }
}
