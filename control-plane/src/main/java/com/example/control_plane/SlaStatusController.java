package com.example.control_plane;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Surfaces the latest SLA-relevant latency distribution computed by the SLA
 * engine via REST and pushes updates over {@code /topic/sla} so dashboards do
 * not need to poll.
 */
@RestController
@RequestMapping("/api/sla")
@CrossOrigin(origins = "*")
public class SlaStatusController {

    @Autowired
    private AggregateWindow aggregateWindow;

    @Autowired(required = false)
    private SimpMessagingTemplate messagingTemplate;

    public static Map<String, Object> toPayload(AggregatedMetrics m) {
        return Map.of(
                "sample_count", m.getSampleCount(),
                "min", m.getMin(),
                "max", m.getMax(),
                "avg", m.getAvg(),
                "p50", m.getP50(),
                "p95", m.getP95(),
                "p99", m.getP99(),
                "error_rate", m.getErrorRate(),
                "total_requests", m.getTotalRequests(),
                "timestamp", m.getTimestamp());
    }

    @GetMapping("/status")
    public Map<String, Object> slaStatus() {
        return toPayload(aggregateWindow.aggregate());
    }

    @Scheduled(fixedRateString = "${sla.broadcast.interval-ms:2000}")
    public void broadcastSlaStatus() {
        if (messagingTemplate == null) {
            return;
        }
        messagingTemplate.convertAndSend("/topic/sla", (Object) toPayload(aggregateWindow.aggregate()));
    }
}