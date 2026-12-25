package com.example.target_api;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductResilienceServiceTest {

    private ProductResilienceService resilience;
    private List<MockController.Product> cachedSeed;

    @BeforeEach
    void setUp() {
        resilience = new ProductResilienceService(new SimpleMeterRegistry());
        MockController.Product p = new MockController.Product();
        p.setId("seed-1");
        p.setName("Cached Product");
        p.setPrice(25.0);
        cachedSeed = List.of(p);
        resilience.updateCache(cachedSeed);
    }

    @Test
    void whenDisabled5xxFaultsPropagateDirectly() {
        assertThat(resilience.isEnabled()).isFalse();

        assertThatThrownBy(() -> resilience.executeGet(() -> {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Chaos 500");
        })).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void whenEnabled5xxFaultsServeFallbackAndTripCircuitBreakerOpen() throws Exception {
        resilience.setEnabled(true);

        // Minimum calls in CB config is 10; fire 12 failing calls (each retries once internally).
        for (int i = 0; i < 12; i++) {
            ProductResilienceService.CatalogOutcome outcome = resilience.executeGet(() -> {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "DB pool exhausted");
            });
            assertThat(outcome.fallback()).isTrue();
            assertThat(outcome.resilienceEnabled()).isTrue();
            assertThat(outcome.products()).hasSize(1);
            assertThat(outcome.products().get(0).getName()).isEqualTo("Cached Product");
        }

        assertThat(resilience.status().get("circuitBreakerState")).isEqualTo("OPEN");
        assertThat((Long) resilience.status().get("fallbackCount")).isGreaterThanOrEqualTo(12L);
    }

    @Test
    void client4xxErrorsAreNotMaskedAndDoNotTripCircuitBreaker() {
        resilience.setEnabled(true);

        for (int i = 0; i < 12; i++) {
            assertThatThrownBy(() -> resilience.executeGet(() -> {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bad client request");
            }))
                    .isInstanceOf(ResponseStatusException.class)
                    .extracting(e -> ((ResponseStatusException) e).getStatusCode().value())
                    .isEqualTo(400);
        }

        assertThat(resilience.status().get("circuitBreakerState")).isEqualTo("CLOSED");
        assertThat(resilience.status().get("fallbackCount")).isEqualTo(0L);
    }

    @Test
    void resetReturnsCircuitBreakerToClosed() throws Exception {
        resilience.setEnabled(true);
        for (int i = 0; i < 12; i++) {
            resilience.executeGet(() -> {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "500");
            });
        }
        assertThat(resilience.status().get("circuitBreakerState")).isEqualTo("OPEN");

        resilience.reset();
        assertThat(resilience.status().get("circuitBreakerState")).isEqualTo("CLOSED");
    }

    @Test
    void liveConfigEnablesRateLimiterAndTimeLimiter() throws Exception {
        ResiliencePolicyConfig cfg = new ResiliencePolicyConfig();
        cfg.setRateLimiterEnabled(true);
        cfg.setRateLimiterLimitForPeriod(2);
        cfg.setRateLimiterRefreshPeriodMs(5000);
        cfg.setTimeLimiterEnabled(true);
        cfg.setTimeLimiterTimeoutMs(100);
        cfg.setRetryMaxAttempts(1);
        cfg.setRetryExponentialBackoff(true);
        resilience.updateConfig(cfg);
        resilience.setEnabled(true);

        // Slow call hits TimeLimiter -> served from fallback and increments timeoutCount
        ProductResilienceService.CatalogOutcome slowOutcome = resilience.executeGet(() -> {
            Thread.sleep(300);
            return cachedSeed;
        });
        assertThat(slowOutcome.fallback()).isTrue();
        assertThat((Long) resilience.status().get("timeoutCount")).isGreaterThanOrEqualTo(1L);

        // Second permit succeeds; third call rejected by RateLimiter -> 429
        resilience.executeGet(() -> cachedSeed);
        assertThatThrownBy(() -> resilience.executeGet(() -> cachedSeed))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode().value())
                .isEqualTo(429);
        assertThat((Long) resilience.status().get("rateLimitedCount")).isGreaterThanOrEqualTo(1L);
    }
}
