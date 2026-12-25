package com.example.target_api;

/**
 * Describes a single, time-boxed chaos injection request. The {@link ChaosService}
 * turns it into an active fault that **automatically recovers** once
 * {@code durationSeconds} elapses (self-expiry), scoped by {@code scope}.
 *
 * <p>Supported {@code type} values (the "on-demand chaos experiment library"):
 * <ul>
 *   <li>{@code NETWORK_LATENCY}    - inject {@code delayMs} (+ optional {@code jitterMs}) for {@code percentAffected}% of in-scope requests</li>
 *   <li>{@code TAIL_LATENCY}       - inject high-impact tail spikes ({@code delayMs} + {@code jitterMs}) on a small {@code percentAffected}% (e.g. 5%) so avg stays green while p99 explodes</li>
 *   <li>{@code HTTP_5XX}           - throw 5xx for {@code errorRatePercent}% of in-scope requests</li>
 *   <li>{@code HTTP_4XX}           - throw a random 4xx for {@code ratePercent}% of in-scope requests</li>
 *   <li>{@code CPU_SPIKE}          - busy-burn CPU on a background thread until recovery</li>
 *   <li>{@code MEMORY_SPIKE}       - allocate and hold {@code memoryMb} of heap until recovery</li>
 *   <li>{@code DB_POOL_EXHAUSTION} - exhaust a {@code poolSize}-permit pool; requests wait
 *        {@code queryMs} per "query" and receive 503 when no permit is free</li>
 *   <li>{@code PAYLOAD_CORRUPTION} - return truncated/malformed JSON for {@code ratePercent}% of in-scope requests</li>
 *   <li>{@code SLOW_DRIP}          - throttle response delivery across slow chunks ({@code delayMs})</li>
 * </ul>
 */
public class ChaosSpec {

    private String type;
    private int durationSeconds = 30;
    private String scope = "ALL";          // ALL | GET | POST

    // Intensity parameters (only the ones relevant to `type` are read).
    private Integer delayMs;
    private Integer jitterMs;              // optional random spread on latency
    private Integer percentAffected;       // 1-100, default 100 for NETWORK_LATENCY, 5 for TAIL_LATENCY
    private Integer errorRatePercent;      // 5xx
    private Integer ratePercent;           // 4xx / payload corruption
    private Integer burnMs;                // cpu
    private Integer memoryMb;
    private Integer poolSize;
    private Integer queryMs;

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
    public Integer getBurnMs() { return burnMs; }
    public void setBurnMs(Integer burnMs) { this.burnMs = burnMs; }
    public Integer getMemoryMb() { return memoryMb; }
    public void setMemoryMb(Integer memoryMb) { this.memoryMb = memoryMb; }
    public Integer getPoolSize() { return poolSize; }
    public void setPoolSize(Integer poolSize) { this.poolSize = poolSize; }
    public Integer getQueryMs() { return queryMs; }
    public void setQueryMs(Integer queryMs) { this.queryMs = queryMs; }
}