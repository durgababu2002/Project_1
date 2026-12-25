package com.example.control_plane;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The real SLA engine with warmup grace periods, consecutive breach confirmation,
 * SRE Error Budget evaluation, resilience scoring, incident timeline logging,
 * and multi-service chaos auto-remediation.
 */
@Service
public class SlaValidatorService {

    private static final String AUTO_STOP_DISABLED = "disabled";
    public static final String ACTION_AUTO_STOP = "AUTO_STOP";
    public static final String ACTION_ROLLBACK = "ROLLBACK";
    public static final String ACTION_WEBHOOK = "WEBHOOK";

    @Autowired
    private LoadTestRepository loadTestRepository;

    @Autowired
    private AggregateWindow aggregateWindow;

    @Autowired
    private WebhookAlertService webhookAlertService;

    @Autowired
    private SimpMessagingTemplate messagingTemplate;

    @Autowired
    private ChaosExperimentService chaosExperimentService;

    @Autowired(required = false)
    private TimelineService timelineService;

    private RestClient restClient = ControlPlaneConfig.defaultRestClient();
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final String locustHost;
    private final String targetApiHost;
    private String inventoryApiHost = AUTO_STOP_DISABLED;

    // Per-test breach guard & consecutive breach counters.
    private final Map<Long, Boolean> breachedTests = new ConcurrentHashMap<>();
    private final Map<Long, AtomicInteger> consecutiveBreaches = new ConcurrentHashMap<>();

    @Value("${sla.validator.enabled:true}")
    private boolean enabled;

    public SlaValidatorService(String locustHost, String targetApiHost) {
        this.locustHost = locustHost;
        this.targetApiHost = targetApiHost;
    }

    @Autowired
    public SlaValidatorService(
            @Value("${locust.host:http://localhost:8089}") String locustHost,
            @Value("${target-api.url:http://localhost:8081}") String targetApiHost,
            @Value("${inventory-api.url:disabled}") String inventoryApiHost) {
        this.locustHost = locustHost;
        this.targetApiHost = targetApiHost;
        this.inventoryApiHost = inventoryApiHost != null ? inventoryApiHost : AUTO_STOP_DISABLED;
    }

    @Autowired(required = false)
    void setRestClient(RestClient restClient) {
        if (restClient != null) {
            this.restClient = restClient;
        }
    }

    @Scheduled(fixedRateString = "${sla.validator.interval-ms:5000}")
    public void validateRunningTests() {
        if (!enabled) {
            return;
        }

        List<LoadTest> runningTests = loadTestRepository.findByStatus("RUNNING");
        long now = System.currentTimeMillis();

        for (LoadTest test : runningTests) {
            if (Boolean.TRUE.equals(breachedTests.get(test.getId()))) {
                continue;
            }

            if (isInWarmup(test, now)) {
                continue;
            }

            AggregatedMetrics metrics = aggregateWindow.aggregate();
            if (metrics.getSampleCount() == 0 && metrics.getTotalRequests() == 0) {
                continue;
            }

            String breachReason = evaluate(test, metrics);
            if (breachReason == null) {
                consecutiveBreaches.remove(test.getId());
                continue;
            }

            int required = Math.max(1, test.getConsecutiveBreachesRequired());
            int count = consecutiveBreaches
                    .computeIfAbsent(test.getId(), k -> new AtomicInteger(0))
                    .incrementAndGet();
            if (count < required) {
                continue;
            }

            remediate(test, metrics, breachReason);
        }
    }

    /** Returns true while the test is still inside its configured warmup grace window. */
    boolean isInWarmup(LoadTest test, long nowMs) {
        if (test.getWarmupSeconds() <= 0 || test.getStartedAt() == null) {
            return false;
        }
        return (nowMs - test.getStartedAt()) < test.getWarmupSeconds() * 1000L;
    }

    /** Returns a human-readable breach reason, or {@code null} if not breached. */
    String evaluate(LoadTest test, AggregatedMetrics metrics) {
        if (test.getSlaMaxP99Latency() > 0 && metrics.getP99() > test.getSlaMaxP99Latency()) {
            return String.format("p99 (%.1f ms) exceeded SLA limit (%.1f ms)",
                    metrics.getP99(), test.getSlaMaxP99Latency());
        }
        double errorRatePercent = metrics.getErrorRate() * 100.0;
        if (test.getSlaMaxErrorRate() > 0 && errorRatePercent > test.getSlaMaxErrorRate()) {
            return String.format("error rate (%.2f%%) exceeded SLA limit (%.2f%%)",
                    errorRatePercent, test.getSlaMaxErrorRate());
        }
        return null;
    }

