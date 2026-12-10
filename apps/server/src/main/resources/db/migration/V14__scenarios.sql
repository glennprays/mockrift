-- Workbench v2 slice 4: scenarios for everyone, deterministic per-session effect counters, scenario flags on events.
CREATE TABLE mock_scenario_activations (
  id           UUID PRIMARY KEY,
  mock_id      UUID NOT NULL REFERENCES mocks (id) ON DELETE CASCADE,
  scenario_id  UUID NOT NULL,
  by_name      VARCHAR(64) NOT NULL,
  activated_at TIMESTAMPTZ NOT NULL,
  until        TIMESTAMPTZ NULL,
  ended_at     TIMESTAMPTZ NULL
);
-- A scenario is on for everyone at most once at a time.
CREATE UNIQUE INDEX uq_scenario_activation_active ON mock_scenario_activations (mock_id, scenario_id) WHERE ended_at IS NULL;
CREATE INDEX idx_scenario_activation_until ON mock_scenario_activations (until) WHERE ended_at IS NULL;

-- scope is 'header' for per-call scenarios or the activation id; counters restart with a new activation and with a session reset.
CREATE TABLE mock_effect_counters (
  mock_id     UUID NOT NULL REFERENCES mocks (id) ON DELETE CASCADE,
  session_key VARCHAR(128) NOT NULL,
  effect_id   UUID NOT NULL,
  scope       VARCHAR(64) NOT NULL,
  served      BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (mock_id, session_key, effect_id, scope)
);

ALTER TABLE mock_pending_changes ADD COLUMN scenarios JSONB NOT NULL DEFAULT '[]'::jsonb;
ALTER TABLE mock_events ADD COLUMN duplicates INT NOT NULL DEFAULT 0;
ALTER TABLE mock_events ADD COLUMN early BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE mock_events ADD COLUMN dropped BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE mock_events ADD COLUMN scenarios JSONB NOT NULL DEFAULT '[]'::jsonb;
