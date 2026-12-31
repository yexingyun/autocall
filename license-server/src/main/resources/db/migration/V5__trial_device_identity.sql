-- Stable, pseudonymized installation identity used only for trial eligibility.
CREATE TABLE trial_device_identities (
    identity_hash CHAR(64) PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_users(id),
    created_at TIMESTAMPTZ NOT NULL
);
