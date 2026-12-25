package com.example.control_plane;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Surfaces live SLA percentiles, per-endpoint breakdowns, and SRE Error Budget /
 * Burn-Rate status via REST and WebSocket (/topic/sla).
 */
@RestController
@RequestMapping("/api/sla")
@CrossOrigin(origins = "*")
public class SlaStatusController {

    @Autowired
    private AggregateWindow aggregateWindow;

    @Autowired(required = false)
    private LoadTestRepository loadTestRepository;

    @Autowired(required = false)
    private SimpMessagingTemplate messagingTemplate;

    public static Map<String, Object> toPayload(AggregatedMetrics m) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("sample_count", m.getSampleCount());
        map.put("min", m.getMin());
        map.put("max", m.getMax());
        map.put("avg", m.getAvg());
        map.put("p50", m.getP50());
        map.put("p95", m.getP95());
        map.put("p99", m.getP99());
        map.put("error_rate", m.getErrorRate());
        map.put("total_requests", m.getTotalRequests());
        map.put("timestamp", m.getTimestamp());
        return map;
    }

    public static Map<String, Object> toFullPayload(AggregateWindow window, double sloTargetPercent) {
        Map<String, Object> map = toPayload(window.aggregate());
        Map<String, Object> endpoints = new LinkedHashMap<>();
        window.aggregateByEndpoint().forEach((ep, metrics) -> endpoints.put(ep, toPayload(metrics)));
        map.put("endpoints", endpoints);
        map.put("error_budget", window.computeErrorBudget(sloTargetPercent));
        return map;
    }

    private double activeSloTarget() {
        if (loadTestRepository != null) {
            List<LoadTest> running = loadTestRepository.findByStatus("RUNNING");
            if (!running.isEmpty() && running.get(0).getSloTargetPercent() > 0) {
                return running.get(0).getSloTargetPercent();
            }
        }
        return 99.9;
    }

    @GetMapping("/status")
    public Map<String, Object> slaStatus(@RequestParam(required = false) Double sloTarget) {
        double target = sloTarget != null ? sloTarget : activeSloTarget();
        return toFullPayload(aggregateWindow, target);
    }

    @GetMapping("/endpoints")
    public Map<String, Object> endpointBreakdown() {
        Map<String, Object> endpoints = new LinkedHashMap<>();
        aggregateWindow.aggregateByEndpoint().forEach((ep, m) -> endpoints.put(ep, toPayload(m)));
        return endpoints;
    }

    @GetMapping("/error-budget")
    public Map<String, Object> errorBudget(@RequestParam(required = false) Double sloTarget) {
        double target = sloTarget != null ? sloTarget : activeSloTarget();
        return aggregateWindow.computeErrorBudget(target);
    }

    @Scheduled(fixedRateString = "${sla.broadcast.interval-ms:2000}")
    public void broadcastSlaStatus() {
        if (messagingTemplate == null) {
            return;
        }
        messagingTemplate.convertAndSend(
                "/topic/sla",
                (Object) toFullPayload(aggregateWindow, activeSloTarget()));
    }
}