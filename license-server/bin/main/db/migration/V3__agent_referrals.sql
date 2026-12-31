ALTER TABLE app_users DROP CONSTRAINT app_users_role_check;
ALTER TABLE app_users ADD CONSTRAINT app_users_role_check CHECK (role IN ('USER', 'ADMIN', 'AGENT'));
ALTER TABLE agents ADD COLUMN account_user_id UUID UNIQUE REFERENCES app_users(id);
ALTER TABLE app_users ADD COLUMN referred_by_agent_id UUID REFERENCES agents(id);
ALTER TABLE app_users ADD COLUMN first_device_pending BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX app_users_referred_by_agent_idx ON app_users(referred_by_agent_id);
