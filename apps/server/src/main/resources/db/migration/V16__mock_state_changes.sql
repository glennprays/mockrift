-- Workbench v2 slice 6: every move of a record to a new state, whatever caused it (time, a call, a scenario), so
-- Traffic can list state changes. Rows older than the request-log retention are purged with the call log.
CREATE TABLE mock_state_changes (
  id            UUID PRIMARY KEY,
  mock_id       UUID NOT NULL REFERENCES mocks (id) ON DELETE CASCADE,
  session_key   VARCHAR(128) NOT NULL,
  resource_name VARCHAR(64) NOT NULL,
  record_id     VARCHAR(64) NOT NULL,
  from_state    VARCHAR(32) NULL,
  to_state      VARCHAR(32) NOT NULL,
  emits         VARCHAR(64) NULL,
  scenarios     JSONB NOT NULL DEFAULT '[]'::jsonb,
  occurred_at   TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_mock_state_changes_mock ON mock_state_changes (mock_id, occurred_at DESC);
