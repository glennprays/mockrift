-- Workbench v2 slice 5: durable at-least-once webhook delivery for v2 events (mock_events).
-- One job per (event, target URL); the event id is stable across attempts, each attempt gets its own id.
CREATE TABLE mock_delivery_jobs (
  id               UUID PRIMARY KEY,
  event_row_id     UUID NOT NULL REFERENCES mock_events (id) ON DELETE CASCADE,
  mock_id          UUID NOT NULL REFERENCES mocks (id) ON DELETE CASCADE,
  url              VARCHAR(2048) NOT NULL,
  status           VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'LEASED', 'DONE', 'DEAD', 'CANCELLED')),
  due_at           TIMESTAMPTZ NOT NULL,
  lease_owner      VARCHAR(64) NULL,
  lease_until      TIMESTAMPTZ NULL,
  attempts         INT NOT NULL DEFAULT 0,
  max_attempts     INT NOT NULL DEFAULT 6,
  initial_delay_ms INT NOT NULL DEFAULT 1000,
  max_delay_ms     INT NOT NULL DEFAULT 60000,
  timeout_ms       INT NOT NULL DEFAULT 10000,
  duplicates       INT NOT NULL DEFAULT 0,
  duplicates_sent  INT NOT NULL DEFAULT 0,
  last_error_code  VARCHAR(32) NULL,
  UNIQUE (event_row_id, url)
);
CREATE INDEX idx_mock_delivery_due ON mock_delivery_jobs (due_at, id) WHERE status = 'PENDING';
CREATE INDEX idx_mock_delivery_lease ON mock_delivery_jobs (lease_until) WHERE status = 'LEASED';
CREATE INDEX idx_mock_delivery_mock ON mock_delivery_jobs (mock_id, due_at DESC);

CREATE TABLE mock_delivery_attempts (
  id            UUID PRIMARY KEY,
  job_id        UUID NOT NULL REFERENCES mock_delivery_jobs (id) ON DELETE CASCADE,
  attempt_id    VARCHAR(64) NOT NULL UNIQUE,
  started_at    TIMESTAMPTZ NOT NULL,
  outcome       VARCHAR(24) NOT NULL,
  response_code INT NULL,
  duration_ms   BIGINT NULL,
  timestamp_hdr VARCHAR(20) NOT NULL,
  signature     VARCHAR(80) NULL
);
CREATE INDEX idx_mock_delivery_attempts_job ON mock_delivery_attempts (job_id, started_at);

-- Events that were queued for sending before the response (webhook_early) wait for the call to finish; every other
-- event is queued by the writer of the event itself. A dropped event gets a DEAD job with SUPPRESSED so it shows.
ALTER TABLE mock_events ADD COLUMN queued BOOLEAN NOT NULL DEFAULT FALSE;
