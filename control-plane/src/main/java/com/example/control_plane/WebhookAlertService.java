package com.example.control_plane;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * Delivers platform-driven SLA breach alerts to an external webhook (e.g. Slack,
 * Teams, n8n, PagerDuty adapter) over HTTP POST. Dispatches asynchronously via
 * {@link #sendBreachAlertAsync} so a slow or unreachable webhook never blocks
 * the SLA engine.
 */
@Service
public class WebhookAlertService {

    private final RestClient restClient;
    private final String webhookUrl;
    private final boolean enabled;

    public WebhookAlertService(
            @Value("${sla.alert.webhook-url:}") String webhookUrl) {
        this(ControlPlaneConfig.defaultRestClient(), webhookUrl);
    }

    @Autowired
    public WebhookAlertService(
            RestClient restClient,
            @Value("${sla.alert.webhook-url:}") String webhookUrl) {
        this.restClient = restClient;
        this.webhookUrl = webhookUrl;
        this.enabled = webhookUrl != null && !webhookUrl.isBlank();
    }

    /**
     * Asynchronously posts a breach alert on the {@code alertExecutor} pool so
     * outbound network calls never stall SLA remediation.
     */
    @Async("alertExecutor")
    public void sendBreachAlertAsync(Long testId, String testName, String reason,
                                     AggregatedMetrics metrics, long breachedAt) {
        sendBreachAlert(testId, testName, reason, metrics, breachedAt);
    }

    /**
     * Posts a breach alert. Returns {@code true} when a webhook is configured and
     * the notification was accepted, {@code false} when disabled or on failure.
     */
    public boolean sendBreachAlert(Long testId, String testName, String reason,
                                   AggregatedMetrics metrics, long breachedAt) {
        if (!enabled) {
            return false;
        }
        try {
            Map<String, Object> payload = Map.of(
                    "event", "SLA_BREACH",
                    "test_id", testId != null ? testId : 0L,
                    "test_name", testName != null ? testName : "unnamed",
                    "reason", reason != null ? reason : "SLA breach",
                    "breached_at", breachedAt,
                    "metrics", Map.of(
                            "p50", metrics.getP50(),
                            "p95", metrics.getP95(),
                            "p99", metrics.getP99(),
                            "min", metrics.getMin(),
                            "max", metrics.getMax(),
                            "avg", metrics.getAvg(),
                            "error_rate", metrics.getErrorRate())
            );

            restClient.post()
                    .uri(webhookUrl)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception e) {
            System.err.println("Webhook alert delivery failed: " + e.getMessage());
            return false;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }
}