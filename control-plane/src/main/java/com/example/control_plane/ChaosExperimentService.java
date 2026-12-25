package com.example.control_plane;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Multi-service chaos game-day orchestrator on the Control Plane.
 *
 * <p>Launches time-boxed chaos experiments against {@code target-api} or
 * downstream {@code inventory-api}, persists every run with audit actor and
 * before/after SLA snapshots to Postgres, auto-completes expired runs, and
 * rolls back all running experiments on SLA breach or manual panic rollback.</p>
 */
@Service
public class ChaosExperimentService {

    /** The on-demand 9-fault experiment library surfaced to the dashboard. */
    static final Map<String, Map<String, Object>> LIBRARY = Map.ofEntries(
            Map.entry("NETWORK_LATENCY", Map.of(
                    "name", "Network Latency",
                    "description", "Injects artificial delay (ms) + optional jitter on a configurable % of in-scope requests.",
                    "defaultDurationSeconds", 30,
                    "intensityKeys", List.of("delayMs", "jitterMs", "percentAffected"),
                    "defaults", Map.of("delayMs", 800, "jitterMs", 100, "percentAffected", 100))),
            Map.entry("TAIL_LATENCY", Map.of(
                    "name", "Tail Latency Spike (p99 Killer)",
                    "description", "Hits only a small % of requests (e.g. 5%) with extreme latency spikes so averages stay green while p99 breaches.",
                    "defaultDurationSeconds", 30,
                    "intensityKeys", List.of("delayMs", "jitterMs", "percentAffected"),
                    "defaults", Map.of("delayMs", 1500, "jitterMs", 500, "percentAffected", 5))),
            Map.entry("HTTP_5XX", Map.of(
                    "name", "HTTP 5xx Errors",
                    "description", "Returns 500 for the given percentage of in-scope requests. Fails error-rate SLAs.",
                    "defaultDurationSeconds", 30,
                    "intensityKeys", List.of("errorRatePercent"),
                    "defaults", Map.of("errorRatePercent", 100))),
            Map.entry("HTTP_4XX", Map.of(
                    "name", "Random HTTP 4xx",
                    "description", "Returns random 400/404/429 for the given percentage of in-scope requests. Tests client error handling.",
                    "defaultDurationSeconds", 30,
                    "intensityKeys", List.of("ratePercent"),
                    "defaults", Map.of("ratePercent", 60))),
            Map.entry("CPU_SPIKE", Map.of(
                    "name", "CPU Spike",
                    "description", "Burns CPU on a background thread until recovery. Watch SLO margin erode without hard failure.",
                    "defaultDurationSeconds", 45,
                    "intensityKeys", List.of(),
                    "defaults", Map.of())),
            Map.entry("MEMORY_SPIKE", Map.of(
                    "name", "Memory Spike",
                    "description", "Allocates and pins extra heap (MB) until recovery.",
                    "defaultDurationSeconds", 45,
                    "intensityKeys", List.of("memoryMb"),
                    "defaults", Map.of("memoryMb", 200))),
            Map.entry("DB_POOL_EXHAUSTION", Map.of(
                    "name", "DB Pool Exhaustion",
                    "description", "Starvation failure: pool of poolSize permits, queryMs per query; overload gets 503.",
                    "defaultDurationSeconds", 30,
                    "intensityKeys", List.of("poolSize", "queryMs"),
                    "defaults", Map.of("poolSize", 5, "queryMs", 300))),
            Map.entry("PAYLOAD_CORRUPTION", Map.of(
                    "name", "Payload Corruption",
                    "description", "Returns malformed/truncated JSON payloads to test deserialization & client validation resilience.",
                    "defaultDurationSeconds", 30,
                    "intensityKeys", List.of("ratePercent"),
                    "defaults", Map.of("ratePercent", 50))),
            Map.entry("SLOW_DRIP", Map.of(
                    "name", "Slow-Drip Response",
                    "description", "Throttles response delivery across slow chunks to stress read timeouts and worker threads.",
                    "defaultDurationSeconds", 30,
                    "intensityKeys", List.of("delayMs", "percentAffected"),
                    "defaults", Map.of("delayMs", 1200, "percentAffected", 100))));

    private final ChaosExperimentRepository repository;
    private final AggregateWindow aggregateWindow;
    private final String targetApiUrl;
    private final String inventoryApiUrl;

    @Autowired(required = false)
    private TimelineService timelineService;

    private RestClient restClient = ControlPlaneConfig.defaultRestClient();
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ChaosExperimentService(
            ChaosExperimentRepository repository,
            AggregateWindow aggregateWindow,
            String targetApiUrl) {
        this(repository, aggregateWindow, targetApiUrl, "disabled");
    }

    @Autowired
    public ChaosExperimentService(
            ChaosExperimentRepository repository,
            AggregateWindow aggregateWindow,
            @Value("${target-api.url:http://localhost:8081}") String targetApiUrl,
            @Value("${inventory-api.url:http://localhost:8082}") String inventoryApiUrl) {
        this.repository = repository;
        this.aggregateWindow = aggregateWindow;
        this.targetApiUrl = targetApiUrl;
        this.inventoryApiUrl = inventoryApiUrl;
    }

