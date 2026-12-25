from locust import HttpUser, LoadTestShape, task, between, events
import math
import time
import json
import redis
import os
import threading
import random
from prometheus_client import start_http_server, Counter, Gauge, Histogram

REDIS_HOST = os.getenv("REDIS_HOST", "localhost")
REDIS_PORT = int(os.getenv("REDIS_PORT", 6379))
_redis_pool = None
_redis_pool_lock = threading.Lock()
redis_client = None

# Prometheus exporter configuration
PROM_PORT = int(os.getenv("PROM_PORT", 9189))

# Prometheus metrics exposed at /metrics on PROM_PORT
REQUESTS_TOTAL = Counter(
    "locust_requests_total", "Total HTTP requests", ["method", "status"]
)
FAILURES_TOTAL = Counter(
    "locust_failures_total", "Failed HTTP requests", ["method"]
)
RESPONSE_TIME = Histogram(
    "locust_response_time_seconds",
    "HTTP response time in seconds",
    ["method"],
    buckets=(0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10),
)
CURRENT_RPS = Gauge("locust_current_rps", "Current requests per second")
ACTIVE_USERS = Gauge("locust_active_users", "Active simulated users")
FAIL_RATIO = Gauge("locust_failure_ratio", "Request failure ratio")

# Holds a reference to the Locust runner once a test starts
_runner = {"ref": None}

# Dynamic traffic profile state (updated by Control Plane via POST /api/profile)
_profile_lock = threading.Lock()
_profile_state = {
    "profile": "CONSTANT",       # CONSTANT | SPIKE | STEP_RAMP | WAVE | SOAK
    "target_users": 50,
    "spawn_rate": 10,
    "spike_multiplier": 3,
    "step_size": 15,
    "step_duration_sec": 15,
    "wave_period_sec": 60,
    "get_weight": 3,
    "post_weight": 1,
    "started_at": None,
}

# Per-request latency samples accumulate here and are flushed to Redis as
# periodic aggregates (locust_aggregates) with per-endpoint breakdowns.
_latencies_buffer = []
_endpoint_buffers = {}  # endpoint -> {"latencies": [], "errors": 0, "total": 0}
_buffer_lock = threading.Lock()
_total_requests = 0
_total_errors = 0

# Batched 1-second live telemetry summary (eliminates per-request Redis/WS flood).
_telemetry_lock = threading.Lock()
_sec_requests = 0
_sec_errors = 0
_sec_latency_sum = 0.0
_sec_status_codes = {}
_sec_error_traces = []

AGG_BATCH_SECONDS = float(os.getenv("AGG_BATCH_SECONDS", "2"))
TELEMETRY_INTERVAL_SECONDS = float(os.getenv("TELEMETRY_INTERVAL_SECONDS", "1"))


def _record_sample(endpoint_name, response_time_ms, failed, status_code, trace_id=None):
    global _total_requests, _total_errors
    global _sec_requests, _sec_errors, _sec_latency_sum
    latency_val = float(response_time_ms)
    ep = endpoint_name or "unknown"

    with _buffer_lock:
        _latencies_buffer.append(latency_val)
        _total_requests += 1
        if failed:
            _total_errors += 1

        ep_bucket = _endpoint_buffers.get(ep)
        if ep_bucket is None:
            ep_bucket = {"latencies": [], "errors": 0, "total": 0}
            _endpoint_buffers[ep] = ep_bucket
        ep_bucket["latencies"].append(latency_val)
        ep_bucket["total"] += 1
        if failed:
            ep_bucket["errors"] += 1

    code_key = str(status_code)
    with _telemetry_lock:
        _sec_requests += 1
        _sec_latency_sum += latency_val
        if failed:
            _sec_errors += 1
            if trace_id and len(_sec_error_traces) < 10:
                _sec_error_traces.append({
                    "traceId": trace_id,
                    "endpoint": ep,
                    "status": status_code,
                    "latencyMs": round(latency_val, 1),
                })
        _sec_status_codes[code_key] = _sec_status_codes.get(code_key, 0) + 1


