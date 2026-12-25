package com.example.control_plane;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@Entity
@Table(name = "load_test", indexes = @Index(name = "idx_load_test_status", columnList = "status"))
public class LoadTest {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;
    private String status; // PENDING, RUNNING, COMPLETED, FAILED_SLA

    @Min(value = 0, message = "targetUsers must be >= 0")
    @Max(value = 10000, message = "targetUsers must be <= 10000")
    private int targetUsers;

    @Min(value = 0, message = "spawnRate must be >= 0")
    @Max(value = 2000, message = "spawnRate must be <= 2000")
    private int spawnRate;

    @DecimalMin(value = "0.0", message = "slaMaxP99Latency must be >= 0")
    @Column(name = "sla_max_p99_latency")
    private double slaMaxP99Latency;

    @DecimalMin(value = "0.0", message = "slaMaxErrorRate must be >= 0")
    @DecimalMax(value = "100.0", message = "slaMaxErrorRate must be <= 100")
    @Column(name = "sla_max_error_rate")
    private double slaMaxErrorRate;

    private String breachReason;
    private Long startedAt;
    private Long endedAt;

    @Column(name = "triggered_by", length = 100)
    private String triggeredBy;

    @Column(name = "traffic_profile", length = 50)
    private String trafficProfile = "CONSTANT";

    @Min(value = 0, message = "warmupSeconds must be >= 0")
    @Max(value = 600, message = "warmupSeconds must be <= 600")
    @Column(name = "warmup_seconds")
    private int warmupSeconds = 0;

    @Min(value = 1, message = "consecutiveBreachesRequired must be >= 1")
    @Max(value = 20, message = "consecutiveBreachesRequired must be <= 20")
    @Column(name = "consecutive_breaches_required")
    private int consecutiveBreachesRequired = 1;

    @DecimalMin(value = "50.0", message = "sloTargetPercent must be >= 50.0")
    @DecimalMax(value = "100.0", message = "sloTargetPercent must be <= 100.0")
    @Column(name = "slo_target_percent")
    private double sloTargetPercent = 99.9;

    @Column(name = "resilience_enabled")
    private boolean resilienceEnabled = false;

    @Column(name = "summary_metrics_json", length = 2000)
    private String summaryMetricsJson;

    @Column(name = "resilience_score")
    private Integer resilienceScore;

    @Column(name = "max_sustainable_rps")
    private Double maxSustainableRps;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public int getTargetUsers() { return targetUsers; }
    public void setTargetUsers(int targetUsers) { this.targetUsers = targetUsers; }
    public int getSpawnRate() { return spawnRate; }
    public void setSpawnRate(int spawnRate) { this.spawnRate = spawnRate; }
    public double getSlaMaxP99Latency() { return slaMaxP99Latency; }
    public void setSlaMaxP99Latency(double slaMaxP99Latency) { this.slaMaxP99Latency = slaMaxP99Latency; }
    public double getSlaMaxErrorRate() { return slaMaxErrorRate; }
    public void setSlaMaxErrorRate(double slaMaxErrorRate) { this.slaMaxErrorRate = slaMaxErrorRate; }
    public String getBreachReason() { return breachReason; }
    public void setBreachReason(String breachReason) { this.breachReason = breachReason; }
    public Long getStartedAt() { return startedAt; }
    public void setStartedAt(Long startedAt) { this.startedAt = startedAt; }
    public Long getEndedAt() { return endedAt; }
    public void setEndedAt(Long endedAt) { this.endedAt = endedAt; }
    public String getTriggeredBy() { return triggeredBy; }
    public void setTriggeredBy(String triggeredBy) { this.triggeredBy = triggeredBy; }
    public String getTrafficProfile() { return trafficProfile; }
    public void setTrafficProfile(String trafficProfile) { this.trafficProfile = trafficProfile; }
    public int getWarmupSeconds() { return warmupSeconds; }
    public void setWarmupSeconds(int warmupSeconds) { this.warmupSeconds = warmupSeconds; }
    public int getConsecutiveBreachesRequired() { return consecutiveBreachesRequired; }
    public void setConsecutiveBreachesRequired(int consecutiveBreachesRequired) { this.consecutiveBreachesRequired = consecutiveBreachesRequired; }
    public double getSloTargetPercent() { return sloTargetPercent; }
    public void setSloTargetPercent(double sloTargetPercent) { this.sloTargetPercent = sloTargetPercent; }
    public boolean isResilienceEnabled() { return resilienceEnabled; }
    public void setResilienceEnabled(boolean resilienceEnabled) { this.resilienceEnabled = resilienceEnabled; }
    public String getSummaryMetricsJson() { return summaryMetricsJson; }
    public void setSummaryMetricsJson(String summaryMetricsJson) { this.summaryMetricsJson = summaryMetricsJson; }
    public Integer getResilienceScore() { return resilienceScore; }
    public void setResilienceScore(Integer resilienceScore) { this.resilienceScore = resilienceScore; }
    public Double getMaxSustainableRps() { return maxSustainableRps; }
    public void setMaxSustainableRps(Double maxSustainableRps) { this.maxSustainableRps = maxSustainableRps; }
}
