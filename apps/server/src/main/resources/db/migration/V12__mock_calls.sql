-- Workbench v2 slice 2: one row per call evaluated by the listener or by Send (preview).
-- Bodies are redacted and capped before they are stored; rows older than the request-log retention are purged.
CREATE TABLE mock_calls (
  id          UUID PRIMARY KEY,
  mock_id     UUID NOT NULL REFERENCES mocks (id) ON DELETE CASCADE,
  session_key VARCHAR(128) NOT NULL,
  occurred_at TIMESTAMPTZ NOT NULL,
  method      VARCHAR(8) NOT NULL,
  path        VARCHAR(1024) NOT NULL,
  status      INT NOT NULL,
  duration_ms INT NOT NULL,
  matched     BOOLEAN NOT NULL,
  preview     BOOLEAN NOT NULL DEFAULT FALSE,
  endpoint_id UUID NULL,
  response_id UUID NULL,
  revision    INT NOT NULL,
  scenarios   JSONB NOT NULL DEFAULT '[]'::jsonb,
  explanation JSONB NULL,
  request     JSONB NOT NULL,
  response    JSONB NOT NULL
);
CREATE INDEX idx_mock_calls_mock ON mock_calls (mock_id, occurred_at DESC);
CREATE INDEX idx_mock_calls_endpoint ON mock_calls (endpoint_id, occurred_at DESC);
CREATE INDEX idx_mock_calls_session ON mock_calls (mock_id, session_key, occurred_at DESC);