def _publish_telemetry_to_redis():
    """Publish a compact 1-second telemetry summary to locust_metrics."""
    global _sec_requests, _sec_errors, _sec_latency_sum
    last_sent_nonzero = False
    while True:
        time.sleep(TELEMETRY_INTERVAL_SECONDS)
        with _telemetry_lock:
            req_count = _sec_requests
            err_count = _sec_errors
            latency_sum = _sec_latency_sum
            status_codes = dict(_sec_status_codes)
            error_traces = list(_sec_error_traces)
            _sec_requests = 0
            _sec_errors = 0
            _sec_latency_sum = 0.0
            _sec_status_codes.clear()
            _sec_error_traces.clear()

        if req_count == 0 and not last_sent_nonzero:
            continue

        last_sent_nonzero = req_count > 0
        interval = max(TELEMETRY_INTERVAL_SECONDS, 0.1)
        with _profile_lock:
            active_profile = _profile_state["profile"]
        active_users = 0
        runner = _runner["ref"]
        if runner is not None:
            try:
                active_users = getattr(runner, "user_count", 0) or 0
            except Exception:
                active_users = 0

        payload = {
            "type": "summary",
            "timestamp": int(time.time() * 1000),
            "interval_sec": interval,
            "rps": round(req_count / interval, 2),
            "request_count": req_count,
            "error_count": err_count,
            "avg_latency_ms": round(latency_sum / req_count, 2) if req_count > 0 else 0.0,
            "error_rate_percent": round((err_count / req_count) * 100.0, 2) if req_count > 0 else 0.0,
            "status_codes": status_codes,
            "profile": active_profile,
            "active_users": active_users,
            "error_traces": error_traces,
        }
        try:
            client = get_redis()
            if client:
                client.publish("locust_metrics", json.dumps(payload))
        except Exception:
            pass


def _publish_aggregates_to_redis():
    """Flush buffered latency samples + per-endpoint breakdowns to locust_aggregates."""
    global _total_requests, _total_errors
    while True:
        time.sleep(AGG_BATCH_SECONDS)
        with _buffer_lock:
            batch = _latencies_buffer[:]
            total_requests = _total_requests
            total_errors = _total_errors
            endpoints_snapshot = {}
            for ep, bucket in _endpoint_buffers.items():
                endpoints_snapshot[ep] = {
                    "latencies": bucket["latencies"][:],
                    "error_count": bucket["errors"],
                    "total_requests": bucket["total"],
                }
            _latencies_buffer.clear()
            _endpoint_buffers.clear()
            _total_requests = 0
            _total_errors = 0

        if not batch:
            continue

        payload = {
            "timestamp": int(time.time() * 1000),
            "sample_count": len(batch),
            "latencies": batch,
            "error_count": total_errors,
            "total_requests": total_requests,
            "endpoints": endpoints_snapshot,
        }
        try:
            client = get_redis()
            if client:
                client.publish("locust_aggregates", json.dumps(payload))
        except Exception:
            pass


def _publish_stats_loop():
    """Periodically refresh gauge values so Prometheus can scrape them."""
    while True:
        runner = _runner["ref"]
        if runner is not None:
            try:
                stats = runner.stats.total
                CURRENT_RPS.set(stats.current_rps or 0)
                ACTIVE_USERS.set(getattr(runner, "user_count", 0) or 0)
                FAIL_RATIO.set(stats.fail_ratio or 0)
            except Exception:
                pass
        time.sleep(1)


_exporter_started = False


def _start_exporter_threads():
    global _exporter_started
    if not _exporter_started:
        try:
            start_http_server(PROM_PORT)
            print(f"Prometheus exporter listening on :{PROM_PORT}/metrics")
            threading.Thread(target=_publish_stats_loop, daemon=True).start()
            threading.Thread(target=_publish_telemetry_to_redis, daemon=True).start()
            threading.Thread(target=_publish_aggregates_to_redis, daemon=True).start()
            _exporter_started = True
        except Exception as e:
            print("Failed to start Prometheus exporter:", e)


def _register_profile_routes(environment):
    """Attach /api/profile endpoints to Locust's Flask Web UI for dynamic shapes."""
    web_ui = getattr(environment, "web_ui", None)
    if web_ui is None or getattr(web_ui, "app", None) is None:
        return
    app = web_ui.app
    if getattr(app, "_resilience_profile_routes", False):
        return
    app._resilience_profile_routes = True

    from flask import request as flask_request, jsonify

    @app.route("/api/profile", methods=["GET"])
    def get_profile():
        with _profile_lock:
            return jsonify(dict(_profile_state))

    @app.route("/api/profile", methods=["POST"])
    def set_profile():
        data = flask_request.get_json(silent=True) or {}
        with _profile_lock:
            profile = str(data.get("profile", _profile_state["profile"])).strip().upper()
            if profile not in ("CONSTANT", "SPIKE", "STEP_RAMP", "WAVE", "SOAK"):
                profile = "CONSTANT"
            _profile_state["profile"] = profile
            if "target_users" in data:
                _profile_state["target_users"] = max(1, int(data["target_users"]))
            if "spawn_rate" in data:
                _profile_state["spawn_rate"] = max(1, int(data["spawn_rate"]))
            if "spike_multiplier" in data:
                _profile_state["spike_multiplier"] = max(1, min(10, int(data["spike_multiplier"])))
            if "step_size" in data:
                _profile_state["step_size"] = max(1, int(data["step_size"]))
            if "step_duration_sec" in data:
                _profile_state["step_duration_sec"] = max(5, int(data["step_duration_sec"]))
            if "wave_period_sec" in data:
                _profile_state["wave_period_sec"] = max(10, int(data["wave_period_sec"]))
            if "get_weight" in data:
                _profile_state["get_weight"] = max(0, int(data["get_weight"]))
            if "post_weight" in data:
                _profile_state["post_weight"] = max(0, int(data["post_weight"]))
            _profile_state["started_at"] = time.time()
            return jsonify(dict(_profile_state))