    /** Computes a 0-100 Resilience Score based on latency headroom, error rate, and breach status. */
    public static int computeResilienceScore(LoadTest test, AggregatedMetrics metrics, boolean breached) {
        double score = 100.0;
        double errPct = metrics.getErrorRate() * 100.0;
        score -= Math.min(50.0, errPct * 2.5);
        if (test != null && test.getSlaMaxP99Latency() > 0 && metrics.getP99() > 0) {
            double ratio = metrics.getP99() / test.getSlaMaxP99Latency();
            if (ratio > 1.0) {
                score -= Math.min(35.0, (ratio - 1.0) * 30.0);
            } else if (ratio > 0.75) {
                score -= (ratio - 0.75) * 20.0;
            }
        }
        if (breached) {
            score -= 20.0;
        }
        return (int) Math.max(0, Math.min(100, Math.round(score)));
    }

    public String serializeSummary(AggregatedMetrics metrics) {
        try {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("sample_count", metrics.getSampleCount());
            summary.put("min", metrics.getMin());
            summary.put("max", metrics.getMax());
            summary.put("avg", Math.round(metrics.getAvg() * 10.0) / 10.0);
            summary.put("p50", metrics.getP50());
            summary.put("p95", metrics.getP95());
            summary.put("p99", metrics.getP99());
            summary.put("error_rate", metrics.getErrorRate());
            summary.put("total_requests", metrics.getTotalRequests());
            return objectMapper.writeValueAsString(summary);
        } catch (Exception e) {
            return "{}";
        }
    }

    private synchronized void remediate(LoadTest test, AggregatedMetrics metrics, String reason) {
        if (Boolean.TRUE.equals(breachedTests.putIfAbsent(test.getId(), Boolean.TRUE))) {
            return;
        }
        consecutiveBreaches.remove(test.getId());

        long now = System.currentTimeMillis();
        test.setStatus("FAILED_SLA");
        test.setEndedAt(now);
        test.setBreachReason(reason);
        test.setSummaryMetricsJson(serializeSummary(metrics));
        test.setResilienceScore(computeResilienceScore(test, metrics, true));
        if (metrics.getTotalRequests() > 0) {
            test.setMaxSustainableRps(Math.round((metrics.getTotalRequests() / 30.0) * 10.0) / 10.0);
        }
        loadTestRepository.save(test);

        stopLocust(test);
        rollbackChaos(test);
        int rolledBackExperiments = chaosExperimentService.rollbackAllRunning(
                "SLA_BREACH auto-remediation for test " + test.getId());
        webhookAlertService.sendBreachAlertAsync(test.getId(), test.getName(), reason, metrics, now);

        if (timelineService != null) {
            timelineService.record(test.getId(), "SLA_BREACH", "CRITICAL", "sla-validator",
                    "SLA breached: " + reason + " (auto-stopped load & rolled back " + rolledBackExperiments + " chaos runs)",
                    test.getSummaryMetricsJson());
        }

        Map<String, Object> alert = new HashMap<>();
        alert.put("type", "SLA_BREACH");
        alert.put("testId", test.getId());
        alert.put("testName", test.getName());
        alert.put("reason", reason);
        alert.put("timestamp", now);
        alert.put("resilienceScore", test.getResilienceScore());
        alert.put("actions", List.of(ACTION_AUTO_STOP, ACTION_ROLLBACK, ACTION_WEBHOOK));
        alert.put("chaosExperimentsStopped", rolledBackExperiments);
        alert.put("metrics", Map.of(
                "p50", metrics.getP50(),
                "p95", metrics.getP95(),
                "p99", metrics.getP99(),
                "min", metrics.getMin(),
                "max", metrics.getMax(),
                "avg", metrics.getAvg(),
                "errorRate", metrics.getErrorRate()));
        messagingTemplate.convertAndSend("/topic/alerts", (Object) alert);

        System.out.println("[SLA] Test " + test.getId() + " breached: " + reason);
    }

    private void stopLocust(LoadTest test) {
        if (locustHost.equalsIgnoreCase(AUTO_STOP_DISABLED)) {
            return;
        }
        try {
            restClient.get()
                    .uri(locustHost + "/stop")
                    .retrieve()
                    .toBodilessEntity();
            System.out.println("[SLA] Auto-stopped Locust swarm for test " + test.getId());
        } catch (Exception e) {
            System.err.println("[SLA] Auto-stop failed: " + e.getMessage());
        }
    }

    /** Rolls back injected chaos on both Target API and downstream Inventory API. */
    private void rollbackChaos(LoadTest test) {
        if (!targetApiHost.equalsIgnoreCase(AUTO_STOP_DISABLED)) {
            try {
                restClient.post()
                        .uri(targetApiHost + "/api/products/chaos/reset")
                        .retrieve()
                        .toBodilessEntity();
            } catch (Exception e) {
                System.err.println("[SLA] Target chaos rollback failed: " + e.getMessage());
            }
        }
        if (!inventoryApiHost.equalsIgnoreCase(AUTO_STOP_DISABLED)) {
            try {
                restClient.post()
                        .uri(inventoryApiHost + "/api/inventory/chaos/reset")
                        .retrieve()
                        .toBodilessEntity();
            } catch (Exception e) {
                System.err.println("[SLA] Inventory chaos rollback failed: " + e.getMessage());
            }
        }
    }
}