    @Autowired(required = false)
    void setRestClient(RestClient restClient) {
        if (restClient != null) {
            this.restClient = restClient;
        }
    }

    public Map<String, Map<String, Object>> library() {
        return LIBRARY;
    }

    public List<ChaosExperiment> listAll() {
        return repository.findAllByOrderByStartedAtDesc();
    }

    public Page<ChaosExperiment> listPaged(int page, int size) {
        int safeSize = Math.max(1, Math.min(size, 100));
        return repository.findAllByOrderByStartedAtDesc(
                PageRequest.of(Math.max(0, page), safeSize));
    }

    public Optional<ChaosExperiment> find(Long id) {
        return repository.findById(id);
    }

    public ChaosExperiment launch(ExperimentLaunchRequest request) {
        return launch(request, "system");
    }

    /**
     * Persists a new RUNNING experiment with audit actor, snapshots SLA metrics before,
     * and injects the fault on either target-api or downstream inventory-api.
     */
    public ChaosExperiment launch(ExperimentLaunchRequest request, String triggeredBy) {
        String type = request.getType() == null ? "" : request.getType().trim().toUpperCase();
        if (!LIBRARY.containsKey(type)) {
            throw new IllegalArgumentException("Unknown chaos experiment type: " + request.getType());
        }
        String targetService = normalizeTargetService(request.getTargetService());

        long now = System.currentTimeMillis();
        ChaosExperiment exp = new ChaosExperiment();
        exp.setName(displayName(type, request.getName()));
        exp.setType(type);
        exp.setScope(normalizeScope(request.getScope()));
        exp.setTargetService(targetService);
        exp.setTriggeredBy(triggeredBy != null && !triggeredBy.isBlank() ? triggeredBy : "system");
        exp.setDurationSeconds(Math.max(1, request.getDurationSeconds()));
        exp.setStatus("RUNNING");
        exp.setStartedAt(now);
        exp.setConfigJson(toJson(filterIntensity(type, request.getIntensity())));
        exp.setMetricsBeforeJson(snapshotJson());
        ChaosExperiment saved = repository.save(exp);

        if (!injectOnTarget(saved)) {
            saved.setStatus("FAILED");
            saved.setEndedAt(System.currentTimeMillis());
            saved.setNote("Target API unreachable - chaos was not injected; check " + targetService + " service");
            return repository.save(saved);
        }

        if (timelineService != null) {
            timelineService.record(null, "CHAOS_INJECT", "WARN", exp.getTriggeredBy(),
                    "Injected " + type + " on " + targetService + " (" + exp.getScope() + ", " + exp.getDurationSeconds() + "s)",
                    exp.getConfigJson());
        }
        return saved;
    }

    /** Proxied Quick Slider: injects or clears persistent latency through RBAC + audit trail. */
    public Map<String, Object> applyQuickDelay(int ms, String triggeredBy) {
        try {
            restClient.post()
                    .uri(targetApiUrl + "/api/products/chaos/delay?ms=" + Math.max(0, ms))
                    .retrieve()
                    .toBodilessEntity();
            if (timelineService != null) {
                timelineService.record(null, "CHAOS_INJECT", ms > 0 ? "WARN" : "INFO", triggeredBy,
                        ms > 0 ? ("Quick slider set DB latency to " + ms + "ms") : "Quick slider cleared DB latency",
                        null);
            }
            return Map.of("status", "ok", "delayMs", Math.max(0, ms), "triggeredBy", triggeredBy);
        } catch (Exception e) {
            throw new IllegalStateException("Target API unreachable: " + e.getMessage());
        }
    }

    /** Proxied Quick Slider: injects or clears 500 error rate through RBAC + audit trail. */
    public Map<String, Object> applyQuickErrors(int ratePercent, String triggeredBy) {
        int safeRate = Math.max(0, Math.min(100, ratePercent));
        boolean active = safeRate > 0;
        try {
            restClient.post()
                    .uri(targetApiUrl + "/api/products/chaos/errors?active=" + active + "&ratePercent=" + safeRate)
                    .retrieve()
                    .toBodilessEntity();
            if (timelineService != null) {
                timelineService.record(null, "CHAOS_INJECT", active ? "WARN" : "INFO", triggeredBy,
                        active ? ("Quick slider set 500 error rate to " + safeRate + "%") : "Quick slider cleared 500 errors",
                        null);
            }
            return Map.of("status", "ok", "active", active, "ratePercent", safeRate, "triggeredBy", triggeredBy);
        } catch (Exception e) {
            throw new IllegalStateException("Target API unreachable: " + e.getMessage());
        }
    }

    @Scheduled(fixedRateString = "${chaos.completion-interval-ms:5000}")
    public synchronized void completeExpiredRuns() {
        long now = System.currentTimeMillis();
        for (ChaosExperiment exp : repository.findByStatus("RUNNING")) {
            if (exp.getStartedAt() + exp.getDurationSeconds() * 1000L <= now) {
                exp.setStatus("COMPLETED");
                exp.setEndedAt(now);
                exp.setMetricsAfterJson(snapshotJson());
                repository.save(exp);
                System.out.println("[CHAOS] Experiment " + exp.getId() + " (" + exp.getType()
                        + ") auto-completed after time-box expiry");
            }
        }
    }

