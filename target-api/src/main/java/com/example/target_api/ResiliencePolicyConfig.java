package com.example.target_api;

/**
 * Live-tunable Resilience4j configuration across all 5 protection patterns:
 * Circuit Breaker, Bulkhead, Retry (with optional exponential backoff + jitter),
 * Rate Limiter, and Time Limiter.
 */
public class ResiliencePolicyConfig {

    private int slidingWindowSize = 20;
    private int minimumNumberOfCalls = 10;
    private float failureRateThreshold = 40.0f;
    private long slowCallDurationMs = 500L;
    private float slowCallRateThreshold = 50.0f;
    private long waitDurationInOpenStateSec = 10L;

    private int maxConcurrentCalls = 25;
    private long bulkheadMaxWaitMs = 50L;

    private int retryMaxAttempts = 2;
    private long retryWaitMs = 50L;
    private boolean retryExponentialBackoff = false;

    private boolean rateLimiterEnabled = false;
    private int rateLimiterLimitForPeriod = 100;
    private long rateLimiterRefreshPeriodMs = 1000L;

    private boolean timeLimiterEnabled = false;
    private long timeLimiterTimeoutMs = 1500L;

    public int getSlidingWindowSize() { return slidingWindowSize; }
    public void setSlidingWindowSize(int slidingWindowSize) { this.slidingWindowSize = Math.max(4, Math.min(200, slidingWindowSize)); }
    public int getMinimumNumberOfCalls() { return minimumNumberOfCalls; }
    public void setMinimumNumberOfCalls(int minimumNumberOfCalls) { this.minimumNumberOfCalls = Math.max(2, Math.min(100, minimumNumberOfCalls)); }
    public float getFailureRateThreshold() { return failureRateThreshold; }
    public void setFailureRateThreshold(float failureRateThreshold) { this.failureRateThreshold = Math.max(5.0f, Math.min(100.0f, failureRateThreshold)); }
    public long getSlowCallDurationMs() { return slowCallDurationMs; }
    public void setSlowCallDurationMs(long slowCallDurationMs) { this.slowCallDurationMs = Math.max(50L, Math.min(30_000L, slowCallDurationMs)); }
    public float getSlowCallRateThreshold() { return slowCallRateThreshold; }
    public void setSlowCallRateThreshold(float slowCallRateThreshold) { this.slowCallRateThreshold = Math.max(5.0f, Math.min(100.0f, slowCallRateThreshold)); }
    public long getWaitDurationInOpenStateSec() { return waitDurationInOpenStateSec; }
    public void setWaitDurationInOpenStateSec(long waitDurationInOpenStateSec) { this.waitDurationInOpenStateSec = Math.max(1L, Math.min(120L, waitDurationInOpenStateSec)); }
    public int getMaxConcurrentCalls() { return maxConcurrentCalls; }
    public void setMaxConcurrentCalls(int maxConcurrentCalls) { this.maxConcurrentCalls = Math.max(1, Math.min(500, maxConcurrentCalls)); }
    public long getBulkheadMaxWaitMs() { return bulkheadMaxWaitMs; }
    public void setBulkheadMaxWaitMs(long bulkheadMaxWaitMs) { this.bulkheadMaxWaitMs = Math.max(0L, Math.min(5000L, bulkheadMaxWaitMs)); }
    public int getRetryMaxAttempts() { return retryMaxAttempts; }
    public void setRetryMaxAttempts(int retryMaxAttempts) { this.retryMaxAttempts = Math.max(1, Math.min(6, retryMaxAttempts)); }
    public long getRetryWaitMs() { return retryWaitMs; }
    public void setRetryWaitMs(long retryWaitMs) { this.retryWaitMs = Math.max(10L, Math.min(2000L, retryWaitMs)); }
    public boolean isRetryExponentialBackoff() { return retryExponentialBackoff; }
    public void setRetryExponentialBackoff(boolean retryExponentialBackoff) { this.retryExponentialBackoff = retryExponentialBackoff; }
    public boolean isRateLimiterEnabled() { return rateLimiterEnabled; }
    public void setRateLimiterEnabled(boolean rateLimiterEnabled) { this.rateLimiterEnabled = rateLimiterEnabled; }
    public int getRateLimiterLimitForPeriod() { return rateLimiterLimitForPeriod; }
    public void setRateLimiterLimitForPeriod(int rateLimiterLimitForPeriod) { this.rateLimiterLimitForPeriod = Math.max(1, Math.min(5000, rateLimiterLimitForPeriod)); }
    public long getRateLimiterRefreshPeriodMs() { return rateLimiterRefreshPeriodMs; }
    public void setRateLimiterRefreshPeriodMs(long rateLimiterRefreshPeriodMs) { this.rateLimiterRefreshPeriodMs = Math.max(100L, Math.min(60_000L, rateLimiterRefreshPeriodMs)); }
    public boolean isTimeLimiterEnabled() { return timeLimiterEnabled; }
    public void setTimeLimiterEnabled(boolean timeLimiterEnabled) { this.timeLimiterEnabled = timeLimiterEnabled; }
    public long getTimeLimiterTimeoutMs() { return timeLimiterTimeoutMs; }
    public void setTimeLimiterTimeoutMs(long timeLimiterTimeoutMs) { this.timeLimiterTimeoutMs = Math.max(50L, Math.min(30_000L, timeLimiterTimeoutMs)); }
}
