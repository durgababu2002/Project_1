package com.example.control_plane;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;

import java.util.List;

@RestController
@RequestMapping("/api/tests")
@CrossOrigin(origins = "*")
public class LoadTestController {

    @Autowired
    private LoadTestRepository loadTestRepository;

    @Autowired
    private AggregateWindow aggregateWindow;

    @Autowired
    private RestClient restClient;

    @Value("${locust.host:http://localhost:8089}")
    private String locustHost;

    @Value("${target-api.url:http://localhost:8081}")
    private String targetApiUrl;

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

    @PostMapping("/start")
    public ResponseEntity<LoadTest> startTest(@Valid @RequestBody LoadTest testConfig) {
        // Close any stale RUNNING runs so history stays consistent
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

        // Clear previous test residuals from sliding window so old metrics don't pollute this run
        aggregateWindow.clear();

        testConfig.setStatus("RUNNING");
        testConfig.setStartedAt(now);
        testConfig.setEndedAt(null);
        testConfig.setBreachReason(null);
        LoadTest saved = loadTestRepository.save(testConfig);

        // Trigger Locust swarm via REST API
        try {
            MultiValueMap<String, String> map = new LinkedMultiValueMap<>();
            map.add("user_count", String.valueOf(testConfig.getTargetUsers() > 0 ? testConfig.getTargetUsers() : 10));
            map.add("spawn_rate", String.valueOf(testConfig.getSpawnRate() > 0 ? testConfig.getSpawnRate() : 2));
            map.add("host", targetApiUrl);

            restClient.post()
                    .uri(locustHost + "/swarm")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(map)
                    .retrieve()
                    .toBodilessEntity();
            System.out.println("Triggered Locust Swarm for test ID: " + saved.getId());
        } catch (Exception e) {
            System.err.println("Failed to trigger Locust swarm: " + e.getMessage());
        }

        return ResponseEntity.ok(saved);
    }

    @PostMapping("/{id}/stop")
    public ResponseEntity<LoadTest> stopTest(@PathVariable Long id) {
        return loadTestRepository.findById(id).map(test -> {
            // Preserve FAILED_SLA status if already breached
            if (!"FAILED_SLA".equals(test.getStatus())) {
                test.setStatus("COMPLETED");
            }
            if (test.getEndedAt() == null) {
                test.setEndedAt(System.currentTimeMillis());
            }
            LoadTest saved = loadTestRepository.save(test);

            // Stop Locust swarm via REST API
            try {
                restClient.get()
                        .uri(locustHost + "/stop")
                        .retrieve()
                        .toBodilessEntity();
                System.out.println("Stopped Locust Swarm for test ID: " + saved.getId());
            } catch (Exception e) {
                System.err.println("Failed to stop Locust swarm: " + e.getMessage());
            }

            return ResponseEntity.ok(saved);
        }).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/fail_sla")
    public ResponseEntity<LoadTest> failSla(@PathVariable Long id) {
        return loadTestRepository.findById(id).map(test -> {
            test.setStatus("FAILED_SLA");
            LoadTest saved = loadTestRepository.save(test);
            return ResponseEntity.ok(saved);
        }).orElse(ResponseEntity.notFound().build());
    }
}
