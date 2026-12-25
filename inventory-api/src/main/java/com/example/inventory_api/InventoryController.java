package com.example.inventory_api;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Downstream inventory microservice called by target-api to enrich product
 * catalog responses with live warehouse stock levels.
 */
@RestController
@RequestMapping("/api/inventory")
@CrossOrigin(origins = "*")
public class InventoryController {

    private final InventoryChaosService chaosService;
    private final Map<String, Integer> stockLevels = new ConcurrentHashMap<>();

    public InventoryController(InventoryChaosService chaosService) {
        this.chaosService = chaosService;
        stockLevels.put("Product 0", 42);
        stockLevels.put("Product 1", 18);
        stockLevels.put("Product 2", 95);
        stockLevels.put("Product 3", 7);
        stockLevels.put("Product 4", 64);
    }

    @GetMapping
    public ResponseEntity<Object> getAllInventory() throws InterruptedException {
        boolean corrupt = chaosService.applyChaos("GET");
        if (corrupt) {
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Chaos-Corrupted", "true")
                    .body("{\"warehouse\":\"us-east-1\",\"stock\":{\"truncated\":");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("warehouse", "us-east-1");
        body.put("stock", stockLevels);
        body.put("timestamp", System.currentTimeMillis());
        return ResponseEntity.ok(body);
    }

    @GetMapping("/{productName}")
    public ResponseEntity<Object> getItemStock(@PathVariable String productName) throws InterruptedException {
        boolean corrupt = chaosService.applyChaos("GET");
        if (corrupt) {
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Chaos-Corrupted", "true")
                    .body("{\"product\":\"" + productName + "\",\"available\":NaN");
        }
        int qty = stockLevels.computeIfAbsent(productName, k -> 25);
        return ResponseEntity.ok(Map.of(
                "product", productName,
                "available", qty,
                "warehouse", "us-east-1"));
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> status = new LinkedHashMap<>(chaosService.status());
        status.put("status", "UP");
        return status;
    }

    @PostMapping("/chaos/experiment")
    public ResponseEntity<Map<String, Object>> injectChaos(@RequestBody InventoryChaosService.ChaosRequest req) {
        try {
            return ResponseEntity.ok(chaosService.inject(req));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @GetMapping("/chaos/status")
    public Map<String, Object> chaosStatus() {
        return chaosService.status();
    }

    @PostMapping("/chaos/reset")
    public Map<String, Object> resetChaos() {
        chaosService.reset();
        return Map.of("status", "reset", "service", "inventory-api");
    }
}
