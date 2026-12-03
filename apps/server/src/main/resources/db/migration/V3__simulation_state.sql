-- P2-01: per-instance state. A run binds instances to one published revision.
CREATE TABLE simulation_runs (
  id             UUID PRIMARY KEY,
  sandbox_id     UUID NOT NULL REFERENCES sandboxes (id) ON DELETE CASCADE,
  revision_id    UUID NOT NULL REFERENCES sandbox_revisions (id) ON DELETE CASCADE,
  status         VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'ENDED')),
  instance_count INT NOT NULL DEFAULT 0 CHECK (instance_count >= 0),
  started_at     TIMESTAMPTZ NOT NULL,
  ended_at       TIMESTAMPTZ NULL
);

-- At most one ACTIVE run per sandbox.
CREATE UNIQUE INDEX uq_simulation_runs_active ON simulation_runs (sandbox_id) WHERE status = 'ACTIVE';

CREATE TABLE simulation_instances (
  id          UUID PRIMARY KEY,
  run_id      UUID NOT NULL REFERENCES simulation_runs (id) ON DELETE CASCADE,
  entity_type VARCHAR(32) NOT NULL,
  entity_key  VARCHAR(64) NOT NULL,
  state       VARCHAR(32) NOT NULL,
  version     BIGINT NOT NULL DEFAULT 0,
  created_at  TIMESTAMPTZ NOT NULL,
  updated_at  TIMESTAMPTZ NOT NULL,
  UNIQUE (run_id, entity_type, entity_key)
);

CREATE INDEX idx_simulation_instances_run_created ON simulation_instances (run_id, created_at DESC, id);

CREATE TABLE scheduled_transitions (
  id             UUID PRIMARY KEY,
  instance_id    UUID NOT NULL REFERENCES simulation_instances (id) ON DELETE CASCADE,
  seq            INT NOT NULL,
  expected_state VARCHAR(32) NOT NULL,
  target_state   VARCHAR(32) NOT NULL,
  due_at         TIMESTAMPTZ NOT NULL,
  status         VARCHAR(16) NOT NULL CHECK (status IN ('WAITING', 'PENDING', 'DONE', 'SKIPPED', 'CANCELLED')),
  completed_at   TIMESTAMPTZ NULL,
  UNIQUE (instance_id, seq)
);

CREATE INDEX idx_scheduled_transitions_due ON scheduled_transitions (due_at, id) WHERE status = 'PENDING';
