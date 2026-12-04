-- Redesign stage 6 (ADR-0014): several model providers, agent conversations scoped to one mock, and approval-gated actions.
-- The single ai_settings row (V7, ADR-0010) is carried over as one openai-compatible provider; its ciphertext is
-- re-encrypted per provider id at startup (SecurityBootstrap) because the provider id is bound into the encryption
-- context; until then key_last4 is the placeholder '????' and key_enc holds the old ciphertext.

CREATE TABLE ai_providers (
  id             UUID PRIMARY KEY,
  type           VARCHAR(24) NOT NULL CHECK (type IN ('openai-compatible', 'anthropic', 'openai', 'google')),
  name           VARCHAR(64) NOT NULL UNIQUE,
  base_url       VARCHAR(2048) NULL,
  key_enc        TEXT NOT NULL,
  key_last4      VARCHAR(4) NOT NULL,
  status         VARCHAR(16) NOT NULL CHECK (status IN ('connected', 'error')),
  status_message VARCHAR(200) NULL,
  created_at     TIMESTAMPTZ NOT NULL
);

CREATE TABLE ai_defaults (
  id          SMALLINT PRIMARY KEY CHECK (id = 1),
  provider_id UUID NULL REFERENCES ai_providers (id) ON DELETE SET NULL,
  model       VARCHAR(128) NULL,
  effort      VARCHAR(8) NULL CHECK (effort IN ('low', 'medium', 'high'))
);

CREATE TABLE agent_tool_settings (
  tool VARCHAR(32) PRIMARY KEY,
  mode VARCHAR(8) NOT NULL CHECK (mode IN ('ask', 'allow'))
);

CREATE TABLE agent_conversations (
  id          UUID PRIMARY KEY,
  sandbox_id  UUID NOT NULL REFERENCES sandboxes (id) ON DELETE CASCADE,
  provider_id UUID NULL REFERENCES ai_providers (id) ON DELETE SET NULL,
  model       VARCHAR(128) NOT NULL,
  effort      VARCHAR(8) NULL CHECK (effort IN ('low', 'medium', 'high')),
  act_calls   INT NOT NULL DEFAULT 0,
  created_at  TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_agent_conversations_sandbox ON agent_conversations (sandbox_id, created_at DESC);

-- The transcript. role: user | assistant | tool | action. tool_json holds the provider-neutral tool calls or result.
CREATE TABLE agent_messages (
  conversation_id UUID NOT NULL REFERENCES agent_conversations (id) ON DELETE CASCADE,
  seq             INT NOT NULL,
  role            VARCHAR(12) NOT NULL CHECK (role IN ('user', 'assistant', 'tool', 'action')),
  text            TEXT NOT NULL,
  tool_json       TEXT NULL,
  created_at      TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (conversation_id, seq)
);

CREATE TABLE agent_pending_actions (
  id              UUID PRIMARY KEY,
  conversation_id UUID NOT NULL REFERENCES agent_conversations (id) ON DELETE CASCADE,
  step            INT NOT NULL,
  call_id         VARCHAR(128) NOT NULL,
  tool            VARCHAR(32) NOT NULL,
  arguments       TEXT NOT NULL,
  summary         VARCHAR(500) NOT NULL,
  before_json     TEXT NULL,
  after_json      TEXT NULL,
  status          VARCHAR(12) NOT NULL CHECK (status IN ('pending', 'allowed', 'denied', 'expired', 'failed', 'done')),
  result          VARCHAR(1000) NULL,
  decided_by      VARCHAR(64) NULL,
  created_at      TIMESTAMPTZ NOT NULL,
  expires_at      TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_agent_pending_conversation ON agent_pending_actions (conversation_id, step);

INSERT INTO ai_providers (id, type, name, base_url, key_enc, key_last4, status, status_message, created_at)
SELECT gen_random_uuid(), 'openai-compatible', 'Migrated provider', base_url, api_key_enc, '????', 'connected', NULL, updated_at
FROM ai_settings WHERE api_key_enc IS NOT NULL;

INSERT INTO ai_defaults (id, provider_id, model, effort)
SELECT 1, p.id, s.model, NULL FROM ai_settings s JOIN ai_providers p ON p.name = 'Migrated provider' LIMIT 1;

DROP TABLE ai_settings;
