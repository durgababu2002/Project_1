package com.example.control_plane;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Aggregates live health, active faults, circuit breaker state, and latency
 * across all services for the Dashboard Live Service Dependency Graph.
 */
@RestController
@RequestMapping("/api/topology")
@CrossOrigin(origins = "*")
public class TopologyController {

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() { };

    private final RestClient restClient;
    private final AggregateWindow aggregateWindow;
    private final ToxiproxyService toxiproxyService;
    private final String locustHost;
    private final String targetApiUrl;
    private final String inventoryApiUrl;
    private final String jaegerUiUrl;

    @Autowired
    public TopologyController(
            RestClient restClient,
            AggregateWindow aggregateWindow,
            ToxiproxyService toxiproxyService,
            @Value("${locust.host:http://localhost:8089}") String locustHost,
            @Value("${target-api.url:http://localhost:8081}") String targetApiUrl,
            @Value("${inventory-api.url:http://localhost:8082}") String inventoryApiUrl,
            @Value("${jaeger.ui.url:http://localhost:16686}") String jaegerUiUrl) {
        this.restClient = restClient;
        this.aggregateWindow = aggregateWindow;
        this.toxiproxyService = toxiproxyService;
        this.locustHost = locustHost;
        this.targetApiUrl = targetApiUrl;
        this.inventoryApiUrl = inventoryApiUrl;
        this.jaegerUiUrl = jaegerUiUrl;
    }

    @GetMapping
    public Map<String, Object> topology() {
        AggregatedMetrics sla = aggregateWindow.aggregate();
        Map<String, Object> targetChaos = safeGet(targetApiUrl + "/api/products/chaos/status");
        Map<String, Object> targetRes = safeGet(targetApiUrl + "/api/products/resilience/status");
        Map<String, Object> targetDownstream = safeGet(targetApiUrl + "/api/products/downstream/status");
        Map<String, Object> inventoryChaos = safeGet(inventoryApiUrl + "/api/inventory/chaos/status");
        Map<String, Object> toxiproxy = toxiproxyService.status();
        boolean locustUp = checkUp(locustHost + "/api/profile");

        int targetFaults = asInt(targetChaos.get("faults_active"));
        int invFaults = asInt(inventoryChaos.get("faults_active"));
        boolean targetUp = !targetChaos.isEmpty();
        boolean invUp = !inventoryChaos.isEmpty();
        boolean toxiUp = Boolean.TRUE.equals(toxiproxy.get("available"));
        int toxiCount = toxiproxy.get("toxics") instanceof List<?> l ? l.size() : 0;

        String targetStatus = !targetUp ? "DOWN"
                : (targetFaults > 0 || sla.getErrorRate() > 0.05 ? "DEGRADED" : "HEALTHY");
        String invStatus = !invUp ? "DOWN" : (invFaults > 0 ? "DEGRADED" : "HEALTHY");
        String toxiStatus = !toxiUp ? "OFFLINE" : (toxiCount > 0 ? "DEGRADED" : "HEALTHY");

        List<Map<String, Object>> nodes = List.of(
                node("load-generator", "Locust Swarm", locustUp ? "HEALTHY" : "OFFLINE",
                        Map.of("p99Ms", sla.getP99(), "errorRatePct", Math.round(sla.getErrorRate() * 10000.0) / 100.0)),
                node("toxiproxy", "Toxiproxy TCP", toxiStatus,
                        Map.of("activeToxics", toxiCount)),
                node("target-api", "Target API (:8081)", targetStatus,
                        Map.of("activeFaults", targetFaults,
                                "shieldEnabled", Boolean.TRUE.equals(targetRes.get("enabled")),
                                "circuitBreaker", targetRes.getOrDefault("circuitBreakerState", "CLOSED"))),
                node("inventory-api", "Inventory API (:8082)", invStatus,
                        Map.of("activeFaults", invFaults,
                                "lastLatencyMs", targetDownstream.getOrDefault("lastLatencyMs", 0))),
                node("control-plane", "Control Plane (:8080)", "HEALTHY",
                        Map.of("samplesInWindow", sla.getSampleCount()))
        );

        List<Map<String, Object>> edges = List.of(
                Map.of("from", "load-generator", "to", "target-api", "label", "HTTP Load", "status", targetStatus),
                Map.of("from", "target-api", "to", "inventory-api", "label", "Stock Lookup (OTel)", "status", invStatus),
                Map.of("from", "control-plane", "to", "target-api", "label", "Chaos & Shield", "status", targetUp ? "HEALTHY" : "DOWN"),
                Map.of("from", "control-plane", "to", "inventory-api", "label", "Downstream Chaos", "status", invUp ? "HEALTHY" : "DOWN"),
                Map.of("from", "control-plane", "to", "toxiproxy", "label", "TCP Toxics", "status", toxiStatus)
        );

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("timestamp", System.currentTimeMillis());
        payload.put("jaegerUiUrl", jaegerUiUrl);
        payload.put("nodes", nodes);
        payload.put("edges", edges);
        return payload;
    }

    private Map<String, Object> node(String id, String label, String status, Map<String, Object> meta) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("label", label);
        map.put("status", status);
        map.put("meta", meta);
        return map;
    }

    private Map<String, Object> safeGet(String url) {
        if (url == null || url.startsWith("disabled")) {
            return Map.of();
        }
        try {
            Map<String, Object> res = restClient.get().uri(url).retrieve().body(MAP_TYPE);
            return res != null ? res : Map.of();
        } catch (Exception e) {
            return Map.of();
        }
    }

    private boolean checkUp(String url) {
        if (url == null || url.startsWith("disabled")) return false;
        try {
            restClient.get().uri(url).retrieve().toBodilessEntity();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static int asInt(Object v) {
        return v instanceof Number n ? n.intValue() : 0;
    }
}
