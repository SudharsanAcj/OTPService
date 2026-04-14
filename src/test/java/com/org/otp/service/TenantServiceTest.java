package com.org.otp.service;

import com.org.otp.model.entity.Tenant;
import com.org.otp.repository.TenantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("TenantService")
class TenantServiceTest {

    @Mock
    private TenantRepository tenantRepository;

    private HashingService hashingService;
    private TenantService tenantService;

    private static final String API_KEY = "test-api-key-12345";
    private Tenant sampleTenant;

    @BeforeEach
    void setUp() {
        hashingService = new HashingService();
        tenantService  = new TenantService(tenantRepository, hashingService);

        sampleTenant = Tenant.builder()
                .tenantId(UUID.randomUUID())
                .appName("TestApp")
                .apiKeyHash(hashingService.sha256(API_KEY))
                .otpLength(6)
                .expirySeconds(300)
                .maxAttempts(5)
                .maxResends(3)
                .rateLimitSend(5)
                .rateLimitSendIp(20)
                .isActive(true)
                .build();
    }

    @Test
    @DisplayName("findByApiKey returns tenant from repository on cache miss")
    void findByApiKey_cacheMiss_loadsFromDb() {
        when(tenantRepository.findByApiKeyHashAndIsActiveTrue(anyString()))
                .thenReturn(Mono.just(sampleTenant));

        StepVerifier.create(tenantService.findByApiKey(API_KEY))
                .expectNext(sampleTenant)
                .verifyComplete();

        verify(tenantRepository, times(1)).findByApiKeyHashAndIsActiveTrue(anyString());
    }

    @Test
    @DisplayName("findByApiKey returns tenant from cache on second call")
    void findByApiKey_cacheHit_doesNotQueryDb() {
        when(tenantRepository.findByApiKeyHashAndIsActiveTrue(anyString()))
                .thenReturn(Mono.just(sampleTenant));

        // First call — populates cache
        tenantService.findByApiKey(API_KEY).block();
        // Second call — should use cache
        tenantService.findByApiKey(API_KEY).block();

        // DB should only be called once
        verify(tenantRepository, times(1)).findByApiKeyHashAndIsActiveTrue(anyString());
    }

    @Test
    @DisplayName("findByApiKey returns empty for unknown API key")
    void findByApiKey_unknown_returnsEmpty() {
        when(tenantRepository.findByApiKeyHashAndIsActiveTrue(anyString()))
                .thenReturn(Mono.empty());

        StepVerifier.create(tenantService.findByApiKey("unknown-key"))
                .verifyComplete();
    }

    @Test
    @DisplayName("refreshTenantCache reloads all active tenants")
    void refreshTenantCache_reloadsActiveTeants() {
        when(tenantRepository.findAllActive())
                .thenReturn(Flux.just(sampleTenant));

        tenantService.refreshTenantCache();

        verify(tenantRepository, times(1)).findAllActive();
    }

    @Test
    @DisplayName("evict removes tenant from cache")
    void evict_removesTenantFromCache() {
        when(tenantRepository.findByApiKeyHashAndIsActiveTrue(anyString()))
                .thenReturn(Mono.just(sampleTenant));

        // Populate cache
        tenantService.findByApiKey(API_KEY).block();
        // Evict
        tenantService.evict(API_KEY);
        // Next call should hit DB again
        tenantService.findByApiKey(API_KEY).block();

        verify(tenantRepository, times(2)).findByApiKeyHashAndIsActiveTrue(anyString());
    }
}
