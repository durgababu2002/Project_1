package com.example.control_plane;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Generates publication-ready Markdown Incident Post-Mortems from persisted
 * load tests, chaos experiments, timeline events, and SLA snapshots.
 */
@Service
public class PostMortemService {

    private static final DateTimeFormatter ISO_FMT = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC);

    private final LoadTestRepository loadTestRepository;
    private final ChaosExperimentRepository chaosRepository;
    private final TimelineEventRepository timelineRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public PostMortemService(
            LoadTestRepository loadTestRepository,
            ChaosExperimentRepository chaosRepository,
            TimelineEventRepository timelineRepository) {
        this.loadTestRepository = loadTestRepository;
        this.chaosRepository = chaosRepository;
        this.timelineRepository = timelineRepository;
    }

    public String generateMarkdown(LoadTest test) {
        List<TimelineEvent> events = timelineRepository.findByTestIdOrderByOccurredAtAsc(test.getId());
        List<ChaosExperiment> allChaos = chaosRepository.findAllByOrderByStartedAtDesc();
        long start = test.getStartedAt() != null ? test.getStartedAt() : 0L;
        long end = test.getEndedAt() != null ? test.getEndedAt() : System.currentTimeMillis();
        long durationSec = Math.max(0, (end - start) / 1000L);

        List<ChaosExperiment> overlappingChaos = allChaos.stream()
                .filter(c -> c.getStartedAt() != null && c.getStartedAt() >= start - 5000 && c.getStartedAt() <= end + 5000)
                .toList();

        Map<String, Object> summaryMetrics = parseJson(test.getSummaryMetricsJson());

        StringBuilder md = new StringBuilder();
        md.append("# Incident & Resilience Post-Mortem — Run #").append(test.getId()).append("\n\n");
        md.append("**Test Name:** ").append(safe(test.getName(), "Unnamed Run")).append("  \n");
        md.append("**Status:** `").append(safe(test.getStatus(), "UNKNOWN")).append("`  \n");
        md.append("**Triggered By:** `").append(safe(test.getTriggeredBy(), "system")).append("`  \n");
        md.append("**Traffic Profile:** `").append(safe(test.getTrafficProfile(), "CONSTANT"))
                .append("` (").append(test.getTargetUsers()).append(" VUs / ").append(test.getSpawnRate()).append(" spawn/s)  \n");
        md.append("**Resilience4j Shield:** ").append(test.isResilienceEnabled() ? "ENABLED" : "DISABLED").append("  \n");
        md.append("**Resilience Score:** ").append(test.getResilienceScore() != null ? test.getResilienceScore() + "/100" : "N/A").append("  \n");
        md.append("**Window:** ").append(fmtTime(start)).append(" → ").append(fmtTime(end))
                .append(" (").append(durationSec).append("s)\n\n");

        md.append("## 1. Executive Summary\n");
        if ("FAILED_SLA".equals(test.getStatus())) {
            md.append("- **Outcome:** SLA breached — `").append(safe(test.getBreachReason(), "Threshold exceeded")).append("`.\n");
            md.append("- **Auto-Remediation:** Locust traffic was halted automatically, active chaos faults were rolled back across all services, and outbound alerts were dispatched.\n");
        } else {
            md.append("- **Outcome:** Service remained within configured SLA guardrails (`p99 <= ")
                    .append(test.getSlaMaxP99Latency()).append("ms`, `errorRate <= ")
                    .append(test.getSlaMaxErrorRate()).append("%`, SLO target `")
                    .append(test.getSloTargetPercent()).append("%`).\n");
        }

        md.append("\n## 2. Quantitative Metrics Snapshot\n\n");
        md.append("| Metric | Value | SLA / Target |\n");
        md.append("| :--- | :--- | :--- |\n");
        md.append("| **p50 Latency** | ").append(fmtNum(summaryMetrics.get("p50"))).append(" ms | — |\n");
        md.append("| **p95 Latency** | ").append(fmtNum(summaryMetrics.get("p95"))).append(" ms | — |\n");
        md.append("| **p99 Latency** | ").append(fmtNum(summaryMetrics.get("p99"))).append(" ms | <= ")
                .append(test.getSlaMaxP99Latency()).append(" ms |\n");
        double errPct = asDouble(summaryMetrics.get("error_rate")) * 100.0;
        md.append("| **Error Rate** | ").append(String.format("%.2f%%", errPct)).append(" | <= ")
                .append(test.getSlaMaxErrorRate()).append("% |\n");
        md.append("| **Total Requests (Window)** | ").append(summaryMetrics.getOrDefault("total_requests", 0)).append(" | — |\n");
        if (test.getMaxSustainableRps() != null) {
            md.append("| **Observed RPS** | ").append(test.getMaxSustainableRps()).append(" req/s | — |\n");
        }

        md.append("\n## 3. Chaos Faults Active During Run\n");
        if (overlappingChaos.isEmpty()) {
            md.append("_No tracked chaos experiments overlapped with this run._\n");
        } else {
            md.append("| ID | Fault Type | Target Service | Scope | Duration | Status | Actor |\n");
            md.append("| :--- | :--- | :--- | :--- | :--- | :--- | :--- |\n");
            for (ChaosExperiment c : overlappingChaos) {
                md.append("| #").append(c.getId())
                        .append(" | `").append(c.getType()).append("`")
                        .append(" | `").append(safe(c.getTargetService(), "target-api")).append("`")
                        .append(" | ").append(safe(c.getScope(), "ALL"))
                        .append(" | ").append(c.getDurationSeconds()).append("s")
                        .append(" | ").append(c.getStatus())
                        .append(" | ").append(safe(c.getTriggeredBy(), "system")).append(" |\n");
            }
        }

        md.append("\n## 4. Incident Timeline (UTC)\n");
        if (events.isEmpty()) {
            md.append("- ").append(fmtTime(start)).append(" — Test started\n");
            if (test.getEndedAt() != null) {
                md.append("- ").append(fmtTime(end)).append(" — Test ended (`").append(test.getStatus()).append("`)\n");
            }
        } else {
            for (TimelineEvent ev : events) {
                md.append("- **").append(fmtTime(ev.getOccurredAt())).append("** [`")
                        .append(ev.getSeverity()).append("` / `").append(ev.getCategory()).append("`] (")
                        .append(safe(ev.getActor(), "system")).append("): ")
                        .append(ev.getMessage()).append("\n");
            }
        }

        md.append("\n## 5. Actionable SRE Recommendations\n");
        if (!test.isResilienceEnabled() && "FAILED_SLA".equals(test.getStatus())) {
            md.append("1. **Enable Resilience4j Shield** (Circuit Breaker + Bulkhead + Retry + TimeLimiter) and re-run via the A/B Playbook to validate fallback containment.\n");
        }
        if (errPct > test.getSlaMaxErrorRate()) {
            md.append("2. **Tighten Failure-Rate Thresholds** and verify downstream `inventory-api` timeouts do not exhaust `target-api` worker threads.\n");
        }
        if (asDouble(summaryMetrics.get("p99")) > test.getSlaMaxP99Latency() && test.getSlaMaxP99Latency() > 0) {
            md.append("3. **Enable TimeLimiter + Tail-Latency Hedging** so extreme slow-tail outliers fail fast to cached fallback before breaching p99.\n");
        }
        md.append("- Exported automatically by **API Resilience & Chaos Engineering Engine**.\n");
        return md.toString();
    }

    public LoadTest findLatest() {
        List<LoadTest> all = loadTestRepository.findAllByOrderByStartedAtDesc();
        return all.isEmpty() ? null : all.get(0);
    }

    private Map<String, Object> parseJson(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() { });
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static String fmtTime(Long epochMs) {
        if (epochMs == null || epochMs <= 0) return "N/A";
        return ISO_FMT.format(Instant.ofEpochMilli(epochMs));
    }

    private static String fmtNum(Object v) {
        if (v instanceof Number n) {
            return String.format("%.1f", n.doubleValue());
        }
        return "0.0";
    }

    private static double asDouble(Object v) {
        return v instanceof Number n ? n.doubleValue() : 0.0;
    }

    private static String safe(String s, String def) {
        return (s == null || s.isBlank()) ? def : s;
    }
}