    public synchronized int rollbackAllRunning(String note) {
        List<ChaosExperiment> running = repository.findByStatus("RUNNING");
        for (ChaosExperiment exp : running) {
            rollback(exp, note == null || note.isBlank() ? "Rolled back" : note);
        }
        return running.size();
    }

    public synchronized Optional<ChaosExperiment> stop(Long id) {
        return repository.findById(id).map(exp -> {
            if ("RUNNING".equals(exp.getStatus())) {
                rollback(exp, "Stopped manually");
            }
            return exp;
        });
    }

    /** Resets all faults on both target-api and downstream inventory-api. */
    public void resetTargetFaults() {
        try {
            restClient.post()
                    .uri(targetApiUrl + "/api/products/chaos/reset")
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            System.err.println("[CHAOS] Target reset failed: " + e.getMessage());
        }
        if (inventoryApiUrl != null && !inventoryApiUrl.isBlank() && !"disabled".equalsIgnoreCase(inventoryApiUrl)) {
            try {
                restClient.post()
                        .uri(inventoryApiUrl + "/api/inventory/chaos/reset")
                        .retrieve()
                        .toBodilessEntity();
            } catch (Exception e) {
                System.err.println("[CHAOS] Inventory reset failed: " + e.getMessage());
            }
        }
    }

    private void rollback(ChaosExperiment exp, String note) {
        long now = System.currentTimeMillis();
        exp.setStatus("ROLLED_BACK");
        exp.setEndedAt(now);
        exp.setMetricsAfterJson(snapshotJson());
        exp.setNote(note);
        repository.save(exp);

        String resetUri = "inventory-api".equalsIgnoreCase(exp.getTargetService())
                ? inventoryApiUrl + "/api/inventory/chaos/reset"
                : targetApiUrl + "/api/products/chaos/reset";
        try {
            restClient.post()
                    .uri(resetUri)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            System.err.println("[CHAOS] Target reset failed for experiment " + exp.getId() + ": " + e.getMessage());
        }
    }

    private boolean injectOnTarget(ChaosExperiment exp) {
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("type", exp.getType());
            body.put("durationSeconds", exp.getDurationSeconds());
            body.put("scope", exp.getScope());
            try {
                Map<String, Object> intensity =
                        objectMapper.readValue(exp.getConfigJson(), new TypeReference<>() { });
                body.putAll(intensity);
            } catch (JacksonException ignored) {
            }

            String endpoint;
            if ("inventory-api".equalsIgnoreCase(exp.getTargetService())) {
                if (inventoryApiUrl == null || inventoryApiUrl.isBlank() || "disabled".equalsIgnoreCase(inventoryApiUrl)) {
                    return false;
                }
                endpoint = inventoryApiUrl + "/api/inventory/chaos/experiment";
            } else {
                endpoint = targetApiUrl + "/api/products/chaos/experiment";
            }

            restClient.post()
                    .uri(endpoint)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception e) {
            System.err.println("[CHAOS] Target API injection failed: " + e.getMessage());
            return false;
        }
    }

    private Map<String, Integer> filterIntensity(String type, Map<String, Integer> intensity) {
        Map<String, Integer> filtered = new LinkedHashMap<>();
        if (intensity != null) {
            List<String> allowed = intensityKeys(type);
            for (String key : allowed) {
                Integer value = intensity.get(key);
                if (value != null) {
                    filtered.put(key, value);
                }
            }
        }
        return filtered;
    }

    @SuppressWarnings("unchecked")
    private List<String> intensityKeys(String type) {
        Object raw = LIBRARY.get(type).get("intensityKeys");
        return raw == null ? List.of() : (List<String>) raw;
    }

    private String displayName(String type, String requestedName) {
        if (requestedName != null && !requestedName.isBlank()) {
            return requestedName.trim();
        }
        Object rawName = LIBRARY.get(type).get("name");
        return rawName == null ? type : rawName.toString();
    }

    private String normalizeScope(String scope) {
        if (scope == null || scope.isBlank()) {
            return "ALL";
        }
        String normalized = scope.trim().toUpperCase();
        return (normalized.equals("GET") || normalized.equals("POST")) ? normalized : "ALL";
    }

    private String normalizeTargetService(String service) {
        if (service != null && "inventory-api".equalsIgnoreCase(service.trim())) {
            return "inventory-api";
        }
        return "target-api";
    }

    private String snapshotJson() {
        AggregatedMetrics m = aggregateWindow.aggregate();
        if (m == null) {
            return "{}";
        }
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("sample_count", m.getSampleCount());
        snap.put("avg", m.getAvg());
        snap.put("p50", m.getP50());
        snap.put("p95", m.getP95());
        snap.put("p99", m.getP99());
        snap.put("max", m.getMax());
        snap.put("error_rate", m.getErrorRate());
        snap.put("timestamp", m.getTimestamp());
        return toJson(snap);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException e) {
            return "{}";
        }
    }
}