package com.example.control_plane;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import jakarta.annotation.PreDestroy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Automated Game-Day Playbook engine supporting multi-stage chaos workflows
 * and one-click A/B (Resilience4j OFF vs. ON) Resilience Scorecard comparisons.
 */
@Service
public class PlaybookService {

    public record PlaybookDef(
            String key,
            String name,
            String description,
            String mode,            // STANDARD | AB_COMPARE
            String trafficProfile,
            int targetUsers,
            int spawnRate,
            double slaMaxP99Ms,
            double slaMaxErrorRatePct,
            String chaosType,
            String targetService,
            String scope,
            int warmupSec,
            int chaosDurationSec,
            Map<String, Integer> chaosIntensity) {
    }

    static final Map<String, PlaybookDef> LIBRARY = new LinkedHashMap<>();

    static {
        LIBRARY.put("AB_DB_POOL_SHOWDOWN", new PlaybookDef(
                "AB_DB_POOL_SHOWDOWN",
                "A/B Showdown: Flash Sale + DB Pool Exhaustion",
                "Runs identical load + DB_POOL_EXHAUSTION twice: Phase A unshielded vs. Phase B with Resilience4j Shield enabled, then scores the delta.",
                "AB_COMPARE", "SPIKE", 40, 10, 500.0, 2.0,
                "DB_POOL_EXHAUSTION", "target-api", "GET", 6, 14,
                Map.of("poolSize", 3, "queryMs", 350)));

        LIBRARY.put("AB_TAIL_LATENCY_STORM", new PlaybookDef(
                "AB_TAIL_LATENCY_STORM",
                "A/B Showdown: 5% Tail-Latency Killer",
                "Injects 1500ms+ jittered spikes on only 5% of requests—proving averages stay green while p99 breaches, then verifies Resilience4j defense.",
                "AB_COMPARE", "CONSTANT", 35, 10, 500.0, 2.0,
                "TAIL_LATENCY", "target-api", "GET", 6, 14,
                Map.of("delayMs", 1500, "jitterMs", 400, "percentAffected", 5)));

        LIBRARY.put("INVENTORY_CASCADE", new PlaybookDef(
                "INVENTORY_CASCADE",
                "Downstream Inventory Cascade",
                "Injects HTTP_5XX on downstream inventory-api to trigger multi-hop cascading failures into target-api and compare Circuit Breaker isolation.",
                "AB_COMPARE", "CONSTANT", 30, 8, 600.0, 2.0,
                "HTTP_5XX", "inventory-api", "GET", 6, 12,
                Map.of("errorRatePercent", 80)));

        LIBRARY.put("BREAKPOINT_FINDER", new PlaybookDef(
                "BREAKPOINT_FINDER",
                "Breakpoint Capacity Finder (Step Ramp)",
                "Uses STEP_RAMP traffic shape to progressively increase virtual users until SLA limits are approached, reporting max sustainable RPS.",
                "STANDARD", "STEP_RAMP", 30, 10, 500.0, 1.5,
                "CPU_SPIKE", "target-api", "ALL", 6, 20,
                Map.of()));

        LIBRARY.put("PAYLOAD_CORRUPTION_DRILL", new PlaybookDef(
                "PAYLOAD_CORRUPTION_DRILL",
                "Corrupt JSON Payload Resilience Drill",
                "Injects truncated/malformed JSON responses on 40% of GET requests to verify deserialization failure detection and auto-remediation.",
                "STANDARD", "CONSTANT", 25, 8, 500.0, 2.0,
                "PAYLOAD_CORRUPTION", "target-api", "GET", 5, 14,
                Map.of("ratePercent", 40)));
    }

    private final PlaybookRunRepository playbookRepository;
    private final LoadTestController loadTestController;
    private final ChaosExperimentService chaosExperimentService;
    private final AggregateWindow aggregateWindow;
    private final RestClient restClient;
    private final String targetApiUrl;

    @Autowired(required = false)
    private SimpMessagingTemplate messagingTemplate;

