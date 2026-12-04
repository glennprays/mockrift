-- P3-01: the single AI provider configuration (ADR-0010). api_key_enc is AES-256-GCM ciphertext.
CREATE TABLE ai_settings (
  id          SMALLINT PRIMARY KEY CHECK (id = 1),
  base_url    VARCHAR(2048) NOT NULL,
  model       VARCHAR(128) NULL,
  api_key_enc TEXT NULL,
  consent_at  TIMESTAMPTZ NULL,
  updated_at  TIMESTAMPTZ NOT NULL
);
