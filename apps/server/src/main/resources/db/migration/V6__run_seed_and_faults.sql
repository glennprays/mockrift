-- P2-03 (ADR-0009): every run has a seed; fault counters are per run and endpoint; duplicate callbacks.
ALTER TABLE simulation_runs ADD COLUMN seed BIGINT NULL;
UPDATE simulation_runs SET seed = ('x' || substr(md5(id::text), 1, 15))::bit(60)::bigint WHERE seed IS NULL;
ALTER TABLE simulation_runs ALTER COLUMN seed SET NOT NULL;
ALTER TABLE simulation_runs ADD COLUMN reset_from UUID NULL REFERENCES simulation_runs (id) ON DELETE SET NULL;

CREATE TABLE fault_counters (
  run_id       UUID NOT NULL REFERENCES simulation_runs (id) ON DELETE CASCADE,
  endpoint_ref VARCHAR(32) NOT NULL,
  served       BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (run_id, endpoint_ref)
);

ALTER TABLE delivery_jobs ADD COLUMN duplicates INT NOT NULL DEFAULT 0, ADD COLUMN duplicates_sent INT NOT NULL DEFAULT 0;
ALTER TABLE scheduled_transitions ADD COLUMN emit_duplicates INT NULL;
