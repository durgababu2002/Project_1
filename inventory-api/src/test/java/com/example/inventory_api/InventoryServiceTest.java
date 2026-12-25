package com.example.inventory_api;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InventoryServiceTest {

    private InventoryChaosService chaosService;
    private InventoryController controller;

    @BeforeEach
    void setUp() {
        chaosService = new InventoryChaosService(new SimpleMeterRegistry());
        controller = new InventoryController(chaosService);
    }

    @Test
    void returnsHealthyStockWhenNoChaosActive() throws Exception {
        ResponseEntity<Object> res = controller.getAllInventory();
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) res.getBody();
        assertThat(body).containsKeys("warehouse", "stock");
    }

    @Test
    void injects5xxAndResetsCleanly() {
        InventoryChaosService.ChaosRequest req = new InventoryChaosService.ChaosRequest();
        req.setType(InventoryChaosService.HTTP_5XX);
        req.setDurationSeconds(30);
        req.setErrorRatePercent(100);
        chaosService.inject(req);

        assertThatThrownBy(() -> controller.getAllInventory())
                .isInstanceOf(ResponseStatusException.class);

        controller.resetChaos();
        assertThat(chaosService.status().get("faults_active")).isEqualTo(0);
    }

    @Test
    void injectsPayloadCorruption() throws Exception {
        InventoryChaosService.ChaosRequest req = new InventoryChaosService.ChaosRequest();
        req.setType(InventoryChaosService.PAYLOAD_CORRUPTION);
        req.setDurationSeconds(30);
        req.setRatePercent(100);
        chaosService.inject(req);

        ResponseEntity<Object> res = controller.getAllInventory();
        assertThat(res.getHeaders().getFirst("X-Chaos-Corrupted")).isEqualTo("true");
        assertThat(res.getBody()).isInstanceOf(String.class);
        assertThat((String) res.getBody()).contains("truncated");
    }

    @Test
    void tailLatencyRespectsDelayAndPercentage() throws Exception {
        InventoryChaosService.ChaosRequest req = new InventoryChaosService.ChaosRequest();
        req.setType(InventoryChaosService.TAIL_LATENCY);
        req.setDurationSeconds(30);
        req.setDelayMs(150);
        req.setJitterMs(20);
        req.setPercentAffected(100);
        chaosService.inject(req);

        long start = System.currentTimeMillis();
        chaosService.applyChaos("GET");
        long elapsed = System.currentTimeMillis() - start;
        assertThat(elapsed).isGreaterThanOrEqualTo(120L);
    }
}
