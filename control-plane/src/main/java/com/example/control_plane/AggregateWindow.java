package com.example.control_plane;

import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Sliding window of raw latency samples as they stream in from Redis aggregates,
 * with per-endpoint breakdowns and Google SRE-style Error Budget / Burn-Rate math.
 */
@Component
public class AggregateWindow {

    private record Sample(long timestamp, long latency) {
    }

    private record Batch(long timestamp, long errorCount, long totalRequests) {
    }

    private final Deque<Sample> samples = new ArrayDeque<>();
    private final Deque<Batch> batches = new ArrayDeque<>();
    private final ConcurrentHashMap<String, AggregateWindow> endpointWindows = new ConcurrentHashMap<>();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final long windowMs;
    private long latestTimestamp = 0;

    public AggregateWindow() {
        this(30_000L);
    }

    public AggregateWindow(long windowMs) {
        this.windowMs = windowMs;
    }

    /** Appends one batch of raw latency samples (with their observed error counts). */
    public void addBatch(List<Long> latencies, long batchErrorCount,
                         long batchTotalRequests, long now) {
        long current = now > 0 ? now : System.currentTimeMillis();
        lock.writeLock().lock();
        try {
            this.latestTimestamp = Math.max(this.latestTimestamp, current);
            if (batchErrorCount > 0 || batchTotalRequests > 0) {
                batches.addLast(new Batch(current, batchErrorCount, batchTotalRequests));
            }
            if (latencies != null) {
                for (Long latency : latencies) {
                    if (latency != null) {
                        samples.addLast(new Sample(current, latency));
                    }
                }
            }
            evictLocked(current);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Appends latency samples for a specific endpoint (e.g. "GET /api/products"). */
    public void addEndpointBatch(String endpoint, List<Long> latencies,
                                 long batchErrorCount, long batchTotalRequests, long now) {
        if (endpoint == null || endpoint.isBlank()) {
            return;
        }
        AggregateWindow epWindow = endpointWindows.computeIfAbsent(
                endpoint.trim(), k -> new AggregateWindow(this.windowMs));
        epWindow.addBatch(latencies, batchErrorCount, batchTotalRequests, now);
    }

    /** Computes per-endpoint percentile breakdowns across all observed routes. */
    public Map<String, AggregatedMetrics> aggregateByEndpoint() {
        Map<String, AggregatedMetrics> result = new LinkedHashMap<>();
        endpointWindows.forEach((endpoint, window) -> {
            AggregatedMetrics m = window.aggregate();
            if (m.getSampleCount() > 0 || m.getTotalRequests() > 0) {
                result.put(endpoint, m);
            }
        });
        return result;
    }

    /**
     * Computes Google SRE-style Error Budget & Burn-Rate telemetry against an
     * SLO target (e.g., 99.9% success -> 0.1% allowed error budget).
     */
    public Map<String, Object> computeErrorBudget(double sloTargetPercent) {
        double safeTarget = Math.max(50.0, Math.min(99.999, sloTargetPercent));
        AggregatedMetrics m = aggregate();
        double errorRatePct = m.getErrorRate() * 100.0;
        double achievedPct = Math.max(0.0, 100.0 - errorRatePct);
        double allowedErrorPct = Math.max(0.001, 100.0 - safeTarget);
        double burnRate = errorRatePct / allowedErrorPct;
        double budgetConsumedPct = Math.min(100.0, burnRate * 100.0);
        double budgetRemainingPct = Math.max(0.0, 100.0 - budgetConsumedPct);

        String status;
        if (m.getTotalRequests() == 0) {
            status = "IDLE";
        } else if (budgetRemainingPct <= 0.0) {
            status = "EXHAUSTED";
        } else if (burnRate >= 2.0) {
            status = "FAST_BURN";
        } else if (burnRate >= 1.0) {
            status = "WARNING";
        } else {
            status = "HEALTHY";
        }

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("slo_target_percent", safeTarget);
        map.put("achieved_percent", Math.round(achievedPct * 1000.0) / 1000.0);
        map.put("allowed_error_percent", Math.round(allowedErrorPct * 1000.0) / 1000.0);
        map.put("budget_remaining_percent", Math.round(budgetRemainingPct * 100.0) / 100.0);
        map.put("burn_rate", Math.round(burnRate * 100.0) / 100.0);
        map.put("status", status);
        return map;
    }

    private boolean needsEvictionLocked(long now) {
        long cutoff = now - windowMs;
        Sample firstSample = samples.peekFirst();
        if (firstSample != null && firstSample.timestamp() < cutoff) {
            return true;
        }
        Batch firstBatch = batches.peekFirst();
        return firstBatch != null && firstBatch.timestamp() < cutoff;
    }

    private void evictLocked(long now) {
        long cutoff = now - windowMs;
        while (!samples.isEmpty() && samples.peekFirst().timestamp() < cutoff) {
            samples.pollFirst();
        }
        while (!batches.isEmpty() && batches.peekFirst().timestamp() < cutoff) {
            batches.pollFirst();
        }
    }

    /** Clears all samples, batches, and per-endpoint breakdowns from the sliding window. */
    public void clear() {
        lock.writeLock().lock();
        try {
            samples.clear();
            batches.clear();
            latestTimestamp = 0;
        } finally {
            lock.writeLock().unlock();
        }
        endpointWindows.clear();
    }

    private long determineNowLocked() {
        if (latestTimestamp > 10_000_000_000L) {
            return System.currentTimeMillis();
        }
        return latestTimestamp;
    }

    /** Computes percentile statistics over the current window contents. */
    public AggregatedMetrics aggregate() {
        long now;
        lock.readLock().lock();
        try {
            now = determineNowLocked();
        } finally {
            lock.readLock().unlock();
        }
        return aggregate(now);
    }

    /** Computes percentile statistics over the window contents relative to a specific time. */
    public AggregatedMetrics aggregate(long now) {
        long[] snapshotLatencies;
        long errorCount = 0;
        long totalRequests = 0;

        lock.readLock().lock();
        try {
            if (now > 0 && needsEvictionLocked(now)) {
                lock.readLock().unlock();
                lock.writeLock().lock();
                try {
                    evictLocked(now);
                    lock.readLock().lock();
                } finally {
                    lock.writeLock().unlock();
                }
            }
            snapshotLatencies = new long[samples.size()];
            int i = 0;
            for (Sample s : samples) {
                snapshotLatencies[i++] = s.latency();
            }
            for (Batch b : batches) {
                errorCount += b.errorCount();
                totalRequests += b.totalRequests();
            }
        } finally {
            lock.readLock().unlock();
        }

        return AggregatedMetrics.fromPrimitiveSamples(
                snapshotLatencies,
                errorCount,
                totalRequests,
                now > 0 ? now : System.currentTimeMillis());
    }

    public int currentSampleCount() {
        lock.readLock().lock();
        try {
            long now = determineNowLocked();
            if (now > 0 && needsEvictionLocked(now)) {
                lock.readLock().unlock();
                lock.writeLock().lock();
                try {
                    evictLocked(now);
                    lock.readLock().lock();
                } finally {
                    lock.writeLock().unlock();
                }
            }
            return samples.size();
        } finally {
            lock.readLock().unlock();
        }
    }
}