    @Autowired(required = false)
    private TimelineService timelineService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "playbook-runner");
        t.setDaemon(true);
        return t;
    });
    private final Set<Long> cancelledRuns = ConcurrentHashMap.newKeySet();

    @Autowired
    public PlaybookService(
            PlaybookRunRepository playbookRepository,
            LoadTestController loadTestController,
            ChaosExperimentService chaosExperimentService,
            AggregateWindow aggregateWindow,
            RestClient restClient,
            @Value("${target-api.url:http://localhost:8081}") String targetApiUrl) {
        this.playbookRepository = playbookRepository;
        this.loadTestController = loadTestController;
        this.chaosExperimentService = chaosExperimentService;
        this.aggregateWindow = aggregateWindow;
        this.restClient = restClient;
        this.targetApiUrl = targetApiUrl;
    }

    public List<Map<String, Object>> library() {
        return LIBRARY.values().stream().map(this::toLibraryMap).toList();
    }

    public List<PlaybookRun> listRuns() {
        return playbookRepository.findAllByOrderByStartedAtDesc();
    }

    public Optional<PlaybookRun> findRun(Long id) {
        return playbookRepository.findById(id);
    }

    public PlaybookRun launch(String playbookKey, String triggeredBy) {
        String key = playbookKey == null ? "" : playbookKey.trim().toUpperCase();
        PlaybookDef def = LIBRARY.get(key);
        if (def == null) {
            throw new IllegalArgumentException("Unknown playbook key: " + playbookKey);
        }

        PlaybookRun run = new PlaybookRun();
        run.setPlaybookKey(def.key());
        run.setName(def.name());
        run.setMode(def.mode());
        run.setStatus("RUNNING");
        run.setCurrentStage("Initializing playbook...");
        run.setTriggeredBy(triggeredBy != null ? triggeredBy : "system");
        run.setStartedAt(System.currentTimeMillis());
        PlaybookRun saved = playbookRepository.save(run);

        if (timelineService != null) {
            timelineService.record(null, "PLAYBOOK", "INFO", saved.getTriggeredBy(),
                    "Started Game-Day Playbook '" + def.name() + "' (" + def.mode() + ")", null);
        }

        broadcastProgress(saved);
        executor.submit(() -> executeAsync(saved.getId(), def));
        return saved;
    }

    public Optional<PlaybookRun> stop(Long runId) {
        cancelledRuns.add(runId);
        return playbookRepository.findById(runId).map(run -> {
            if ("RUNNING".equals(run.getStatus())) {
                run.setStatus("STOPPED");
                run.setCurrentStage("Stopped by engineer");
                run.setEndedAt(System.currentTimeMillis());
                chaosExperimentService.rollbackAllRunning("Playbook #" + runId + " stopped");
                chaosExperimentService.resetTargetFaults();
                PlaybookRun saved = playbookRepository.save(run);
                broadcastProgress(saved);
                return saved;
            }
            return run;
        });
    }

    private void executeAsync(Long runId, PlaybookDef def) {
        try {
            PlaybookRun run = playbookRepository.findById(runId).orElseThrow();
            Map<String, Object> result = new LinkedHashMap<>();

            if ("AB_COMPARE".equals(def.mode())) {
                // Phase A: Resilience OFF
                updateStage(run, "Phase A (1/4): Disabling Resilience4j Shield & starting baseline load");
                toggleResilience(false);
                PhaseResult phaseA = runSinglePhase(runId, def, false, run.getTriggeredBy());
                if (isCancelled(runId)) return;

                run.setBaselineTestId(phaseA.testId());
                result.put("phaseA", phaseA.toMap());
                updateStage(run, "Phase A complete (score=" + phaseA.score() + "). Cooling down 3s...");
                sleepQuietly(3000);
                if (isCancelled(runId)) return;

                // Phase B: Resilience ON
                updateStage(run, "Phase B (3/4): Enabling Resilience4j Shield & repeating identical chaos");
                toggleResilience(true);
                PhaseResult phaseB = runSinglePhase(runId, def, true, run.getTriggeredBy());
                if (isCancelled(runId)) return;

                run.setShieldedTestId(phaseB.testId());
                result.put("phaseB", phaseB.toMap());

                double p99DeltaPct = phaseA.p99() > 0
                        ? Math.round(((phaseB.p99() - phaseA.p99()) / phaseA.p99()) * 1000.0) / 10.0
                        : 0.0;
                double errDeltaPts = Math.round((phaseB.errorRatePct() - phaseA.errorRatePct()) * 100.0) / 100.0;
                int scoreDelta = phaseB.score() - phaseA.score();

                result.put("comparison", Map.of(
                        "p99DeltaPercent", p99DeltaPct,
                        "errorRateDeltaPercentPoints", errDeltaPts,
                        "scoreDelta", scoreDelta,
                        "winner", phaseB.score() >= phaseA.score() ? "SHIELDED" : "UNSHIELDED"));

                run.setResilienceScore(phaseB.score());
                run.setSummary(String.format("A/B Complete: Unshielded score %d -> Shielded score %d (p99 %+.1f%%, errors %+.2fpp)",
                        phaseA.score(), phaseB.score(), p99DeltaPct, errDeltaPts));
            } else {
                updateStage(run, "Stage 1/3: Starting " + def.trafficProfile() + " load profile");
                PhaseResult phase = runSinglePhase(runId, def, false, run.getTriggeredBy());
                if (isCancelled(runId)) return;

                run.setBaselineTestId(phase.testId());
                result.put("phaseA", phase.toMap());
                run.setResilienceScore(phase.score());
                run.setSummary(String.format("Playbook Complete: score %d/100 · p99=%.1fms · errors=%.2f%%",
                        phase.score(), phase.p99(), phase.errorRatePct()));
            }

            run.setStatus("COMPLETED");
            run.setCurrentStage("Completed");
            run.setEndedAt(System.currentTimeMillis());
            run.setResultJson(objectMapper.writeValueAsString(result));
            PlaybookRun finished = playbookRepository.save(run);
            broadcastProgress(finished);
        } catch (Exception e) {
            playbookRepository.findById(runId).ifPresent(run -> {
                run.setStatus("FAILED");
                run.setCurrentStage("Error: " + e.getMessage());
                run.setEndedAt(System.currentTimeMillis());
                run.setSummary("Playbook failed: " + e.getMessage());
                playbookRepository.save(run);
                broadcastProgress(run);
            });
        } finally {
            cancelledRuns.remove(runId);
        }
    }

    private record PhaseResult(Long testId, boolean shielded, double p50, double p95, double p99,
                               double errorRatePct, int score, String finalStatus) {
        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("testId", testId);
            m.put("shielded", shielded);
            m.put("p50", p50);
            m.put("p95", p95);
            m.put("p99", p99);
            m.put("errorRatePercent", errorRatePct);
            m.put("resilienceScore", score);
            m.put("status", finalStatus);
            return m;
        }
    }

    private PhaseResult runSinglePhase(Long runId, PlaybookDef def, boolean shielded, String actor) {
        LoadTest cfg = new LoadTest();
        cfg.setName(def.name() + (shielded ? " [Shield ON]" : " [Baseline]"));
        cfg.setTargetUsers(def.targetUsers());
        cfg.setSpawnRate(def.spawnRate());
        cfg.setTrafficProfile(def.trafficProfile());
        cfg.setSlaMaxP99Latency(def.slaMaxP99Ms());
        cfg.setSlaMaxErrorRate(def.slaMaxErrorRatePct());
        cfg.setWarmupSeconds(def.warmupSec());
        cfg.setConsecutiveBreachesRequired(2);
        cfg.setSloTargetPercent(99.9);

        LoadTest started = loadTestController.startTestInternal(cfg, actor);
        sleepQuietly(def.warmupSec() * 1000L);
        if (isCancelled(runId)) {
            loadTestController.stopTestInternal(started, actor);
            return new PhaseResult(started.getId(), shielded, 0, 0, 0, 0, 0, "STOPPED");
        }

        // Inject chaos fault
        ExperimentLaunchRequest chaosReq = new ExperimentLaunchRequest();
        chaosReq.setName(def.key() + " (" + (shielded ? "Shield ON" : "Baseline") + ")");
        chaosReq.setType(def.chaosType());
        chaosReq.setTargetService(def.targetService());
        chaosReq.setScope(def.scope());
        chaosReq.setDurationSeconds(def.chaosDurationSec());
        chaosReq.setIntensity(new LinkedHashMap<>(def.chaosIntensity()));
        try {
            chaosExperimentService.launch(chaosReq, actor);
        } catch (Exception ignored) {
        }

        sleepQuietly(def.chaosDurationSec() * 1000L);
        AggregatedMetrics snapshot = aggregateWindow.aggregate();
        LoadTest stopped = loadTestController.stopTestInternal(started, actor);
        chaosExperimentService.rollbackAllRunning("Playbook phase cleanup");
        chaosExperimentService.resetTargetFaults();

        boolean breached = "FAILED_SLA".equals(stopped.getStatus());
        int score = stopped.getResilienceScore() != null
                ? stopped.getResilienceScore()
                : SlaValidatorService.computeResilienceScore(stopped, snapshot, breached);

        return new PhaseResult(
                stopped.getId(),
                shielded,
                snapshot.getP50(),
                snapshot.getP95(),
                snapshot.getP99(),
                Math.round(snapshot.getErrorRate() * 10000.0) / 100.0,
                score,
                stopped.getStatus());
    }

    private void toggleResilience(boolean enabled) {
        try {
            restClient.post()
                    .uri(targetApiUrl + "/api/products/resilience/toggle?enabled=" + enabled)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ignored) {
        }
    }

    private void updateStage(PlaybookRun run, String stage) {
        run.setCurrentStage(stage);
        playbookRepository.save(run);
        broadcastProgress(run);
    }

    private void broadcastProgress(PlaybookRun run) {
        if (messagingTemplate != null) {
            messagingTemplate.convertAndSend("/topic/playbooks", run);
        }
    }

    private boolean isCancelled(Long runId) {
        return cancelledRuns.contains(runId);
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(Math.max(0L, ms));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Map<String, Object> toLibraryMap(PlaybookDef def) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("key", def.key());
        map.put("name", def.name());
        map.put("description", def.description());
        map.put("mode", def.mode());
        map.put("trafficProfile", def.trafficProfile());
        map.put("targetUsers", def.targetUsers());
        map.put("chaosType", def.chaosType());
        map.put("targetService", def.targetService());
        map.put("estimatedSeconds", ("AB_COMPARE".equals(def.mode()) ? 2 : 1) * (def.warmupSec() + def.chaosDurationSec()) + 4);
        return map;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
