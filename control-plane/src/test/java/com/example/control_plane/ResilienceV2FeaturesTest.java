package com.example.control_plane;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ResilienceV2FeaturesTest {

    @Mock
    private LoadTestRepository loadTestRepository;

    @Mock
    private ChaosExperimentRepository chaosRepository;

    @Mock
    private TimelineEventRepository timelineRepository;

    @Test
    void aggregateWindowTracksPerEndpointPercentilesAndErrorBudget() {
        AggregateWindow window = new AggregateWindow(60_000L);
        long now = System.currentTimeMillis();

        window.addBatch(List.of(20L, 40L, 60L, 80L, 100L), 1, 100, now);
        window.addEndpointBatch("GET /api/products", List.of(10L, 20L, 30L), 0, 50, now);
        window.addEndpointBatch("POST /api/products", List.of(200L, 400L, 600L), 1, 50, now);

        Map<String, AggregatedMetrics> perEndpoint = window.aggregateByEndpoint();
        assertThat(perEndpoint).containsKeys("GET /api/products", "POST /api/products");
        assertThat(perEndpoint.get("GET /api/products").getP99()).isEqualTo(30.0);
        assertThat(perEndpoint.get("POST /api/products").getP99()).isEqualTo(600.0);

        // 1% error rate vs 99.9% SLO (0.1% allowed) -> burn rate = 10.0 -> EXHAUSTED
        Map<String, Object> budget = window.computeErrorBudget(99.9);
        assertThat(budget.get("status")).isEqualTo("EXHAUSTED");
        assertThat((Double) budget.get("burn_rate")).isGreaterThanOrEqualTo(9.0);
        assertThat((Double) budget.get("budget_remaining_percent")).isEqualTo(0.0);
    }

    @Test
    void slaValidatorRespectsWarmupAndComputesResilienceScore() {
        SlaValidatorService validator = new SlaValidatorService("disabled", "disabled");
        LoadTest test = new LoadTest();
        test.setStartedAt(10_000L);
        test.setWarmupSeconds(15);
        test.setSlaMaxP99Latency(500.0);

        assertThat(validator.isInWarmup(test, 15_000L)).isTrue();
        assertThat(validator.isInWarmup(test, 26_000L)).isFalse();

        AggregatedMetrics healthy = AggregatedMetrics.fromSamples(List.of(50L, 80L, 120L), 0, 100, 1L);
        AggregatedMetrics degraded = AggregatedMetrics.fromSamples(List.of(900L, 1200L, 1500L), 20, 100, 1L);

        int healthyScore = SlaValidatorService.computeResilienceScore(test, healthy, false);
        int degradedScore = SlaValidatorService.computeResilienceScore(test, degraded, true);
        assertThat(healthyScore).isEqualTo(100);
        assertThat(degradedScore).isLessThan(40);
    }

    @Test
    void webhookAlertServiceDetectsProvidersAndFormatsRichPayloads() {
        assertThat(WebhookAlertService.detectProvider("https://hooks.slack.com/services/T0/B0/XX")).isEqualTo("SLACK");
        assertThat(WebhookAlertService.detectProvider("https://discord.com/api/webhooks/123/abc")).isEqualTo("DISCORD");
        assertThat(WebhookAlertService.detectProvider("https://example.com/hook")).isEqualTo("GENERIC");

        AggregatedMetrics m = AggregatedMetrics.fromSamples(List.of(100L, 600L), 1, 10, 1000L);
        Map<String, Object> slack = WebhookAlertService.buildPayload("SLACK", 7L, "Flash Sale", "p99 > 500ms", m, 1000L);
        assertThat(slack).containsKeys("text", "blocks");

        Map<String, Object> discord = WebhookAlertService.buildPayload("DISCORD", 7L, "Flash Sale", "p99 > 500ms", m, 1000L);
        assertThat(discord).containsKeys("username", "embeds");
    }

    @Test
    void postMortemServiceRendersMarkdownReportWithTimelineAndChaos() {
        LoadTest test = new LoadTest();
        test.setId(42L);
        test.setName("Flash Sale Drill");
        test.setStatus("FAILED_SLA");
        test.setTriggeredBy("engineer");
        test.setTrafficProfile("SPIKE");
        test.setTargetUsers(50);
        test.setSpawnRate(10);
        test.setSlaMaxP99Latency(500.0);
        test.setSlaMaxErrorRate(1.0);
        test.setBreachReason("p99 (910.0 ms) exceeded SLA limit (500.0 ms)");
        test.setStartedAt(1_700_000_000_000L);
        test.setEndedAt(1_700_000_030_000L);
        test.setResilienceScore(32);
        test.setSummaryMetricsJson("{\"p50\":120,\"p95\":650,\"p99\":910,\"error_rate\":0.12,\"total_requests\":400}");

        ChaosExperiment chaos = new ChaosExperiment();
        chaos.setId(9L);
        chaos.setType("TAIL_LATENCY");
        chaos.setTargetService("target-api");
        chaos.setScope("GET");
        chaos.setDurationSeconds(30);
        chaos.setStatus("ROLLED_BACK");
        chaos.setTriggeredBy("engineer");
        chaos.setStartedAt(1_700_000_005_000L);

        TimelineEvent ev = new TimelineEvent();
        ev.setTestId(42L);
        ev.setCategory("SLA_BREACH");
        ev.setSeverity("CRITICAL");
        ev.setActor("sla-validator");
        ev.setMessage("Auto-remediated SLA breach");
        ev.setOccurredAt(1_700_000_025_000L);

        when(timelineRepository.findByTestIdOrderByOccurredAtAsc(42L)).thenReturn(List.of(ev));
        when(chaosRepository.findAllByOrderByStartedAtDesc()).thenReturn(List.of(chaos));

        PostMortemService service = new PostMortemService(loadTestRepository, chaosRepository, timelineRepository);
        String md = service.generateMarkdown(test);

        assertThat(md).contains("# Incident & Resilience Post-Mortem — Run #42");
        assertThat(md).contains("Flash Sale Drill");
        assertThat(md).contains("TAIL_LATENCY");
        assertThat(md).contains("Auto-remediated SLA breach");
        assertThat(md).contains("Enable Resilience4j Shield");
    }
}
