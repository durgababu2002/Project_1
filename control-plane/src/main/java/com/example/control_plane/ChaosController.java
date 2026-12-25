package com.example.control_plane;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * HTTP API for chaos game-day experiments, RBAC-protected quick sliders,
 * and Toxiproxy TCP network chaos controls.
 */
@RestController
@RequestMapping("/api/chaos")
@CrossOrigin(origins = "*")
public class ChaosController {

    @Autowired
    private ChaosExperimentService chaosExperimentService;

    @Autowired(required = false)
    private ToxiproxyService toxiproxyService;

    @GetMapping("/library")
    public Map<String, Map<String, Object>> library() {
        return chaosExperimentService.library();
    }

    @GetMapping("/experiments")
    public List<ChaosExperiment> experiments() {
        return chaosExperimentService.listAll();
    }

    @GetMapping("/experiments/paged")
    public Page<ChaosExperiment> experimentsPaged(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return chaosExperimentService.listPaged(page, size);
    }

    @GetMapping("/experiments/{id}")
    public ResponseEntity<ChaosExperiment> experiment(@PathVariable Long id) {
        return chaosExperimentService.find(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /** Launch a time-boxed chaos experiment (records authenticated actor). */
    @PostMapping("/experiments")
    public ResponseEntity<ChaosExperiment> launch(
            @Valid @RequestBody ExperimentLaunchRequest request,
            Authentication authentication) {
        try {
            String actor = authentication != null ? authentication.getName() : "system";
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(chaosExperimentService.launch(request, actor));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    /** Stop/rollback a single running experiment. */
    @PostMapping("/experiments/{id}/stop")
    public ResponseEntity<ChaosExperiment> stop(@PathVariable Long id) {
        return chaosExperimentService.stop(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /** Panic rollback: stop all running experiments, reset both services, and clear network toxics. */
    @PostMapping("/experiments/rollback-all")
    public Map<String, Object> rollbackAll(Authentication authentication) {
        String actor = authentication != null ? authentication.getName() : "system";
        int count = chaosExperimentService.rollbackAllRunning("Manual rollback all by " + actor);
        chaosExperimentService.resetTargetFaults();
        if (toxiproxyService != null) {
            toxiproxyService.clearAllToxics();
        }
        return Map.of("rolledBack", count, "status", "ok");
    }

    /** RBAC-protected Quick Slider proxy for DB latency. */
    @PostMapping("/quick/delay")
    public ResponseEntity<Map<String, Object>> quickDelay(
            @RequestParam int ms, Authentication authentication) {
        String actor = authentication != null ? authentication.getName() : "system";
        try {
            return ResponseEntity.ok(chaosExperimentService.applyQuickDelay(ms, actor));
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, e.getMessage());
        }
    }

    /** RBAC-protected Quick Slider proxy for 500 error injection. */
    @PostMapping("/quick/errors")
    public ResponseEntity<Map<String, Object>> quickErrors(
            @RequestParam int ratePercent, Authentication authentication) {
        String actor = authentication != null ? authentication.getName() : "system";
        try {
            return ResponseEntity.ok(chaosExperimentService.applyQuickErrors(ratePercent, actor));
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Toxiproxy TCP/Network-Layer Chaos Endpoints
    // ------------------------------------------------------------------

    @GetMapping("/network/toxics")
    public Map<String, Object> listToxics() {
        if (toxiproxyService == null) {
            return Map.of("available", false, "toxics", List.of());
        }
        return toxiproxyService.status();
    }

    @PostMapping("/network/toxics")
    @SuppressWarnings("unchecked")
    public ResponseEntity<Map<String, Object>> addToxic(@RequestBody Map<String, Object> req) {
        if (toxiproxyService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Toxiproxy service not configured");
        }
        try {
            String type = String.valueOf(req.getOrDefault("type", "latency"));
            String stream = String.valueOf(req.getOrDefault("stream", "downstream"));
            double toxicity = req.get("toxicity") instanceof Number n ? n.doubleValue() : 1.0;
            Map<String, Object> attrs = req.get("attributes") instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : null;
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(toxiproxyService.addToxic(type, stream, toxicity, attrs));
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Toxiproxy error: " + e.getMessage());
        }
    }

    @DeleteMapping("/network/toxics/{name}")
    public ResponseEntity<Map<String, Object>> removeToxic(@PathVariable String name) {
        if (toxiproxyService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Toxiproxy service not configured");
        }
        try {
            toxiproxyService.removeToxic(name);
            return ResponseEntity.ok(Map.of("removed", name, "status", "ok"));
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Toxiproxy error: " + e.getMessage());
        }
    }
}