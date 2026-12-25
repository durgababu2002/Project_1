package com.example.target_api;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Downstream client calling inventory-api to enrich product catalog items with
 * live warehouse stock, enabling real multi-hop cascading failure simulation.
 */
@Service
public class InventoryClientService {

    private final String inventoryApiUrl;
    private final RestClient restClient;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicBoolean enabled;
    private final AtomicLong lastLatencyMs = new AtomicLong(0);
    private final AtomicLong successCount = new AtomicLong(0);
    private final AtomicLong failureCount = new AtomicLong(0);
    private volatile String lastStatus = "DISABLED";
    private volatile String lastError = null;

    @Autowired
    public InventoryClientService(@Value("${inventory.api.url:disabled}") String inventoryApiUrl) {
        this.inventoryApiUrl = inventoryApiUrl == null ? "disabled" : inventoryApiUrl.trim();
        this.enabled = new AtomicBoolean(!this.inventoryApiUrl.isEmpty()
                && !"disabled".equalsIgnoreCase(this.inventoryApiUrl));
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(1));
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.restClient = RestClient.builder().requestFactory(factory).build();
        if (this.enabled.get()) {
            this.lastStatus = "UP";
        }
    }

    public boolean isEnabled() {
        return enabled.get();
    }

    /**
     * Fetches stock map from inventory-api. Propagates trace context headers and
     * throws HTTP 502/503 on downstream error or corrupted JSON so Resilience4j
     * can demonstrate cascading failure protection.
     */
    public Map<String, Integer> fetchStockMap() {
        if (!enabled.get()) {
            return Map.of();
        }
        long start = System.currentTimeMillis();
        String traceId = TraceContextFilter.currentTraceId();
        String spanId = Long.toHexString(System.nanoTime());
        while (spanId.length() < 16) {
            spanId = "0" + spanId;
        }
        String traceparent = "00-" + traceId + "-" + spanId.substring(0, 16) + "-01";

        try {
            String raw = restClient.get()
                    .uri(inventoryApiUrl + "/api/inventory")
                    .header(TraceContextFilter.TRACE_ID_HEADER, traceId)
                    .header(TraceContextFilter.TRACEPARENT_HEADER, traceparent)
                    .retrieve()
                    .body(String.class);

            JsonNode root = objectMapper.readTree(raw != null ? raw : "{}");
            JsonNode stockNode = root.path("stock");
            Map<String, Integer> result = new HashMap<>();
            if (stockNode.isObject()) {
                stockNode.properties().forEach(entry ->
                        result.put(entry.getKey(), entry.getValue().asInt(0)));
            }
            lastLatencyMs.set(System.currentTimeMillis() - start);
            successCount.incrementAndGet();
            lastStatus = "UP";
            lastError = null;
            return result;
        } catch (Exception e) {
            lastLatencyMs.set(System.currentTimeMillis() - start);
            failureCount.incrementAndGet();
            lastStatus = "DEGRADED";
            lastError = e.getMessage();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Downstream inventory-api failure: " + e.getMessage(), e);
        }
    }

    public Map<String, Object> status() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("service", "inventory-api");
        map.put("enabled", enabled.get());
        map.put("url", enabled.get() ? inventoryApiUrl : "disabled");
        map.put("status", enabled.get() ? lastStatus : "DISABLED");
        map.put("lastLatencyMs", lastLatencyMs.get());
        map.put("successCount", successCount.get());
        map.put("failureCount", failureCount.get());
        if (lastError != null) {
            map.put("lastError", lastError);
        }
        return map;
    }
}
