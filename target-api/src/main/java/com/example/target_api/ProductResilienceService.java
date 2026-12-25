package com.example.target_api;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.micrometer.tagged.TaggedBulkheadMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedRateLimiterMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedRetryMetrics;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Toggleable, live-tunable 5-pattern Resilience4j fault-tolerance layer:
 * Circuit Breaker + Bulkhead + Retry (with optional exponential backoff + jitter)
 * + Rate Limiter + Time Limiter with cached-catalog fallback.
 */
@Service
public class ProductResilienceService {

    public record CatalogOutcome(
            List<MockController.Product> products,
            boolean fallback,
            boolean resilienceEnabled,
            String circuitBreakerState) {
    }

    private final MeterRegistry meterRegistry;
    private final AtomicBoolean resilienceEnabled = new AtomicBoolean(false);
    private final Counter fallbackCounter;
    private final Counter timeoutCounter;
    private final Counter rateLimitedCounter;
    private final ExecutorService timeLimiterExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "resilience-timelimiter");
        t.setDaemon(true);
        return t;
    });

    private volatile ResiliencePolicyConfig config = new ResiliencePolicyConfig();
    private volatile CircuitBreaker circuitBreaker;
    private volatile Bulkhead bulkhead;
    private volatile Retry retry;
    private volatile RateLimiter rateLimiter;
    private volatile TimeLimiter timeLimiter;
    private volatile List<MockController.Product> cachedCatalog = List.of();

    public ProductResilienceService(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        Gauge.builder("resilience_mode_enabled", this, s -> s.isEnabled() ? 1.0 : 0.0)
                .description("Whether Resilience4j protection is enabled on target-api (0/1)")
                .register(meterRegistry);
        this.fallbackCounter = Counter.builder("resilience_fallback_responses_total")
                .description("Total catalog fallback responses served by Resilience4j")
                .register(meterRegistry);
        this.timeoutCounter = Counter.builder("resilience_timelimiter_timeouts_total")
                .description("Total calls cut off by Resilience4j TimeLimiter")
                .register(meterRegistry);
        this.rateLimitedCounter = Counter.builder("resilience_ratelimiter_rejected_total")
                .description("Total calls rejected by Resilience4j RateLimiter")
                .register(meterRegistry);
        rebuildComponents(this.config, true);
    }

    private synchronized void rebuildComponents(ResiliencePolicyConfig cfg, boolean bindMeters) {
        CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(cfg.getSlidingWindowSize())
                .minimumNumberOfCalls(Math.min(cfg.getMinimumNumberOfCalls(), cfg.getSlidingWindowSize()))
                .failureRateThreshold(cfg.getFailureRateThreshold())
                .slowCallDurationThreshold(Duration.ofMillis(cfg.getSlowCallDurationMs()))
                .slowCallRateThreshold(cfg.getSlowCallRateThreshold())
                .waitDurationInOpenState(Duration.ofSeconds(cfg.getWaitDurationInOpenStateSec()))
                .permittedNumberOfCallsInHalfOpenState(5)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .recordException(t -> !(t instanceof ResponseStatusException rse)
                        || rse.getStatusCode().is5xxServerError())
                .build();

        BulkheadConfig bhConfig = BulkheadConfig.custom()
                .maxConcurrentCalls(cfg.getMaxConcurrentCalls())
                .maxWaitDuration(Duration.ofMillis(cfg.getBulkheadMaxWaitMs()))
                .build();

        RetryConfig.Builder<Object> retryBuilder = RetryConfig.custom()
                .maxAttempts(cfg.getRetryMaxAttempts())
                .retryOnException(t -> (t instanceof ResponseStatusException rse)
                        && rse.getStatusCode().is5xxServerError());
        if (cfg.isRetryExponentialBackoff()) {
            retryBuilder.intervalFunction(
                    IntervalFunction.ofExponentialRandomBackoff(cfg.getRetryWaitMs(), 2.0, 0.25));
        } else {
            retryBuilder.waitDuration(Duration.ofMillis(cfg.getRetryWaitMs()));
        }

        RateLimiterConfig rlConfig = RateLimiterConfig.custom()
                .limitForPeriod(cfg.getRateLimiterLimitForPeriod())
                .limitRefreshPeriod(Duration.ofMillis(cfg.getRateLimiterRefreshPeriodMs()))
                .timeoutDuration(Duration.ZERO)
                .build();

        TimeLimiterConfig tlConfig = TimeLimiterConfig.custom()
                .timeoutDuration(Duration.ofMillis(cfg.getTimeLimiterTimeoutMs()))
                .cancelRunningFuture(true)
                .build();

        CircuitBreakerRegistry cbRegistry = CircuitBreakerRegistry.of(cbConfig);
        BulkheadRegistry bhRegistry = BulkheadRegistry.of(bhConfig);
        RetryRegistry retryRegistry = RetryRegistry.of(retryBuilder.build());
        RateLimiterRegistry rlRegistry = RateLimiterRegistry.of(rlConfig);

        this.circuitBreaker = cbRegistry.circuitBreaker("productCatalog");
        this.bulkhead = bhRegistry.bulkhead("productCatalog");
        this.retry = retryRegistry.retry("productCatalog");
        this.rateLimiter = rlRegistry.rateLimiter("productCatalog");
        this.timeLimiter = TimeLimiter.of("productCatalog", tlConfig);
        this.config = cfg;

        if (bindMeters) {
            TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(cbRegistry).bindTo(meterRegistry);
            TaggedBulkheadMetrics.ofBulkheadRegistry(bhRegistry).bindTo(meterRegistry);
            TaggedRetryMetrics.ofRetryRegistry(retryRegistry).bindTo(meterRegistry);
            TaggedRateLimiterMetrics.ofRateLimiterRegistry(rlRegistry).bindTo(meterRegistry);
        }
    }

    public synchronized Map<String, Object> updateConfig(ResiliencePolicyConfig newConfig) {
        if (newConfig != null) {
            rebuildComponents(newConfig, false);
        }
        return status();
    }

    public ResiliencePolicyConfig getConfig() {
        return config;
    }

    public void updateCache(List<MockController.Product> snapshot) {
        if (snapshot != null && !snapshot.isEmpty()) {
            this.cachedCatalog = List.copyOf(snapshot);
        }
    }

    public CatalogOutcome executeGet(Callable<List<MockController.Product>> action) throws Exception {
        CircuitBreaker cb = this.circuitBreaker;
        if (!resilienceEnabled.get()) {
            List<MockController.Product> result = action.call();
            updateCache(result);
            return new CatalogOutcome(result, false, false, cb.getState().name());
        }

        ResiliencePolicyConfig cfg = this.config;
        Callable<List<MockController.Product>> baseAction = action;
        if (cfg.isTimeLimiterEnabled()) {
            TimeLimiter tl = this.timeLimiter;
            baseAction = () -> {
                try {
                    return tl.executeFutureSupplier(
                            () -> CompletableFuture.supplyAsync(() -> {
                                try {
                                    return action.call();
                                } catch (RuntimeException re) {
                                    throw re;
                                } catch (Exception e) {
                                    throw new CompletionException(e);
                                }
                            }, timeLimiterExecutor));
                } catch (TimeoutException te) {
                    timeoutCounter.increment();
                    throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "Resilience4j TimeLimiter exceeded", te);
                } catch (ExecutionException | CompletionException ee) {
                    Throwable cause = ee.getCause();
                    if (cause instanceof Exception ex) {
                        throw ex;
                    }
                    throw new RuntimeException(cause);
                }
            };
        }

        Callable<List<MockController.Product>> decorated = Retry.decorateCallable(this.retry, baseAction);
        decorated = Bulkhead.decorateCallable(this.bulkhead, decorated);
        if (cfg.isRateLimiterEnabled()) {
            RateLimiter rl = this.rateLimiter;
            Callable<List<MockController.Product>> inner = decorated;
            decorated = () -> {
                if (!rl.acquirePermission()) {
                    rateLimitedCounter.increment();
                    throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Resilience4j RateLimiter rejected call");
                }
                return inner.call();
            };
        }
        decorated = CircuitBreaker.decorateCallable(cb, decorated);

        try {
            List<MockController.Product> result = decorated.call();
            updateCache(result);
            return new CatalogOutcome(result, false, true, cb.getState().name());
        } catch (ResponseStatusException rse) {
            if (rse.getStatusCode().is4xxClientError()) {
                throw rse;
            }
            fallbackCounter.increment();
            return new CatalogOutcome(cachedCatalog, true, true, cb.getState().name());
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw ie;
        } catch (Exception ex) {
            fallbackCounter.increment();
            return new CatalogOutcome(cachedCatalog, true, true, cb.getState().name());
        }
    }

    /** Executes write or single-item operations with bulkhead + optional rate-limiting when enabled. */
    public <T> T executeProtected(Callable<T> action) throws Exception {
        if (!resilienceEnabled.get()) {
            return action.call();
        }
        if (config.isRateLimiterEnabled() && !rateLimiter.acquirePermission()) {
            rateLimitedCounter.increment();
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Resilience4j RateLimiter rejected call");
        }
        Callable<T> decorated = Bulkhead.decorateCallable(bulkhead, Retry.decorateCallable(retry, action));
        return decorated.call();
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
        CircuitBreaker cb = this.circuitBreaker;
        CircuitBreaker.Metrics cbMetrics = cb.getMetrics();
        ResiliencePolicyConfig cfg = this.config;
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("enabled", resilienceEnabled.get());
        map.put("circuitBreakerState", cb.getState().name());
        map.put("failureRate", cbMetrics.getFailureRate());
        map.put("slowCallRate", cbMetrics.getSlowCallRate());
        map.put("bufferedCalls", cbMetrics.getNumberOfBufferedCalls());
        map.put("failedCalls", cbMetrics.getNumberOfFailedCalls());
        map.put("notPermittedCalls", cbMetrics.getNumberOfNotPermittedCalls());
        map.put("bulkheadAvailableCalls", bulkhead.getMetrics().getAvailableConcurrentCalls());
        map.put("rateLimiterEnabled", cfg.isRateLimiterEnabled());
        map.put("rateLimiterAvailablePermissions", rateLimiter.getMetrics().getAvailablePermissions());
        map.put("rateLimitedCount", (long) rateLimitedCounter.count());
        map.put("timeLimiterEnabled", cfg.isTimeLimiterEnabled());
        map.put("timeoutCount", (long) timeoutCounter.count());
        map.put("fallbackCount", (long) fallbackCounter.count());
        map.put("config", cfg);
        return map;
    }

    @PreDestroy
    public void shutdown() {
        timeLimiterExecutor.shutdownNow();
    }
}
