package com.example.control_plane;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * Delivers platform-driven SLA breach alerts to external webhooks with
 * automatic provider detection (Slack Block Kit, Discord Embeds, or generic JSON),
 * exponential-backoff retry, and persisted delivery audit logs.
 */
@Service
public class WebhookAlertService {

    private static final int MAX_ATTEMPTS = 3;

    private final RestClient restClient;
    private final String webhookUrl;
    private final boolean enabled;
    private final AlertDeliveryRepository deliveryRepository;

    public WebhookAlertService(
            @Value("${sla.alert.webhook-url:}") String webhookUrl) {
        this(ControlPlaneConfig.defaultRestClient(), webhookUrl, null);
    }

    public WebhookAlertService(
            RestClient restClient,
            @Value("${sla.alert.webhook-url:}") String webhookUrl) {
        this(restClient, webhookUrl, null);
    }

    @Autowired
    public WebhookAlertService(
            RestClient restClient,
            @Value("${sla.alert.webhook-url:}") String webhookUrl,
            @Autowired(required = false) AlertDeliveryRepository deliveryRepository) {
        this.restClient = restClient;
        this.webhookUrl = webhookUrl;
        this.enabled = webhookUrl != null && !webhookUrl.isBlank();
        this.deliveryRepository = deliveryRepository;
    }

    @Async("alertExecutor")
    public void sendBreachAlertAsync(Long testId, String testName, String reason,
                                     AggregatedMetrics metrics, long breachedAt) {
        sendBreachAlert(testId, testName, reason, metrics, breachedAt);
    }

    public boolean sendBreachAlert(Long testId, String testName, String reason,
                                   AggregatedMetrics metrics, long breachedAt) {
        String provider = detectProvider(webhookUrl);
        if (!enabled) {
            recordDelivery("SLA_BREACH", testId, provider, "SKIPPED", 0, null,
                    "Webhook URL not configured", reason);
            return false;
        }

        Map<String, Object> payload = buildPayload(provider, testId, testName, reason, metrics, breachedAt);
        String lastError = null;
        Integer lastStatus = null;

        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                ResponseEntity<Void> response = restClient.post()
                        .uri(webhookUrl)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(payload)
                        .retrieve()
                        .toBodilessEntity();
                lastStatus = response.getStatusCode().value();
                recordDelivery("SLA_BREACH", testId, provider, "DELIVERED", attempt, lastStatus, null, reason);
                return true;
            } catch (Exception e) {
                lastError = e.getMessage();
                if (attempt < MAX_ATTEMPTS) {
                    try {
                        Thread.sleep(200L * attempt);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }

        System.err.println("Webhook alert delivery failed after " + MAX_ATTEMPTS + " attempts: " + lastError);
        recordDelivery("SLA_BREACH", testId, provider, "FAILED", MAX_ATTEMPTS, lastStatus, lastError, reason);
        return false;
    }

    static String detectProvider(String url) {
        if (url == null || url.isBlank()) return "NONE";
        String lower = url.toLowerCase();
        if (lower.contains("hooks.slack.com")) return "SLACK";
        if (lower.contains("discord.com/api/webhooks") || lower.contains("discordapp.com/api/webhooks")) return "DISCORD";
        return "GENERIC";
    }

    static Map<String, Object> buildPayload(String provider, Long testId, String testName,
                                            String reason, AggregatedMetrics metrics, long breachedAt) {
        String safeName = testName != null ? testName : "unnamed";
        String safeReason = reason != null ? reason : "SLA breach";
        double errPct = Math.round(metrics.getErrorRate() * 10000.0) / 100.0;

        if ("SLACK".equals(provider)) {
            return Map.of(
                    "text", "SLA Breach on " + safeName + ": " + safeReason,
                    "blocks", List.of(
                            Map.of("type", "header",
                                    "text", Map.of("type", "plain_text", "text", "SLA Breach Detected (Test #" + (testId != null ? testId : 0) + ")")),
                            Map.of("type", "section",
                                    "text", Map.of("type", "mrkdwn",
                                            "text", "*Test:* " + safeName + "\n*Reason:* " + safeReason
                                                    + "\n*p99:* " + Math.round(metrics.getP99()) + "ms | *p95:* " + Math.round(metrics.getP95())
                                                    + "ms | *Error Rate:* " + errPct + "%\n*Actions:* Auto-stop load + Chaos rollback"))
                    )
            );
        }

        if ("DISCORD".equals(provider)) {
            return Map.of(
                    "username", "Resilience Engine",
                    "embeds", List.of(Map.of(
                            "title", "SLA Breach: " + safeName + " (#" + (testId != null ? testId : 0) + ")",
                            "description", safeReason,
                            "color", 15548997,
                            "fields", List.of(
                                    Map.of("name", "p99 Latency", "value", Math.round(metrics.getP99()) + " ms", "inline", true),
                                    Map.of("name", "Error Rate", "value", errPct + "%", "inline", true),
                                    Map.of("name", "Remediation", "value", "AUTO_STOP + ROLLBACK", "inline", true)
                            )
                    ))
            );
        }

        return Map.of(
                "event", "SLA_BREACH",
                "test_id", testId != null ? testId : 0L,
                "test_name", safeName,
                "reason", safeReason,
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
    }

    private void recordDelivery(String eventType, Long testId, String provider, String status,
                                int attempts, Integer httpStatus, String errorMsg, String preview) {
        if (deliveryRepository == null) {
            return;
        }
        try {
            AlertDelivery delivery = new AlertDelivery();
            delivery.setEventType(eventType);
            delivery.setTestId(testId);
            delivery.setWebhookUrl(maskUrl(webhookUrl));
            delivery.setProvider(provider);
            delivery.setStatus(status);
            delivery.setAttempts(attempts);
            delivery.setHttpStatus(httpStatus);
            delivery.setErrorMessage(errorMsg != null && errorMsg.length() > 490 ? errorMsg.substring(0, 490) : errorMsg);
            delivery.setPayloadPreview(preview != null && preview.length() > 990 ? preview.substring(0, 990) : preview);
            delivery.setCreatedAt(System.currentTimeMillis());
            deliveryRepository.save(delivery);
        } catch (Exception ignored) {
        }
    }

    private static String maskUrl(String url) {
        if (url == null || url.isBlank()) return "";
        return url.length() > 45 ? url.substring(0, 40) + "...(masked)" : url;
    }

    public List<AlertDelivery> recentDeliveries() {
        return deliveryRepository == null ? List.of() : deliveryRepository.findTop50ByOrderByCreatedAtDesc();
    }

    public boolean isEnabled() {
        return enabled;
    }
}