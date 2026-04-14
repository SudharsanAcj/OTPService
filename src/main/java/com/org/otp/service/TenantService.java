package com.org.otp.service;

import com.org.otp.model.entity.Tenant;
import com.org.otp.repository.TenantRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tenant lookup with in-memory cache (refreshed every 5 minutes).
 * Cache is keyed by apiKeyHash to avoid loading all tenants on every request.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TenantService {

    private final TenantRepository tenantRepository;
    private final HashingService hashingService;

    /** Local in-memory cache: apiKeyHash → Tenant */
    private final Map<String, Tenant> tenantCache = new ConcurrentHashMap<>();

    public Mono<Tenant> findByApiKey(String apiKey) {
        String apiKeyHash = hashingService.sha256(apiKey);

        Tenant cached = tenantCache.get(apiKeyHash);
        if (cached != null) {
            log.debug("Tenant cache HIT for apiKeyHash={}", apiKeyHash.substring(0, 8) + "...");
            return Mono.just(cached);
        }

        return tenantRepository.findByApiKeyHashAndIsActiveTrue(apiKeyHash)
                .doOnNext(tenant -> {
                    tenantCache.put(apiKeyHash, tenant);
                    log.debug("Tenant cache MISS, loaded tenantId={} from DB", tenant.getTenantId());
                });
    }

    /** Refresh entire tenant cache every 5 minutes */
    @Scheduled(fixedDelay = 300_000)
    public void refreshTenantCache() {
        log.info("Refreshing tenant cache...");
        tenantRepository.findAllActive()
                .collectList()
                .doOnNext(tenants -> {
                    Map<String, Tenant> fresh = new ConcurrentHashMap<>();
                    tenants.forEach(t -> fresh.put(t.getApiKeyHash(), t));
                    tenantCache.clear();
                    tenantCache.putAll(fresh);
                    log.info("Tenant cache refreshed: {} active tenants", tenants.size());
                })
                .subscribe(
                        ignored -> {},
                        ex -> log.error("Failed to refresh tenant cache", ex));
    }

    /** Evict a single tenant from cache (e.g., after API key rotation) */
    public void evict(String apiKey) {
        String apiKeyHash = hashingService.sha256(apiKey);
        tenantCache.remove(apiKeyHash);
        log.debug("Evicted tenant from cache for apiKeyHash={}...", apiKeyHash.substring(0, 8));
    }
}
