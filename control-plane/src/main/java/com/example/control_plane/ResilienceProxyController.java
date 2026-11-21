package com.example.control_plane;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * Control-plane gateway for toggling and inspecting Resilience4j fault
 * tolerance on {@code target-api}, protected by {@code ENGINEER} RBAC for
 * state-changing actions.
 */
@RestController
@RequestMapping("/api/resilience")
@CrossOrigin(origins = "*")
public class ResilienceProxyController {

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() { };

    private final RestClient restClient;
    private final String targetApiUrl;

    public ResilienceProxyController(
            RestClient restClient,
            @Value("${target-api.url:http://localhost:8081}") String targetApiUrl) {
        this.restClient = restClient;
        this.targetApiUrl = targetApiUrl;
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        try {
            Map<String, Object> body = restClient.get()
                    .uri(targetApiUrl + "/api/products/resilience/status")
                    .retrieve()
                    .body(MAP_TYPE);
            return ResponseEntity.ok(body != null ? body : Map.of("enabled", false));
        } catch (Exception e) {
            return ResponseEntity.ok(Map.of(
                    "enabled", false,
                    "circuitBreakerState", "UNREACHABLE",
                    "error", e.getMessage() != null ? e.getMessage() : "Target API unreachable"));
        }
    }

    @PostMapping("/toggle")
    public ResponseEntity<Map<String, Object>> toggle(@RequestParam boolean enabled) {
        Map<String, Object> body = restClient.post()
                .uri(targetApiUrl + "/api/products/resilience/toggle?enabled=" + enabled)
                .retrieve()
                .body(MAP_TYPE);
        return ResponseEntity.ok(body != null ? body : Map.of("enabled", enabled));
    }

    @PostMapping("/reset")
    public ResponseEntity<Map<String, Object>> reset() {
        Map<String, Object> body = restClient.post()
                .uri(targetApiUrl + "/api/products/resilience/reset")
                .retrieve()
                .body(MAP_TYPE);
        return ResponseEntity.ok(body != null ? body : Map.of("status", "reset"));
    }
}
