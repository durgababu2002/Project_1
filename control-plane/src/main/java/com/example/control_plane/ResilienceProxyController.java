package com.example.control_plane;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * Control-plane gateway for toggling, inspecting, and live-tuning the
 * 5-pattern Resilience4j fault tolerance layer on {@code target-api}.
 */
@RestController
@RequestMapping("/api/resilience")
@CrossOrigin(origins = "*")
public class ResilienceProxyController {

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() { };

    private final RestClient restClient;
    private final String targetApiUrl;

    @Autowired(required = false)
    private TimelineService timelineService;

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
    public ResponseEntity<Map<String, Object>> toggle(
            @RequestParam boolean enabled, Authentication authentication) {
        String actor = authentication != null ? authentication.getName() : "system";
        Map<String, Object> body = restClient.post()
                .uri(targetApiUrl + "/api/products/resilience/toggle?enabled=" + enabled)
                .retrieve()
                .body(MAP_TYPE);
        if (timelineService != null) {
            timelineService.record(null, "RESILIENCE_TOGGLE", "INFO", actor,
                    "Resilience4j Shield " + (enabled ? "ENABLED" : "DISABLED"), null);
        }
        return ResponseEntity.ok(body != null ? body : Map.of("enabled", enabled));
    }

    @PostMapping("/reset")
    public ResponseEntity<Map<String, Object>> reset(Authentication authentication) {
        String actor = authentication != null ? authentication.getName() : "system";
        Map<String, Object> body = restClient.post()
                .uri(targetApiUrl + "/api/products/resilience/reset")
                .retrieve()
                .body(MAP_TYPE);
        if (timelineService != null) {
            timelineService.record(null, "RESILIENCE_TOGGLE", "INFO", actor,
                    "Circuit Breaker reset to CLOSED", null);
        }
        return ResponseEntity.ok(body != null ? body : Map.of("status", "reset"));
    }

    @GetMapping("/config")
    public ResponseEntity<Map<String, Object>> getConfig() {
        try {
            Map<String, Object> body = restClient.get()
                    .uri(targetApiUrl + "/api/products/resilience/config")
                    .retrieve()
                    .body(MAP_TYPE);
            return ResponseEntity.ok(body != null ? body : Map.of());
        } catch (Exception e) {
            return ResponseEntity.ok(Map.of("error", "Target API unreachable"));
        }
    }

    @PostMapping("/config")
    public ResponseEntity<Map<String, Object>> updateConfig(
            @RequestBody Map<String, Object> config, Authentication authentication) {
        String actor = authentication != null ? authentication.getName() : "system";
        Map<String, Object> body = restClient.post()
                .uri(targetApiUrl + "/api/products/resilience/config")
                .contentType(MediaType.APPLICATION_JSON)
                .body(config)
                .retrieve()
                .body(MAP_TYPE);
        if (timelineService != null) {
            timelineService.record(null, "RESILIENCE_CONFIG", "INFO", actor,
                    "Updated live Resilience4j policy configuration", null);
        }
        return ResponseEntity.ok(body != null ? body : Map.of("status", "updated"));
    }
}
