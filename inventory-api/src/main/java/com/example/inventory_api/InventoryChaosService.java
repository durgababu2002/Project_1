package com.example.inventory_api;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Downstream chaos fault engine for inventory-api, enabling multi-hop
 * cascading failure simulations into target-api.
 */
@Service
public class InventoryChaosService {

    public static final String NETWORK_LATENCY = "NETWORK_LATENCY";
    public static final String TAIL_LATENCY = "TAIL_LATENCY";
    public static final String HTTP_5XX = "HTTP_5XX";
    public static final String HTTP_4XX = "HTTP_4XX";
    public static final String PAYLOAD_CORRUPTION = "PAYLOAD_CORRUPTION";
    public static final String SLOW_DRIP = "SLOW_DRIP";

    public static class ChaosRequest {
        private String type;
        private int durationSeconds = 30;
        private String scope = "ALL";
        private Integer delayMs;
        private Integer jitterMs;
        private Integer percentAffected;
        private Integer errorRatePercent;
        private Integer ratePercent;

        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public int getDurationSeconds() { return durationSeconds; }
        public void setDurationSeconds(int durationSeconds) { this.durationSeconds = durationSeconds; }
        public String getScope() { return scope; }
        public void setScope(String scope) { this.scope = scope; }
        public Integer getDelayMs() { return delayMs; }
        public void setDelayMs(Integer delayMs) { this.delayMs = delayMs; }
        public Integer getJitterMs() { return jitterMs; }
        public void setJitterMs(Integer jitterMs) { this.jitterMs = jitterMs; }
        public Integer getPercentAffected() { return percentAffected; }
        public void setPercentAffected(Integer percentAffected) { this.percentAffected = percentAffected; }
        public Integer getErrorRatePercent() { return errorRatePercent; }
        public void setErrorRatePercent(Integer errorRatePercent) { this.errorRatePercent = errorRatePercent; }
        public Integer getRatePercent() { return ratePercent; }
        public void setRatePercent(Integer ratePercent) { this.ratePercent = ratePercent; }
    }

    record ActiveFault(String type, Map<String, Integer> params, String scope, long activeUntil) {
        boolean isExpired(long now) { return now > activeUntil; }
        boolean appliesTo(String method) {
            return method == null || "ALL".equalsIgnoreCase(scope) || scope.equalsIgnoreCase(method);
        }
        int param(String key, int def) { return params.getOrDefault(key, def); }
    }

    private final List<ActiveFault> faults = new CopyOnWriteArrayList<>();
    private final AtomicInteger faultsActive = new AtomicInteger(0);
    private volatile Supplier<Random> randomSupplier = ThreadLocalRandom::current;

    public InventoryChaosService(MeterRegistry meterRegistry) {
        Gauge.builder("inventory_chaos_faults_active", faultsActive, AtomicInteger::get)
                .description("Number of active chaos faults on inventory-api")
                .register(meterRegistry);
    }

    public synchronized Map<String, Object> inject(ChaosRequest req) {
        if (req == null || req.getType() == null || req.getType().isBlank()) {
            throw new IllegalArgumentException("Chaos type is required");
        }
        String type = req.getType().trim().toUpperCase();
        int duration = Math.max(1, req.getDurationSeconds());
        long until = System.currentTimeMillis() + duration * 1000L;
        String scope = req.getScope() == null || req.getScope().isBlank() ? "ALL" : req.getScope().trim().toUpperCase();

        Map<String, Integer> params = new HashMap<>();
        switch (type) {
            case NETWORK_LATENCY -> {
                params.put("delayMs", Math.max(1, req.getDelayMs() != null ? req.getDelayMs() : 600));
                params.put("jitterMs", Math.max(0, req.getJitterMs() != null ? req.getJitterMs() : 0));
                params.put("percentAffected", clamp(req.getPercentAffected(), 100));
            }
            case TAIL_LATENCY -> {
                params.put("delayMs", Math.max(1, req.getDelayMs() != null ? req.getDelayMs() : 1500));
                params.put("jitterMs", Math.max(0, req.getJitterMs() != null ? req.getJitterMs() : 400));
                params.put("percentAffected", clamp(req.getPercentAffected(), 5));
            }
            case HTTP_5XX -> params.put("errorRatePercent", clamp(req.getErrorRatePercent(), 100));
            case HTTP_4XX -> params.put("ratePercent", clamp(req.getRatePercent(), 50));
            case PAYLOAD_CORRUPTION -> params.put("ratePercent", clamp(req.getRatePercent(), 50));
            case SLOW_DRIP -> {
                params.put("delayMs", Math.max(50, req.getDelayMs() != null ? req.getDelayMs() : 800));
                params.put("percentAffected", clamp(req.getPercentAffected(), 100));
            }
            default -> throw new IllegalArgumentException("Unknown inventory chaos type: " + type);
        }

        ActiveFault fault = new ActiveFault(type, Map.copyOf(params), scope, until);
        faults.add(fault);
        faultsActive.set(faults.size());
        return summarize(fault);
    }

