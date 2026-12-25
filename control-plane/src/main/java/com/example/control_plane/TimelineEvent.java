package com.example.control_plane;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "timeline_event")
public class TimelineEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "test_id")
    private Long testId;

    @Column(nullable = false, length = 50)
    private String category; // TEST_START, TEST_STOP, CHAOS_INJECT, CHAOS_ROLLBACK, SLA_BREACH, RESILIENCE_TOGGLE, PLAYBOOK

    @Column(nullable = false, length = 20)
    private String severity = "INFO"; // INFO, WARN, CRITICAL

    @Column(length = 100)
    private String actor;

    @Column(nullable = false, length = 500)
    private String message;

    @Column(name = "details_json", length = 1500)
    private String detailsJson;

    @Column(name = "occurred_at", nullable = false)
    private Long occurredAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTestId() { return testId; }
    public void setTestId(Long testId) { this.testId = testId; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }
    public String getActor() { return actor; }
    public void setActor(String actor) { this.actor = actor; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public String getDetailsJson() { return detailsJson; }
    public void setDetailsJson(String detailsJson) { this.detailsJson = detailsJson; }
    public Long getOccurredAt() { return occurredAt; }
    public void setOccurredAt(Long occurredAt) { this.occurredAt = occurredAt; }
}
