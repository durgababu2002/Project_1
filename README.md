# 🛡️ API Resilience & Chaos Engineering Engine v2

> A distributed, Spring Boot–driven platform for high-concurrency API stress testing, real-time nearest-rank SLA & SRE Error Budget enforcement, multi-service & TCP chaos fault injection, 5-pattern live-tunable Resilience4j protection, automated A/B Game-Day Playbooks, and OpenTelemetry tracing.

![Java](https://img.shields.io/badge/Java-17-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.0.7-brightgreen)
![Resilience4j](https://img.shields.io/badge/Resilience4j-5%20Patterns-blue)
![Spring Security](https://img.shields.io/badge/Spring%20Security-JWT%20RBAC-red)
![Flyway](https://img.shields.io/badge/Flyway-PostgreSQL%20V2-informational)
![OpenTelemetry](https://img.shields.io/badge/OpenTelemetry-Jaeger%20OTLP-purple)
![Docker](https://img.shields.io/badge/Docker-10%20Containers-2496ED)

---

## 📖 Table of Contents
1. [What is This Project?](#-what-is-this-project)
2. [Key Java & Spring Boot Engineering Highlights](#-key-java--spring-boot-engineering-highlights)
3. [System Architecture & Container Ecosystem](#-system-architecture--container-ecosystem)
4. [Life of a Load Test & Auto-Remediation](#-life-of-a-load-test--auto-remediation)
5. [The SLA Engine & Resilience4j Shield](#-the-sla-engine--resilience4j-shield)
6. [Observability Stack (Prometheus, Grafana & Jaeger)](#-observability-stack-prometheus--grafana)
7. [Getting Started (One-Command Setup)](#-getting-started-one-command-setup)
8. [Hands-On Demo Walkthrough](#-hands-on-demo-walkthrough)
9. [REST API, Auth & WebSocket Reference](#-rest-api-auth--websocket-reference)
10. [Running Tests & JaCoCo Coverage](#-running-tests--jacoco-coverage)
11. [Project Directory Layout](#-project-directory-layout)

---

## 🌟 What is This Project?

Imagine an e-commerce service during a flash sale. If a downstream service slows down or starts failing, requests pile up, threads saturate, and the service crashes. Teams usually discover these failure modes **after** hitting production.

The **API Resilience Engine v2** is a self-contained resilience laboratory and automated safety net that lets engineers:
1. **Simulate Realistic Traffic Shapes**: Drive configurable Locust load profiles (`CONSTANT`, `SPIKE` Flash Sale, `STEP_RAMP` Breakpoint Finder, `WAVE`, `SOAK`) with per-endpoint latency breakdowns.
2. **Inject Multi-Service & TCP Chaos**: Trigger **9 time-boxed application faults** (`NETWORK_LATENCY`, `TAIL_LATENCY`, `HTTP_5XX`, `HTTP_4XX`, `CPU_SPIKE`, `MEMORY_SPIKE`, `DB_POOL_EXHAUSTION`, `PAYLOAD_CORRUPTION`, `SLOW_DRIP`) against either `target-api` or downstream `inventory-api`, plus real **TCP network chaos via Toxiproxy**.
3. **Enforce Smart SLAs & SRE Error Budgets**: Compute exact nearest-rank percentiles (`p50`, `p95`, `p99`, `min`, `max`) globally and per-endpoint, with warmup grace windows, consecutive-breach confirmation, and live **Error Budget / Burn-Rate** tracking.
4. **Run Automated A/B Game-Day Playbooks & CI Gates**: Launch one-click A/B showdowns (Resilience4j OFF vs. ON), generate **0–100 Resilience Scores**, export **Markdown Incident Post-Mortems**, and run `scripts/chaos-gate.py` in GitHub Actions.
5. **Tune 5 Resilience4j Patterns Live**: Toggle and dynamically reconfigure **Circuit Breaker + Bulkhead + Retry (w/ Exponential Backoff) + Rate Limiter + Time Limiter** on `target-api` without restarting containers.

---

## ⚙️ Key Java & Spring Boot Engineering Highlights

- **High-Throughput Telemetry Pipeline**: Eliminated per-request Redis Pub/Sub & WebSocket flooding by aggregating 1-second summaries in Locust (`type: "summary"`) and streaming live SLA percentiles from the Control Plane over STOMP `/topic/sla` instead of polling.
- **Lock-Light Sliding Window (`AggregateWindow`)**: Uses `ArrayDeque` for $O(1)$ head eviction and a `ReentrantReadWriteLock`; snapshots are copied into primitive `long[]` arrays and sorted via `Arrays.sort` outside the lock so percentile calculations never block incoming ingestion.
- **Bounded Timeouts & `@Async` Remediation**: Uses Spring's `RestClient` with explicit connect/read timeouts (`2s`/`3s`) and a dedicated `ThreadPoolTaskExecutor` (`alertExecutor`) so slow external webhooks never stall the SLA validator thread.
- **Resilience4j Protection (`ProductResilienceService`)**: Toggleable Circuit Breaker, Bulkhead, and Retry with Micrometer metrics and cached catalog fallback (explicitly ignoring 4xx client errors so they do not trip the breaker).
- **Stateless JWT RBAC & RFC 7807 Errors**: Spring Security OAuth2 Resource Server (`NimbusJwtEncoder`/`NimbusJwtDecoder` with HS256) enforcing `ROLE_VIEWER` vs `ROLE_ENGINEER`, Jakarta Bean Validation (`@Valid`), and `@RestControllerAdvice` returning standardized `ProblemDetail` responses.
- **Production Persistence**: Versioned **Flyway** SQL migrations (`V1__init_schema.sql`) with `spring.jpa.hibernate.ddl-auto=validate`, indexed status queries (`findByStatus`), and Spring Data JPA `Pageable` history endpoints.
- **Interactive OpenAPI Docs**: `springdoc-openapi` Swagger UI on both `control-plane` (`:8080/swagger-ui.html`) and `target-api` (`:8081/swagger-ui.html`).

---

## 🏗️ System Architecture & Container Ecosystem

The platform runs as **7 Docker containers** on `resilience_net` with PostgreSQL and Redis healthchecks:

```mermaid
graph TD
    subgraph Browser ["Client Layer (User Interface)"]
        UI["💻 Telemetry Dashboard<br/>(Chart.js + STOMP + JWT Auth)"]
    end

    subgraph CoreServices ["Core Application Layer"]
        CP["⚙️ Control Plane (:8080)<br/>Spring Boot 4 · Java 17<br/>JWT RBAC · Flyway · SLA Engine · Swagger"]
        TAPI["🎯 Target API (:8081)<br/>Spring Boot 4 · Java 17<br/>Chaos Injector · Resilience4j Shield · Swagger"]
        LG["⚡ Load Generator (:8089 & :9189)<br/>Python Locust Swarm<br/>1s Summary + 2s Latency Batches · Prom Exporter"]
    end

    subgraph StorageLayer ["Persistence & Messaging Layer"]
        DB[("🐘 PostgreSQL (:5432)<br/>Flyway Schema · Users · Tests · Chaos Runs")]
        CACHE[("⚡ Redis (:6379)<br/>Pub/Sub: locust_metrics & locust_aggregates")]
    end

    subgraph ObservabilityLayer ["Observability Stack"]
        PROM["🔥 Prometheus (:9090)<br/>5s Scrapes · Alert Rules"]
        GRAF["📊 Grafana (:3000)<br/>Pre-provisioned Dashboards"]
    end

    UI <-->|"STOMP /ws (/topic/metrics, /topic/sla, /topic/alerts)"| CP
    UI -->|"JWT Login & Protected Controls (:8080/api)"| CP
    UI -->|"Quick Chaos Sliders (:8081)"| TAPI

    LG -->|"HTTP Load Traffic"| TAPI
    LG -->|"1s Summary + 2s Raw Latency Batches"| CACHE

    CP <-->|"JPA + Flyway"| DB
    CP <-->|"Redis Pub/Sub Listeners"| CACHE
    CP -->|"Swarm Start/Stop (:8089)"| LG
    CP -->|"Chaos Orchestration & Resilience4j Proxy (:8081)"| TAPI

    PROM -->|"Scrapes /actuator/prometheus (:8080)"| CP
    PROM -->|"Scrapes /actuator/prometheus (:8081)"| TAPI
    PROM -->|"Scrapes /metrics (:9189)"| LG
    GRAF -->|"PromQL Queries"| PROM
```

### Service Breakdown (10-Container Ecosystem)

| Service | Container | Stack | Port(s) | Responsibility |
| :--- | :--- | :--- | :--- | :--- |
| **Control Plane** | `resilience_control` | Spring Boot 4, Java 17 | `8080` | JWT RBAC, audit trails, Playbook A/B engine, Smart SLA & Error Budgets, Toxiproxy bridge, Post-Mortem generator, Slack/Discord webhook delivery log. |
| **Target API** | `resilience_target` | Spring Boot 4, Java 17 | `8081` | Product catalog microservice with 9 chaos faults, downstream `inventory-api` enrichment, and live-tunable 5-pattern Resilience4j Shield. |
| **Inventory API** | `resilience_inventory` | Spring Boot 4, Java 17 | `8082` | Downstream warehouse stock microservice with independent chaos injection & W3C trace propagation for multi-hop cascading failure drills. |
| **Toxiproxy** | `resilience_toxiproxy` | Shopify Toxiproxy 2.9 | `8474`, `18081` | Real TCP/network-layer fault proxy (latency, bandwidth caps, TCP `reset_peer`, packet slicing). |
| **Jaeger (OTLP)** | `resilience_jaeger` | Jaeger All-in-One 1.58 | `16686`, `4318` | OpenTelemetry trace collector & UI visualizing cross-service request spans (`control-plane` ↔ `target-api` ↔ `inventory-api`). |
| **Load Generator** | `resilience_locust` | Python 3.11, Locust | `8089`, `9189` | Dynamic `LoadTestShape` traffic profiles (`CONSTANT`, `SPIKE`, `STEP_RAMP`, `WAVE`, `SOAK`), per-endpoint Redis telemetry, Prometheus exporter. |
| **PostgreSQL** | `resilience_postgres` | PostgreSQL 15 Alpine | `5432` | Flyway V1+V2 schema for `load_test`, `chaos_experiment`, `playbook_run`, `alert_delivery`, `timeline_event`, and `app_user`. |
| **Redis** | `resilience_redis` | Redis 7 Alpine | `6379` | Pub/Sub message broker decoupling Locust telemetry from the Control Plane. |
| **Prometheus** | `resilience_prometheus` | Prometheus v2.53 | `9090` | Scrapes Spring Actuator across all 3 Java services + Locust every 5s; evaluates SRE fast-burn & downstream error alert rules. |
| **Grafana** | `resilience_grafana` | Grafana 10.4 | `3000` | Auto-provisioned datasource and *Resilience Engine Overview* dashboard. |

---

## 🔄 Life of a Load Test & Auto-Remediation

```mermaid
sequenceDiagram
    autonumber
    actor User as Engineer (Browser)
    participant CP as Control Plane (:8080)
    participant DB as PostgreSQL
    participant LG as Load Generator (:8089)
    participant TAPI as Target API (:8081)
    participant Redis as Redis Pub/Sub

    User->>CP: POST /api/auth/login (engineer / engineer123)
    CP-->>User: 200 OK { token: "eyJ..." }
    User->>CP: POST /api/tests/start (Bearer JWT, users=50, p99=500ms, err=1%)
    CP->>DB: INSERT INTO load_test (status=RUNNING)
    CP->>LG: POST /swarm (user_count=50, spawn_rate=10)

    loop Every Request
        LG->>TAPI: GET /api/products or POST /api/products
        TAPI-->>LG: HTTP 200 OK (or Resilience4j fallback if enabled)
    end

    loop Every 1s / 2s
        LG->>Redis: PUBLISH locust_metrics (1s summary) & locust_aggregates (2s batch)
        Redis-->>CP: Listeners ingest into AggregateWindow
        CP-->>User: STOMP /topic/metrics & /topic/sla
    end

    Note over CP: SlaValidatorService checks every 5s
    rect rgb(255, 230, 230)
        Note over CP,User: 🚨 SLA BREACH: Auto-Remediation
        CP->>DB: UPDATE load_test SET status='FAILED_SLA', ended_at=...
        CP->>LG: GET /stop
        CP->>TAPI: POST /api/products/chaos/reset
        CP-->>User: STOMP /topic/alerts
        CP->>CP: @Async WebhookAlertService (non-blocking POST)
    end
```

---

## 🛡️ The SLA Engine & Resilience4j Shield

### Nearest-Rank Percentiles (`AggregateWindow` + `AggregatedMetrics`)
- Samples from the past **30 seconds** are maintained in `ArrayDeque`s guarded by a `ReentrantReadWriteLock`.
- During evaluation, latencies are copied into a primitive `long[]` and sorted outside the lock via Dual-Pivot Quicksort (`Arrays.sort`), then indexed by:
  $$k = \left\lceil \frac{P}{100} \times N \right\rceil$$

### Resilience4j Protection (`ProductResilienceService`)
When **Resilience4j Shield** is enabled on `target-api`, `GET /api/products` is decorated with **Circuit Breaker → Bulkhead → Retry**:
- **Retry**: 2 attempts (50ms backoff) on HTTP `5xx` errors.
- **Bulkhead**: Caps concurrent catalog executions at `25` calls.
- **Circuit Breaker**: 20-call count-based sliding window, opens at `>= 40%` failure rate or `>= 50%` slow calls (`> 500ms`) after 10 calls, waits `10s` before probing in `HALF_OPEN`.
- **Fallback**: Returns the last known healthy cached product catalog with `X-Resilience-Fallback: true` on `5xx`/`503`/`CallNotPermittedException` while letting `4xx` client errors pass through.

---

## 📈 Observability Stack (Prometheus & Grafana)

- **Prometheus (`http://localhost:9090`)**: Scrapes `/actuator/prometheus` on both Spring Boot services (JVM, HTTP histograms, Chaos gauges, Resilience4j CircuitBreaker/Bulkhead/Retry metrics) and `:9189/metrics` on Locust.
- **Grafana (`http://localhost:3000`)**: Login with `admin` / `admin` and open **Dashboards → Resilience Engine Overview**.
- **Swagger UI**:
  - Control Plane: [http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html) (click **Authorize** and paste your JWT from `/api/auth/login`)
  - Target API: [http://localhost:8081/swagger-ui.html](http://localhost:8081/swagger-ui.html)

---

## 🚀 Getting Started (One-Command Setup)

### Prerequisites
- **Docker Desktop** running (Windows, macOS, or Linux).
- *(Optional for local Java tests without Docker build)*: JDK 17.

### Start the 7-Container Stack
```bash
docker compose up --build
```

Verify all 7 services are healthy/up:
```bash
docker compose ps
```

Open the dashboard at **[http://localhost:8080](http://localhost:8080)**.

### Seeded Demo Accounts
| Username | Password | Role | Permissions |
| :--- | :--- | :--- | :--- |
| `engineer` | `engineer123` | `ENGINEER` | Full access: start/stop tests, launch/rollback chaos, toggle Resilience4j |
| `viewer` | `viewer123` | `VIEWER` | Read-only telemetry & history (`403 Forbidden` on mutations) |

---

## 🎮 Hands-On Demo Walkthrough

> **Step 0**: Open [http://localhost:8080](http://localhost:8080) and click **Sign In** in the header (pre-filled with `engineer` / `engineer123`).

### Scenario 1: Healthy Baseline Load Test
1. Keep defaults (`50` Virtual Users, `10/s` Spawn Rate, `p99 <= 500ms`, `err <= 1%`).
2. Click **Start Load Test** and watch live Throughput, Avg vs. p99 chart, and SLA percentiles stream over WebSocket.
3. Click **Stop Test** and view the recorded run in **Load Test History**.

### Scenario 2: Database Latency Spike & Auto-Remediation
1. Start a load test.
2. Slide **Inject DB Latency** to **600 ms** (or launch `NETWORK_LATENCY` from **Chaos Game-Day**).
3. Within 5s, `SlaValidatorService` detects `p99 > 500 ms`, stops Locust, resets chaos, persists `FAILED_SLA`, and pushes a live alert banner.

### Scenario 3: Chaos Game-Day + Resilience4j Before vs. After
1. **Without Shield (Fail)**: Ensure **Resilience4j Shield** is `DISABLED`. Start a load test and launch `DB_POOL_EXHAUSTION` (or `HTTP_5XX` at 50%). Errors spike and the SLA engine aborts the run.
2. **With Shield (Survive)**: Click **Enable Shield** in the **Resilience4j Shield** panel, start a new load test, and launch `HTTP_5XX` (or `DB_POOL_EXHAUSTION`) again. Watch the Circuit Breaker transition `CLOSED → OPEN`, **Fallbacks** increment, and `GET /api/products` continue serving `200 OK` cached responses without breaching the SLA.

### Scenario 4: Role-Based Access Control (`403 Forbidden`)
1. Sign out and sign in as `viewer` / `viewer123`.
2. Viewing live metrics and paginated history works, while clicking **Start Load Test** or **Launch Chaos Experiment** is rejected with `403 Forbidden`.

---

## 🔌 REST API, Auth & WebSocket Reference

### 1. Control Plane (`http://localhost:8080`)

#### Authentication
| Method | Endpoint | Access | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/auth/login` | Public | Authenticates user and returns HS256 JWT (`{ token, username, role, expiresInSeconds }`). |
| `POST` | `/api/auth/register` | Public | Registers a new `VIEWER` or `ENGINEER` with BCrypt password hashing. |
| `GET` | `/api/auth/me` | Authenticated | Returns current principal and granted roles. |

#### Load Tests & SLA
| Method | Endpoint | Access | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/tests` | Public | Lists all historical load tests (newest first). |
| `GET` | `/api/tests/paged?page=0&size=10` | Public | Paginated load test history (`Page<LoadTest>`). |
| `POST` | `/api/tests/start` | `ROLE_ENGINEER` | Validates & starts a Locust load test with SLA thresholds. |
| `POST` | `/api/tests/{id}/stop` | `ROLE_ENGINEER` | Stops a running test and records `endedAt`. |
| `GET` | `/api/sla/status` | Public | Latest 30s sliding-window SLA percentiles and error rate. |
| `WS` | `/ws` | Public | STOMP topics: `/topic/metrics`, `/topic/sla`, `/topic/alerts`. |

#### Chaos Game-Day & Resilience4j Proxy
| Method | Endpoint | Access | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/chaos/library` | Public | Returns the 6 supported fault definitions and defaults. |
| `GET` | `/api/chaos/experiments` | Public | Lists all chaos experiment runs. |
| `GET` | `/api/chaos/experiments/paged?page=0&size=10` | Public | Paginated chaos experiment history. |
| `POST` | `/api/chaos/experiments` | `ROLE_ENGINEER` | Launches a validated, time-boxed chaos experiment. |
| `POST` | `/api/chaos/experiments/{id}/stop` | `ROLE_ENGINEER` | Stops and rolls back one running experiment. |
| `POST` | `/api/chaos/experiments/rollback-all` | `ROLE_ENGINEER` | Panic rollback: stops all running experiments & resets Target API faults. |
| `GET` | `/api/resilience/status` | Public | Live Resilience4j Circuit Breaker / Bulkhead / fallback metrics from `target-api`. |
| `POST` | `/api/resilience/toggle?enabled=true` | `ROLE_ENGINEER` | Enables or disables Resilience4j protection on `target-api`. |
| `POST` | `/api/resilience/reset` | `ROLE_ENGINEER` | Resets the Circuit Breaker state back to `CLOSED`. |

### 2. Target API (`http://localhost:8081`)
| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `GET` | `/api/products` | Returns product catalog (protected by Resilience4j when enabled). |
| `POST` | `/api/products` | Creates a product in the bounded concurrent catalog. |
| `POST` | `/api/products/chaos/experiment` | Injects a time-boxed, scoped fault (`ChaosSpec`). |
| `GET` | `/api/products/chaos/status` | Active fault snapshot. |
| `POST` | `/api/products/chaos/delay?ms=400` | Legacy direct latency injection. |
| `POST` | `/api/products/chaos/errors?active=true&ratePercent=20` | Legacy direct 500 error injection. |
| `POST` | `/api/products/chaos/reset` | Immediately clears all active chaos faults. |
| `GET` / `POST` | `/api/products/resilience/{status,toggle,reset}` | Direct Resilience4j controls. |

---

## 🧪 Running Tests & JaCoCo Coverage

```bash
# Target API tests + JaCoCo XML/HTML coverage report
cd target-api
./gradlew test jacocoTestReport

# Control Plane tests + JaCoCo report (requires Docker running for Testcontainers tests)
cd ../control-plane
./gradlew test jacocoTestReport
```

If Docker is not running locally, run the unit & security tests directly (`jacocoTestReport` runs automatically via `finalizedBy`):
```bash
./gradlew test \
  --tests "*AggregatedMetricsTest" \
  --tests "*AggregateWindowTest" \
  --tests "*AuthAndSecurityTest" \
  --tests "*ChaosExperimentServiceTest" \
  --tests "*JwtTokenServiceTest" \
  --tests "*SlaValidatorServiceTest"
```

CI runs automatically on GitHub Actions via [`.github/workflows/ci.yml`](file:///c:/Users/durga/Desktop/Chinna/Project_1/.github/workflows/ci.yml). For interview talking points and resume bullets, see [`INTERVIEW_PREP.md`](file:///c:/Users/durga/Desktop/Chinna/Project_1/INTERVIEW_PREP.md).

---

## 📁 Project Directory Layout

```text
Project_1/
├── .github/workflows/ci.yml        # GitHub Actions CI (Gradle, Testcontainers, JaCoCo, Docker)
├── control-plane/                  # Spring Boot 4 orchestrator (:8080)
│   ├── src/main/java/com/example/control_plane/
│   │   ├── AggregateWindow.java        # ArrayDeque + ReentrantReadWriteLock sliding window
│   │   ├── AggregatedMetrics.java      # Primitive long[] nearest-rank percentile math
│   │   ├── AuthController.java         # /api/auth/login, /register, /me
│   │   ├── ChaosController.java        # Game-day REST API + pagination + panic rollback
│   │   ├── ChaosExperimentService.java # Time-boxed chaos orchestrator + before/after snapshots
│   │   ├── ControlPlaneConfig.java     # Timeout-bounded RestClient + @Async alertExecutor
│   │   ├── GlobalExceptionHandler.java # @RestControllerAdvice (RFC 7807 ProblemDetail)
│   │   ├── JwtTokenService.java        # HS256 JWT generation & decoding
│   │   ├── LoadTestController.java     # Test lifecycle + Pageable history
│   │   ├── OpenApiConfig.java          # Swagger UI + bearerAuth configuration
│   │   ├── ResilienceProxyController.java # Proxy for target-api Resilience4j controls
│   │   ├── SecurityConfig.java         # Stateless OAuth2 Resource Server + RBAC
│   │   ├── SlaStatusController.java    # REST + /topic/sla WebSocket broadcaster
│   │   ├── SlaValidatorService.java    # 5s SLA evaluator & auto-remediation loop
│   │   └── WebhookAlertService.java    # @Async outbound webhook delivery
│   └── src/main/resources/
│       ├── db/migration/V1__init_schema.sql # Flyway PostgreSQL schema
│       └── static/                     # Synced dashboard static bundle
├── target-api/                     # Spring Boot 4 target microservice (:8081)
│   └── src/main/java/com/example/target_api/
│       ├── ChaosService.java           # 6 time-boxed faults + ThreadLocalRandom + gauges
│       ├── MockController.java         # ConcurrentLinkedDeque catalog + Resilience4j headers
│       ├── ProductResilienceService.java # CircuitBreaker + Bulkhead + Retry + fallback
│       └── TargetOpenApiConfig.java    # Swagger UI configuration
├── load-generator/                 # Python Locust load generator (:8089, :9189)
│   └── locustfile.py               # 1s Redis telemetry summaries + 2s latency batches
├── dashboard/                      # Frontend UI (synced with control-plane/static)
├── monitoring/                     # Prometheus & Grafana provisioning
├── docker-compose.yml              # 7-container cluster with healthchecks
├── INTERVIEW_PREP.md               # Java/Spring Boot interview Q&A, resume bullets, demo script
└── README.md
