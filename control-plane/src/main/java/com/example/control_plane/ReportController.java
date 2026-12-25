package com.example.control_plane;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@CrossOrigin(origins = "*")
public class ReportController {

    @Autowired
    private LoadTestRepository loadTestRepository;

    @Autowired
    private PostMortemService postMortemService;

    @Autowired
    private TimelineService timelineService;

    @Autowired
    private WebhookAlertService webhookAlertService;

    @GetMapping(value = "/api/reports/postmortem/{testId}", produces = MediaType.TEXT_MARKDOWN_VALUE)
    public ResponseEntity<String> postMortemById(@PathVariable Long testId) {
        return loadTestRepository.findById(testId)
                .map(test -> ResponseEntity.ok()
                        .header(HttpHeaders.CONTENT_DISPOSITION,
                                "attachment; filename=\"postmortem-run-" + testId + ".md\"")
                        .contentType(MediaType.parseMediaType("text/markdown; charset=UTF-8"))
                        .body(postMortemService.generateMarkdown(test)))
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping(value = "/api/reports/postmortem/latest", produces = MediaType.TEXT_MARKDOWN_VALUE)
    public ResponseEntity<String> latestPostMortem() {
        LoadTest latest = postMortemService.findLatest();
        if (latest == null) {
            return ResponseEntity.ok("# Incident Post-Mortem\n\nNo load tests have been recorded yet.\n");
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"postmortem-run-" + latest.getId() + ".md\"")
                .contentType(MediaType.parseMediaType("text/markdown; charset=UTF-8"))
                .body(postMortemService.generateMarkdown(latest));
    }

    @GetMapping("/api/reports/timeline")
    public List<TimelineEvent> recentTimeline(@RequestParam(required = false) Long testId) {
        if (testId != null) {
            return timelineService.forTest(testId);
        }
        return timelineService.recent();
    }

    @GetMapping("/api/alerts/deliveries")
    public List<AlertDelivery> alertDeliveries() {
        return webhookAlertService.recentDeliveries();
    }

    @GetMapping("/api/alerts/status")
    public Map<String, Object> alertStatus() {
        return Map.of(
                "webhookEnabled", webhookAlertService.isEnabled(),
                "recentCount", webhookAlertService.recentDeliveries().size());
    }
}
