-- V2: Resilience Platform v2 upgrades
-- Audit trails, traffic profiles, smart SLA windows, error budgets,
-- game-day playbooks (A/B runs), webhook delivery logs, and incident timeline.

ALTER TABLE load_test ADD COLUMN IF NOT EXISTS triggered_by VARCHAR(100);
ALTER TABLE load_test ADD COLUMN IF NOT EXISTS traffic_profile VARCHAR(50) DEFAULT 'CONSTANT';
ALTER TABLE load_test ADD COLUMN IF NOT EXISTS warmup_seconds INTEGER NOT NULL DEFAULT 0;
ALTER TABLE load_test ADD COLUMN IF NOT EXISTS consecutive_breaches_required INTEGER NOT NULL DEFAULT 1;
ALTER TABLE load_test ADD COLUMN IF NOT EXISTS slo_target_percent DOUBLE PRECISION NOT NULL DEFAULT 99.9;
ALTER TABLE load_test ADD COLUMN IF NOT EXISTS resilience_enabled BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE load_test ADD COLUMN IF NOT EXISTS summary_metrics_json VARCHAR(2000);
ALTER TABLE load_test ADD COLUMN IF NOT EXISTS resilience_score INTEGER;
ALTER TABLE load_test ADD COLUMN IF NOT EXISTS max_sustainable_rps DOUBLE PRECISION;

ALTER TABLE chaos_experiment ADD COLUMN IF NOT EXISTS triggered_by VARCHAR(100);
ALTER TABLE chaos_experiment ADD COLUMN IF NOT EXISTS target_service VARCHAR(60) DEFAULT 'target-api';

CREATE TABLE IF NOT EXISTS playbook_run (
    id BIGSERIAL PRIMARY KEY,
    playbook_key VARCHAR(100) NOT NULL,
    name VARCHAR(255) NOT NULL,
    mode VARCHAR(30) NOT NULL DEFAULT 'STANDARD',
    status VARCHAR(40) NOT NULL,
    current_stage VARCHAR(255),
    triggered_by VARCHAR(100),
    started_at BIGINT NOT NULL,
    ended_at BIGINT,
    resilience_score INTEGER,
    baseline_test_id BIGINT,
    shielded_test_id BIGINT,
    result_json VARCHAR(4000),
    summary VARCHAR(1000)
);

CREATE INDEX IF NOT EXISTS idx_playbook_run_started_at ON playbook_run (started_at DESC);

CREATE TABLE IF NOT EXISTS alert_delivery (
    id BIGSERIAL PRIMARY KEY,
    event_type VARCHAR(60) NOT NULL,
    test_id BIGINT,
    webhook_url VARCHAR(500),
    provider VARCHAR(40),
    status VARCHAR(30) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 1,
    http_status INTEGER,
    error_message VARCHAR(500),
    payload_preview VARCHAR(1000),
    created_at BIGINT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_alert_delivery_created_at ON alert_delivery (created_at DESC);

CREATE TABLE IF NOT EXISTS timeline_event (
    id BIGSERIAL PRIMARY KEY,
    test_id BIGINT,
    category VARCHAR(50) NOT NULL,
    severity VARCHAR(20) NOT NULL DEFAULT 'INFO',
    actor VARCHAR(100),
    message VARCHAR(500) NOT NULL,
    details_json VARCHAR(1500),
    occurred_at BIGINT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_timeline_event_test_id ON timeline_event (test_id, occurred_at ASC);
CREATE INDEX IF NOT EXISTS idx_timeline_event_occurred_at ON timeline_event (occurred_at DESC);
