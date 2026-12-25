package com.example.control_plane;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "playbook_run")
public class PlaybookRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "playbook_key", nullable = false, length = 100)
    private String playbookKey;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, length = 30)
    private String mode = "STANDARD"; // STANDARD | AB_COMPARE

    @Column(nullable = false, length = 40)
    private String status; // RUNNING, COMPLETED, FAILED, STOPPED

    @Column(name = "current_stage")
    private String currentStage;

    @Column(name = "triggered_by", length = 100)
    private String triggeredBy;

    @Column(name = "started_at", nullable = false)
    private Long startedAt;

    @Column(name = "ended_at")
    private Long endedAt;

    @Column(name = "resilience_score")
    private Integer resilienceScore;

    @Column(name = "baseline_test_id")
    private Long baselineTestId;

    @Column(name = "shielded_test_id")
    private Long shieldedTestId;

    @Column(name = "result_json", length = 4000)
    private String resultJson;

    @Column(length = 1000)
    private String summary;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getPlaybookKey() { return playbookKey; }
    public void setPlaybookKey(String playbookKey) { this.playbookKey = playbookKey; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getCurrentStage() { return currentStage; }
    public void setCurrentStage(String currentStage) { this.currentStage = currentStage; }
    public String getTriggeredBy() { return triggeredBy; }
    public void setTriggeredBy(String triggeredBy) { this.triggeredBy = triggeredBy; }
    public Long getStartedAt() { return startedAt; }
    public void setStartedAt(Long startedAt) { this.startedAt = startedAt; }
    public Long getEndedAt() { return endedAt; }
    public void setEndedAt(Long endedAt) { this.endedAt = endedAt; }
    public Integer getResilienceScore() { return resilienceScore; }
    public void setResilienceScore(Integer resilienceScore) { this.resilienceScore = resilienceScore; }
    public Long getBaselineTestId() { return baselineTestId; }
    public void setBaselineTestId(Long baselineTestId) { this.baselineTestId = baselineTestId; }
    public Long getShieldedTestId() { return shieldedTestId; }
    public void setShieldedTestId(Long shieldedTestId) { this.shieldedTestId = shieldedTestId; }
    public String getResultJson() { return resultJson; }
    public void setResultJson(String resultJson) { this.resultJson = resultJson; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
}
