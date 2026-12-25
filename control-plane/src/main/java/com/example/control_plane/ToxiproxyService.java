package com.example.control_plane;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Integrates with Shopify Toxiproxy (:8474) to inject real TCP/network-layer
 * chaos (latency, jitter, bandwidth throttling, TCP reset_peer, packet slicer)
 * on the proxy sitting between services. Degrades gracefully when Toxiproxy is
 * not running locally.
 */
@Service
public class ToxiproxyService {

    private static final String DEFAULT_PROXY = "target_api_proxy";
    private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST_TYPE =
            new ParameterizedTypeReference<>() { };
    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() { };

    private final RestClient restClient;
    private final String toxiproxyUrl;

    @Autowired
    public ToxiproxyService(
            RestClient restClient,
            @Value("${toxiproxy.url:http://localhost:8474}") String toxiproxyUrl) {
        this.restClient = restClient;
        this.toxiproxyUrl = toxiproxyUrl;
    }

    public Map<String, Object> status() {
        try {
            ensureProxyExists();
            List<Map<String, Object>> toxics = restClient.get()
                    .uri(toxiproxyUrl + "/proxies/" + DEFAULT_PROXY + "/toxics")
                    .retrieve()
                    .body(LIST_TYPE);
            return Map.of(
                    "available", true,
                    "proxy", DEFAULT_PROXY,
                    "toxics", toxics != null ? toxics : List.of());
        } catch (Exception e) {
            return Map.of(
                    "available", false,
                    "proxy", DEFAULT_PROXY,
                    "toxics", List.of(),
                    "message", "Toxiproxy offline or not configured (" + e.getMessage() + ")");
        }
    }

    public Map<String, Object> addToxic(String type, String stream, double toxicity, Map<String, Object> attributes) {
        ensureProxyExists();
        String safeType = type == null ? "latency" : type.trim().toLowerCase();
        String name = safeType + "_" + System.currentTimeMillis();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("type", safeType);
        body.put("stream", (stream != null && stream.equalsIgnoreCase("upstream")) ? "upstream" : "downstream");
        body.put("toxicity", Math.max(0.0, Math.min(1.0, toxicity)));
        body.put("attributes", attributes != null ? attributes : defaultAttributes(safeType));

        Map<String, Object> created = restClient.post()
                .uri(toxiproxyUrl + "/proxies/" + DEFAULT_PROXY + "/toxics")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(MAP_TYPE);
        return created != null ? created : body;
    }

    public void removeToxic(String toxicName) {
        restClient.delete()
                .uri(toxiproxyUrl + "/proxies/" + DEFAULT_PROXY + "/toxics/" + toxicName)
                .retrieve()
                .toBodilessEntity();
    }

    public void clearAllToxics() {
        try {
            Map<String, Object> st = status();
            if (!Boolean.TRUE.equals(st.get("available"))) {
                return;
            }
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> toxics = (List<Map<String, Object>>) st.get("toxics");
            if (toxics != null) {
                for (Map<String, Object> t : toxics) {
                    Object name = t.get("name");
                    if (name != null) {
                        removeToxic(name.toString());
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void ensureProxyExists() {
        try {
            restClient.get()
                    .uri(toxiproxyUrl + "/proxies/" + DEFAULT_PROXY)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception missing) {
            Map<String, Object> proxySpec = Map.of(
                    "name", DEFAULT_PROXY,
                    "listen", "0.0.0.0:18081",
                    "upstream", "target-api:8081",
                    "enabled", true);
            restClient.post()
                    .uri(toxiproxyUrl + "/proxies")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(proxySpec)
                    .retrieve()
                    .toBodilessEntity();
        }
    }

    private static Map<String, Object> defaultAttributes(String type) {
        return switch (type) {
            case "bandwidth" -> Map.of("rate", 50); // KB/s
            case "slicer" -> Map.of("average_size", 64, "size_variation", 32, "delay", 10);
            case "reset_peer" -> Map.of("timeout", 0);
            case "timeout" -> Map.of("timeout", 2000);
            default -> Map.of("latency", 400, "jitter", 100);
        };
    }
}
