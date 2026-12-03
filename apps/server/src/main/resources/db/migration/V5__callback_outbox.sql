-- P2-02: durable callback outbox (ADR-0008). A webhook_event and its delivery_job
-- are inserted in the same transaction as the state change that caused them.
ALTER TABLE scheduled_transitions
  ADD COLUMN emit_webhook    VARCHAR(32) NULL,
  ADD COLUMN emit_event_type VARCHAR(64) NULL,
  ADD COLUMN emit_url        VARCHAR(2048) NULL,
  ADD COLUMN emit_max_attempts     INT NULL,
  ADD COLUMN emit_initial_delay_ms INT NULL,
  ADD COLUMN emit_max_delay_ms     INT NULL,
  ADD COLUMN emit_timeout_ms       INT NULL;

CREATE TABLE sandbox_secrets (
  sandbox_id UUID PRIMARY KEY REFERENCES sandboxes (id) ON DELETE CASCADE,
  secret     VARCHAR(128) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE webhook_events (
  id             UUID PRIMARY KEY,
  run_id         UUID NOT NULL REFERENCES simulation_runs (id) ON DELETE CASCADE,
  instance_id    UUID NOT NULL REFERENCES simulation_instances (id) ON DELETE CASCADE,
  transition_seq INT NOT NULL,
  event_id       VARCHAR(64) NOT NULL UNIQUE,
  webhook_name   VARCHAR(32) NOT NULL,
  event_type     VARCHAR(64) NOT NULL,
  payload        TEXT NOT NULL,
  occurred_at    TIMESTAMPTZ NOT NULL,
  UNIQUE (run_id, instance_id, transition_seq)
);

CREATE TABLE delivery_jobs (
  id               UUID PRIMARY KEY,
  event_id         UUID NOT NULL REFERENCES webhook_events (id) ON DELETE CASCADE,
  url              VARCHAR(2048) NOT NULL,
  status           VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'LEASED', 'DONE', 'DEAD', 'CANCELLED')),
  due_at           TIMESTAMPTZ NOT NULL,
  lease_owner      VARCHAR(64) NULL,
  lease_until      TIMESTAMPTZ NULL,
  attempts         INT NOT NULL DEFAULT 0,
  max_attempts     INT NOT NULL,
  initial_delay_ms INT NOT NULL,
  max_delay_ms     INT NOT NULL,
  timeout_ms       INT NOT NULL,
  last_error_code  VARCHAR(32) NULL
);

CREATE INDEX idx_delivery_jobs_due ON delivery_jobs (due_at, id) WHERE status = 'PENDING';
CREATE INDEX idx_delivery_jobs_lease ON delivery_jobs (lease_until) WHERE status = 'LEASED';
CREATE INDEX idx_delivery_jobs_event ON delivery_jobs (event_id);
CREATE INDEX idx_webhook_events_run ON webhook_events (run_id, occurred_at DESC);

CREATE TABLE delivery_attempts (
  id            UUID PRIMARY KEY,
  job_id        UUID NOT NULL REFERENCES delivery_jobs (id) ON DELETE CASCADE,
  attempt_id    VARCHAR(64) NOT NULL UNIQUE,
  started_at    TIMESTAMPTZ NOT NULL,
  finished_at   TIMESTAMPTZ NULL,
  outcome       VARCHAR(24) NOT NULL,
  response_code INT NULL,
  duration_ms   BIGINT NULL
);

CREATE INDEX idx_delivery_attempts_job ON delivery_attempts (job_id, started_at);
