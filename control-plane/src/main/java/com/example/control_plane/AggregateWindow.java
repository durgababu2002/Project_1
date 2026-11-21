package com.example.control_plane;

import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Sliding window of raw latency samples as they stream in from Redis aggregates.
 * Samples older than {@code windowMs} are evicted in O(1) amortized time from
 * {@link ArrayDeque} heads, and a {@link ReentrantReadWriteLock} allows
 * primitive {@code long[]} snapshots to be sorted outside the lock without
 * stalling concurrent ingestion.
 */
@Component
public class AggregateWindow {

    private record Sample(long timestamp, long latency) {
    }

    /**
     * One inbound Redis aggregate batch. Carries the errored / total request
     * counts observed by the load generator so they can be rolled out of the
     * window alongside the latency samples.
     */
    private record Batch(long timestamp, long errorCount, long totalRequests) {
    }

    private final Deque<Sample> samples = new ArrayDeque<>();
    private final Deque<Batch> batches = new ArrayDeque<>();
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

    /** Clears all samples and batches from the sliding window. */
    public void clear() {
        lock.writeLock().lock();
        try {
            samples.clear();
            batches.clear();
            latestTimestamp = 0;
        } finally {
            lock.writeLock().unlock();
        }
    }

    private long determineNowLocked() {
        // If timestamps in window are real epoch milliseconds (year 2000+),
        // evict against current wall-clock time so inactivity decays window.
        // Otherwise use latestTimestamp for synthetic test fixtures.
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

        // Compute dual-pivot sort & nearest-rank percentiles outside the lock.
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
