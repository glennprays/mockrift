-- Workbench v2 slice 3: idempotency results per mock/session/endpoint, and the event outbox written by state changes
-- in the same transaction as the record update. Delivery of events is at-least-once (slice 5).
CREATE TABLE mock_idempotency (
  mock_id      UUID NOT NULL,
  session_key  VARCHAR(128) NOT NULL,
  endpoint_id  UUID NOT NULL,
  key_hash     CHAR(64) NOT NULL,
  body_hash    CHAR(64) NOT NULL,
  status       INT NOT NULL,
  headers      JSONB NOT NULL,
  body         TEXT NOT NULL,
  created_at   TIMESTAMPTZ NOT NULL,
  expires_at   TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (mock_id, session_key, endpoint_id, key_hash),
  FOREIGN KEY (mock_id, session_key) REFERENCES mock_sessions (mock_id, session_key) ON DELETE CASCADE
);
CREATE INDEX idx_mock_idempotency_expiry ON mock_idempotency (expires_at);

CREATE TABLE mock_events (
  id           UUID PRIMARY KEY,
  mock_id      UUID NOT NULL REFERENCES mocks (id) ON DELETE CASCADE,
  session_key  VARCHAR(128) NOT NULL,
  resource_id  UUID NOT NULL,
  record_id    VARCHAR(64) NOT NULL,
  event_id     VARCHAR(64) NOT NULL UNIQUE,
  event_type   VARCHAR(64) NOT NULL,
  payload      JSONB NOT NULL,
  callback_url VARCHAR(2048) NULL,
  occurred_at  TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_mock_events_mock ON mock_events (mock_id, occurred_at DESC);
