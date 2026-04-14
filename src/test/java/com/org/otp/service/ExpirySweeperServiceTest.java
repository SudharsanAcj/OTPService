package com.org.otp.service;

import com.org.otp.model.entity.OtpEvent;
import com.org.otp.repository.OtpEventRepository;
import com.org.otp.repository.OtpRequestRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("ExpirySweeperService")
class ExpirySweeperServiceTest {

    @Mock
    private OtpRequestRepository otpRequestRepository;

    @Mock
    private OtpEventRepository otpEventRepository;

    private ExpirySweeperService sweeperService;

    @BeforeEach
    void setUp() {
        sweeperService = new ExpirySweeperService(otpRequestRepository, otpEventRepository);
    }

    @Test
    @DisplayName("sweep marks expired OTPs and inserts OTP_EXPIRED events")
    void sweepExpiredOtps_marksAndInsertsEvents() {
        UUID req1 = UUID.randomUUID();
        UUID req2 = UUID.randomUUID();

        when(otpRequestRepository.markExpiredBatch()).thenReturn(Flux.just(req1, req2));
        when(otpEventRepository.save(any(OtpEvent.class))).thenReturn(Mono.just(buildEvent()));

        sweeperService.sweepExpiredOtps();

        // Give async subscription time to run
        verify(otpRequestRepository, timeout(500)).markExpiredBatch();
        verify(otpEventRepository, timeout(500).times(2)).save(any(OtpEvent.class));
    }

    @Test
    @DisplayName("sweep does nothing when no expired OTPs found")
    void sweepExpiredOtps_noExpired() {
        when(otpRequestRepository.markExpiredBatch()).thenReturn(Flux.empty());

        sweeperService.sweepExpiredOtps();

        verify(otpRequestRepository, timeout(500)).markExpiredBatch();
        verify(otpEventRepository, never()).save(any());
    }

    @Test
    @DisplayName("sweep handles repository error gracefully without throwing")
    void sweepExpiredOtps_handlesError() {
        when(otpRequestRepository.markExpiredBatch())
                .thenReturn(Flux.error(new RuntimeException("DB error")));

        // Should NOT throw
        sweeperService.sweepExpiredOtps();

        verify(otpRequestRepository, timeout(500)).markExpiredBatch();
    }

    private OtpEvent buildEvent() {
        return OtpEvent.builder()
                .id(1L)
                .eventId(UUID.randomUUID())
                .requestId(UUID.randomUUID())
                .eventType("OTP_EXPIRED")
                .build();
    }
}