    /** Applies latency/error faults; returns true if payload should be corrupted. */
    public boolean applyChaos(String method) throws InterruptedException {
        long now = System.currentTimeMillis();
        boolean corruptPayload = false;
        Random rng = randomSupplier.get();

        for (ActiveFault fault : faults) {
            if (fault.isExpired(now) || !fault.appliesTo(method)) {
                continue;
            }
            switch (fault.type()) {
                case NETWORK_LATENCY, TAIL_LATENCY, SLOW_DRIP -> {
                    int pct = fault.param("percentAffected", 100);
                    if (pct >= 100 || rng.nextDouble() * 100 < pct) {
                        int base = fault.param("delayMs", 0);
                        int jitter = fault.param("jitterMs", 0);
                        int total = base + (jitter > 0 ? rng.nextInt(jitter + 1) : 0);
                        if (total > 0) {
                            Thread.sleep(total);
                        }
                    }
                }
                case HTTP_5XX -> {
                    int rate = fault.param("errorRatePercent", 100);
                    if (rate >= 100 || rng.nextDouble() * 100 < rate) {
                        throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                                "Inventory downstream 5xx chaos injection");
                    }
                }
                case HTTP_4XX -> {
                    int rate = fault.param("ratePercent", 100);
                    if (rate >= 100 || rng.nextDouble() * 100 < rate) {
                        throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                                "Inventory downstream 429 chaos injection");
                    }
                }
                case PAYLOAD_CORRUPTION -> {
                    int rate = fault.param("ratePercent", 50);
                    if (rate >= 100 || rng.nextDouble() * 100 < rate) {
                        corruptPayload = true;
                    }
                }
                default -> { }
            }
        }
        return corruptPayload;
    }

    public synchronized void reset() {
        faults.clear();
        faultsActive.set(0);
    }

    @Scheduled(fixedRate = 1000)
    public synchronized void expireFaults() {
        long now = System.currentTimeMillis();
        faults.removeIf(f -> f.isExpired(now));
        faultsActive.set(faults.size());
    }

    public Map<String, Object> status() {
        long now = System.currentTimeMillis();
        List<Map<String, Object>> active = faults.stream()
                .filter(f -> !f.isExpired(now))
                .map(this::summarize)
                .toList();
        return Map.of(
                "service", "inventory-api",
                "faults_active", active.size(),
                "faults", active);
    }

    void setRandomSource(Random rng) {
        this.randomSupplier = () -> rng;
    }

    private Map<String, Object> summarize(ActiveFault f) {
        return Map.of(
                "type", f.type(),
                "scope", f.scope(),
                "expiresAt", f.activeUntil(),
                "secondsRemaining", Math.max(0, (f.activeUntil() - System.currentTimeMillis()) / 1000),
                "params", f.params());
    }

    private static int clamp(Integer val, int def) {
        if (val == null) return def;
        return Math.max(0, Math.min(100, val));
    }
}
