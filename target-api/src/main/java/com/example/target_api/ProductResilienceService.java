package com.example.target_api;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedBulkheadMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedRetryMetrics;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Toggleable Resilience4j fault-tolerance layer for the product catalog:
 * Circuit Breaker + Bulkhead + Retry with a cached-catalog fallback.
 *
 * <p>Disabled by default so unshielded chaos experiments trigger SLA breaches;
 * when enabled, transient 5xx/503 faults are retried, sustained faults open the
 * circuit breaker, and clients receive cached products instead of errors.</p>
 */
@Service
public class ProductResilienceService {

    public record CatalogOutcome(
            List<MockController.Product> products,
            boolean fallback,
            boolean resilienceEnabled,
            String circuitBreakerState) {
    }

    private final AtomicBoolean resilienceEnabled = new AtomicBoolean(false);
    private final CircuitBreaker circuitBreaker;
    private final Bulkhead bulkhead;
    private final Retry retry;
    private final Counter fallbackCounter;
    private volatile List<MockController.Product> cachedCatalog = List.of();

    public ProductResilienceService(MeterRegistry meterRegistry) {
        CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(20)
                .minimumNumberOfCalls(10)
                .failureRateThreshold(40.0f)
                .slowCallDurationThreshold(Duration.ofMillis(500))
                .slowCallRateThreshold(50.0f)
                .waitDurationInOpenState(Duration.ofSeconds(10))
                .permittedNumberOfCallsInHalfOpenState(5)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .recordException(t -> !(t instanceof ResponseStatusException rse)
                        || rse.getStatusCode().is5xxServerError())
                .build();

        BulkheadConfig bhConfig = BulkheadConfig.custom()
                .maxConcurrentCalls(25)
                .maxWaitDuration(Duration.ofMillis(50))
                .build();

        RetryConfig retryConfig = RetryConfig.custom()
                .maxAttempts(2)
                .waitDuration(Duration.ofMillis(50))
                .retryOnException(t -> (t instanceof ResponseStatusException rse)
                        && rse.getStatusCode().is5xxServerError())
                .build();

        CircuitBreakerRegistry cbRegistry = CircuitBreakerRegistry.of(cbConfig);
        BulkheadRegistry bhRegistry = BulkheadRegistry.of(bhConfig);
        RetryRegistry retryRegistry = RetryRegistry.of(retryConfig);

        this.circuitBreaker = cbRegistry.circuitBreaker("productCatalog");
        this.bulkhead = bhRegistry.bulkhead("productCatalog");
        this.retry = retryRegistry.retry("productCatalog");

        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(cbRegistry).bindTo(meterRegistry);
        TaggedBulkheadMetrics.ofBulkheadRegistry(bhRegistry).bindTo(meterRegistry);
        TaggedRetryMetrics.ofRetryRegistry(retryRegistry).bindTo(meterRegistry);

        Gauge.builder("resilience_mode_enabled", this, s -> s.isEnabled() ? 1.0 : 0.0)
                .description("Whether Resilience4j protection is enabled on target-api (0/1)")
                .register(meterRegistry);
        this.fallbackCounter = Counter.builder("resilience_fallback_responses_total")
                .description("Total catalog fallback responses served by Resilience4j")
                .register(meterRegistry);
    }

    public void updateCache(List<MockController.Product> snapshot) {
        if (snapshot != null && !snapshot.isEmpty()) {
            this.cachedCatalog = List.copyOf(snapshot);
        }
    }

    public CatalogOutcome executeGet(Callable<List<MockController.Product>> action) throws Exception {
        if (!resilienceEnabled.get()) {
            List<MockController.Product> result = action.call();
            updateCache(result);
            return new CatalogOutcome(result, false, false, circuitBreaker.getState().name());
        }

        Callable<List<MockController.Product>> decorated = CircuitBreaker.decorateCallable(
                circuitBreaker,
                Bulkhead.decorateCallable(
                        bulkhead,
                        Retry.decorateCallable(retry, action)));

        try {
            List<MockController.Product> result = decorated.call();
            updateCache(result);
            return new CatalogOutcome(result, false, true, circuitBreaker.getState().name());
        } catch (ResponseStatusException rse) {
            if (rse.getStatusCode().is4xxClientError()) {
                throw rse;
            }
            fallbackCounter.increment();
            return new CatalogOutcome(cachedCatalog, true, true, circuitBreaker.getState().name());
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw ie;
        } catch (Exception ex) {
            fallbackCounter.increment();
            return new CatalogOutcome(cachedCatalog, true, true, circuitBreaker.getState().name());
        }
    }

    public void setEnabled(boolean enabled) {
        this.resilienceEnabled.set(enabled);
        this.circuitBreaker.reset();
    }

    public boolean isEnabled() {
        return resilienceEnabled.get();
    }

    public void reset() {
        this.circuitBreaker.reset();
    }

    public Map<String, Object> status() {
        CircuitBreaker.Metrics cbMetrics = circuitBreaker.getMetrics();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("enabled", resilienceEnabled.get());
        map.put("circuitBreakerState", circuitBreaker.getState().name());
        map.put("failureRate", cbMetrics.getFailureRate());
        map.put("slowCallRate", cbMetrics.getSlowCallRate());
        map.put("bufferedCalls", cbMetrics.getNumberOfBufferedCalls());
        map.put("failedCalls", cbMetrics.getNumberOfFailedCalls());
        map.put("notPermittedCalls", cbMetrics.getNumberOfNotPermittedCalls());
        map.put("bulkheadAvailableCalls", bulkhead.getMetrics().getAvailableConcurrentCalls());
        map.put("fallbackCount", (long) fallbackCounter.count());
        return map;
    }
}
