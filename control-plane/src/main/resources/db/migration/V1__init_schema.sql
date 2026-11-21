CREATE TABLE IF NOT EXISTS load_test (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(255),
    status VARCHAR(255),
    target_users INTEGER NOT NULL DEFAULT 0,
    spawn_rate INTEGER NOT NULL DEFAULT 0,
    sla_max_p99_latency DOUBLE PRECISION NOT NULL DEFAULT 0,
    sla_max_error_rate DOUBLE PRECISION NOT NULL DEFAULT 0,
    breach_reason VARCHAR(255),
    started_at BIGINT,
    ended_at BIGINT
);

ALTER TABLE load_test ADD COLUMN IF NOT EXISTS ended_at BIGINT;

CREATE INDEX IF NOT EXISTS idx_load_test_status ON load_test (status);
CREATE INDEX IF NOT EXISTS idx_load_test_started_at ON load_test (started_at DESC);

CREATE TABLE IF NOT EXISTS chaos_experiment (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(255),
    type VARCHAR(255),
    scope VARCHAR(255),
    duration_seconds INTEGER NOT NULL DEFAULT 30,
    config_json VARCHAR(1000),
    status VARCHAR(255),
    started_at BIGINT,
    ended_at BIGINT,
    metrics_before_json VARCHAR(1000),
    metrics_after_json VARCHAR(1000),
    sla_breached BOOLEAN NOT NULL DEFAULT FALSE,
    note VARCHAR(255)
);

CREATE INDEX IF NOT EXISTS idx_chaos_exp_status ON chaos_experiment (status);

CREATE TABLE IF NOT EXISTS app_user (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(100) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(50) NOT NULL,
    created_at BIGINT NOT NULL
);
