-- Runtime fault overlay (ADR-0013): switches are independent of revisions and runs. Turning one on or off never
-- publishes and never resets state. Counters are scoped to (switch, run) so "every 3rd call" is deterministic.
CREATE TABLE fault_switches (
  id           UUID PRIMARY KEY,
  sandbox_id   UUID NOT NULL REFERENCES sandboxes (id) ON DELETE CASCADE,
  endpoint_ref VARCHAR(32) NULL,
  kind         VARCHAR(24) NOT NULL CHECK (kind IN
                 ('status', 'delay', 'timeout', 'reset', 'duplicate', 'suppress_delivery', 'webhook_before_response')),
  rule_kind    VARCHAR(12) NOT NULL CHECK (rule_kind IN ('every_nth', 'percent', 'next_n')),
  rule_n       INT NOT NULL CHECK (rule_n >= 1),
  status_code  INT NULL,
  delay_ms     INT NULL,
  preset       VARCHAR(24) NULL,
  is_on        BOOLEAN NOT NULL DEFAULT FALSE,
  switched_by  VARCHAR(64) NULL,
  switched_at  TIMESTAMPTZ NULL,
  auto_off_at  TIMESTAMPTZ NULL,
  created_by   VARCHAR(64) NOT NULL,
  created_at   TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_fault_switches_sandbox ON fault_switches (sandbox_id);

CREATE TABLE fault_switch_counters (
  switch_id UUID NOT NULL REFERENCES fault_switches (id) ON DELETE CASCADE,
  run_id    UUID NOT NULL REFERENCES simulation_runs (id) ON DELETE CASCADE,
  served    BIGINT NOT NULL DEFAULT 0,
  fired     BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (switch_id, run_id)
);
