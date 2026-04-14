package com.org.otp.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.org.otp.model.entity.Tenant;
import com.org.otp.service.TenantService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("ApiKeyFilter")
class ApiKeyFilterTest {

    @Mock
    private TenantService tenantService;

    @Mock
    private WebFilterChain chain;

    private ApiKeyFilter apiKeyFilter;
    private Tenant sampleTenant;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        apiKeyFilter = new ApiKeyFilter(tenantService, objectMapper);

        sampleTenant = Tenant.builder()
                .tenantId(UUID.randomUUID())
                .appName("TestApp")
                .isActive(true)
                .build();
    }

    @Test
    @DisplayName("allows request with valid API key")
    void filter_validApiKey_passes() {
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/api/v1/otp/send")
                .header("X-API-Key", "valid-key")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(tenantService.findByApiKey("valid-key")).thenReturn(Mono.just(sampleTenant));
        when(chain.filter(exchange)).thenReturn(Mono.empty());

        StepVerifier.create(apiKeyFilter.filter(exchange, chain))
                .verifyComplete();

        assertThat(TenantContext.getTenant(exchange)).isEqualTo(sampleTenant);
        verify(chain).filter(exchange);
    }

    @Test
    @DisplayName("returns 401 when API key is missing")
    void filter_missingApiKey_returns401() {
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/api/v1/otp/send")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        StepVerifier.create(apiKeyFilter.filter(exchange, chain))
                .verifyComplete();

        assertThat(exchange.getResponse().getStatusCode().value()).isEqualTo(401);
        verify(chain, never()).filter(any());
    }

    @Test
    @DisplayName("returns 401 for unknown API key")
    void filter_unknownApiKey_returns401() {
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/api/v1/otp/send")
                .header("X-API-Key", "unknown-key")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(tenantService.findByApiKey("unknown-key")).thenReturn(Mono.empty());

        StepVerifier.create(apiKeyFilter.filter(exchange, chain))
                .verifyComplete();

        assertThat(exchange.getResponse().getStatusCode().value()).isEqualTo(401);
        verify(chain, never()).filter(any());
    }

    @Test
    @DisplayName("bypasses auth for /actuator/health path")
    void filter_actuatorHealth_bypasses() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/actuator/health")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(chain.filter(exchange)).thenReturn(Mono.empty());

        StepVerifier.create(apiKeyFilter.filter(exchange, chain))
                .verifyComplete();

        verify(tenantService, never()).findByApiKey(anyString());
        verify(chain).filter(exchange);
    }

    @Test
    @DisplayName("generates X-Request-ID if not provided")
    void filter_generatesRequestId() {
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/api/v1/otp/send")
                .header("X-API-Key", "valid-key")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(tenantService.findByApiKey("valid-key")).thenReturn(Mono.just(sampleTenant));
        when(chain.filter(exchange)).thenReturn(Mono.empty());

        apiKeyFilter.filter(exchange, chain).block();

        String requestId = TenantContext.getRequestId(exchange);
        assertThat(requestId).isNotBlank();
    }
}
