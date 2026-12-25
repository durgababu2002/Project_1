package com.example.control_plane;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tests")
@CrossOrigin(origins = "*")
public class LoadTestController {

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() { };

    @Autowired
    private LoadTestRepository loadTestRepository;

    @Autowired
    private AggregateWindow aggregateWindow;

    @Autowired
    private RestClient restClient;

    @Autowired(required = false)
    private SlaValidatorService slaValidatorService;

    @Autowired(required = false)
    private TimelineService timelineService;

    @Value("${locust.host:http://localhost:8089}")
    private String locustHost;

    @Value("${target-api.url:http://localhost:8081}")
    private String targetApiUrl;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @GetMapping
    public List<LoadTest> getAllTests() {
        return loadTestRepository.findAllByOrderByStartedAtDesc();
    }

    @GetMapping("/paged")
    public Page<LoadTest> getPagedTests(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        int safeSize = Math.max(1, Math.min(size, 100));
        return loadTestRepository.findAllByOrderByStartedAtDesc(
                PageRequest.of(Math.max(0, page), safeSize));
    }

    @GetMapping("/{id}")
    public ResponseEntity<LoadTest> getTest(@PathVariable Long id) {
        return loadTestRepository.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /** Side-by-side comparison of any two historical runs (e.g., Unshielded vs Shielded). */
    @GetMapping("/compare")
    public ResponseEntity<Map<String, Object>> compareRuns(
            @RequestParam Long runA,
            @RequestParam Long runB) {
        LoadTest a = loadTestRepository.findById(runA).orElse(null);
        LoadTest b = loadTestRepository.findById(runB).orElse(null);
        if (a == null || b == null) {
            return ResponseEntity.notFound().build();
        }
        Map<String, Object> mA = parseMetrics(a.getSummaryMetricsJson());
        Map<String, Object> mB = parseMetrics(b.getSummaryMetricsJson());

        double p99A = asDouble(mA.get("p99"));
        double p99B = asDouble(mB.get("p99"));
        double errA = asDouble(mA.get("error_rate")) * 100.0;
        double errB = asDouble(mB.get("error_rate")) * 100.0;

        double p99DeltaPct = p99A > 0 ? Math.round(((p99B - p99A) / p99A) * 1000.0) / 10.0 : 0.0;
        double errDeltaPts = Math.round((errB - errA) * 100.0) / 100.0;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("runA", a);
        result.put("runB", b);
        result.put("metricsA", mA);
        result.put("metricsB", mB);
        result.put("deltas", Map.of(
                "p99DeltaMs", Math.round((p99B - p99A) * 10.0) / 10.0,
                "p99DeltaPercent", p99DeltaPct,
                "errorRateDeltaPercentPoints", errDeltaPts,
                "scoreDelta", (b.getResilienceScore() != null ? b.getResilienceScore() : 0)
                        - (a.getResilienceScore() != null ? a.getResilienceScore() : 0)
        ));
        return ResponseEntity.ok(result);
    }

    @PostMapping("/start")
    public ResponseEntity<LoadTest> startTest(
            @Valid @RequestBody LoadTest testConfig,
            Authentication authentication) {
        String actor = authentication != null ? authentication.getName() : "system";
        return ResponseEntity.ok(startTestInternal(testConfig, actor));
    }

    public LoadTest startTestInternal(LoadTest testConfig, String actor) {
        long now = System.currentTimeMillis();
        List<LoadTest> activeRuns = loadTestRepository.findByStatus("RUNNING");
        for (LoadTest active : activeRuns) {
            active.setStatus("COMPLETED");
            if (active.getEndedAt() == null) {
                active.setEndedAt(now);
            }
        }
        if (!activeRuns.isEmpty()) {
            loadTestRepository.saveAll(activeRuns);
        }

        aggregateWindow.clear();

        int users = testConfig.getTargetUsers() > 0 ? testConfig.getTargetUsers() : 10;
        int spawn = testConfig.getSpawnRate() > 0 ? testConfig.getSpawnRate() : 2;
        String profile = (testConfig.getTrafficProfile() == null || testConfig.getTrafficProfile().isBlank())
                ? "CONSTANT" : testConfig.getTrafficProfile().trim().toUpperCase();

        testConfig.setStatus("RUNNING");
        testConfig.setStartedAt(now);
        testConfig.setEndedAt(null);
        testConfig.setBreachReason(null);
        testConfig.setTriggeredBy(actor != null ? actor : "system");
        testConfig.setTrafficProfile(profile);
        if (testConfig.getConsecutiveBreachesRequired() < 1) {
            testConfig.setConsecutiveBreachesRequired(1);
        }
        if (testConfig.getSloTargetPercent() <= 0) {
            testConfig.setSloTargetPercent(99.9);
        }
        testConfig.setResilienceEnabled(detectResilienceEnabled());

        LoadTest saved = loadTestRepository.save(testConfig);

        // Configure dynamic traffic profile on Locust first
        configureLocustProfile(profile, users, spawn);

        // Trigger Locust swarm via REST API
        try {
            MultiValueMap<String, String> map = new LinkedMultiValueMap<>();
            map.add("user_count", String.valueOf(users));
            map.add("spawn_rate", String.valueOf(spawn));
            map.add("host", targetApiUrl);

            restClient.post()
                    .uri(locustHost + "/swarm")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(map)
                    .retrieve()
                    .toBodilessEntity();
            System.out.println("Triggered Locust Swarm for test ID: " + saved.getId() + " (" + profile + ")");
        } catch (Exception e) {
            System.err.println("Failed to trigger Locust swarm: " + e.getMessage());
        }

        if (timelineService != null) {
            timelineService.record(saved.getId(), "TEST_START", "INFO", saved.getTriggeredBy(),
                    "Started load test '" + saved.getName() + "' (" + users + " users, profile=" + profile
                            + ", shield=" + (saved.isResilienceEnabled() ? "ON" : "OFF") + ")",
                    null);
        }

        return saved;
    }

    @PostMapping("/{id}/stop")
    public ResponseEntity<LoadTest> stopTest(@PathVariable Long id, Authentication authentication) {
        String actor = authentication != null ? authentication.getName() : "system";
        return loadTestRepository.findById(id)
                .map(test -> ResponseEntity.ok(stopTestInternal(test, actor)))
                .orElse(ResponseEntity.notFound().build());
    }

    public LoadTest stopTestInternal(LoadTest test, String actor) {
        boolean breached = "FAILED_SLA".equals(test.getStatus());
        if (!breached) {
            test.setStatus("COMPLETED");
        }
        if (test.getEndedAt() == null) {
            test.setEndedAt(System.currentTimeMillis());
        }
        AggregatedMetrics snapshot = aggregateWindow.aggregate();
        if (test.getSummaryMetricsJson() == null && slaValidatorService != null) {
            test.setSummaryMetricsJson(slaValidatorService.serializeSummary(snapshot));
        }
        if (test.getResilienceScore() == null) {
            test.setResilienceScore(SlaValidatorService.computeResilienceScore(test, snapshot, breached));
        }
        if (test.getMaxSustainableRps() == null && snapshot.getTotalRequests() > 0) {
            test.setMaxSustainableRps(Math.round((snapshot.getTotalRequests() / 30.0) * 10.0) / 10.0);
        }
        LoadTest saved = loadTestRepository.save(test);

        try {
            restClient.get()
                    .uri(locustHost + "/stop")
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            System.err.println("Failed to stop Locust swarm: " + e.getMessage());
        }

        if (timelineService != null) {
            timelineService.record(saved.getId(), "TEST_STOP", "INFO", actor,
                    "Stopped load test #" + saved.getId() + " (status=" + saved.getStatus()
                            + ", score=" + saved.getResilienceScore() + ")",
                    saved.getSummaryMetricsJson());
        }
        return saved;
    }

    @PostMapping("/{id}/fail_sla")
    public ResponseEntity<LoadTest> failSla(@PathVariable Long id) {
        return loadTestRepository.findById(id).map(test -> {
            test.setStatus("FAILED_SLA");
            LoadTest saved = loadTestRepository.save(test);
            return ResponseEntity.ok(saved);
        }).orElse(ResponseEntity.notFound().build());
    }

    private void configureLocustProfile(String profile, int users, int spawn) {
        try {
            Map<String, Object> body = Map.of(
                    "profile", profile,
                    "target_users", users,
                    "spawn_rate", spawn);
            restClient.post()
                    .uri(locustHost + "/api/profile")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ignored) {
        }
    }

    private boolean detectResilienceEnabled() {
        try {
            Map<String, Object> status = restClient.get()
                    .uri(targetApiUrl + "/api/products/resilience/status")
                    .retrieve()
                    .body(MAP_TYPE);
            return status != null && Boolean.TRUE.equals(status.get("enabled"));
        } catch (Exception e) {
            return false;
        }
    }

    private Map<String, Object> parseMetrics(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() { });
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static double asDouble(Object v) {
        return v instanceof Number n ? n.doubleValue() : 0.0;
    }
}