@events.init.add_listener
def on_locust_init(environment, **kwargs):
    _runner["ref"] = environment.runner
    _register_profile_routes(environment)
    _start_exporter_threads()


@events.test_start.add_listener
def on_test_start(environment, **kwargs):
    _runner["ref"] = environment.runner
    with _profile_lock:
        _profile_state["started_at"] = time.time()
    _start_exporter_threads()


def get_redis():
    global _redis_pool, redis_client
    if redis_client is None:
        with _redis_pool_lock:
            if redis_client is None:
                try:
                    _redis_pool = redis.ConnectionPool(
                        host=REDIS_HOST,
                        port=REDIS_PORT,
                        db=0,
                        socket_timeout=2.0,
                        max_connections=16,
                    )
                    redis_client = redis.Redis(connection_pool=_redis_pool)
                except Exception:
                    redis_client = None
    return redis_client


@events.request.add_listener
def on_request(request_type, name, response_time, response_length, response, context, exception, start_time, url, **kwargs):
    status = "success" if exception is None else "failure"
    status_code = 0
    trace_id = None
    if response is not None:
        try:
            status_code = getattr(response, 'status_code', 200 if exception is None else 0) or 0
            headers = getattr(response, 'headers', None)
            if headers:
                trace_id = headers.get('X-Trace-Id')
        except Exception:
            status_code = 0
    elif exception is not None:
        status_code = getattr(exception, 'status_code', 0) or 0

    method = request_type or "unknown"
    endpoint_name = name or f"{method} {url or ''}".strip()

    _record_sample(endpoint_name, response_time, status == "failure", status_code, trace_id)

    REQUESTS_TOTAL.labels(method=method, status=str(status_code)).inc()
    if status == "failure":
        FAILURES_TOTAL.labels(method=method).inc()
    RESPONSE_TIME.labels(method=method).observe(response_time / 1000.0)


class DynamicLoadShape(LoadTestShape):
    """
    Supports 5 traffic profiles selectable at runtime from the Control Plane:
    - CONSTANT: flat target_users at spawn_rate
    - SPIKE: Flash-Sale pattern (baseline -> sudden spike -> hold -> recovery)
    - STEP_RAMP: staircase ramp to find the exact max sustainable RPS
    - WAVE: sinusoidal diurnal traffic wave
    - SOAK: steady long-running load
    """

    def tick(self):
        run_time = self.get_run_time()
        with _profile_lock:
            cfg = dict(_profile_state)

        profile = cfg["profile"]
        base_users = max(1, int(cfg["target_users"]))
        spawn_rate = max(1, int(cfg["spawn_rate"]))

        if profile == "SPIKE":
            # 0-15s baseline -> 15-35s flash-sale spike -> 35s+ recovery
            cycle = run_time % 55
            if 15 <= cycle < 35:
                spike_users = min(2000, base_users * int(cfg.get("spike_multiplier", 3)))
                return (spike_users, max(spawn_rate * 3, 25))
            return (base_users, spawn_rate)

        if profile == "STEP_RAMP":
            step_dur = max(5, int(cfg.get("step_duration_sec", 15)))
            step_size = max(1, int(cfg.get("step_size", 15)))
            step_idx = int(run_time // step_dur)
            users = min(2000, max(5, base_users // 2) + step_idx * step_size)
            return (users, max(spawn_rate, step_size))

        if profile == "WAVE":
            period = max(10, int(cfg.get("wave_period_sec", 60)))
            wave = 0.5 * (1.0 + math.sin((2.0 * math.pi * run_time) / period - math.pi / 2.0))
            users = max(1, int(round(base_users * (0.25 + 0.75 * wave))))
            return (users, max(spawn_rate, 10))

        # CONSTANT or SOAK
        return (base_users, spawn_rate)


class MockApiUser(HttpUser):
    wait_time = between(0.5, 1.5)

    @task
    def execute_weighted_request(self):
        with _profile_lock:
            get_w = max(0, int(_profile_state.get("get_weight", 3)))
            post_w = max(0, int(_profile_state.get("post_weight", 1)))
        total_w = get_w + post_w
        if total_w <= 0 or random.randint(1, total_w) <= get_w:
            self._get_products()
        else:
            self._create_product()

    def _get_products(self):
        with self.client.get("/api/products", name="GET /api/products", catch_response=True) as response:
            if response.status_code >= 400:
                response.failure(f"HTTP {response.status_code}")
                return
            # Detect PAYLOAD_CORRUPTION chaos (malformed/truncated JSON)
            try:
                response.json()
                response.success()
            except Exception:
                response.failure("Corrupted JSON payload received")

    def _create_product(self):
        payload = {
            "name": "Load Test Product",
            "price": 99.99,
        }
        self.client.post("/api/products", json=payload, name="POST /api/products")
