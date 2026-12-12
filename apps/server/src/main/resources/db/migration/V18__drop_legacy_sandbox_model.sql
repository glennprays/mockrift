-- Workbench v2 cutover (ADR-0015, ADR-0017). The sandbox/draft/publish model, its runs, instances, faults, request log
-- and webhook outbox are replaced by mocks, resources, scenarios and revisions (V11 to V17). Old browser-visible data is
-- not migrated: this is the destructive migration the owner accepted. Kept: provider settings and their encrypted keys,
-- the team password, API tokens, sessions and Activity (its sandbox_id column now holds the v2 mock id; the trail
-- outlives its subject, so it carries no foreign key).
DROP TABLE IF EXISTS fault_switch_counters;
DROP TABLE IF EXISTS fault_switches;
DROP TABLE IF EXISTS fault_counters;
DROP TABLE IF EXISTS delivery_attempts;
DROP TABLE IF EXISTS delivery_jobs;
DROP TABLE IF EXISTS webhook_events;
DROP TABLE IF EXISTS sandbox_secrets;
DROP TABLE IF EXISTS idempotency_records;
DROP TABLE IF EXISTS scheduled_transitions;
DROP TABLE IF EXISTS simulation_instances;
DROP TABLE IF EXISTS simulation_runs;
DROP TABLE IF EXISTS mock_request_log;
DROP TABLE IF EXISTS sandbox_revisions;
DROP TABLE IF EXISTS sandboxes;
