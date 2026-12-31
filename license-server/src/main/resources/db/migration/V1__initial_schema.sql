CREATE TABLE app_users (
    id UUID PRIMARY KEY,
    login_name VARCHAR(80) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    role VARCHAR(16) NOT NULL CHECK (role IN ('USER', 'ADMIN')),
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'SUSPENDED', 'CLOSED')),
    device_binding_required BOOLEAN NOT NULL DEFAULT FALSE,
    trial_granted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE devices (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_users(id),
    fingerprint CHAR(64) NOT NULL UNIQUE,
    public_key TEXT NOT NULL,
    device_label VARCHAR(120),
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'REVOKED')),
    bound_at TIMESTAMPTZ NOT NULL,
    last_seen_at TIMESTAMPTZ NOT NULL
);

CREATE UNIQUE INDEX one_active_device_per_user
    ON devices(user_id) WHERE status = 'ACTIVE';

CREATE TABLE sessions (
    token_hash CHAR(64) PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_users(id),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX sessions_user_id_idx ON sessions(user_id);

CREATE TABLE device_challenges (
    id UUID PRIMARY KEY,
    device_id UUID NOT NULL REFERENCES devices(id),
    challenge_hash CHAR(64) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE plans (
    id UUID PRIMARY KEY,
    code VARCHAR(32) NOT NULL UNIQUE,
    name VARCHAR(80) NOT NULL,
    duration_seconds BIGINT NOT NULL CHECK (duration_seconds > 0),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE agents (
    id UUID PRIMARY KEY,
    name VARCHAR(120) NOT NULL,
    contact_note VARCHAR(500),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE license_keys (
    id UUID PRIMARY KEY,
    key_hash CHAR(64) NOT NULL UNIQUE,
    plan_id UUID NOT NULL REFERENCES plans(id),
    assigned_agent_id UUID REFERENCES agents(id),
    status VARCHAR(16) NOT NULL CHECK (
        status IN ('AVAILABLE', 'ASSIGNED', 'REDEEMED', 'FROZEN', 'EXPIRED')
    ),
    created_by_admin_id UUID NOT NULL REFERENCES app_users(id),
    batch_id UUID NOT NULL,
    redeemed_by_user_id UUID REFERENCES app_users(id),
    redeemed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX license_keys_batch_id_idx ON license_keys(batch_id);
CREATE INDEX license_keys_assigned_agent_idx ON license_keys(assigned_agent_id);

CREATE TABLE license_state (
    user_id UUID PRIMARY KEY REFERENCES app_users(id),
    source VARCHAR(16) NOT NULL CHECK (source IN ('TRIAL', 'CARD', 'ADMIN')),
    expires_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE license_events (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_users(id),
    source VARCHAR(16) NOT NULL CHECK (source IN ('TRIAL', 'CARD', 'ADMIN')),
    source_id UUID,
    starts_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX license_events_user_id_idx ON license_events(user_id, created_at DESC);

CREATE TABLE system_config (
    config_key VARCHAR(80) PRIMARY KEY,
    config_value VARCHAR(500) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

INSERT INTO system_config(config_key, config_value, updated_at)
VALUES ('trial_duration_seconds', '172800', NOW());

CREATE TABLE audit_logs (
    id UUID PRIMARY KEY,
    actor_user_id UUID NOT NULL REFERENCES app_users(id),
    action VARCHAR(80) NOT NULL,
    target_type VARCHAR(80) NOT NULL,
    target_id VARCHAR(120) NOT NULL,
    details JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX audit_logs_created_at_idx ON audit_logs(created_at DESC);

CREATE TABLE api_rate_limit_buckets (
    bucket_key VARCHAR(180) NOT NULL,
    window_start TIMESTAMPTZ NOT NULL,
    request_count INTEGER NOT NULL,
    PRIMARY KEY (bucket_key, window_start)
);
