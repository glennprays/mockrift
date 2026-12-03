-- P2-01a: Idempotency-Key on create endpoints (ADR-0007). Scoped to a run:
-- a republish starts a new run and the old run's records go with it.
CREATE TABLE idempotency_records (
  id               UUID PRIMARY KEY,
  run_id           UUID NOT NULL REFERENCES simulation_runs (id) ON DELETE CASCADE,
  key_hash         CHAR(64) NOT NULL,   -- sha256(endpointRef || '\n' || key); the key itself is never stored
  request_hash     CHAR(64) NOT NULL,   -- sha256(method || '\n' || url || '\n' || body)
  -- Deferred: the record is claimed before its instance is inserted in the same transaction.
  instance_id      UUID NOT NULL REFERENCES simulation_instances (id) ON DELETE CASCADE DEFERRABLE INITIALLY DEFERRED,
  response_status  SMALLINT NULL,       -- NULL while the first request is in flight
  response_headers TEXT NULL,           -- JSON array of [name, value] pairs
  response_body    BYTEA NULL,
  created_at       TIMESTAMPTZ NOT NULL,
  completed_at     TIMESTAMPTZ NULL,
  expires_at       TIMESTAMPTZ NOT NULL,
  UNIQUE (run_id, key_hash)
);

CREATE INDEX idx_idempotency_records_expires ON idempotency_records (expires_at);
