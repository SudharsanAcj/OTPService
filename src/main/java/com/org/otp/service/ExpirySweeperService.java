package com.org.otp.service;

import com.org.otp.model.entity.OtpEvent;
import com.org.otp.model.enums.EventType;
import com.org.otp.repository.OtpEventRepository;
import com.org.otp.repository.OtpRequestRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Periodic sweeper that marks ACTIVE OTP requests as EXPIRED when their expires_at has passed.
 * Required because Memcached TTL eviction is silent — no expiry callbacks.
 * Runs every 60 seconds (configurable via otp.expiry-sweeper.cron).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ExpirySweeperService {

    private final OtpRequestRepository otpRequestRepository;
    private final OtpEventRepository otpEventRepository;

    @Scheduled(cron = "${otp.expiry-sweeper.cron:0 */1 * * * *}")
    public void sweepExpiredOtps() {
        log.debug("ExpirySweeperService: starting sweep...");

        otpRequestRepository.markExpiredBatch()
                .flatMap(requestId -> {
                    OtpEvent event = OtpEvent.builder()
                            .eventId(UUID.randomUUID())
                            .requestId(requestId)
                            .tenantId(null) // Will be denormalized; omit for performance
                            .eventType(EventType.OTP_EXPIRED.name())
                            .createdAt(OffsetDateTime.now(ZoneOffset.UTC))
                            .build();
                    return otpEventRepository.save(event);
                })
                .count()
                .subscribe(
                        count -> {
                            if (count > 0) {
                                log.info("ExpirySweeperService: marked {} OTPs as EXPIRED", count);
                            } else {
                                log.debug("ExpirySweeperService: no expired OTPs found");
                            }
                        },
                        ex -> log.error("ExpirySweeperService: sweep failed", ex));
    }
}
