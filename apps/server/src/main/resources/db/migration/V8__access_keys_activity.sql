-- Redesign stage 1: team password, server-side sessions, named API tokens, append-only Activity,
-- encrypted signing secrets (ADR-0011, ADR-0012).

CREATE TABLE team_credentials (
  id            SMALLINT PRIMARY KEY CHECK (id = 1),
  password_hash VARCHAR(512) NOT NULL,
  updated_at    TIMESTAMPTZ NOT NULL
);

-- id_hash = SHA-256 hex of the opaque session id; the id itself is never stored.
CREATE TABLE auth_sessions (
  id_hash      CHAR(64) PRIMARY KEY,
  csrf_token   VARCHAR(64) NOT NULL,
  display_name VARCHAR(64) NOT NULL,
  created_at   TIMESTAMPTZ NOT NULL,
  last_seen_at TIMESTAMPTZ NOT NULL,
  expires_at   TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_auth_sessions_expires ON auth_sessions (expires_at);

-- token_hash = SHA-256 hex of the token (256-bit random, so a fast hash is sufficient).
CREATE TABLE api_tokens (
  id           UUID PRIMARY KEY,
  name         VARCHAR(64) NOT NULL,
  token_hash   CHAR(64) NOT NULL UNIQUE,
  token_hint   VARCHAR(8) NOT NULL,
  created_by   VARCHAR(64) NOT NULL,
  created_at   TIMESTAMPTZ NOT NULL,
  last_used_at TIMESTAMPTZ NULL,
  revoked_at   TIMESTAMPTZ NULL
);
CREATE UNIQUE INDEX uq_api_tokens_active_name ON api_tokens (lower(name)) WHERE revoked_at IS NULL;

-- sandbox_id carries no foreign key on purpose: the trail outlives its subject.
CREATE TABLE activity (
  id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  occurred_at TIMESTAMPTZ NOT NULL,
  actor_kind  VARCHAR(16) NOT NULL CHECK (actor_kind IN ('user', 'token', 'admin-token', 'agent', 'system', 'local')),
  actor_name  VARCHAR(64) NOT NULL,
  approved_by VARCHAR(64) NULL,
  action      VARCHAR(64) NOT NULL,
  sandbox_id  UUID NULL,
  details     JSONB NOT NULL DEFAULT '{}'::jsonb
);
CREATE INDEX idx_activity_sandbox ON activity (sandbox_id, id DESC);

CREATE FUNCTION activity_append_only() RETURNS trigger AS $$
BEGIN
  RAISE EXCEPTION 'activity is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER activity_no_update_delete
  BEFORE UPDATE OR DELETE ON activity
  FOR EACH ROW EXECUTE FUNCTION activity_append_only();

-- Signing secrets: plaintext rows are encrypted in place at startup (SecurityBootstrap) without
-- changing their value; exactly one of the two columns is set at any time.
ALTER TABLE sandbox_secrets ALTER COLUMN secret DROP NOT NULL;
ALTER TABLE sandbox_secrets ADD COLUMN secret_enc TEXT NULL;
ALTER TABLE sandbox_secrets ADD CONSTRAINT sandbox_secrets_one_form CHECK ((secret IS NULL) <> (secret_enc IS NULL));
