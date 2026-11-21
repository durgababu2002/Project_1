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
}
