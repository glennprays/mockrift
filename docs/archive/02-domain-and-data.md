# Domain, Schema and Concurrency Contract

## Proposed relational tables
- `sandboxes(id, slug unique, name, status, created_at, updated_at)`
- `sandbox_revisions(id, sandbox_id, revision, definition_jsonb, schema_version, status[DRAFT|PUBLISHED], checksum, published_at)` unique `(sandbox_id, revision)`.
- `simulation_runs(id, sandbox_id, revision_id, status[ACTIVE|ENDED], instance_count, started_at, ended_at)`, at most one ACTIVE run per sandbox (partial unique index); `instance_count` enforces the per-run instance limit; V6 adds `seed BIGINT NOT NULL` and `reset_from` (previous run); `clock_mode` stays deferred. V6 also adds `fault_counters(run_id, endpoint_ref, served)`, `delivery_jobs.duplicates/duplicates_sent` and `scheduled_transitions.emit_duplicates` (ADR-0009).
- `simulation_instances(id, run_id, entity_type, entity_key, state, version bigint, created_at, updated_at)` unique `(run_id, entity_type, entity_key)` (implemented in V3).
- `idempotency_records(id, run_id, key_hash, request_hash, instance_id, response_status, response_headers, response_body, created_at, completed_at, expires_at)` unique `(run_id, key_hash)`; scoped to a run and endpoint (key hashed with the endpoint ref), `instance_id` deferred FK, cascades with the run (implemented in V4; ADR-0007).
- `scheduled_transitions(id, instance_id, seq, expected_state, target_state, due_at, status[WAITING|PENDING|DONE|SKIPPED|CANCELLED], completed_at)` unique `(instance_id, seq)`, partial index on `(due_at, id)` where PENDING. No `lease_owner` / `lease_until` / `attempt_count`: a transition is claimed (`FOR UPDATE SKIP LOCKED`) and committed in one transaction with no network I/O, so the row lock is the lease (implemented in V3).
- `webhook_events(id, run_id, instance_id, transition_seq, event_id unique, webhook_name, event_type, payload, occurred_at)` unique `(run_id, instance_id, transition_seq)` (V5; ADR-0008).
- `delivery_jobs(id, event_id, url, status[PENDING|LEASED|DONE|DEAD|CANCELLED], due_at, lease_owner, lease_until, attempts, max_attempts, initial_delay_ms, max_delay_ms, timeout_ms, last_error_code)` (V5). The destination URL and retry policy are copied from the revision at emit time.
- `delivery_attempts(id, job_id, attempt_id unique, started_at, finished_at, outcome, response_code, duration_ms)` (V5).
- `sandbox_secrets(sandbox_id, secret, created_at)`: operator-supplied per-sandbox callback signing secret (write-only API), never returned (V5).
- `execution_events(id, run_id, correlation_id, instance_id nullable, kind, occurred_at, redacted_data_jsonb, definition_revision_id)`.

Migration via Flyway; constraints and indexes are required, not optional. Index due jobs `(status, due_at)`, lease recovery `(lease_until)`, trace `(run_id, occurred_at)` and instance lookup.

## Transaction boundaries
- POST create: validate body/idempotency -> insert logical entity + idempotency mapping + scheduled transition + creation event -> commit -> response. Duplicate key + matching body returns stored logical result; duplicate key + different request 422; duplicate key while the first request is in flight 409 (ADR-0007). Concurrent uniqueness conflicts must be handled, never just prechecked.
- Transition worker: claim due row -> optimistic compare-and-swap instance `(id, version, state)` -> insert webhook event/delivery job (when the transition emits) + trace -> mark transition complete -> commit. Exactly one logical completion event per instance/transition identity.
- Callback delivery worker: claim with lease -> **commit** -> HTTP I/O outside DB transaction -> mark result/next attempt in second transaction.

## Claim/lease pattern
```sql
WITH chosen AS (
  SELECT id FROM delivery_jobs
  WHERE (status = 'PENDING' AND due_at <= now())
     OR (status = 'LEASED' AND lease_until < now())
  ORDER BY due_at, id
  FOR UPDATE SKIP LOCKED
  LIMIT :batch_size
)
UPDATE delivery_jobs d
SET status='LEASED', lease_owner=:worker_id,
    lease_until=now() + interval '30 seconds'
FROM chosen WHERE d.id=chosen.id
RETURNING d.*;
```
Use DB transaction and validated parameters; define lease renew/timeout policy. Never hold transaction open while sending a webhook. A lease is not a guarantee of exactly-once delivery.

## Time semantics
Use UTC instants, monotonic measurements for local duration, and an injectable clock for deterministic test logic. At `t >= created_at + 10s`, the state becomes logically eligible for SUCCESS, but scheduled worker execution may lag; document whether GET materializes due transitions or returns last committed state. **Decided (ADR-0006):** GET returns committed state; the background worker transitions promptly; tests use a controllable fake clock and eventual assertions.

## Reset/replay
Reset creates a NEW run with fresh instance state and optionally fixed seed; it never destructively erases historical runs. Published revisions immutable. Replay identifies exact schema, revision, seed, test inputs and clock mode.

## Storage cautions
Never store raw Authorization headers, passwords, signed cookies, real bank data or unredacted PII. Bound log sizes and retention. DB indexes and purge jobs require tests and visibility.
