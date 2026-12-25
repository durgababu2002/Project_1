package com.example.control_plane;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/playbooks")
@CrossOrigin(origins = "*")
public class PlaybookController {

    @Autowired
    private PlaybookService playbookService;

    @GetMapping("/library")
    public List<Map<String, Object>> library() {
        return playbookService.library();
    }

    @GetMapping("/runs")
    public List<PlaybookRun> listRuns() {
        return playbookService.listRuns();
    }

    @GetMapping("/runs/{id}")
    public ResponseEntity<PlaybookRun> getRun(@PathVariable Long id) {
        return playbookService.findRun(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/run")
    public ResponseEntity<PlaybookRun> launch(
            @RequestBody Map<String, String> body,
            Authentication authentication) {
        String key = body != null ? body.get("playbookKey") : null;
        String actor = authentication != null ? authentication.getName() : "system";
        try {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(playbookService.launch(key, actor));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @PostMapping("/runs/{id}/stop")
    public ResponseEntity<PlaybookRun> stop(@PathVariable Long id) {
        return playbookService.stop(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
