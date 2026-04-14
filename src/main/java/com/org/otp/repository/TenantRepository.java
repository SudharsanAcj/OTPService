package com.org.otp.repository;

import com.org.otp.model.entity.Tenant;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface TenantRepository extends ReactiveCrudRepository<Tenant, UUID> {

    @Query("SELECT * FROM tenants WHERE api_key_hash = :apiKeyHash AND is_active = true")
    Mono<Tenant> findByApiKeyHashAndIsActiveTrue(String apiKeyHash);

    @Query("SELECT * FROM tenants WHERE is_active = true")
    Flux<Tenant> findAllActive();

    Mono<Tenant> findByAppName(String appName);
}
