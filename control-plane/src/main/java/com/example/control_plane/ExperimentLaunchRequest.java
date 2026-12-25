package com.example.control_plane;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import java.util.HashMap;
import java.util.Map;

/**
 * Dashboard payload for launching a chaos experiment: which fault type from
 * the game-day library, against which microservice, for how long, at which
 * intensity, and with what blast radius.
 */
public class ExperimentLaunchRequest {

    private String name;

    @NotBlank(message = "type is required")
    private String type;

    @Min(value = 1, message = "durationSeconds must be >= 1")
    @Max(value = 3600, message = "durationSeconds must be <= 3600")
    private int durationSeconds = 30;
    private String scope = "ALL";
    private String targetService = "target-api"; // target-api | inventory-api
    private Map<String, Integer> intensity = new HashMap<>();

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public int getDurationSeconds() { return durationSeconds; }
    public void setDurationSeconds(int durationSeconds) { this.durationSeconds = durationSeconds; }
    public String getScope() { return scope; }
    public void setScope(String scope) { this.scope = scope; }
    public String getTargetService() { return targetService; }
    public void setTargetService(String targetService) { this.targetService = targetService; }
    public Map<String, Integer> getIntensity() { return intensity; }
    public void setIntensity(Map<String, Integer> intensity) { this.intensity = intensity; }
}